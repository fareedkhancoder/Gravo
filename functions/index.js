/**
 * Firebase Cloud Functions (v2) for Gravo E-Commerce Platform
 */

const {onSchedule} = require("firebase-functions/v2/scheduler");
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {initializeApp} = require("firebase-admin/app");
const {getAuth} = require("firebase-admin/auth");
const {getStorage} = require("firebase-admin/storage");
const {
  getFirestore,
  FieldValue,
  FieldPath,
} = require("firebase-admin/firestore");
const logger = require("firebase-functions/logger");

// Initialize Firebase Admin SDK
initializeApp();
const db = getFirestore();
const auth = getAuth();
const storage = getStorage();

// Batch size for cursor-based pagination when reading analytics documents
const ANALYTICS_PAGE_SIZE = 50;

// Maximum number of document references to fetch in a single db.getAll() call
const PRODUCT_FETCH_BATCH_SIZE = 100;

/**
 * Extracts a deduplicated array of valid product IDs from a pincode document's
 * productIds field. Supports both Object/Map and Array formats.
 *
 * @param {Object|Array|null|undefined} productIdsData
 * @return {string[]} Array of unique product ID strings
 */
function extractProductIds(productIdsData) {
  if (!productIdsData) {
    return [];
  }

  const rawIds = [];
  if (Array.isArray(productIdsData)) {
    rawIds.push(...productIdsData);
  } else if (typeof productIdsData === "object") {
    rawIds.push(...Object.keys(productIdsData));
  }

  const uniqueIds = new Set();
  for (const id of rawIds) {
    if (id && typeof id === "string" && id.trim().length > 0) {
      uniqueIds.add(id.trim());
    }
  }

  return Array.from(uniqueIds);
}

/**
 * Fetches product documents from `productInventory` in chunks.
 * Uses db.getAll() to perform efficient batch reads without query limits.
 *
 * @param {FirebaseFirestore.Firestore} dbInstance
 * @param {string[]} productIds
 * @return {Promise<Map<string, Object>>} Map of productId -> product data
 */
async function fetchProductsInBatches(dbInstance, productIds) {
  const productMap = new Map();
  if (!productIds || productIds.length === 0) {
    return productMap;
  }

  // Process product IDs in chunks of PRODUCT_FETCH_BATCH_SIZE
  for (let i = 0; i < productIds.length; i += PRODUCT_FETCH_BATCH_SIZE) {
    const batchIds = productIds.slice(i, i + PRODUCT_FETCH_BATCH_SIZE);
    const docRefs = batchIds.map((id) =>
      dbInstance.collection("productInventory").doc(id),
    );

    try {
      const docSnapshots = await dbInstance.getAll(...docRefs);
      for (const snap of docSnapshots) {
        if (snap.exists) {
          productMap.set(snap.id, snap.data());
        }
      }
    } catch (err) {
      logger.warn(`Failed to fetch product batch starting at index ${i}:`, {
        error: err.message,
        batchSize: batchIds.length,
      });
    }
  }

  return productMap;
}

/**
 * Calculates mean profit margin for a pincode document and updates Firestore.
 *
 * @param {FirebaseFirestore.Firestore} dbInstance
 * @param {string} pincodeDocId
 * @param {Object} pincodeData
 * @return {Promise<Object>} Calculation summary for logging
 */
async function processPincodeMargin(dbInstance, pincodeDocId, pincodeData) {
  const productIds = extractProductIds(pincodeData.productIds);

  if (productIds.length === 0) {
    await dbInstance.collection("analytics").doc(pincodeDocId).set(
        {
          meanProfitMargin: 0,
          eligibleProductCount: 0,
          totalProductCount: 0,
          lastProfitMarginCalculation: FieldValue.serverTimestamp(),
          profitMarginCalculationMethod: "ARITHMETIC_MEAN",
        },
        {merge: true},
    );

    return {
      pincodeDocId,
      totalProducts: 0,
      eligibleProducts: 0,
      meanProfitMargin: 0,
    };
  }

  // Fetch product inventory records for all associated product IDs
  const inventoryMap = await fetchProductsInBatches(dbInstance, productIds);

  let marginSum = 0;
  let eligibleCount = 0;

  for (const productId of productIds) {
    const productData = inventoryMap.get(productId);
    if (!productData) {
      continue; // Missing product document
    }

    // Identify selling price (checks both 'price' and 'sellingPrice' fields)
    const sellingPriceVal =
      productData.price !== undefined ?
        productData.price :
        productData.sellingPrice;
    const costPriceVal = productData.costPrice;

    const sellingPrice = Number(sellingPriceVal);
    const costPrice = Number(costPriceVal);

    // Exclude missing, invalid, zero/negative selling prices, and invalid cost
    if (
      !Number.isFinite(sellingPrice) ||
      sellingPrice <= 0 ||
      !Number.isFinite(costPrice) ||
      costPrice < 0
    ) {
      continue;
    }

    // Profit Margin (%) = ((sellingPrice - costPrice) / sellingPrice) * 100
    const profitMargin = ((sellingPrice - costPrice) / sellingPrice) * 100;

    if (Number.isFinite(profitMargin)) {
      marginSum += profitMargin;
      eligibleCount++;
    }
  }

  // Arithmetic Mean calculation (rounded to 4 decimal places)
  const meanProfitMargin =
    eligibleCount > 0 ? Number((marginSum / eligibleCount).toFixed(4)) : 0;

  // Preserve existing document fields using merge write
  await dbInstance.collection("analytics").doc(pincodeDocId).set(
      {
        meanProfitMargin,
        eligibleProductCount: eligibleCount,
        totalProductCount: productIds.length,
        lastProfitMarginCalculation: FieldValue.serverTimestamp(),
        profitMarginCalculationMethod: "ARITHMETIC_MEAN",
      },
      {merge: true},
  );

  return {
    pincodeDocId,
    totalProducts: productIds.length,
    eligibleProducts: eligibleCount,
    meanProfitMargin,
  };
}

/**
 * Scheduled Cloud Function (v2): Runs once every month at midnight IST
 * (00:00, 1st of month). Calculates mean profit margin per pincode.
 */
exports.calculateMonthlyPincodeProfitMargins = onSchedule(
    {
      schedule: "0 0 1 * *", // 1st of every month at 00:00
      timeZone: "Asia/Kolkata",
      timeoutSeconds: 540, // 9 minutes max timeout
      memory: "512MiB",
      retryCount: 3,
    },
    async (event) => {
      logger.info("Starting monthly pincode profit margin calculation...", {
        eventId: event.id,
        timestamp: event.time,
      });

      let lastDoc = null;
      let totalPincodesProcessed = 0;
      let totalErrorsEncountered = 0;

      try {
        let hasMoreDocs = true;

        while (hasMoreDocs) {
          // Cursor-based pagination on 'analytics' collection
          let query = db
              .collection("analytics")
              .orderBy(FieldPath.documentId())
              .limit(ANALYTICS_PAGE_SIZE);

          if (lastDoc) {
            query = query.startAfter(lastDoc);
          }

          const snapshot = await query.get();
          if (snapshot.empty) {
            hasMoreDocs = false;
            break;
          }

          for (const doc of snapshot.docs) {
            // Process documents with 'pincode-' ID pattern
            if (doc.id.startsWith("pincode-")) {
              try {
                const summary = await processPincodeMargin(
                    db,
                    doc.id,
                    doc.data(),
                );
                totalPincodesProcessed++;
                logger.debug(`Calculated margin for ${doc.id}:`, summary);
              } catch (pincodeErr) {
                totalErrorsEncountered++;
                logger.error(`Error processing pincode ${doc.id}:`, {
                  pincode: doc.id,
                  error: pincodeErr.message,
                  stack: pincodeErr.stack,
                });
              }
            }
          }

          lastDoc = snapshot.docs[snapshot.docs.length - 1];

          if (snapshot.docs.length < ANALYTICS_PAGE_SIZE) {
            hasMoreDocs = false;
          }
        }

        logger.info("Monthly pincode calculation finished.", {
          totalPincodesProcessed,
          totalErrorsEncountered,
        });
      } catch (globalErr) {
        logger.error("Fatal error during monthly profit margin job:", {
          error: globalErr.message,
          stack: globalErr.stack,
        });
        throw globalErr; // Re-throw to signal Cloud Functions retry mechanism
      }
    },
);

/**
 * Callable Cloud Function (v2): Checks free delivery eligibility based on
 * total product profit contribution for selected products or user cart.
 */
exports.checkFreeDeliveryEligibility = onCall(
    {
      timeoutSeconds: 60,
      memory: "256MiB",
    },
    async (request) => {
      // 1. Authentication Check
      if (!request.auth || !request.auth.uid) {
        throw new HttpsError(
            "unauthenticated",
            "User must be authenticated to check free delivery eligibility.",
        );
      }

      const uid = request.auth.uid;
      const data = request.data || {};
      const {deliveryType, addressId, productIds} = data;

      const pricingConfigSnap = await db
          .collection("appConfig")
          .doc("cartPricing")
          .get();
      const rawPricingVersion = pricingConfigSnap.exists ?
        pricingConfigSnap.get("pricingVersion") :
        null;
      const pricingVersion = Number(rawPricingVersion);
      if (!pricingConfigSnap.exists || !Number.isSafeInteger(pricingVersion) ||
          pricingVersion < 0) {
        throw new HttpsError(
            "failed-precondition",
            "Pricing version is missing or invalid.",
        );
      }

      // 2. Validate Delivery Type
      if (
        !deliveryType ||
      (deliveryType !== "NORMAL" && deliveryType !== "INSTANT")
      ) {
        throw new HttpsError(
            "invalid-argument",
            "deliveryType must be either 'NORMAL' or 'INSTANT'.",
        );
      }

      // 3. Validate Address ID
      if (
        !addressId ||
      typeof addressId !== "string" ||
      addressId.trim().length === 0
      ) {
        throw new HttpsError(
            "invalid-argument",
            "Required parameter 'addressId' must be a non-empty string.",
        );
      }

      // 4. Verify Delivery Address Ownership & Fetch Pincode
      const addressRef = db
          .collection("users")
          .doc(uid)
          .collection("addresses")
          .doc(addressId.trim());

      const addressSnap = await addressRef.get();
      if (!addressSnap.exists) {
        throw new HttpsError(
            "not-found",
            "The specified address was not found under your account.",
        );
      }

      const addressData = addressSnap.data() || {};
      const rawPincode = addressData.pincode;
      if (
        !rawPincode ||
      typeof rawPincode !== "string" ||
      rawPincode.trim().length === 0
      ) {
        throw new HttpsError(
            "failed-precondition",
            "The selected delivery address does not have a valid pincode.",
        );
      }

      const pincode = rawPincode.trim();

      // 5. Product ID & Quantity Resolution
      const items = [];
      const seenIds = new Set();

      if (Array.isArray(productIds) && productIds.length > 0) {
        // Case A: Client provides productIds
        for (const item of productIds) {
          if (typeof item === "string" && item.trim().length > 0) {
            const cleanId = item.trim();
            if (!seenIds.has(cleanId)) {
              seenIds.add(cleanId);
              items.push({productId: cleanId, quantity: 1});
            }
          } else if (
            item &&
          typeof item === "object" &&
          typeof item.productId === "string"
          ) {
            const cleanId = item.productId.trim();
            const qty =
            Number.isInteger(item.quantity) && item.quantity > 0 ?
              item.quantity :
              1;
            if (cleanId.length > 0 && !seenIds.has(cleanId)) {
              seenIds.add(cleanId);
              items.push({productId: cleanId, quantity: qty});
            }
          }
        }
      } else {
        // Case B: productIds missing or empty -> Fetch from user cart
        // First check document 'users/{uid}/cart/cart'
        const cartDocRef = db
            .collection("users")
            .doc(uid)
            .collection("cart")
            .doc("cart");

        const cartDocSnap = await cartDocRef.get();
        if (cartDocSnap.exists) {
          const cartData = cartDocSnap.data() || {};
          const productsArray = cartData.products;
          if (Array.isArray(productsArray)) {
            for (const prodItem of productsArray) {
              if (prodItem && typeof prodItem === "object") {
                const pId =
                typeof prodItem.productId === "string" ?
                  prodItem.productId.trim() :
                  null;
                const qty = Number(prodItem.quantity);
                if (pId && Number.isFinite(qty) && qty > 0 &&
                    !seenIds.has(pId)) {
                  seenIds.add(pId);
                  items.push({productId: pId, quantity: Math.floor(qty)});
                }
              }
            }
          }
        }

        // Fallback: Query users/{uid}/cart subcollection if cart/cart empty
        if (items.length === 0) {
          const cartCollSnap = await db
              .collection("users")
              .doc(uid)
              .collection("cart")
              .get();

          for (const doc of cartCollSnap.docs) {
            if (doc.id === "cart") continue;
            const docData = doc.data() || {};
            const qty = Number(docData.quantity);
            if (Number.isFinite(qty) && qty > 0 && !seenIds.has(doc.id)) {
              seenIds.add(doc.id);
              items.push({productId: doc.id, quantity: Math.floor(qty)});
            }
          }
        }
      }

      // 6. Handle empty cart / no valid products
      if (items.length === 0) {
        return {
          success: true,
          freeDeliveryEligible: false,
          deliveryType,
          addressId,
          pincode,
          productCount: 0,
          approxAmountToAddForFreeDelivery: null,
          pricingVersion,
          message: "Cart or product list contains no valid items.",
        };
      }

      // Safeguard: Maximum allowed items per request
      if (items.length > 100) {
        throw new HttpsError(
            "invalid-argument",
            "Exceeded maximum limit of 100 items per request.",
        );
      }

      // 7. Fetch Product Pricing from productInventory
      const productIdsToFetch = items.map((i) => i.productId);
      const inventoryMap = await fetchProductsInBatches(db, productIdsToFetch);

      // 8. Profit Calculation (using integer paise for precision)
      let totalCartProfitPaise = 0;
      let eligibleProductCount = 0;

      for (const item of items) {
        const productData = inventoryMap.get(item.productId);
        if (!productData) {
          continue; // Missing product inventory record
        }

        const sellingPriceVal =
        productData.price !== undefined ?
          productData.price :
          productData.sellingPrice;
        const costPriceVal = productData.costPrice;

        const sellingPrice = Number(sellingPriceVal);
        const costPrice = Number(costPriceVal);

        if (
          !Number.isFinite(sellingPrice) ||
        sellingPrice <= 0 ||
        !Number.isFinite(costPrice) ||
        costPrice < 0
        ) {
          continue; // Exclude invalid pricing
        }

        const sellingPricePaise = Math.round(sellingPrice * 100);
        const costPricePaise = Math.round(costPrice * 100);
        const itemProfitPaise =
        (sellingPricePaise - costPricePaise) * item.quantity;

        totalCartProfitPaise += itemProfitPaise;
        eligibleProductCount++;
      }

      // 9. Fetch Pincode Threshold & meanProfitMargin Configuration
      const pincodeDocId = `pincode-${pincode}`;
      const pincodeSnap = await db
          .collection("analytics")
          .doc(pincodeDocId)
          .get();

      if (!pincodeSnap.exists) {
        throw new HttpsError(
            "not-found",
            `Delivery configuration not found for pincode: ${pincode}`,
        );
      }

      const pincodeData = pincodeSnap.data() || {};
      const thresholdFieldName =
      deliveryType === "INSTANT" ?
        "FREE_DELIVERY_THRESHOLD_INSTANT" :
        "FREE_DELIVERY_THRESHOLD";

      const rawThreshold = pincodeData[thresholdFieldName];
      const thresholdValue = Number(rawThreshold);

      if (!Number.isFinite(thresholdValue) || thresholdValue < 0) {
        const errDetail =
          `Free delivery threshold (${thresholdFieldName}) is ` +
          `missing or invalid for pincode: ${pincode}`;
        throw new HttpsError("failed-precondition", errDetail);
      }

      const thresholdPaise = Math.round(thresholdValue * 100);

      // 10. Compare Profit Contribution against Delivery Threshold
      const freeDeliveryEligible = totalCartProfitPaise >= thresholdPaise;
      const remainingProfitPaise =
      Math.max(thresholdPaise - totalCartProfitPaise, 0);
      const remainingProfitRupees = remainingProfitPaise / 100;

      // 11. Calculate Approximate Additional Cart Amount using meanProfitMargin
      let approxAmountToAddForFreeDelivery = null;

      if (freeDeliveryEligible) {
        approxAmountToAddForFreeDelivery = 0;
      } else {
        const rawMeanMargin = Number(pincodeData.meanProfitMargin);
        if (Number.isFinite(rawMeanMargin) && rawMeanMargin > 0) {
          const averageMarginRate = rawMeanMargin / 100;
          const approxAmount = remainingProfitRupees / averageMarginRate;
          const roundedAmount = Math.ceil(approxAmount);
          approxAmountToAddForFreeDelivery =
          Number.isFinite(roundedAmount) && roundedAmount > 0 ?
            roundedAmount :
            null;
        } else {
          approxAmountToAddForFreeDelivery = null;
        }
      }

      // Format customer message
      let message = "";
      if (freeDeliveryEligible) {
        message = "Free delivery is available.";
      } else if (
        approxAmountToAddForFreeDelivery !== null &&
      approxAmountToAddForFreeDelivery > 0
      ) {
        message =
        `Add approximately ₹${approxAmountToAddForFreeDelivery}` +
        ` more to your cart to qualify for free delivery.`;
      } else {
        message = "Free delivery threshold has not been reached.";
      }

      logger.info("Free delivery eligibility checked successfully.", {
        uid,
        pincode,
        deliveryType,
        eligibleProductCount,
        freeDeliveryEligible,
        approxAmountToAddForFreeDelivery,
        pricingVersion,
      });

      const latestPricingConfigSnap = await db
          .collection("appConfig")
          .doc("cartPricing")
          .get();
      const latestPricingVersion = latestPricingConfigSnap.exists ?
        Number(latestPricingConfigSnap.get("pricingVersion")) :
        NaN;
      if (!latestPricingConfigSnap.exists ||
          !Number.isSafeInteger(latestPricingVersion) ||
          latestPricingVersion !== pricingVersion) {
        throw new HttpsError(
            "aborted",
            "Product pricing changed while eligibility was calculated. " +
            "Please retry.",
        );
      }

      // 12. Clean Public Response (omitting private financial data)
      return {
        success: true,
        freeDeliveryEligible,
        deliveryType,
        addressId,
        pincode,
        productCount: eligibleProductCount,
        approxAmountToAddForFreeDelivery,
        pricingVersion,
        message,
      };
    },
);

// Order lifecycle functions live in a separate module so the deployed
// CommonJS entrypoint remains the single source of exported functions.
const accountLifecycle = require("./accountLifecycle")
    .createAccountLifecycleFunctions(db, auth, storage, logger);
exports.recordAccountActivity = accountLifecycle.recordAccountActivity;
exports.requestAccountDeletion = accountLifecycle.requestAccountDeletion;
exports.cancelAccountDeletion = accountLifecycle.cancelAccountDeletion;
exports.getAccountDeletionStatus = accountLifecycle.getAccountDeletionStatus;
exports.processAccountDeletionRequests =
  accountLifecycle.processAccountDeletionRequests;

const orderLifecycle = require("./orderLifecycle");
exports.confirmOrderDetails = orderLifecycle.confirmOrderDetails(db);
exports.createOrder = orderLifecycle.createOrder(db);
exports.createRazorpayOrder = orderLifecycle.createRazorpayOrder(db);
exports.verifyRazorpayPayment = orderLifecycle.verifyRazorpayPayment(db);
exports.razorpayWebhook = orderLifecycle.razorpayWebhook(db);
exports.cancelOrder = orderLifecycle.cancelOrder(db);
exports.markOrderDelivered = orderLifecycle.markOrderDelivered(db);

exports.retryOrderRefund = orderLifecycle.retryOrderRefund(db);
exports.cancelPendingCheckout = orderLifecycle.cancelPendingCheckout(db);
exports.updateOrderStatus = orderLifecycle.updateOrderStatus(db);
exports.riderUpdateOrderStatus = orderLifecycle.riderUpdateOrderStatus(db);
exports.confirmOrderReturn = orderLifecycle.confirmOrderReturn(db);
exports.submitProductReview = orderLifecycle.submitProductReview(db);

// ============================================================
// RIDER MANAGEMENT — Gravo Admin Portal
// ============================================================

const riderFunctions = require("./riders");

exports.createDeliveryPartner =
  riderFunctions.createDeliveryPartner;

exports.updateDeliveryPartnerProfile =
  riderFunctions.updateDeliveryPartnerProfile;

exports.setDeliveryPartnerAccountStatus =
  riderFunctions.setDeliveryPartnerAccountStatus;

exports.setDeliveryPartnerAvailability =
  riderFunctions.setDeliveryPartnerAvailability;

exports.submitRiderCashHandover =
  riderFunctions.submitRiderCashHandover;

exports.reviewRiderCashSettlement =
  riderFunctions.reviewRiderCashSettlement;

exports.accountDeliveryAssignmentCod =
  riderFunctions.accountDeliveryAssignmentCod;

exports.reconcileRiderCodBalance =
  riderFunctions.reconcileRiderCodBalance;
