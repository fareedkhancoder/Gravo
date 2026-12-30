/* ============================================================================
 * SECTION 1: LINTER DIRECTIVES & FILE-LEVEL ARCHITECTURE OVERVIEW
 * ========================================================================== */

/* eslint-disable max-len, require-jsdoc, valid-jsdoc */

/**
 * Trusted order lifecycle operations. The Android application may display
 * prices, but never supplies an amount, payment state, or inventory state to
 * these functions.
 */

/* ============================================================================
 * SECTION 2: CORE MODULE IMPORTS & FIREBASE SDK DEPENDENCIES
 * ============================================================================ */

const crypto = require("crypto");
const {onCall, onRequest, HttpsError} = require("firebase-functions/v2/https");
const {defineSecret} = require("firebase-functions/params");
const {FieldValue, Timestamp} = require("firebase-admin/firestore");
const logger = require("firebase-functions/logger");

/* ============================================================================
 * SECTION 3: SECRET MANAGER DEFINITIONS & SECRET BINDINGS
 * ============================================================================ */

const razorpayKeyId = defineSecret("RAZORPAY_KEY_ID");
const razorpayKeySecret = defineSecret("RAZORPAY_KEY_SECRET");
const razorpayWebhookSecret = defineSecret("RAZORPAY_WEBHOOK_SECRET");
const RAZORPAY_SECRETS = [razorpayKeyId, razorpayKeySecret];
const WEBHOOK_SECRETS = [razorpayWebhookSecret];

/* ============================================================================
 * SECTION 4: BUSINESS RULE CONSTANTS & ORDER STATE ENUMS
 * ============================================================================ */

const MAX_ITEMS = 50;
const MAX_QUANTITY = 1000;
const MAX_EXPIRATIONS_PER_RUN = 100;

const OPEN_ORDER_STATUSES = new Set(["PENDING_CHECKOUT", "AWAITING_PAYMENT"]);

const ALLOWED_STATUSES = new Set([
  "PENDING_CHECKOUT", "AWAITING_PAYMENT", "CONFIRMED", "PACKED",
  "ASSIGNED", "PICKED_UP", "OUT_FOR_DELIVERY", "DELIVERED", "REJECTED", "FAILED", "CANCELLED",
  "PROCESSING", "SHIPPED",
]);

/* ============================================================================
 * SECTION 5: LOW-LEVEL VALIDATION, CRYPTOGRAPHY & CURRENCY HELPERS
 * ============================================================================ */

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

/* ============================================================================
 * SECTION 6: IST DATE FORMATTING & COLLISION-SAFE ORDER ID GENERATION
 * ============================================================================ */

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

/* ============================================================================
 * SECTION 7: AUTHENTICATION, ROLE AUTHORIZATION & INPUT NORMALIZATION GUARDS
 * ============================================================================ */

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

/* ============================================================================
 * SECTION 8: PRICING EXTRACTION & FIRESTORE COLLECTION REFERENCE HELPERS
 * ============================================================================ */

function amountForProduct(invData) {
  if (!invData) return null;
  if (invData.pricePaise !== undefined) return paiseFromPaise(invData.pricePaise);
  if (invData.price !== undefined) return paiseFromRupees(invData.price);
  return null;
}

function costAmountForProduct(invData) {
  if (!invData) return null;
  if (invData.costPricePaise !== undefined) return paiseFromPaise(invData.costPricePaise);
  if (invData.costPrice !== undefined) return paiseFromRupees(invData.costPrice);
  return null;
}

function productRef(db, id) {
  return db.collection("productInventory").doc(id);
}

function catalogProductRef(db, id) {
  return db.collection("products").doc(id);
}

/* ============================================================================
 * SECTION 9: SHARED DELIVERY & PRODUCT VALIDATION HELPER
 * ============================================================================ */

async function validateOrderItemsAndDelivery(db, uid, addressId, deliveryType, items, paymentMethod) {
  const addressSnap = await db.collection("users").doc(uid).collection("addresses")
      .doc(addressId).get();
  if (!addressSnap.exists) throw new HttpsError("not-found", "Address not found.");
  const addressData = addressSnap.data() || {};
  const pincode = String(addressData.pincode || "").trim();
  if (!/^\d{6}$/.test(pincode)) {
    throw new HttpsError("failed-precondition", "Address pincode is invalid.");
  }

  const pincodeSnap = await db.collection("analytics").doc(`pincode-${pincode}`).get();
  if (!pincodeSnap.exists) {
    throw new HttpsError("failed-precondition", `Delivery is unavailable for pincode: ${pincode}`);
  }
  const config = pincodeSnap.data() || {};
  if (config.isServiceable !== true) {
    throw new HttpsError("failed-precondition", `Delivery is unavailable for pincode: ${pincode}`);
  }

  // Server-side enforcement of availablePaymentMethods
  if (config.availablePaymentMethods && Array.isArray(config.availablePaymentMethods)) {
    const methods = config.availablePaymentMethods;
    if (paymentMethod === "COD" && methods[0] === false) {
      throw new HttpsError("failed-precondition", "Cash on Delivery is unavailable for this pincode.");
    }
    if (paymentMethod === "RAZORPAY" && methods[1] === false) {
      throw new HttpsError("failed-precondition", "Online payment is unavailable for this pincode.");
    }
  }

  const normalized = normalizeItems(items);
  let totalCartPricePaise = 0;
  let totalCartProfitPaise = 0;
  const itemsWithDetails = [];

  for (const item of normalized) {
    const [invSnap, prodSnap] = await Promise.all([
      productRef(db, item.productId).get(),
      catalogProductRef(db, item.productId).get(),
    ]);
    const invData = invSnap.data() || {};
    const prodData = prodSnap.data() || {};
    if (!invSnap.exists || !prodSnap.exists) {
      throw new HttpsError("failed-precondition", "Product is unavailable.");
    }
    const isActiveFlag = prodData.isActive !== undefined ? prodData.isActive : invData.isActive;
    if (isActiveFlag === false) {
      throw new HttpsError("failed-precondition", "Product is unavailable.");
    }
    const statusStr = String(prodData.availabilityStatus || invData.availabilityStatus || "").trim();
    if (statusStr === "OUT_OF_STOCK" || statusStr === "0") {
      throw new HttpsError("failed-precondition", "Product is out of stock.");
    }

    const stockValue = invData.stockQuantity !== undefined ? invData.stockQuantity : invData.stock;
    const stock = Number(stockValue === undefined ? 0 : stockValue);
    const reserved = Number(invData.reservedQuantity === undefined ? 0 : invData.reservedQuantity);
    const availableStock = stock - reserved;
    if (!Number.isSafeInteger(stock) || stock < 0 || !Number.isSafeInteger(reserved) || reserved < 0 || availableStock < item.quantity) {
      throw new HttpsError("failed-precondition", "Insufficient inventory.");
    }

    const maxLimit = prodData.maxBuyingLimit !== undefined ? prodData.maxBuyingLimit : invData.maxBuyingLimit;
    if (maxLimit != null && (!positiveInteger(Number(maxLimit)) || item.quantity > Number(maxLimit))) {
      throw new HttpsError("failed-precondition", "Maximum buying limit exceeded.");
    }

    const pricePaise = amountForProduct(invData);
    const costPaise = costAmountForProduct(invData);
    if (!Number.isSafeInteger(pricePaise) || pricePaise <= 0 || !Number.isSafeInteger(costPaise) || costPaise < 0) {
      console.error("Invalid product pricing for product:", item.productId, {
        price: invData.price,
        pricePaise: invData.pricePaise,
        costPrice: invData.costPrice,
        costPricePaise: invData.costPricePaise,
        computedPricePaise: pricePaise,
        computedCostPaise: costPaise,
      });
      throw new HttpsError("failed-precondition", "Product pricing is unavailable.");
    }

    const lineTotalPaise = pricePaise * item.quantity;
    const lineProfitPaise = (pricePaise - costPaise) * item.quantity;
    if (!Number.isSafeInteger(lineTotalPaise) || !Number.isSafeInteger(lineProfitPaise)) {
      throw new HttpsError("failed-precondition", "Order amount is too large.");
    }
    totalCartPricePaise += lineTotalPaise;
    totalCartProfitPaise += lineProfitPaise;
    if (!Number.isSafeInteger(totalCartPricePaise) || !Number.isSafeInteger(totalCartProfitPaise)) {
      throw new HttpsError("failed-precondition", "Order amount is too large.");
    }

    itemsWithDetails.push({
      productId: item.productId,
      quantity: item.quantity,
      unitPricePaise: pricePaise,
      lineTotalPaise,
      name: String(prodData.name || prodData.productName || invData.name || "Product"),
      productName: String(prodData.name || prodData.productName || invData.name || "Product"),
      imageUrl: Array.isArray(prodData.imageUrls) && prodData.imageUrls.length > 0 ?
        prodData.imageUrls[0] : (prodData.imageUrl || invData.imageUrl || null),
    });
  }

  const chargeName = deliveryType === "INSTANT" ? "instant delivery charge" : "normal delivery charge";
  const rawCharge = config[chargeName] !== undefined ? config[chargeName] :
    (deliveryType === "INSTANT" ? config.instantDeliveryCharge : config.normalDeliveryCharge);
  const thresholdName = deliveryType === "INSTANT" ? "FREE_DELIVERY_THRESHOLD_INSTANT" : "FREE_DELIVERY_THRESHOLD";
  const charge = Number(rawCharge);
  const threshold = Number(config[thresholdName]);

  if (!Number.isFinite(charge) || charge < 0 || !Number.isFinite(threshold) || threshold < 0) {
    throw new HttpsError("failed-precondition", "Delivery pricing is unavailable.");
  }

  const thresholdPaise = Math.round(threshold * 100);
  const baseChargePaise = Math.round(charge * 100);
  const deliveryChargePaise = totalCartProfitPaise >= thresholdPaise ? 0 : baseChargePaise;
  const grandTotalPaise = totalCartPricePaise + deliveryChargePaise;
  if (!Number.isSafeInteger(grandTotalPaise)) {
    throw new HttpsError("failed-precondition", "Order amount is too large.");
  }

  return {
    address: addressData,
    pincode,
    deliveryType,
    subtotalPaise: totalCartPricePaise,
    deliveryChargePaise,
    grandTotalPaise,
    totalAmount: grandTotalPaise / 100,
    itemsWithDetails,
  };
}

/* ============================================================================
 * SECTION 9A: RAZORPAY & CART UTILITIES
 * ============================================================================ */

async function razorpayRequest(path, method, body) {
  const key = razorpayKeyId.value();
  const secret = razorpayKeySecret.value();
  if (!key || !secret) throw new Error("Razorpay secrets are not configured.");
  const controller = new AbortController();
  const timeoutId = setTimeout(() => controller.abort(), 15000);
  let response;
  try {
    response = await fetch(`https://api.razorpay.com/v1/${path}`, {
      method,
      headers: {
        "Authorization": `Basic ${Buffer.from(`${key}:${secret}`).toString("base64")}`,
        "Content-Type": "application/json",
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: controller.signal,
    });
  } finally {
    clearTimeout(timeoutId);
  }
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

/* ============================================================================
 * SECTION 10: DIRECT ORDER CREATION ENDPOINT
 * ============================================================================ */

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

    const items = normalizeItems(rawItems);
    const requestFingerprint = fingerprint(uid, items, addressId, method, requestId, deliveryType);

    const existingBeforeValidation = await db.collection("orders")
        .where("userId", "==", uid)
        .where("clientRequestId", "==", requestId)
        .limit(1)
        .get();
    if (!existingBeforeValidation.empty) {
      const old = existingBeforeValidation.docs[0].data();
      if (old.requestFingerprint !== requestFingerprint) {
        throw new HttpsError("already-exists", "clientRequestId was already used.");
      }
      return {
        success: true,
        alreadyExists: true,
        orderId: old.orderId,
        paymentMethod: old.paymentMethod,
        paymentStatus: old.paymentStatus,
        orderStatus: old.orderStatus,
        amountPaise: old.grandTotalPaise,
        totalAmount: old.totalAmount || (old.grandTotalPaise / 100),
        stockStatus: old.stockStatus,
        payment: {provider: old.paymentMethod, gatewayOrderId: old.paymentGatewayOrderId || null},
      };
    }

    const delivery = await validateOrderItemsAndDelivery(db, uid, addressId, deliveryType, items, method);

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
        const isCod = method === "COD";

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
          const unit = amountForProduct(invData);
          const stockValue = invData.stockQuantity !== undefined ? invData.stockQuantity : invData.stock;
          const stock = Number(stockValue === undefined ? 0 : stockValue);
          const reserved = Number(invData.reservedQuantity === undefined ? 0 : invData.reservedQuantity);
          if (unit === null || !Number.isSafeInteger(stock) || stock < 0 ||
              !Number.isSafeInteger(reserved) || reserved < 0 ||
              stock - reserved < item.quantity) {
            throw new HttpsError("failed-precondition", "Insufficient inventory.");
          }
          const maxLimit = prodData.maxBuyingLimit !== undefined ? prodData.maxBuyingLimit : invData.maxBuyingLimit;
          if (maxLimit != null && (!positiveInteger(Number(maxLimit)) || item.quantity > Number(maxLimit))) {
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
          if (isCod) {
            tx.update(invRefs[i], {
              stockQuantity: FieldValue.increment(-item.quantity),
              updatedAt: FieldValue.serverTimestamp(),
            });
          } else {
            tx.update(invRefs[i], {
              reservedQuantity: FieldValue.increment(item.quantity),
              updatedAt: FieldValue.serverTimestamp(),
            });
          }
        }

        const orderRef = db.collection("orders").doc(orderId);
        const grandTotalPaise = subtotalPaise + delivery.deliveryChargePaise;
        const initialStatus = isCod ? "CONFIRMED" : "AWAITING_PAYMENT";
        const stockStatus = isCod ? "SOLD" : "RESERVED";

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
          orderStatus: initialStatus,
          paymentProvider: method === "RAZORPAY" ? "RAZORPAY" : null,
          paymentGatewayOrderId: null,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
          schemaVersion: 2,
          stockStatus,
          deliveryType: delivery.deliveryType,
          deliveryPincode: delivery.pincode,
          slot,
        };
        if (!isCod) {
          order.reservationExpiresAt = Timestamp.fromMillis(Date.now() + 10 * 60 * 1000);
        }

        tx.create(orderRef, order);
        if (isCod) {
          clearUserCartInTx(tx, db, uid);
        }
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
        totalAmount: order.totalAmount || (order.grandTotalPaise / 100),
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

/* ============================================================================
 * SECTION 11: RAZORPAY ORDER CREATION, VERIFICATION & WEBHOOK SETTLEMENT
 * ============================================================================ */

function createRazorpayOrder(db) {
  return onCall({secrets: RAZORPAY_SECRETS}, async (request) => {
    const uid = requireAuth(request);
    const requestData = request.data || {};
    const orderId = typeof requestData.orderId === "string" ? requestData.orderId.trim() : "";
    if (!orderId) throw new HttpsError("invalid-argument", "orderId is required.");
    const ref = db.collection("orders").doc(orderId);

    const orderState = await db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      if (!snap.exists || snap.get("userId") !== uid) throw new HttpsError("not-found", "Order not found.");
      const order = snap.data();
      if (order.paymentMethod !== "RAZORPAY") throw new HttpsError("failed-precondition", "Order is not online payment.");

      if (order.orderStatus !== "AWAITING_PAYMENT" || order.stockStatus !== "RESERVED") {
        throw new HttpsError("failed-precondition", "Order is not awaiting payment.");
      }

      const expiresAt = order.reservationExpiresAt;
      if (expiresAt && expiresAt.toMillis() <= Date.now()) {
        throw new HttpsError("failed-precondition", "Inventory reservation has expired.");
      }

      if (order.paymentGatewayOrderId) {
        return {alreadyCreated: true, gatewayOrderId: order.paymentGatewayOrderId, grandTotalPaise: order.grandTotalPaise};
      }

      return {alreadyCreated: false, grandTotalPaise: order.grandTotalPaise};
    });

    if (orderState.alreadyCreated) {
      return {
        success: true,
        keyId: razorpayKeyId.value(),
        razorpayOrderId: orderState.gatewayOrderId,
        amountPaise: orderState.grandTotalPaise,
      };
    }

    const gateway = await razorpayRequest("orders", "POST", {
      amount: orderState.grandTotalPaise,
      currency: "INR",
      receipt: orderId.slice(0, 40),
      notes: {orderId, uid},
    });

    const finalGatewayOrderId = await db.runTransaction(async (tx) => {
      const current = await tx.get(ref);
      if (!current.exists || current.get("userId") !== uid) throw new HttpsError("not-found", "Order not found.");
      const currentOrder = current.data();
      if (currentOrder.orderStatus !== "AWAITING_PAYMENT" || currentOrder.stockStatus !== "RESERVED") {
        throw new HttpsError("failed-precondition", "Order is not awaiting payment.");
      }
      const expiresAt = currentOrder.reservationExpiresAt;
      if (expiresAt && expiresAt.toMillis() <= Date.now()) {
        throw new HttpsError("failed-precondition", "Inventory reservation has expired.");
      }
      const existing = currentOrder.paymentGatewayOrderId;
      if (existing) {
        return existing;
      }
      tx.update(ref, {
        paymentGatewayOrderId: gateway.id,
        updatedAt: FieldValue.serverTimestamp(),
      });
      return gateway.id;
    });

    return {
      success: true,
      keyId: razorpayKeyId.value(),
      razorpayOrderId: finalGatewayOrderId,
      amountPaise: orderState.grandTotalPaise,
    };
  });
}

async function settlePayment(db, payload) {
  const payloadPayment = payload && payload.payload && payload.payload.payment;
  const entity = payloadPayment && payloadPayment.entity || payload && payload.payment;
  const gatewayOrderId = entity && entity.order_id;
  const paymentId = entity && entity.id;

  if (!gatewayOrderId || !paymentId) {
    if (payload && (payload.eventId || payload.id)) {
      const unmatchedId = String(payload.eventId || payload.id);
      await db.collection("unmatchedPayments").doc(unmatchedId).set({
        reason: "Missing gatewayOrderId or paymentId",
        payload,
        receivedAt: FieldValue.serverTimestamp(),
      });
    }
    return false;
  }

  const query = await db.collection("orders").where("paymentGatewayOrderId", "==", gatewayOrderId).limit(1).get();

  if (query.empty) {
    const unmatchedId = payload && (payload.eventId || payload.id) ? String(payload.eventId || payload.id) : paymentId;
    await db.collection("unmatchedPayments").doc(unmatchedId).set({
      gatewayOrderId,
      paymentId,
      amount: entity.amount || null,
      status: entity.status || null,
      receivedAt: FieldValue.serverTimestamp(),
      payload,
    });
    logger.warn(`Unmatched payment webhook recorded for gatewayOrderId ${gatewayOrderId}`, {gatewayOrderId, paymentId});
    return false;
  }

  const ref = query.docs[0].ref;

  let mismatch = false;
  await db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const order = snap.data();

    if (order.paymentStatus === "PAID" ||
        order.paymentStatus === "REFUNDED" ||
        order.paymentStatus === "AMOUNT_MISMATCH") {
      return;
    }

    if (entity.amount != null && Number(entity.amount) !== Number(order.grandTotalPaise)) {
      mismatch = true;
      logger.warn(`Payment amount mismatch for order ${snap.id}: expected ${order.grandTotalPaise}, got ${entity.amount}`, {
        expected: order.grandTotalPaise,
        received: entity.amount,
        orderId: snap.id,
        paymentId,
      });
      tx.update(ref, {
        paymentStatus: "AMOUNT_MISMATCH",
        paymentId,
        paymentMismatch: true,
        paymentAmountReceivedPaise: Number(entity.amount),
        expectedAmountPaise: Number(order.grandTotalPaise),
        needsRefund: true,
        updatedAt: FieldValue.serverTimestamp(),
      });
      return;
    }

    const items = Array.isArray(order.items) ? order.items : [];
    const isCancelledOrTerminal = (order.orderStatus === "CANCELLED" || order.orderStatus === "REJECTED" || order.orderStatus === "FAILED" || order.stockStatus === "RELEASED");

    if (isCancelledOrTerminal) {
      tx.update(ref, {
        paymentStatus: "PAID",
        paymentId,
        refundable: true,
        needsRefund: true,
        updatedAt: FieldValue.serverTimestamp(),
      });
      return;
    }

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
      reservationExpiresAt: FieldValue.delete(),
      updatedAt: FieldValue.serverTimestamp(),
    });
    clearUserCartInTx(tx, db, order.userId);
  });

  return !mismatch;
}

/* ============================================================================
 * SECTION 12: RESERVATION RELEASE TRANSACTION HELPER
 * ============================================================================ */

async function releaseOrderReservation(db, orderRef, options = {}) {
  const {expectedUid = null, requireOpenStatus = true} = options;
  return db.runTransaction(async (tx) => {
    const snap = await tx.get(orderRef);
    if (!snap.exists) {
      if (expectedUid !== null) {
        throw new HttpsError("not-found", "Order not found.");
      }
      return false;
    }
    const order = snap.data() || {};
    if (expectedUid !== null && order.userId !== expectedUid) {
      throw new HttpsError("not-found", "Order not found.");
    }
    if (requireOpenStatus && !OPEN_ORDER_STATUSES.has(order.orderStatus)) {
      if (expectedUid !== null) {
        throw new HttpsError("failed-precondition", "Only pending checkout orders can be cancelled.");
      }
      return false;
    }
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
      reservationExpiresAt: FieldValue.delete(),
      paymentStatus: order.paymentStatus === "PAID" ? "PAID" : "FAILED",
      updatedAt: FieldValue.serverTimestamp(),
    });
    return true;
  });
}

/* ============================================================================
 * SECTION 13: CLIENT PAYMENT VERIFICATION & SERVER-TO-SERVER WEBHOOKS
 * ============================================================================ */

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
    const freshSnap = await ref.get();
    const freshData = freshSnap.data() || {};
    return {
      success: true,
      orderId,
      orderStatus: freshData.orderStatus,
      paymentStatus: freshData.paymentStatus,
      stockStatus: freshData.stockStatus,
    };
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

/* ============================================================================
 * SECTION 14: ORDER CANCELLATION & FULFILLMENT DELIVERY HELPERS
 * ============================================================================ */

function cancelOrder(db) {
  return onCall(async (request) => {
    const uid = requireAuth(request);
    const orderId = request.data && request.data.orderId;
    if (typeof orderId !== "string" || !orderId.trim()) {
      throw new HttpsError("invalid-argument", "orderId is required.");
    }
    const cleanOrderId = orderId.trim();
    const orderRef = db.collection("orders").doc(cleanOrderId);
    const assignmentRef = db.collection("deliveryAssignments").doc(cleanOrderId);

    try {
      const result = await db.runTransaction(async (tx) => {
        const orderSnap = await tx.get(orderRef);
        if (!orderSnap.exists) throw new HttpsError("not-found", "Order not found.");
        const order = orderSnap.data();
        const isAdmin = isStaffToken(request);
        if (order.userId !== uid && !isAdmin) {
          throw new HttpsError("permission-denied", "Not your order.");
        }
        if (order.orderStatus === "CANCELLED") {
          return {alreadyApplied: true};
        }
        if (order.orderStatus === "DELIVERED" || order.orderStatus === "REJECTED" ||
            order.orderStatus === "FAILED" || order.orderStatus === "CANCELLED") {
          throw new HttpsError("failed-precondition", "Order is already closed.");
        }

        const assignmentSnap = await tx.get(assignmentRef);

        if (!isAdmin) {
          if (!isOrderCancellationAllowed(order.orderStatus)) {
            throw new HttpsError("failed-precondition", "Order cannot be cancelled at this stage.");
          }
        }

        const items = Array.isArray(order.items) ? order.items : [];
        const refs = items.map((item) => productRef(db, item.productId));
        const products = [];
        for (const ref of refs) products.push(await tx.get(ref));

        if (order.stockStatus === "RESERVED") {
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
            tx.update(refs[i], {
              reservedQuantity: FieldValue.increment(-quantity),
              updatedAt: FieldValue.serverTimestamp(),
            });
          }
        } else if (order.stockStatus === "SOLD") {
          const prePickupStatuses = new Set(["CONFIRMED", "PROCESSING"]);
          if (prePickupStatuses.has(order.orderStatus)) {
            for (let i = 0; i < items.length; i++) {
              const quantity = Number(items[i].quantity);
              if (products[i].exists && positiveInteger(quantity)) {
                tx.update(refs[i], {
                  stockQuantity: FieldValue.increment(quantity),
                  updatedAt: FieldValue.serverTimestamp(),
                });
              }
            }
          }
        }

        let newStockStatus = order.stockStatus === "RESERVED" ? "RELEASED" : "SOLD";
        let awaitingReturnFlag = false;
        if (order.stockStatus === "SOLD") {
          const prePickup = new Set(["CONFIRMED", "PROCESSING"]);
          if (prePickup.has(order.orderStatus)) {
            newStockStatus = "RESTOCKED";
          } else {
            newStockStatus = "AWAITING_RETURN";
            awaitingReturnFlag = true;
          }
        } else if (order.stockStatus === "RESERVED") {
          newStockStatus = "RELEASED";
        }

        const update = {
          orderStatus: "CANCELLED",
          stockStatus: newStockStatus,
          reservationExpiresAt: FieldValue.delete(),
          updatedAt: FieldValue.serverTimestamp(),
        };
        if (awaitingReturnFlag) {
          update.awaitingReturn = true;
        }

        if (assignmentSnap.exists) {
          tx.update(assignmentRef, {
            status: "CANCELLED",
            updatedAt: FieldValue.serverTimestamp(),
          });
        }

        tx.update(orderRef, update);
        return {alreadyApplied: false};
      });
      return {success: true, orderId: cleanOrderId, orderStatus: "CANCELLED", ...result};
    } catch (error) {
      if (error instanceof HttpsError) throw error;
      console.error("order cancellation failed", error);
      throw new HttpsError("internal", "Unable to cancel order.");
    }
  });
}

function markOrderDelivered(db) {
  return onCall(async (request) => {
    requireAuth(request);
    const orderId = request.data && request.data.orderId;
    if (typeof orderId !== "string" || !orderId.trim()) {
      throw new HttpsError("invalid-argument", "orderId is required.");
    }
    const cleanOrderId = orderId.trim();
    const orderRef = db.collection("orders").doc(cleanOrderId);

    try {
      const result = await db.runTransaction(async (tx) => {
        const orderSnap = await tx.get(orderRef);
        if (!orderSnap.exists) throw new HttpsError("not-found", "Order not found.");
        const order = orderSnap.data();
        const isAdmin = isStaffToken(request);
        if (!isAdmin) {
          throw new HttpsError("permission-denied", "Fulfillment access required.");
        }
        if (order.orderStatus === "DELIVERED") {
          return {alreadyApplied: true};
        }
        if (order.orderStatus === "REJECTED" ||
            order.orderStatus === "FAILED" || order.orderStatus === "CANCELLED") {
          throw new HttpsError("failed-precondition", "Order is already closed.");
        }

        const items = Array.isArray(order.items) ? order.items : [];
        const refs = items.map((item) => productRef(db, item.productId));
        const products = [];
        for (const ref of refs) products.push(await tx.get(ref));

        if (order.stockStatus === "RESERVED") {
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
            const stock = Number(product.stockQuantity);
            if (!Number.isSafeInteger(stock) || stock < quantity) {
              throw new HttpsError("failed-precondition", "Physical inventory is invalid.");
            }
            tx.update(refs[i], {
              stockQuantity: FieldValue.increment(-quantity),
              reservedQuantity: FieldValue.increment(-quantity),
              updatedAt: FieldValue.serverTimestamp(),
            });
          }
        }

        const update = {
          orderStatus: "DELIVERED",
          stockStatus: "SOLD",
          reservationExpiresAt: FieldValue.delete(),
          updatedAt: FieldValue.serverTimestamp(),
        };

        tx.update(orderRef, update);
        return {alreadyApplied: false};
      });
      return {success: true, orderId: cleanOrderId, orderStatus: "DELIVERED", ...result};
    } catch (error) {
      if (error instanceof HttpsError) throw error;
      console.error("order delivery failed", error);
      throw new HttpsError("internal", "Unable to update order.");
    }
  });
}

/* ============================================================================
 * SECTION 15: PENDING CHECKOUT CANCELLATION
 * ============================================================================ */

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
    const released = await releaseOrderReservation(db, ref, {
      expectedUid: uid,
      requireOpenStatus: true,
    });
    if (!released) {
      throw new HttpsError("failed-precondition", "Unable to cancel pending checkout.");
    }
    return {success: true, orderId: orderId.trim(), orderStatus: "CANCELLED"};
  });
}

/* ============================================================================
 * SECTION 16: RAZORPAY REFUND PROCESSING
 * ============================================================================ */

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
      if (order.orderStatus !== "CANCELLED" && order.orderStatus !== "REJECTED" && order.orderStatus !== "FAILED" && order.refundable !== true) {
        throw new HttpsError("failed-precondition", "Only cancelled or refundable orders are eligible for refund.");
      }
      if (order.paymentStatus === "REFUNDED") {
        return {alreadyRefunded: true, refundId: order.refundId || null};
      }
      if (order.stockStatus === "AWAITING_RETURN" || order.awaitingReturn === true) {
        throw new HttpsError(
            "failed-precondition",
            "Refund is unavailable until returned items are received.",
        );
      }
      if (order.paymentStatus !== "PAID" || !order.paymentId) {
        throw new HttpsError("failed-precondition", "No captured payment to refund.");
      }

      const existingRefund = await tx.get(refundRef);
      if (existingRefund.exists) {
        const rData = existingRefund.data() || {};
        if (rData.refundId && rData.status === "processed") {
          return {alreadyRefunded: true, refundId: rData.refundId, status: rData.status};
        }
        if (rData.refundId && rData.status === "pending") {
          return {alreadyRefunded: true, refundId: rData.refundId, status: "pending"};
        }
        const updatedAt = rData.updatedAt ? rData.updatedAt.toMillis() : 0;
        if (rData.status === "PROCESSING" && (Date.now() - updatedAt < 5 * 60 * 1000)) {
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
      const existingRefunds = await razorpayRequest(`payments/${lockState.paymentId}/refunds`, "GET");
      const items = existingRefunds && Array.isArray(existingRefunds.items) ?
        existingRefunds.items : [];
      const nonFailedRefunds = items.filter((item) => item && item.status !== "failed");
      const fullProcessedRefund = nonFailedRefunds.find(
          (item) => item.status === "processed" &&
            Number(item.amount) === Number(lockState.amountPaise),
      );
      const fullPendingRefund = nonFailedRefunds.find(
          (item) => item.status === "pending" &&
            Number(item.amount) === Number(lockState.amountPaise),
      );
      const partialRefund = nonFailedRefunds.find(
          (item) => Number(item.amount) !== Number(lockState.amountPaise),
      );

      if (fullProcessedRefund) {
        refund = fullProcessedRefund;
      } else if (fullPendingRefund) {
        refund = fullPendingRefund;
      } else if (partialRefund) {
        throw new HttpsError(
            "failed-precondition",
            "A partial refund already exists for this payment. Manual review is required.",
        );
      } else {
        refund = await razorpayRequest(`payments/${lockState.paymentId}/refund`, "POST", {
          amount: lockState.amountPaise,
          notes: {orderId: cleanOrderId},
        });
      }
    } catch (error) {
      await refundRef.set({
        status: error instanceof HttpsError && error.code === "failed-precondition" ?
          "NEEDS_REVIEW" : "FAILED",
        errorMessage: String((error && error.message) || "Refund failed"),
        updatedAt: FieldValue.serverTimestamp(),
      }, {merge: true});
      if (error instanceof HttpsError) throw error;
      console.error("retryOrderRefund failed", error);
      throw new HttpsError("internal", "Unable to process refund.");
    }

    if (!refund || !refund.id || refund.status === "failed" ||
        Number(refund.amount) !== Number(lockState.amountPaise)) {
      const reason = refund && refund.status === "failed" ?
        "Razorpay refund failed." :
        "Razorpay returned an unexpected or partial refund.";
      await refundRef.set({
        status: "FAILED",
        refundId: (refund && refund.id) || null,
        errorMessage: reason,
        updatedAt: FieldValue.serverTimestamp(),
      }, {merge: true});
      throw new HttpsError("failed-precondition", reason);
    }

    const isProcessed = refund.status === "processed";
    await db.runTransaction(async (tx) => {
      const refundUpdate = {
        orderId: cleanOrderId,
        refundId: refund.id,
        amountPaise: Number(refund.amount),
        status: refund.status || "pending",
        updatedAt: FieldValue.serverTimestamp(),
      };
      if (isProcessed) {
        refundUpdate.completedAt = FieldValue.serverTimestamp();
      }
      tx.set(refundRef, refundUpdate, {merge: true});
      if (isProcessed) {
        tx.update(ref, {
          paymentStatus: "REFUNDED",
          refundId: refund.id,
          updatedAt: FieldValue.serverTimestamp(),
        });
      } else {
        tx.update(ref, {
          refundId: refund.id,
          refundStatus: "PENDING",
          updatedAt: FieldValue.serverTimestamp(),
        });
      }
    });

    return {
      success: true,
      refundId: refund.id,
      status: refund.status || "pending",
    };
  });
}

/* ============================================================================
 * SECTION 17: STAFF & RIDER ORDER STATUS STATE MACHINE
 * ============================================================================ */

function updateOrderStatus(db) {
  return onCall(async (request) => {
    requireAuth(request);
    const orderId = request.data && request.data.orderId;
    const status = request.data && request.data.status;
    if (typeof orderId !== "string" || !ALLOWED_STATUSES.has(status)) {
      throw new HttpsError("invalid-argument", "Invalid order status request.");
    }
    const cleanOrderId = orderId.trim();
    const ref = db.collection("orders").doc(cleanOrderId);
    const assignmentRef = db.collection("deliveryAssignments").doc(cleanOrderId);

    return db.runTransaction(async (tx) => {
      const snap = await tx.get(ref);
      if (!snap.exists) throw new HttpsError("not-found", "Order not found.");

      if (!isStaffToken(request)) {
        throw new HttpsError("permission-denied", "Admin access required.");
      }

      const order = snap.data();
      const current = order.orderStatus;

      if ((status === "CONFIRMED" || status === "PROCESSING" || status === "PACKED") &&
          order.paymentMethod === "RAZORPAY" && order.paymentStatus !== "PAID") {
        throw new HttpsError("failed-precondition", "Staff cannot confirm an unpaid Razorpay order.");
      }

      const transitions = {
        PENDING_CHECKOUT: ["AWAITING_PAYMENT", "CONFIRMED", "CANCELLED"],
        AWAITING_PAYMENT: ["CONFIRMED", "CANCELLED"],
        CONFIRMED: ["PACKED", "ASSIGNED", "PICKED_UP", "OUT_FOR_DELIVERY", "DELIVERED", "REJECTED", "FAILED", "CANCELLED", "PROCESSING", "SHIPPED"],
        PACKED: ["ASSIGNED", "PICKED_UP", "OUT_FOR_DELIVERY", "DELIVERED", "REJECTED", "FAILED", "CANCELLED"],
        ASSIGNED: ["PICKED_UP", "OUT_FOR_DELIVERY", "DELIVERED", "REJECTED", "FAILED", "CANCELLED"],
        PICKED_UP: ["OUT_FOR_DELIVERY", "DELIVERED", "REJECTED", "FAILED", "CANCELLED"],
        OUT_FOR_DELIVERY: ["DELIVERED", "REJECTED", "FAILED", "CANCELLED"],
        PROCESSING: ["PACKED", "ASSIGNED", "PICKED_UP", "OUT_FOR_DELIVERY", "DELIVERED", "REJECTED", "FAILED", "CANCELLED", "SHIPPED"],
        SHIPPED: ["OUT_FOR_DELIVERY", "DELIVERED", "REJECTED", "FAILED", "CANCELLED"],
      };

      if (current !== status && (!transitions[current] || !transitions[current].includes(status))) {
        throw new HttpsError("failed-precondition", "Invalid order status transition.");
      }

      const assignmentSnap = await tx.get(assignmentRef);
      let riderSnap = null;
      let targetRiderUid = null;

      if (status === "ASSIGNED") {
        targetRiderUid = typeof (request.data && request.data.riderUid) === "string" ?
          request.data.riderUid.trim() : "";
        if (!targetRiderUid) {
          throw new HttpsError("invalid-argument", "riderUid is required when setting status to ASSIGNED.");
        }
        riderSnap = await tx.get(db.collection("deliveryPartners").doc(targetRiderUid));
        if (!riderSnap.exists || String(riderSnap.get("accountStatus") || "").toLowerCase() !== "approved") {
          throw new HttpsError("failed-precondition", "Selected delivery partner is not approved or active.");
        }

        if (assignmentSnap.exists) {
          const oldAssignStatus = assignmentSnap.get("status");
          const postPickup = new Set(["PICKED_UP", "OUT_FOR_DELIVERY", "DELIVERED", "CANCELLED", "FAILED", "REJECTED"]);
          if (postPickup.has(oldAssignStatus) || postPickup.has(current)) {
            throw new HttpsError("failed-precondition", "Cannot reassign rider after order pickup or completion.");
          }
        }
      }

      const items = Array.isArray(order.items) ? order.items : [];
      const isCancellationOrTerminal = (status === "CANCELLED" || status === "REJECTED" || status === "FAILED");
      const productSnaps = [];

      if (status === "DELIVERED" && order.stockStatus === "RESERVED") {
        for (const item of items) productSnaps.push(await tx.get(productRef(db, item.productId)));
      } else if (isCancellationOrTerminal) {
        if (order.stockStatus === "RESERVED" || order.stockStatus === "SOLD") {
          for (const item of items) productSnaps.push(await tx.get(productRef(db, item.productId)));
        }
      }

      const update = {
        orderStatus: status,
        updatedAt: FieldValue.serverTimestamp(),
      };

      if (status === "ASSIGNED") {
        update.riderUid = targetRiderUid;
        update.riderName = String(riderSnap.get("name") || "");
        update.riderPhone = String(riderSnap.get("phoneNumber") || "");

        tx.set(assignmentRef, {
          assignmentId: cleanOrderId,
          orderId: cleanOrderId,
          riderUid: targetRiderUid,
          status: "ASSIGNED",
          paymentCollected: false,
          collectedAmountPaise: 0,
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        }, {merge: true});
      }

      if (status === "DELIVERED") {
        if (order.stockStatus === "RESERVED") {
          for (let i = 0; i < items.length; i++) {
            const quantity = Number(items[i].quantity);
            if (productSnaps[i] && productSnaps[i].exists && positiveInteger(quantity)) {
              tx.update(productSnaps[i].ref, {
                stockQuantity: FieldValue.increment(-quantity),
                reservedQuantity: FieldValue.increment(-quantity),
                updatedAt: FieldValue.serverTimestamp(),
              });
            }
          }
          update.stockStatus = "SOLD";
        }
        update.reservationExpiresAt = FieldValue.delete();
      } else if (isCancellationOrTerminal) {
        if (order.stockStatus === "RESERVED") {
          for (let i = 0; i < items.length; i++) {
            const quantity = Number(items[i].quantity);
            if (productSnaps[i] && productSnaps[i].exists && positiveInteger(quantity)) {
              tx.update(productSnaps[i].ref, {
                reservedQuantity: FieldValue.increment(-quantity),
                updatedAt: FieldValue.serverTimestamp(),
              });
            }
          }
          update.stockStatus = "RELEASED";
          update.reservationExpiresAt = FieldValue.delete();
        } else if (order.stockStatus === "SOLD") {
          const prePickupStatuses = new Set(["CONFIRMED", "PROCESSING"]);
          if (prePickupStatuses.has(current)) {
            for (let i = 0; i < items.length; i++) {
              const quantity = Number(items[i].quantity);
              if (productSnaps[i] && productSnaps[i].exists && positiveInteger(quantity)) {
                tx.update(productSnaps[i].ref, {
                  stockQuantity: FieldValue.increment(quantity),
                  updatedAt: FieldValue.serverTimestamp(),
                });
              }
            }
            update.stockStatus = "RESTOCKED";
          } else {
            update.stockStatus = "AWAITING_RETURN";
            update.awaitingReturn = true;
          }
        }
        if (assignmentSnap.exists) {
          tx.update(assignmentRef, {
            status: status,
            updatedAt: FieldValue.serverTimestamp(),
          });
        }
      }

      tx.update(ref, update);
      return {success: true, orderId: cleanOrderId, orderStatus: status};
    });
  });
}

function riderUpdateOrderStatus(db) {
  return onCall(async (request) => {
    const riderUid = requireAuth(request);
    const orderId = request.data && request.data.orderId;
    const status = request.data && request.data.status;
    const allowedRiderStatuses = new Set(["ACCEPTED", "REJECTED", "PICKED_UP", "OUT_FOR_DELIVERY", "DELIVERED", "FAILED"]);

    if (typeof orderId !== "string" || !allowedRiderStatuses.has(status)) {
      throw new HttpsError("invalid-argument", "Invalid status update request for delivery partner.");
    }

    const cleanOrderId = orderId.trim();
    const orderRef = db.collection("orders").doc(cleanOrderId);
    const assignmentRef = db.collection("deliveryAssignments").doc(cleanOrderId);
    const riderRef = db.collection("deliveryPartners").doc(riderUid);

    return db.runTransaction(async (tx) => {
      const [riderSnap, orderSnap, assignmentSnap] = await Promise.all([
        tx.get(riderRef),
        tx.get(orderRef),
        tx.get(assignmentRef),
      ]);

      if (!riderSnap.exists || String(riderSnap.get("accountStatus") || "").toLowerCase() !== "approved") {
        throw new HttpsError("permission-denied", "Approved rider profile required.");
      }
      if (!orderSnap.exists) throw new HttpsError("not-found", "Order not found.");
      if (!assignmentSnap.exists) throw new HttpsError("not-found", "Delivery assignment not found.");

      const order = orderSnap.data();
      const assignment = assignmentSnap.data();

      if (order.riderUid !== riderUid || assignment.riderUid !== riderUid) {
        throw new HttpsError("permission-denied", "You are not assigned to this order.");
      }
      if (order.orderStatus === "CANCELLED") {
        throw new HttpsError("failed-precondition", "Order has been cancelled.");
      }

      const currentAssignmentStatus = String(assignment.status || "ASSIGNED").toUpperCase();
      if (!isAssignmentTransitionAllowed(currentAssignmentStatus, status === "DELIVERED" ? "COMPLETED" : status)) {
        throw new HttpsError("failed-precondition", `Invalid status transition from ${currentAssignmentStatus} to ${status}.`);
      }

      const update = {
        orderStatus: status,
        updatedAt: FieldValue.serverTimestamp(),
      };
      const assignmentUpdate = {
        status: status === "DELIVERED" ? "COMPLETED" : status,
        updatedAt: FieldValue.serverTimestamp(),
      };

      if (status === "DELIVERED") {
        update.stockStatus = "SOLD";
        update.reservationExpiresAt = FieldValue.delete();

        if (order.paymentMethod === "COD") {
          const rawCollectedPaise = request.data && request.data.collectedAmountPaise !== undefined ?
            Number(request.data.collectedAmountPaise) :
            (request.data && request.data.collectedAmount !== undefined ? paiseFromRupees(request.data.collectedAmount) : null);

          const expectedPaise = Number(order.grandTotalPaise || 0);

          if (rawCollectedPaise !== null && Number.isSafeInteger(rawCollectedPaise) && rawCollectedPaise === expectedPaise) {
            update.paymentStatus = "PAID";
            update.paymentCollected = true;
            assignmentUpdate.paymentCollected = true;
            assignmentUpdate.collectedAmountPaise = rawCollectedPaise;
            assignmentUpdate.collectedAmount = rawCollectedPaise / 100;
          } else {
            throw new HttpsError("failed-precondition", "Exact COD amount must be collected before marking the order as delivered.");
          }
        }
      } else if (status === "FAILED" || status === "REJECTED") {
        update.stockStatus = "AWAITING_RETURN";
        update.awaitingReturn = true;
      }

      tx.update(orderRef, update);
      tx.update(assignmentRef, assignmentUpdate);
      return {success: true, orderId: cleanOrderId, orderStatus: status, paymentStatus: update.paymentStatus || order.paymentStatus};
    });
  });
}

function confirmOrderReturn(db) {
  return onCall(async (request) => {
    requireAuth(request);
    if (!isStaffToken(request)) {
      throw new HttpsError("permission-denied", "Admin access required.");
    }
    const orderId = request.data && request.data.orderId;
    const condition = String(request.data && request.data.condition || "").toUpperCase();

    if (typeof orderId !== "string" || !orderId.trim() || !["RESTOCK", "DAMAGED"].includes(condition)) {
      throw new HttpsError("invalid-argument", "orderId and condition (RESTOCK or DAMAGED) are required.");
    }

    const cleanOrderId = orderId.trim();
    const orderRef = db.collection("orders").doc(cleanOrderId);

    return db.runTransaction(async (tx) => {
      const orderSnap = await tx.get(orderRef);
      if (!orderSnap.exists) throw new HttpsError("not-found", "Order not found.");
      const order = orderSnap.data();

      if (order.stockStatus !== "AWAITING_RETURN" && order.awaitingReturn !== true) {
        throw new HttpsError("failed-precondition", "Order is not awaiting return inspection.");
      }

      const items = Array.isArray(order.items) ? order.items : [];
      const productSnaps = [];
      if (condition === "RESTOCK") {
        for (const item of items) productSnaps.push(await tx.get(productRef(db, item.productId)));
      }

      const update = {
        awaitingReturn: false,
        stockStatus: condition === "RESTOCK" ? "RESTOCKED" : "DAMAGED_WRITE_OFF",
        returnInspectedAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      };

      if (condition === "RESTOCK") {
        for (let i = 0; i < items.length; i++) {
          const quantity = Number(items[i].quantity);
          if (productSnaps[i] && productSnaps[i].exists && positiveInteger(quantity)) {
            tx.update(productSnaps[i].ref, {
              stockQuantity: FieldValue.increment(quantity),
              updatedAt: FieldValue.serverTimestamp(),
            });
          }
        }
      }

      tx.update(orderRef, update);
      return {success: true, orderId: cleanOrderId, stockStatus: update.stockStatus};
    });
  });
}

/* ============================================================================
 * SECTION 18: LAZY EXPIRING RESERVATION BATCH CLEANUP HELPER
 * ============================================================================ */

async function releaseExpiredReservationsBatch(db) {
  const snapshot = await db.collection("orders")
      .where("stockStatus", "==", "RESERVED")
      .where("orderStatus", "in", ["PENDING_CHECKOUT", "AWAITING_PAYMENT"])
      .where("reservationExpiresAt", "<=", Timestamp.now())
      .limit(MAX_EXPIRATIONS_PER_RUN).get();

  for (const doc of snapshot.docs) {
    try {
      await releaseOrderReservation(db, doc.ref);
    } catch (err) {
      console.error(`Failed to release reservation for order ${doc.id}`, err);
    }
  }
}

/* ============================================================================
 * SECTION 19: VERIFIED-BUYER PRODUCT REVIEWS
 * ============================================================================ */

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
    const productReviewSubRef = productRefValue.collection("reviews").doc(`${orderId}_${uid}`);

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
      const oldRatingCount = Number(product.ratingCount || 0);
      const oldReviewCount = Number(product.reviewCount || 0);
      const oldAverageRating = Number(product.averageRating || 0);

      const newRatingCount = oldRatingCount + 1;
      const newAverageRating = newRatingCount === 0 ? rating : ((oldAverageRating * oldRatingCount) + rating) / newRatingCount;
      const newReviewCount = text ? oldReviewCount + 1 : oldReviewCount;

      const summary = Object.assign({}, orderSnap.get("reviewSummary") || {});
      summary[productId] = true;

      tx.set(orderReviewRef, {
        productId, orderId, userId: uid, rating, text,
        createdAt: FieldValue.serverTimestamp(),
      });
      tx.set(productReviewSubRef, {
        productId, orderId, userId: uid, rating, text,
        createdAt: FieldValue.serverTimestamp(),
      });
      tx.update(productRefValue, {
        ratingCount: newRatingCount,
        reviewCount: newReviewCount,
        averageRating: newAverageRating,
        updatedAt: FieldValue.serverTimestamp(),
      });
      tx.update(orderRef, {reviewSummary: summary, updatedAt: FieldValue.serverTimestamp()});
    });
    return {success: true, orderId, productId};
  });
}

/* ============================================================================
 * SECTION 20: READ-ONLY CHECKOUT BILLING & INVENTORY PREVIEW
 * ============================================================================ */

function confirmOrderDetails(db) {
  return onCall(
      {
        timeoutSeconds: 60,
        memory: "256MiB",
      },
      async (request) => {
        const uid = requireAuth(request);
        const data = request.data || {};
        const deliveryId = typeof data.deliveryId === "string" ? data.deliveryId.trim() : "";
        const deliveryType = data.deliveryType;
        const paymentMethod = data.paymentMethod;

        if (!deliveryId) {
          throw new HttpsError("invalid-argument", "Required parameter 'deliveryId' must be a non-empty string.");
        }
        if (deliveryType !== "INSTANT" && deliveryType !== "NORMAL") {
          throw new HttpsError("invalid-argument", "Required parameter 'deliveryType' must be 'INSTANT' or 'NORMAL'.");
        }
        if (paymentMethod !== "COD" && paymentMethod !== "RAZORPAY") {
          throw new HttpsError("failed-precondition", "Unsupported payment method.");
        }

        let shouldRunCleanup = false;
        try {
          shouldRunCleanup = await db.runTransaction(async (tx) => {
            const cleanupRef = db.collection("counters").doc("reservationCleanup");
            const snap = await tx.get(cleanupRef);
            const dataMap = snap.exists ? snap.data() || {} : {};
            const lastCleanupAt = dataMap.lastCleanupAt;
            const now = Date.now();
            if (!lastCleanupAt || (now - lastCleanupAt.toMillis() > 10 * 60 * 1000)) {
              tx.set(cleanupRef, {lastCleanupAt: FieldValue.serverTimestamp()}, {merge: true});
              return true;
            }
            return false;
          });
        } catch (err) {
          console.error("Failed to check or update reservation cleanup counter", err);
        }

        if (shouldRunCleanup) {
          try {
            await releaseExpiredReservationsBatch(db);
          } catch (err) {
            console.error("Expired reservation batch cleanup failed in confirmOrderDetails", err);
          }
        }

        const cartSnap = await db.collection("users").doc(uid).collection("cart").doc("cart").get();
        if (!cartSnap.exists) throw new HttpsError("invalid-argument", "User cart was not found.");
        const cartData = cartSnap.data() || {};
        const rawProducts = cartData.products;
        if (!Array.isArray(rawProducts) || rawProducts.length === 0) {
          throw new HttpsError("invalid-argument", "User cart is empty.");
        }

        const items = [];
        const seenProductIds = new Set();
        for (const item of rawProducts) {
          if (item && typeof item === "object" && typeof item.productId === "string") {
            const cleanId = item.productId.trim();
            const qty = Number(item.quantity);
            if (cleanId.length > 0 && Number.isInteger(qty) && qty > 0) {
              if (seenProductIds.has(cleanId)) throw new HttpsError("aborted", "Duplicate product in cart.");
              seenProductIds.add(cleanId);
              items.push({productId: cleanId, quantity: qty});
            }
          }
        }
        if (items.length === 0) throw new HttpsError("invalid-argument", "User cart is empty.");

        const result = await validateOrderItemsAndDelivery(db, uid, deliveryId, deliveryType, items, paymentMethod);

        return {
          products: result.itemsWithDetails.map((item) => ({
            productId: item.productId,
            latestPrice: item.unitPricePaise / 100,
            availabilityStatus: "AVAILABLE",
            quantity: item.quantity,
          })),
          deliveryCharge: result.deliveryChargePaise / 100,
          totalBill: result.grandTotalPaise / 100,
        };
      },
  );
}

function isOrderCancellationAllowed(orderStatus) {
  return OPEN_ORDER_STATUSES.has(orderStatus) ||
         orderStatus === "CONFIRMED" ||
         orderStatus === "PROCESSING";
}

function isAssignmentTransitionAllowed(current, next) {
  const validTransitions = {
    "ASSIGNED": ["ACCEPTED", "REJECTED", "PICKED_UP", "FAILED"],
    "ACCEPTED": ["PICKED_UP", "FAILED"],
    "PICKED_UP": ["OUT_FOR_DELIVERY", "FAILED", "REJECTED"],
    "OUT_FOR_DELIVERY": ["COMPLETED", "FAILED", "REJECTED"],
  };
  return Boolean(
      validTransitions[current] && validTransitions[current].includes(next),
  );
}

/* ============================================================================
 * SECTION 21: COMMONJS MODULE EXPORTS
 * ============================================================================ */

module.exports = {
  confirmOrderDetails,
  createOrder,
  createRazorpayOrder,
  verifyRazorpayPayment,
  razorpayWebhook,
  cancelOrder,
  markOrderDelivered,
  retryOrderRefund,
  cancelPendingCheckout,
  updateOrderStatus,
  riderUpdateOrderStatus,
  confirmOrderReturn,
  submitProductReview,
  isOrderCancellationAllowed,
  isAssignmentTransitionAllowed,
  validateOrderItemsAndDelivery,
  settlePayment,
};
