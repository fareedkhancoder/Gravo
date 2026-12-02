/* eslint-disable max-len, require-jsdoc, valid-jsdoc */
/**
 * Trusted order lifecycle operations. The Android application may display
 * prices, but never supplies an amount, payment state, or inventory state to
 * these functions.
 */
const crypto = require("crypto");
const {onCall, onRequest, HttpsError} =
  require("firebase-functions/v2/https");
const {defineSecret} = require("firebase-functions/params");
const {FieldValue, Timestamp} = require("firebase-admin/firestore");
const {onSchedule} = require("firebase-functions/v2/scheduler");

const razorpayKeyId = defineSecret("RAZORPAY_KEY_ID");
const razorpayKeySecret = defineSecret("RAZORPAY_KEY_SECRET");
const razorpayWebhookSecret = defineSecret("RAZORPAY_WEBHOOK_SECRET");
const RAZORPAY_SECRETS = [razorpayKeyId, razorpayKeySecret];
const WEBHOOK_SECRETS = [razorpayWebhookSecret];

const MAX_ITEMS = 50;
const MAX_QUANTITY = 1000;
const MAX_EXPIRATIONS_PER_RUN = 100;
const OPEN_ORDER_STATUSES = new Set(["PENDING_CHECKOUT", "AWAITING_PAYMENT"]);
const ALLOWED_STATUSES = new Set([
  "PENDING_CHECKOUT", "AWAITING_PAYMENT", "CONFIRMED", "PROCESSING",
  "SHIPPED", "OUT_FOR_DELIVERY", "DELIVERED", "CANCELLED",
]);

function plain(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function positiveInteger(value) {
  return Number.isSafeInteger(value) && value > 0;
}

function signaturesMatch(expected, actual) {
  const left = Buffer.from(expected);
  const right = Buffer.from(actual);
  return left.length === right.length && crypto.timingSafeEqual(left, right);
}

function paiseFromRupees(value) {
  const amount = Number(value);
  return Number.isFinite(amount) && amount >= 0 ?
    Math.round(amount * 100) : null;
}

function paiseFromPaise(value) {
  const amount = Number(value);
  return Number.isFinite(amount) && Number.isSafeInteger(amount) && amount >= 0 ?
    amount : null;
}

function fingerprint(uid, items, addressId, method, requestId, deliveryType) {
  return crypto.createHash("sha256").update(JSON.stringify({
    uid, items, addressId, method, requestId, deliveryType,
  })).digest("hex");
}

/**
 * Gets the current calendar date in the order ID's canonical time zone.
 */
function getIstDateParts(date = new Date()) {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone: "Asia/Kolkata",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).formatToParts(date);
  const values = {};
  for (const part of parts) {
    if (part.type !== "literal") values[part.type] = Number(part.value);
  }
  return {year: values.year, month: values.month, day: values.day};
}

/**
 * Encodes a positive arbitrary-precision sequence as unpadded Crockford Base-32.
 */
function encodeBase32Sequence(sequence) {
  if (sequence <= BigInt(0)) {
    throw new HttpsError("internal", "Invalid order sequence.");
  }
  const alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
  const base = BigInt(32);
  let value = sequence;
  let encoded = "";
  while (value > BigInt(0)) {
    encoded = alphabet[Number(value % base)] + encoded;
    value /= base;
  }
  return encoded;
}

/**
 * Reserves and returns a variable-length Base-32 order ID.
 * The last year digit matches the public example (2026 -> 6). Counters share
 * the complete date/type prefix across decades to prevent ID collisions.
 * The sequence is stored as a decimal string to avoid JavaScript precision loss.
 * Call only after every other transaction read has completed.
 */
async function generateOrderId(db, tx, deliveryType) {
  const {year, month, day} = getIstDateParts();
  const alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
  const orderType = deliveryType === "INSTANT" ? 2 : 1;
  const prefix = `${String(year).slice(-1)}${alphabet[month]}${alphabet[day]}${alphabet[orderType]}`;
  const counterRef = db.collection("counters").doc(`orderIds_${prefix}`);
  const counterSnap = await tx.get(counterRef);
  const rawSequence = counterSnap.exists ? counterSnap.get("lastSequence") : "0";

  let sequence;
  try {
    if (typeof rawSequence === "number") {
      if (!Number.isSafeInteger(rawSequence) || rawSequence < 0) {
        throw new Error("unsafe counter");
      }
      sequence = BigInt(rawSequence);
    } else if (typeof rawSequence === "string" && /^\d+$/.test(rawSequence)) {
      sequence = BigInt(rawSequence);
    } else {
      throw new Error("invalid counter");
    }
  } catch (error) {
    throw new HttpsError("internal", "Invalid order sequence state.");
  }

  let orderId;
  let orderExists;
  do {
    sequence += BigInt(1);
    orderId = prefix + encodeBase32Sequence(sequence);

    // Avoid collisions with old order documents during the ID format migration.
    const existingOrder = await tx.get(db.collection("orders").doc(orderId));
    orderExists = existingOrder.exists;
  } while (orderExists);

  tx.set(counterRef, {
    year,
    month,
    day,
    orderType,
    lastSequence: sequence.toString(),
    updatedAt: FieldValue.serverTimestamp(),
  }, {merge: true});

  return orderId;
}

function requireAuth(request) {
  if (!request.auth || !request.auth.uid) {
    throw new HttpsError("unauthenticated", "Authentication required.");
  }
  return request.auth.uid;
}

function isStaffToken(request) {
  const token = (request.auth && request.auth.token) || {};
  return token.admin === true || token.role === "admin" || token.role === "fulfillment";
}

function normalizeItems(rawItems) {
  if (!Array.isArray(rawItems) || rawItems.length < 1 ||
      rawItems.length > MAX_ITEMS) {
    throw new HttpsError("invalid-argument", "Invalid order items.");
  }
  const ids = new Set();
  return rawItems.map((item) => {
    if (!plain(item) || typeof item.productId !== "string" ||
        !item.productId.trim() || !positiveInteger(item.quantity) ||
        item.quantity > MAX_QUANTITY) {
      throw new HttpsError("invalid-argument", "Invalid order item.");
    }
    const productId = item.productId.trim();
    if (ids.has(productId)) {
      throw new HttpsError("invalid-argument", "Duplicate product in order.");
    }
    ids.add(productId);
    return {productId, quantity: item.quantity};
  });
}

function amountForProduct(invData, prodData) {
  if (invData.pricePaise !== undefined) return paiseFromPaise(invData.pricePaise);
  if (prodData.pricePaise !== undefined) return paiseFromPaise(prodData.pricePaise);
  const val = invData.price !== undefined ? invData.price :
    (prodData.price !== undefined ? prodData.price : prodData.sellingPrice);
  return paiseFromRupees(val);
}

function costAmountForProduct(invData, prodData) {
  if (invData.costPricePaise !== undefined) return paiseFromPaise(invData.costPricePaise);
  if (prodData.costPricePaise !== undefined) return paiseFromPaise(prodData.costPricePaise);
  const val = invData.costPrice !== undefined ? invData.costPrice : prodData.costPrice;
  return paiseFromRupees(val);
}

function productRef(db, id) {
  return db.collection("productInventory").doc(id);
}

function catalogProductRef(db, id) {
  return db.collection("products").doc(id);
}

async function validateDelivery(db, uid, addressId, deliveryType, items) {
  const address = await db.collection("users").doc(uid).collection("addresses")
      .doc(addressId).get();
  if (!address.exists) throw new HttpsError("not-found", "Address not found.");
  const pincode = String(address.get("pincode") || "").trim();
  if (!/^\d{6}$/.test(pincode)) {
    throw new HttpsError("failed-precondition", "Address pincode is invalid.");
  }
  const analytics = await db.collection("analytics").doc(`pincode-${pincode}`).get();
  const config = analytics.data() || {};
  if (!analytics.exists || config.isServiceable !== true) {
    throw new HttpsError("failed-precondition", "Delivery is unavailable for this pincode.");
  }
  const chargeName = deliveryType === "INSTANT" ?
    "instant delivery charge" : "normal delivery charge";
  const rawCharge = config[chargeName] !== undefined ?
    config[chargeName] : deliveryType === "INSTANT" ?
      config.instantDeliveryCharge : config.normalDeliveryCharge;
  const thresholdName = deliveryType === "INSTANT" ?
    "FREE_DELIVERY_THRESHOLD_INSTANT" : "FREE_DELIVERY_THRESHOLD";
  const charge = Number(rawCharge);
  const threshold = Number(config[thresholdName]);
  if (!Number.isFinite(charge) || charge < 0 ||
      !Number.isFinite(threshold) || threshold < 0) {
    throw new HttpsError("failed-precondition", "Delivery pricing is unavailable.");
  }
  let profitPaise = 0;
  for (const item of items) {
    const [invSnap, prodSnap] = await Promise.all([
      productRef(db, item.productId).get(),
      catalogProductRef(db, item.productId).get(),
    ]);
    const invData = invSnap.data() || {};
    const prodData = prodSnap.data() || {};
    const price = amountForProduct(invData, prodData);
    const cost = costAmountForProduct(invData, prodData);
    if (!invSnap.exists || price === null || cost === null) {
      throw new HttpsError("failed-precondition", "Product pricing is unavailable.");
    }
    profitPaise += (price - cost) * item.quantity;
  }
  return {
    address: address.data(),
    pincode,
    deliveryType,
    deliveryChargePaise: profitPaise >= Math.round(threshold * 100) ? 0 :
      Math.round(charge * 100),
  };
}

async function razorpayRequest(path, method, body) {
  const key = razorpayKeyId.value();
  const secret = razorpayKeySecret.value();
  if (!key || !secret) throw new Error("Razorpay secrets are not configured.");
  const response = await fetch(`https://api.razorpay.com/v1/${path}`, {
    method,
    headers: {
      "Authorization": `Basic ${Buffer.from(`${key}:${secret}`).toString("base64")}`,
      "Content-Type": "application/json",
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await response.text();
  let data;
  try {
    data = JSON.parse(text);
  } catch (error) {
    data = {error: {description: text}};
  }
  const description = data.error && data.error.description;
  if (!response.ok) throw new Error(description || "Razorpay request failed.");
  return data;
}

function clearUserCartInTx(tx, db, uid) {
  if (!uid) return;
  const cartSummaryRef = db.collection("users").doc(uid).collection("cart").doc("cart");
  tx.set(cartSummaryRef, {
    products: [],
    updatedAt: FieldValue.serverTimestamp(),
  }, {merge: true});
}

/**
 * Creates a server-priced order and reserves stock atomically. Repeating a
 * clientRequestId returns the original result without reserving twice.
 */
function createOrder(db) {
  return onCall(async (request) => {
    const uid = requireAuth(request);
    const data = request.data || {};
    let rawItems = data.items;
    if (rawItems === undefined || rawItems === null) {
      const cartSnap = await db.collection("users").doc(uid)
          .collection("cart").doc("cart").get();
      const products = cartSnap.exists ? cartSnap.get("products") : null;
      rawItems = Array.isArray(products) ? products : [];
    }
    const items = normalizeItems(rawItems);
    const addressId = typeof data.addressId === "string" ? data.addressId.trim() : "";
    const method = data.paymentMethod === "RAZORPAY" ? "RAZORPAY" : data.paymentMethod;
    const requestId = typeof data.clientRequestId === "string" ? data.clientRequestId.trim() : "";
    const deliveryType = data.deliveryType === "INSTANT" ? "INSTANT" : "NORMAL";
    const rawSlot = typeof data.slot === "string" ? data.slot.trim() : (typeof data.deliverySlot === "string" ? data.deliverySlot.trim() : "");
    const slot = rawSlot || (deliveryType === "INSTANT" ? "Instant (30-45 mins)" : "Standard Delivery");
    if (!addressId || !requestId || requestId.length > 128) {
      throw new HttpsError("invalid-argument", "addressId and clientRequestId are required.");
    }
    if (method !== "COD" && method !== "RAZORPAY") {
      throw new HttpsError("failed-precondition", "Unsupported payment method.");
    }
    const requestFingerprint = fingerprint(uid, items, addressId, method, requestId, deliveryType);
    const delivery = await validateDelivery(db, uid, addressId, deliveryType, items);

    try {
      const result = await db.runTransaction(async (tx) => {
        const existingQuery = await tx.get(
            db.collection("orders")
                .where("userId", "==", uid)
                .where("clientRequestId", "==", requestId)
                .limit(1),
        );
        if (!existingQuery.empty) {
          const old = existingQuery.docs[0].data();
          if (old.requestFingerprint !== requestFingerprint) {
            throw new HttpsError("already-exists", "clientRequestId was already used.");
          }
          return {alreadyExists: true, order: old};
        }

        const addressRef = db.collection("users").doc(uid).collection("addresses").doc(addressId);
        const address = await tx.get(addressRef);
        if (!address.exists) throw new HttpsError("not-found", "Address not found.");

        const invRefs = [];
        const invSnaps = [];
        const prodSnaps = [];
        for (const item of items) {
          const iRef = productRef(db, item.productId);
          const pRef = catalogProductRef(db, item.productId);
          invRefs.push(iRef);
          invSnaps.push(await tx.get(iRef));
          prodSnaps.push(await tx.get(pRef));
        }

        const orderId = await generateOrderId(db, tx, delivery.deliveryType);
        const orderItems = [];
        let subtotalPaise = 0;
        for (let i = 0; i < items.length; i++) {
          const item = items[i];
          const invData = invSnaps[i].exists ? invSnaps[i].data() : {};
          const prodData = prodSnaps[i].exists ? prodSnaps[i].data() : {};
          const isActiveFlag = prodData.isActive !== undefined ? prodData.isActive : invData.isActive;
          if (!invSnaps[i].exists || isActiveFlag === false) {
            throw new HttpsError("failed-precondition", "Product is unavailable.");
          }
          const statusStr = String(prodData.availabilityStatus || invData.availabilityStatus || "").trim();
          if (statusStr === "OUT_OF_STOCK" || statusStr === "0") {
            throw new HttpsError("failed-precondition", "Product is out of stock.");
          }
          const unit = amountForProduct(invData, prodData);
          const stockValue = invData.stockQuantity !== undefined ?
            invData.stockQuantity : invData.stock;
          const stock = Number(stockValue === undefined ? 0 : stockValue);
          const reserved = Number(invData.reservedQuantity === undefined ?
            0 : invData.reservedQuantity);
          if (unit === null || !Number.isSafeInteger(stock) || stock < 0 ||
              !Number.isSafeInteger(reserved) || reserved < 0 ||
              stock - reserved < item.quantity) {
            throw new HttpsError("failed-precondition", "Insufficient inventory.");
          }
          const maxLimit = prodData.maxBuyingLimit !== undefined ?
            prodData.maxBuyingLimit : invData.maxBuyingLimit;
          if (maxLimit != null &&
              (!positiveInteger(Number(maxLimit)) ||
               item.quantity > Number(maxLimit))) {
            throw new HttpsError("failed-precondition", "Maximum buying limit exceeded.");
          }
          const line = unit * item.quantity;
          if (!Number.isSafeInteger(line) || !Number.isSafeInteger(subtotalPaise + line)) {
            throw new HttpsError("failed-precondition", "Order amount is too large.");
          }
          subtotalPaise += line;
          orderItems.push({
            productId: item.productId,
            productName: String(prodData.name || prodData.productName || invData.name || "Product"),
            name: String(prodData.name || prodData.productName || invData.name || "Product"),
            imageUrl: Array.isArray(prodData.imageUrls) && prodData.imageUrls.length > 0 ?
              prodData.imageUrls[0] : (prodData.imageUrl || invData.imageUrl || null),
            quantity: item.quantity,
            unitPricePaise: unit,
            lineTotalPaise: line,
          });
          tx.update(invRefs[i], {
            reservedQuantity: FieldValue.increment(item.quantity),
            updatedAt: FieldValue.serverTimestamp(),
          });
        }

        const orderRef = db.collection("orders").doc(orderId);
        const grandTotalPaise = subtotalPaise + delivery.deliveryChargePaise;

        const order = {
          orderId,
          userId: uid,
          clientRequestId: requestId,
          requestFingerprint,
          currency: "INR",
          items: orderItems,
          shippingAddress: address.data(),
          subtotalPaise,
          discountPaise: 0,
          shippingPaise: delivery.deliveryChargePaise,
          deliveryChargePaise: delivery.deliveryChargePaise,
          taxPaise: 0,
          grandTotalPaise,
          totalAmount: grandTotalPaise / 100,
          paymentMethod: method,
          paymentStatus: "PENDING",
          orderStatus: method === "RAZORPAY" ? "AWAITING_PAYMENT" : "CONFIRMED",
          paymentProvider: method === "RAZORPAY" ? "RAZORPAY" : null,
          paymentGatewayOrderId: null,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
          schemaVersion: 2,
          stockStatus: "RESERVED",
          reservationExpiresAt: Timestamp.fromMillis(Date.now() + 10 * 60 * 1000),
          deliveryType: delivery.deliveryType,
          deliveryPincode: delivery.pincode,
          slot,
        };
        tx.create(orderRef, order);
        return {alreadyExists: false, order};
      });

      const order = result.order;
      return {
        success: true,
        alreadyExists: result.alreadyExists,
        orderId: order.orderId,
        paymentMethod: order.paymentMethod,
        paymentStatus: order.paymentStatus,
        orderStatus: order.orderStatus,
        amountPaise: order.grandTotalPaise,
        stockStatus: order.stockStatus,
        payment: {provider: order.paymentMethod, gatewayOrderId: order.paymentGatewayOrderId || null},
      };
    } catch (error) {
      if (error instanceof HttpsError) throw error;
      console.error("createOrder failed", error);
      throw new HttpsError("internal", "Unable to create order.");
    }
  });
}

function createRazorpayOrder(db) {
  return onCall({secrets: RAZORPAY_SECRETS}, async (request) => {
    const uid = requireAuth(request);
    const requestData = request.data || {};
    const orderId = typeof requestData.orderId === "string" ? requestData.orderId.trim() : "";
    if (!orderId) throw new HttpsError("invalid-argument", "orderId is required.");
    const ref = db.collection("orders").doc(orderId);
    const snap = await ref.get();
    if (!snap.exists || snap.get("userId") !== uid) throw new HttpsError("not-found", "Order not found.");
    const order = snap.data();
    if (order.paymentMethod !== "RAZORPAY") throw new HttpsError("failed-precondition", "Order is not online payment.");
    if (order.paymentGatewayOrderId) {
      return {
        success: true,
        keyId: razorpayKeyId.value(),
        razorpayOrderId: order.paymentGatewayOrderId,
        amountPaise: order.grandTotalPaise,
      };
    }
    const gateway = await razorpayRequest("orders", "POST", {
      amount: order.grandTotalPaise,
      currency: "INR",
      receipt: orderId.slice(0, 40),
      notes: {orderId, uid},
    });
    await db.runTransaction(async (tx) => {
      const current = await tx.get(ref);
      if (!current.exists || current.get("userId") !== uid) throw new HttpsError("not-found", "Order not found.");
      if (!current.get("paymentGatewayOrderId")) {
        tx.update(ref, {
          paymentGatewayOrderId: gateway.id,
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
    });
    return {
      success: true,
      keyId: razorpayKeyId.value(),
      razorpayOrderId: gateway.id,
      amountPaise: order.grandTotalPaise,
    };
  });
}

async function settlePayment(db, payload) {
  const payloadPayment = payload && payload.payload && payload.payload.payment;
  const entity = payloadPayment && payloadPayment.entity || payload && payload.payment;
  const gatewayOrderId = entity && entity.order_id;
  const paymentId = entity && entity.id;
  if (!gatewayOrderId || !paymentId) return false;
  const query = await db.collection("orders").where("paymentGatewayOrderId", "==", gatewayOrderId).limit(1).get();
  if (query.empty) return false;
  const ref = query.docs[0].ref;
  await db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const order = snap.data();
    if (order.paymentStatus === "PAID") return;
    if (entity.amount != null && Number(entity.amount) !== Number(order.grandTotalPaise)) return;
    const items = Array.isArray(order.items) ? order.items : [];
    const inventory = [];
    for (const item of items) {
      inventory.push(await tx.get(productRef(db, item.productId)));
    }
    for (let i = 0; i < items.length; i++) {
      if (!inventory[i].exists) throw new Error("Inventory is missing.");
      const quantity = Number(items[i].quantity);
      if (order.stockStatus === "RESERVED") {
        tx.update(inventory[i].ref, {
          reservedQuantity: FieldValue.increment(-quantity),
          stockQuantity: FieldValue.increment(-quantity),
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
    }

    tx.update(ref, {
      paymentStatus: "PAID",
      paymentId,
      orderStatus: "CONFIRMED",
      stockStatus: "SOLD",
      updatedAt: FieldValue.serverTimestamp(),
    });
    clearUserCartInTx(tx, db, order.userId);
  });
  return true;
}

async function commitReservedInventory(db, orderRef, paymentStatus) {
  return db.runTransaction(async (tx) => {
    const snap = await tx.get(orderRef);
    if (!snap.exists) throw new HttpsError("not-found", "Order not found.");
    const order = snap.data();
    if (order.stockStatus === "SOLD") {
      clearUserCartInTx(tx, db, order.userId);
      return order;
    }
    if (order.stockStatus !== "RESERVED") {
      throw new HttpsError("failed-precondition", "Order inventory is not reserved.");
    }
    const items = Array.isArray(order.items) ? order.items : [];
    const products = [];
    for (const item of items) {
      products.push(await tx.get(productRef(db, item.productId)));
    }
    for (let i = 0; i < items.length; i++) {
      const quantity = Number(items[i].quantity);
      const product = products[i].data() || {};
      if (!products[i].exists || !positiveInteger(quantity) ||
          Number(product.stockQuantity) < quantity ||
          Number(product.reservedQuantity || 0) < quantity) {
        throw new HttpsError("failed-precondition", "Inventory cannot be committed.");
      }
    }
    for (let i = 0; i < items.length; i++) {
      const ref = products[i].ref;
      const quantity = Number(items[i].quantity);
      tx.update(ref, {
        stockQuantity: FieldValue.increment(-quantity),
        reservedQuantity: FieldValue.increment(-quantity),
        updatedAt: FieldValue.serverTimestamp(),
      });
    }
    const update = {
      stockStatus: "SOLD",
      orderStatus: "CONFIRMED",
      updatedAt: FieldValue.serverTimestamp(),
    };
    if (paymentStatus) update.paymentStatus = paymentStatus;

    tx.update(orderRef, update);
    clearUserCartInTx(tx, db, order.userId);
    return Object.assign({}, order, update);
  });
}

async function releaseOrderReservation(db, orderRef) {
  return db.runTransaction(async (tx) => {
    const snap = await tx.get(orderRef);
    if (!snap.exists) return false;
    const order = snap.data();
    if (order.stockStatus !== "RESERVED") return false;
    const items = Array.isArray(order.items) ? order.items : [];
    const products = [];
    for (const item of items) products.push(await tx.get(productRef(db, item.productId)));
    for (let i = 0; i < items.length; i++) {
      const quantity = Number(items[i].quantity);
      if (products[i].exists && positiveInteger(quantity)) {
        tx.update(products[i].ref, {
          reservedQuantity: FieldValue.increment(-quantity),
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
    }
    tx.update(orderRef, {
      stockStatus: "RELEASED",
      orderStatus: "CANCELLED",
      paymentStatus: order.paymentStatus === "PAID" ? "PAID" : "FAILED",
      updatedAt: FieldValue.serverTimestamp(),
    });
    return true;
  });
}

function verifyRazorpayPayment(db) {
  return onCall({secrets: RAZORPAY_SECRETS}, async (request) => {
    const uid = requireAuth(request);
    const data = request.data || {};
    const orderId = data.orderId;
    const paymentId = data.razorpayPaymentId;
    const gatewayOrderId = data.razorpayOrderId;
    const signature = data.razorpaySignature;
    if (![orderId, paymentId, gatewayOrderId, signature].every((v) => typeof v === "string" && v)) {
      throw new HttpsError("invalid-argument", "Incomplete payment verification data.");
    }
    const expected = crypto.createHmac("sha256", razorpayKeySecret.value())
        .update(`${gatewayOrderId}|${paymentId}`).digest("hex");
    if (!signaturesMatch(expected, signature)) {
      throw new HttpsError("permission-denied", "Invalid payment signature.");
    }
    const ref = db.collection("orders").doc(orderId);
    const snap = await ref.get();
    if (!snap.exists || snap.get("userId") !== uid || snap.get("paymentGatewayOrderId") !== gatewayOrderId) {
      throw new HttpsError("not-found", "Order not found.");
    }
    let gatewayPayment;
    try {
      gatewayPayment = await razorpayRequest(`payments/${paymentId}`, "GET");
    } catch (error) {
      console.error("Unable to fetch Razorpay payment", error);
      throw new HttpsError("unavailable", "Unable to verify payment.");
    }
    if (gatewayPayment.order_id !== gatewayOrderId ||
        Number(gatewayPayment.amount) !== Number(snap.get("grandTotalPaise")) ||
        gatewayPayment.status !== "captured") {
      throw new HttpsError("failed-precondition", "Payment does not match order.");
    }
    await settlePayment(db, {payment: gatewayPayment});
    return {success: true, orderId, paymentStatus: "PAID"};
  });
}

function razorpayWebhook(db) {
  return onRequest({secrets: WEBHOOK_SECRETS}, async (req, res) => {
    const signature = req.get("x-razorpay-signature") || "";
    const raw = req.rawBody || Buffer.from("");
    const expected = crypto.createHmac("sha256", razorpayWebhookSecret.value()).update(raw).digest("hex");
    if (!signature || !signaturesMatch(expected, signature)) {
      res.status(401).send("invalid signature");
      return;
    }
    try {
      const payload = typeof raw === "string" ? JSON.parse(raw) : JSON.parse(raw.toString("utf8"));
      const eventId = req.get("x-razorpay-event-id") ||
        payload.id || crypto.createHash("sha256").update(raw).digest("hex");
      const eventRef = db.collection("razorpayWebhookEvents").doc(eventId);
      const eventSnap = await eventRef.get();
      if (eventSnap.exists) {
        res.status(200).send("ok");
        return;
      }
      if (payload.event === "payment.captured" || payload.event === "order.paid") {
        await settlePayment(db, payload);
      }
      await eventRef.create({
        eventId, event: payload.event || null, receivedAt: FieldValue.serverTimestamp(),
      });
      res.status(200).send("ok");
    } catch (error) {
      console.error("Razorpay webhook failed", error);
      res.status(500).send("retry");
    }
  });
}

function changeOrderStatus(db, targetStatus) {
  return onCall(async (request) => {
    const uid = requireAuth(request);
    const orderId = request.data && request.data.orderId;
    if (typeof orderId !== "string" || !orderId.trim()) {
      throw new HttpsError("invalid-argument", "orderId is required.");
    }
    const orderRef = db.collection("orders").doc(orderId.trim());
    try {
      const result = await db.runTransaction(async (tx) => {
        const orderSnap = await tx.get(orderRef);
        if (!orderSnap.exists) throw new HttpsError("not-found", "Order not found.");
        const order = orderSnap.data();
        const isAdmin = isStaffToken(request);
        if (targetStatus === "CANCELLED" &&
            order.userId !== uid && !isAdmin) {
          throw new HttpsError("permission-denied", "Not your order.");
        }
        if (targetStatus === "DELIVERED" && !isAdmin) {
          throw new HttpsError("permission-denied", "Fulfillment access required.");
        }
        if (order.orderStatus === targetStatus) {
          return {alreadyApplied: true};
        }
        if (targetStatus === "CANCELLED" &&
            !OPEN_ORDER_STATUSES.has(order.orderStatus)) {
          throw new HttpsError("failed-precondition",
              "Confirmed orders cannot be cancelled.");
        }
        if (order.orderStatus === "DELIVERED" ||
            order.orderStatus === "CANCELLED") {
          throw new HttpsError("failed-precondition", "Order is already closed.");
        }
        const items = Array.isArray(order.items) ? order.items : [];
        const refs = items.map((item) => productRef(db, item.productId));
        const products = [];
        for (const ref of refs) products.push(await tx.get(ref));
        for (let i = 0; i < items.length; i++) {
          const quantity = Number(items[i].quantity);
          if (!products[i].exists || !positiveInteger(quantity)) {
            throw new HttpsError("failed-precondition", "Inventory snapshot is invalid.");
          }
          const product = products[i].data();
          const reserved = Number(product.reservedQuantity || 0);
          if (!Number.isSafeInteger(reserved) || reserved < quantity) {
            throw new HttpsError("failed-precondition", "Inventory reservation is invalid.");
          }
          const update = {
            reservedQuantity: FieldValue.increment(-quantity),
            updatedAt: FieldValue.serverTimestamp(),
          };
          if (targetStatus === "DELIVERED") {
            const stock = Number(product.stockQuantity);
            if (!Number.isSafeInteger(stock) || stock < quantity) {
              throw new HttpsError("failed-precondition", "Physical inventory is invalid.");
            }
            update.stockQuantity = FieldValue.increment(-quantity);
          }
          tx.update(refs[i], update);
        }
        const update = {
          orderStatus: targetStatus,
          stockStatus: targetStatus === "DELIVERED" ? "SOLD" : "RELEASED",
          updatedAt: FieldValue.serverTimestamp(),
        };
        if (targetStatus === "DELIVERED" && order.paymentMethod === "COD") {
          update.paymentStatus = "PAID";
        }
        tx.update(orderRef, update);
        return {alreadyApplied: false};
      });
      return {success: true, orderId: orderId.trim(), orderStatus: targetStatus, ...result};
    } catch (error) {
      if (error instanceof HttpsError) throw error;
      console.error("order status transition failed", error);
      throw new HttpsError("internal", "Unable to update order.");
    }
  });
}

function prepareCheckout(db) {
  return onCall(async (request) => {
    const uid = requireAuth(request);
    const data = request.data || {};
    let rawItems = data.items;
    if (rawItems === undefined || rawItems === null) {
      const cartSnap = await db.collection("users").doc(uid)
          .collection("cart").doc("cart").get();
      const products = cartSnap.exists ? cartSnap.get("products") : null;
      rawItems = Array.isArray(products) ? products : [];
    }
    const items = normalizeItems(rawItems);
    const addressId = typeof data.addressId === "string" ? data.addressId.trim() : "";
    const clientRequestId = typeof data.clientRequestId === "string" ?
      data.clientRequestId.trim() : "";
    const deliveryType = data.deliveryType === "INSTANT" ? "INSTANT" : "NORMAL";
    const rawSlot = typeof data.slot === "string" ? data.slot.trim() : (typeof data.deliverySlot === "string" ? data.deliverySlot.trim() : "");
    const slot = rawSlot || (deliveryType === "INSTANT" ? "Instant (30-45 mins)" : "Standard Delivery");
    const paymentMethod = data.paymentMethod === "RAZORPAY" ?
      "RAZORPAY" : data.paymentMethod === "COD" ? "COD" : null;
    if (!addressId || !clientRequestId || !paymentMethod) {
      throw new HttpsError("invalid-argument",
          "addressId, clientRequestId, and paymentMethod are required.");
    }
    const delivery = await validateDelivery(db, uid, addressId, deliveryType, items);
    const checkoutRequestKey = `checkout:${clientRequestId}`;
    const requestFingerprint = fingerprint(
        uid, items, addressId, paymentMethod, clientRequestId, deliveryType);

    const result = await db.runTransaction(async (tx) => {
      const existingQuery = await tx.get(
          db.collection("orders")
              .where("userId", "==", uid)
              .where("clientRequestId", "==", checkoutRequestKey)
              .limit(1),
      );
      if (!existingQuery.empty) {
        const old = existingQuery.docs[0].data();
        if (old.requestFingerprint !== requestFingerprint) {
          throw new HttpsError("already-exists", "clientRequestId was already used.");
        }
        return old;
      }

      const addressRef = db.collection("users").doc(uid)
          .collection("addresses").doc(addressId);
      const addressSnap = await tx.get(addressRef);
      if (!addressSnap.exists) throw new HttpsError("not-found", "Address not found.");

      const productRefs = [];
      const productSnaps = [];
      const catalogSnaps = [];
      for (const item of items) {
        const refValue = productRef(db, item.productId);
        productRefs.push(refValue);
        productSnaps.push(await tx.get(refValue));
        catalogSnaps.push(await tx.get(catalogProductRef(db, item.productId)));
      }

      const checkoutId = await generateOrderId(db, tx, delivery.deliveryType);
      const orderItems = [];
      let subtotalPaise = 0;
      for (let i = 0; i < items.length; i++) {
        const item = items[i];
        const productSnap = productSnaps[i];
        const productRefValue = productRefs[i];
        const invData = productSnap.data() || {};
        const prodData = catalogSnaps[i].exists ? catalogSnaps[i].data() : {};
        const isActiveFlag = prodData.isActive !== undefined ? prodData.isActive : invData.isActive;
        if (!productSnap.exists || isActiveFlag === false) {
          throw new HttpsError("failed-precondition", "Product is unavailable.");
        }
        const unit = amountForProduct(invData, prodData);
        const stock = Number(invData.stockQuantity);
        const reserved = Number(invData.reservedQuantity || 0);
        if (unit === null || !Number.isSafeInteger(stock) || stock < 0 ||
            !Number.isSafeInteger(reserved) || reserved < 0 ||
            stock - reserved < item.quantity) {
          throw new HttpsError("failed-precondition", "Insufficient inventory.");
        }
        const maxLimit = prodData.maxBuyingLimit !== undefined ?
          prodData.maxBuyingLimit : invData.maxBuyingLimit;
        if (maxLimit != null &&
            (!positiveInteger(Number(maxLimit)) ||
             item.quantity > Number(maxLimit))) {
          throw new HttpsError("failed-precondition", "Maximum buying limit exceeded.");
        }
        const lineTotal = unit * item.quantity;
        if (!Number.isSafeInteger(lineTotal) ||
            !Number.isSafeInteger(subtotalPaise + lineTotal)) {
          throw new HttpsError("failed-precondition", "Order amount is too large.");
        }
        subtotalPaise += lineTotal;
        orderItems.push({
          productId: item.productId,
          name: String(prodData.name || prodData.productName || invData.name || "Product"),
          productName: String(prodData.name || prodData.productName || invData.name || "Product"),
          imageUrl: Array.isArray(prodData.imageUrls) && prodData.imageUrls.length > 0 ?
            prodData.imageUrls[0] : (prodData.imageUrl || invData.imageUrl || null),
          quantity: item.quantity,
          unitPricePaise: unit,
          lineTotalPaise: lineTotal,
        });
        tx.update(productRefValue, {
          reservedQuantity: FieldValue.increment(item.quantity),
          updatedAt: FieldValue.serverTimestamp(),
        });
      }

      const ref = db.collection("orders").doc(checkoutId);
      const grandTotalPaise = subtotalPaise + delivery.deliveryChargePaise;

      const order = {
        orderId: checkoutId,
        userId: uid,
        clientRequestId: checkoutRequestKey,
        requestFingerprint,
        currency: "INR",
        items: orderItems,
        shippingAddress: addressSnap.data(),
        subtotalPaise,
        shippingPaise: delivery.deliveryChargePaise,
        deliveryChargePaise: delivery.deliveryChargePaise,
        discountPaise: 0,
        taxPaise: 0,
        grandTotalPaise,
        totalAmount: grandTotalPaise / 100,
        paymentMethod,
        paymentStatus: "PENDING",
        orderStatus: paymentMethod === "COD" ? "PENDING_CHECKOUT" : "AWAITING_PAYMENT",
        stockStatus: "RESERVED",
        reservationExpiresAt: Timestamp.fromMillis(Date.now() + 10 * 60 * 1000),
        deliveryType,
        deliveryPincode: delivery.pincode,
        slot,
        paymentProvider: paymentMethod === "RAZORPAY" ? "RAZORPAY" : null,
        paymentGatewayOrderId: null,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
        schemaVersion: 2,
      };
      tx.create(ref, order);
      return order;
    });

    return {
      success: true,
      checkoutId: result.orderId,
      orderId: result.orderId,
      status: result.orderStatus,
      subtotalPaise: result.subtotalPaise,
      deliveryChargePaise: result.deliveryChargePaise,
      grandTotalPaise: result.grandTotalPaise,
      pincode: delivery.pincode,
    };
  });
}

function confirmCodOrder(db) {
  return onCall(async (request) => {
    const uid = requireAuth(request);
    const data = request.data || {};
    const orderId = typeof data.orderId === "string" ? data.orderId.trim() : "";
    if (!orderId) throw new HttpsError("invalid-argument", "orderId is required.");
    const ref = db.collection("orders").doc(orderId);
    const snap = await ref.get();
    if (!snap.exists || snap.get("userId") !== uid) {
      throw new HttpsError("not-found", "Order not found.");
    }
    const order = snap.data();
    if (order.paymentMethod !== "COD") {
      throw new HttpsError("failed-precondition", "Order is not COD.");
    }
    const expiresAt = order.reservationExpiresAt;
    if (expiresAt && expiresAt.toMillis() <= Date.now()) {
      throw new HttpsError("failed-precondition", "The inventory reservation has expired.");
    }
    const committed = await commitReservedInventory(db, ref, "PENDING");
    return {
      success: true,
      orderId,
      orderStatus: committed.orderStatus,
      paymentStatus: committed.paymentStatus,
      stockStatus: committed.stockStatus,
    };
  });
}

function cancelPendingCheckout(db) {
  return onCall(async (request) => {
    const uid = requireAuth(request);
    const orderId = request.data && request.data.orderId;
    const checkoutId = request.data && request.data.checkoutId;
    if (!orderId && typeof checkoutId === "string" && checkoutId.trim()) {
      const checkoutRef = db.collection("checkoutSessions").doc(checkoutId.trim());
      const checkout = await checkoutRef.get();
      if (!checkout.exists || checkout.get("userId") !== uid) {
        throw new HttpsError("not-found", "Checkout not found.");
      }
      if (checkout.get("status") !== "PENDING_CHECKOUT") {
        throw new HttpsError("failed-precondition", "Checkout is not pending.");
      }
      await checkoutRef.update({
        status: "CANCELLED", updatedAt: FieldValue.serverTimestamp(),
      });
      return {success: true, checkoutId: checkoutId.trim(), status: "CANCELLED"};
    }
    if (typeof orderId !== "string" || !orderId.trim()) {
      throw new HttpsError("invalid-argument", "orderId is required.");
    }
    const ref = db.collection("orders").doc(orderId.trim());
    const snap = await ref.get();
    if (!snap.exists || snap.get("userId") !== uid) throw new HttpsError("not-found", "Order not found.");
    if (!OPEN_ORDER_STATUSES.has(snap.get("orderStatus"))) {
      throw new HttpsError("failed-precondition", "Only pending checkouts can be cancelled.");
    }
    await releaseOrderReservation(db, ref);
    return {success: true, orderId: orderId.trim(), orderStatus: "CANCELLED"};
  });
}

function retryOrderRefund(db) {
  return onCall({secrets: RAZORPAY_SECRETS}, async (request) => {
    const uid = requireAuth(request);
    const isStaff = isStaffToken(request);
    const orderId = request.data && request.data.orderId;
    if (typeof orderId !== "string" || !orderId.trim()) {
      throw new HttpsError("invalid-argument", "orderId is required.");
    }
    const cleanOrderId = orderId.trim();
    const ref = db.collection("orders").doc(cleanOrderId);
    const refundRef = db.collection("orderRefunds").doc(cleanOrderId);

    const lockState = await db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      if (!snap.exists) throw new HttpsError("not-found", "Order not found.");
      const order = snap.data();
      if (order.userId !== uid && !isStaff) {
        throw new HttpsError("permission-denied", "Not authorized to refund this order.");
      }
      if (order.orderStatus !== "CANCELLED") {
        throw new HttpsError("failed-precondition", "Only cancelled orders are eligible for refund.");
      }
      if (order.paymentStatus === "REFUNDED") {
        return {alreadyRefunded: true, refundId: order.refundId || null};
      }
      if (order.paymentStatus !== "PAID" || !order.paymentId) {
        throw new HttpsError("failed-precondition", "No captured payment to refund.");
      }

      const existingRefund = await tx.get(refundRef);
      if (existingRefund.exists) {
        const rData = existingRefund.data() || {};
        if (rData.refundId) {
          return {alreadyRefunded: true, refundId: rData.refundId, status: rData.status || "processed"};
        }
        if (rData.status === "PROCESSING") {
          throw new HttpsError("aborted", "Refund is already in progress.");
        }
      }

      tx.set(refundRef, {
        orderId: cleanOrderId,
        paymentId: order.paymentId,
        amountPaise: order.grandTotalPaise,
        status: "PROCESSING",
        requestedBy: uid,
        updatedAt: FieldValue.serverTimestamp(),
      }, {merge: true});

      return {
        alreadyRefunded: false,
        paymentId: order.paymentId,
        amountPaise: order.grandTotalPaise,
      };
    });

    if (lockState.alreadyRefunded) {
      return {
        success: true,
        refundId: lockState.refundId,
        status: lockState.status || "processed",
      };
    }

    let refund;
    try {
      refund = await razorpayRequest(`payments/${lockState.paymentId}/refund`, "POST", {
        amount: lockState.amountPaise,
        notes: {orderId: cleanOrderId},
      });
    } catch (error) {
      await refundRef.set({
        status: "FAILED",
        errorMessage: String((error && error.message) || "Refund failed"),
        updatedAt: FieldValue.serverTimestamp(),
      }, {merge: true});
      console.error("retryOrderRefund failed", error);
      throw new HttpsError("internal", "Unable to process refund.");
    }

    await db.runTransaction(async (tx) => {
      tx.set(refundRef, {
        orderId: cleanOrderId,
        refundId: refund.id,
        status: refund.status || "processed",
        completedAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      }, {merge: true});
      tx.update(ref, {
        paymentStatus: "REFUNDED",
        refundId: refund.id,
        updatedAt: FieldValue.serverTimestamp(),
      });
    });

    return {success: true, refundId: refund.id, status: refund.status || "processed"};
  });
}

function updateOrderStatus(db) {
  return onCall(async (request) => {
    requireAuth(request);
    if (!isStaffToken(request)) {
      throw new HttpsError("permission-denied", "Admin access required.");
    }
    const orderId = request.data && request.data.orderId;
    const status = request.data && request.data.status;
    if (typeof orderId !== "string" || !ALLOWED_STATUSES.has(status)) {
      throw new HttpsError("invalid-argument", "Invalid order status request.");
    }
    const ref = db.collection("orders").doc(orderId.trim());
    const snap = await ref.get();
    if (!snap.exists) throw new HttpsError("not-found", "Order not found.");
    const current = snap.get("orderStatus");
    const transitions = {
      PENDING_CHECKOUT: ["AWAITING_PAYMENT", "CONFIRMED", "CANCELLED"],
      AWAITING_PAYMENT: ["CONFIRMED", "CANCELLED"],
      CONFIRMED: ["PROCESSING", "SHIPPED", "OUT_FOR_DELIVERY", "DELIVERED", "CANCELLED"],
      PROCESSING: ["SHIPPED", "CANCELLED"],
      SHIPPED: ["OUT_FOR_DELIVERY", "DELIVERED"],
      OUT_FOR_DELIVERY: ["DELIVERED"],
    };
    if (current !== status && (!transitions[current] || !transitions[current].includes(status))) {
      throw new HttpsError("failed-precondition", "Invalid order status transition.");
    }
    if (status === "DELIVERED" && snap.get("stockStatus") === "RESERVED") {
      await commitReservedInventory(db, ref, "PAID");
    } else if (status === "DELIVERED" && snap.get("paymentMethod") === "COD" && snap.get("paymentStatus") !== "PAID") {
      await ref.update({
        orderStatus: status,
        paymentStatus: "PAID",
        updatedAt: FieldValue.serverTimestamp(),
      });
    } else if (status === "CANCELLED") {
      await releaseOrderReservation(db, ref);
    } else if (current !== status) {
      await ref.update({orderStatus: status, updatedAt: FieldValue.serverTimestamp()});
    }
    return {success: true, orderId: orderId.trim(), orderStatus: status};
  });
}

function releaseExpiredReservations(db) {
  return onSchedule({
    schedule: "every 5 minutes", timeoutSeconds: 540, memory: "256MiB",
  }, async () => {
    const snapshot = await db.collection("orders")
        .where("stockStatus", "==", "RESERVED")
        .where("reservationExpiresAt", "<=", Timestamp.now())
        .limit(MAX_EXPIRATIONS_PER_RUN).get();
    for (const doc of snapshot.docs) {
      if (OPEN_ORDER_STATUSES.has(doc.get("orderStatus"))) {
        await releaseOrderReservation(db, doc.ref);
      }
    }
  });
}

function submitProductReview(db) {
  return onCall(async (request) => {
    const uid = requireAuth(request);
    const data = request.data || {};
    const orderId = typeof data.orderId === "string" ? data.orderId.trim() : "";
    const productId = typeof data.productId === "string" ? data.productId.trim() : "";
    const rating = Number(data.rating);
    const text = typeof data.text === "string" ? data.text.trim() : "";
    if (!orderId || !productId || !Number.isInteger(rating) || rating < 1 || rating > 5) {
      throw new HttpsError("invalid-argument", "A valid order, product, and rating are required.");
    }
    if (text.length > 1000) throw new HttpsError("invalid-argument", "Review text is too long.");
    const orderRef = db.collection("orders").doc(orderId);
    const orderReviewRef = orderRef.collection("reviews").doc(productId);
    const productRefValue = catalogProductRef(db, productId);
    await db.runTransaction(async (tx) => {
      const orderSnap = await tx.get(orderRef);
      if (!orderSnap.exists || orderSnap.get("userId") !== uid) {
        throw new HttpsError("not-found", "Order not found.");
      }
      if (orderSnap.get("orderStatus") !== "DELIVERED") {
        throw new HttpsError("failed-precondition", "Only delivered orders can be reviewed.");
      }
      const items = Array.isArray(orderSnap.get("items")) ? orderSnap.get("items") : [];
      if (!items.some((item) => item && item.productId === productId)) {
        throw new HttpsError("failed-precondition", "This product was not purchased in the order.");
      }
      const existing = await tx.get(orderReviewRef);
      if (existing.exists) throw new HttpsError("already-exists", "This product is already reviewed.");
      const productSnap = await tx.get(productRefValue);
      if (!productSnap.exists) throw new HttpsError("not-found", "Product is no longer available.");
      const product = productSnap.data() || {};
      const ratings = Object.assign({}, product.ratingMap || {});
      const reviews = Object.assign({}, product.reviewMap || {});
      ratings[uid] = rating;
      if (text) reviews[uid] = text;
      const validRatings = Object.values(ratings)
          .map(Number).filter((value) => Number.isFinite(value) && value >= 1 && value <= 5);
      const summary = Object.assign({}, orderSnap.get("reviewSummary") || {});
      summary[productId] = true;
      tx.set(orderReviewRef, {
        productId, orderId, userId: uid, rating, text,
        createdAt: FieldValue.serverTimestamp(),
      });
      tx.update(productRefValue, {
        ratingMap: ratings,
        reviewMap: reviews,
        ratingCount: validRatings.length,
        reviewCount: Object.keys(reviews).length,
        averageRating: validRatings.length === 0 ? 0 :
          validRatings.reduce((sum, value) => sum + value, 0) / validRatings.length,
      });
      tx.update(orderRef, {reviewSummary: summary, updatedAt: FieldValue.serverTimestamp()});
    });
    return {success: true, orderId, productId};
  });
}

/**
 * Callable Cloud Function (v2): confirmOrderDetails
 * Strictly read-only verification endpoint that validates a user's cart against
 * real-time inventory, calculates dynamic delivery charges, and returns a final
 * server-verified billing payload.
 */
function confirmOrderDetails(db) {
  return onCall(
      {
        timeoutSeconds: 60,
        memory: "256MiB",
      },
      async (request) => {
        const uid = requireAuth(request);

        const data = request.data || {};
        const deliveryId =
          typeof data.deliveryId === "string" ? data.deliveryId.trim() : "";
        const deliveryType = data.deliveryType;
        const paymentMethod = data.paymentMethod;

        if (!deliveryId) {
          throw new HttpsError(
              "invalid-argument",
              "Required parameter 'deliveryId' must be a non-empty string.",
          );
        }

        if (deliveryType !== "INSTANT" && deliveryType !== "NORMAL") {
          throw new HttpsError(
              "invalid-argument",
              "Required parameter 'deliveryType' must be 'INSTANT' or 'NORMAL'.",
          );
        }

        if (paymentMethod !== "COD" && paymentMethod !== "RAZORPAY") {
          throw new HttpsError(
              "invalid-argument",
              "Required parameter 'paymentMethod' must be 'COD' or 'RAZORPAY'.",
          );
        }

        const addressRef = db
            .collection("users")
            .doc(uid)
            .collection("addresses")
            .doc(deliveryId);

        const cartRef = db
            .collection("users")
            .doc(uid)
            .collection("cart")
            .doc("cart");

        const [addressSnap, cartSnap] = await Promise.all([
          addressRef.get(),
          cartRef.get(),
        ]);

        if (!addressSnap.exists) {
          throw new HttpsError(
              "not-found",
              "The specified delivery address was not found under your account.",
          );
        }

        const addressData = addressSnap.data() || {};
        const rawPincode = String(addressData.pincode || "").trim();
        if (!rawPincode || !/^\d{6}$/.test(rawPincode)) {
          throw new HttpsError(
              "failed-precondition",
              "The selected delivery address does not have a valid 6-digit pincode.",
          );
        }
        const pincode = rawPincode;

        if (!cartSnap.exists) {
          throw new HttpsError("invalid-argument", "User cart was not found.");
        }

        const cartData = cartSnap.data() || {};
        const rawProducts = cartData.products;

        if (!Array.isArray(rawProducts) || rawProducts.length === 0) {
          throw new HttpsError("invalid-argument", "User cart is empty.");
        }

        const items = [];
        const seenProductIds = new Set();

        for (const item of rawProducts) {
          if (
            item &&
            typeof item === "object" &&
            typeof item.productId === "string"
          ) {
            const cleanId = item.productId.trim();
            const qty = Number(item.quantity);

            if (cleanId.length > 0 && Number.isInteger(qty) && qty > 0) {
              if (seenProductIds.has(cleanId)) {
                throw new HttpsError("aborted", "Something Went Wrong");
              }
              seenProductIds.add(cleanId);
              items.push({productId: cleanId, quantity: qty});
            }
          }
        }

        if (items.length === 0) {
          throw new HttpsError("invalid-argument", "User cart is empty.");
        }

        if (items.length > MAX_ITEMS) {
          throw new HttpsError(
              "invalid-argument",
              `Cart exceeds maximum allowed limit of ${MAX_ITEMS} items.`,
          );
        }

        const pincodeRef = db.collection("analytics").doc(`pincode-${pincode}`);
        const productRefs = items.map((item) =>
          catalogProductRef(db, item.productId),
        );
        const inventoryRefs = items.map((item) =>
          productRef(db, item.productId),
        );

        const docSnapshots = await Promise.all([
          pincodeRef.get(),
          ...productRefs.map((ref) => ref.get()),
          ...inventoryRefs.map((ref) => ref.get()),
        ]);

        const pincodeSnap = docSnapshots[0];
        const productSnaps = docSnapshots.slice(1, 1 + items.length);
        const inventorySnaps = docSnapshots.slice(1 + items.length);

        if (!pincodeSnap.exists) {
          throw new HttpsError(
              "failed-precondition",
              `Delivery is unavailable for pincode: ${pincode}`,
          );
        }

        const pincodeData = pincodeSnap.data() || {};
        if (pincodeData.isServiceable !== true) {
          throw new HttpsError(
              "failed-precondition",
              `Delivery is unavailable for pincode: ${pincode}`,
          );
        }

        let totalCartPricePaise = 0;
        let totalCartProfitPaise = 0;
        const responseProducts = [];

        for (let i = 0; i < items.length; i++) {
          const item = items[i];
          const prodSnap = productSnaps[i];
          const invSnap = inventorySnaps[i];

          if (!prodSnap.exists || !invSnap.exists) {
            throw new HttpsError("aborted", "Something Went Wrong");
          }

          const prodData = prodSnap.data() || {};
          const invData = invSnap.data() || {};

          if (prodData.isActive === false) {
            throw new HttpsError("aborted", "Something Went Wrong");
          }

          const statusStr = String(prodData.availabilityStatus || "").trim();
          if (statusStr === "OUT_OF_STOCK" || statusStr === "0") {
            throw new HttpsError("aborted", "Something Went Wrong");
          }

          const stockQuantity = Number(invData.stockQuantity);
          const reservedQuantity = Number(invData.reservedQuantity || 0);

          if (
            !Number.isFinite(stockQuantity) ||
            !Number.isFinite(reservedQuantity) ||
            stockQuantity < 0 ||
            reservedQuantity < 0
          ) {
            throw new HttpsError("aborted", "Something Went Wrong");
          }

          const availableStock = stockQuantity - reservedQuantity;

          if (availableStock <= 0 || item.quantity > availableStock) {
            throw new HttpsError("aborted", "Something Went Wrong");
          }

          const maxBuyingLimit = Number(prodData.maxBuyingLimit);
          if (
            Number.isFinite(maxBuyingLimit) &&
            maxBuyingLimit > 0 &&
            item.quantity > maxBuyingLimit
          ) {
            throw new HttpsError("aborted", "Something Went Wrong");
          }

          const sellingPricePaise = amountForProduct(invData, prodData);
          const costPricePaise = costAmountForProduct(invData, prodData);

          if (
            sellingPricePaise === null ||
            sellingPricePaise <= 0 ||
            costPricePaise === null ||
            costPricePaise < 0
          ) {
            throw new HttpsError("aborted", "Something Went Wrong");
          }

          const itemTotalPaise = sellingPricePaise * item.quantity;
          const itemProfitPaise = (sellingPricePaise - costPricePaise) * item.quantity;

          totalCartPricePaise += itemTotalPaise;
          totalCartProfitPaise += itemProfitPaise;

          responseProducts.push({
            productId: item.productId,
            latestPrice: sellingPricePaise / 100,
            availabilityStatus: "AVAILABLE",
            quantity: item.quantity,
          });
        }

        const chargeFieldName =
          deliveryType === "INSTANT" ?
            "instantDeliveryCharge" :
            "normalDeliveryCharge";
        const altChargeFieldName =
          deliveryType === "INSTANT" ?
            "instant delivery charge" :
            "normal delivery charge";
        const thresholdFieldName =
          deliveryType === "INSTANT" ?
            "FREE_DELIVERY_THRESHOLD_INSTANT" :
            "FREE_DELIVERY_THRESHOLD";

        const rawCharge =
          pincodeData[chargeFieldName] !== undefined ?
            pincodeData[chargeFieldName] :
            pincodeData[altChargeFieldName];
        const rawThreshold = pincodeData[thresholdFieldName];

        const baseChargeVal = Number(rawCharge);
        const thresholdVal = Number(rawThreshold);

        if (
          !Number.isFinite(baseChargeVal) ||
          baseChargeVal < 0 ||
          !Number.isFinite(thresholdVal) ||
          thresholdVal < 0
        ) {
          throw new HttpsError(
              "failed-precondition",
              "Delivery pricing configuration is unavailable for this pincode.",
          );
        }

        const thresholdPaise = Math.round(thresholdVal * 100);
        const baseChargePaise = Math.round(baseChargeVal * 100);

        const finalDeliveryChargePaise =
          totalCartProfitPaise >= thresholdPaise ? 0 : baseChargePaise;

        const totalBillPaise = totalCartPricePaise + finalDeliveryChargePaise;

        return {
          products: responseProducts,
          deliveryCharge: finalDeliveryChargePaise / 100,
          totalBill: totalBillPaise / 100,
        };
      },
  );
}

module.exports = {
  confirmOrderDetails,
  createOrder,
  createRazorpayOrder,
  verifyRazorpayPayment,
  razorpayWebhook,
  cancelOrder: (db) => changeOrderStatus(db, "CANCELLED"),
  markOrderDelivered: (db) => changeOrderStatus(db, "DELIVERED"),
  prepareCheckout,
  confirmCodOrder,
  retryOrderRefund,
  cancelPendingCheckout,
  updateOrderStatus,
  releaseExpiredReservations,
  submitProductReview,
};
