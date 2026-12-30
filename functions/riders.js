/* eslint-disable max-len, require-jsdoc, valid-jsdoc, no-constant-condition */
"use strict";

/**
 * Gravo rider administration and COD accounting.
 * Firebase Cloud Functions v2, CommonJS.
 *
 * Existing collections:
 *   deliveryPartners/{uid}
 *   deliveryAssignments/{assignmentId}
 *
 * New collections:
 *   counters/deliveryPartnerIds
 *   riderCashSettlements/{uid_requestId}
 *   adminAuditLogs/{autoId}
 *
 * Internal accounting marker:
 *   deliveryAssignments/{assignmentId}/_private/codAccounting
 *
 * IMPORTANT:
 * - Admin operations require the `admin: true` custom claim.
 * - Rider availability can only be changed by the authenticated rider.
 * - COD collectedAmount is stored in rupees in deliveryAssignments and converted
 *   to integer paise for accounting.
 * - COD due decreases only after an administrator confirms a submitted handover.
 * - No rider, assignment, or order history is physically deleted.
 */

const {initializeApp, getApps} = require("firebase-admin/app");
const {getAuth} = require("firebase-admin/auth");
const {
  getFirestore,
  FieldValue,
  FieldPath,
} = require("firebase-admin/firestore");
const {onCall, HttpsError} = require("firebase-functions/v2/https");
const {onDocumentWritten} = require("firebase-functions/v2/firestore");
const logger = require("firebase-functions/logger");

if (!getApps().length) initializeApp();

const db = getFirestore();
const auth = getAuth();

const REGION = "us-central1";
const RIDER_COLLECTION = "deliveryPartners";
const ASSIGNMENT_COLLECTION = "deliveryAssignments";
const SETTLEMENT_COLLECTION = "riderCashSettlements";
const ADMIN_AUDIT_COLLECTION = "adminAuditLogs";
const COUNTER_PATH = "counters/deliveryPartnerIds";
const MAX_RECONCILE_ASSIGNMENTS = 5000;

function requireAuth(request) {
  if (!request.auth || !request.auth.uid) {
    throw new HttpsError("unauthenticated", "Sign in is required.");
  }
  return request.auth;
}

function requireAdmin(request) {
  const authContext = requireAuth(request);
  const claims = authContext.token || {};
  if (claims.admin !== true && claims.role !== "admin") {
    throw new HttpsError("permission-denied", "Gravo administrator access is required.");
  }
  return authContext;
}

function requireText(value, field, maxLength = 120) {
  if (typeof value !== "string" || !value.trim() || value.trim().length > maxLength) {
    throw new HttpsError("invalid-argument", `${field} is required and must be at most ${maxLength} characters.`);
  }
  return value.trim();
}

function normalizeEmail(value) {
  const email = requireText(value, "Email", 254).toLowerCase();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
    throw new HttpsError("invalid-argument", "Enter a valid email address.");
  }
  return email;
}

function normalizePhone(value) {
  const phone = String(value || "").replace(/[\s()-]/g, "");
  if (/^[0-9]{10}$/.test(phone)) return phone;
  if (/^91[0-9]{10}$/.test(phone)) return phone.slice(2);
  if (/^\+91[0-9]{10}$/.test(phone)) return phone.slice(3);
  if (/^\+[1-9][0-9]{9,14}$/.test(phone)) return phone;
  throw new HttpsError("invalid-argument", "Use a 10-digit Indian mobile number or an international number beginning with +.");
}

function toAuthPhone(phone) {
  return /^[0-9]{10}$/.test(phone) ? `+91${phone}` : phone;
}

function normalizeZone(value) {
  const zoneId = requireText(value, "Operating pincode", 6);
  if (!/^\d{6}$/.test(zoneId)) {
    throw new HttpsError("invalid-argument", "Operating pincode must contain six digits.");
  }
  return zoneId;
}

function rupeesToPaise(value) {
  const rupees = Number(value);
  if (!Number.isFinite(rupees) || rupees <= 0) return null;
  const paise = Math.round((rupees + Number.EPSILON) * 100);
  return Number.isSafeInteger(paise) && paise > 0 ? paise : null;
}

function safePaise(value) {
  const number = Number(value || 0);
  return Number.isSafeInteger(number) && number >= 0 ? number : 0;
}

function accountStatus(data) {
  return String(data && data.accountStatus || "").trim().toLowerCase();
}

async function writeAdminAudit({adminUid, action, targetUid, details = {}}) {
  await db.collection(ADMIN_AUDIT_COLLECTION).add({
    actorUid: adminUid,
    action,
    targetUid: targetUid || null,
    details,
    createdAt: FieldValue.serverTimestamp(),
  });
}

async function safeWriteAdminAudit(entry) {
  try {
    await writeAdminAudit(entry);
  } catch (error) {
    // Do not report a completed Auth/Firestore operation as failed merely
    // because the separate audit log write failed. Surface this in logs.
    logger.error("Rider operation completed, but audit logging failed.", error);
  }
}

async function nextRiderId() {
  const counterRef = db.doc(COUNTER_PATH);
  const currentCounter = await counterRef.get();
  let existingMax = 0;

  // One-time bootstrap when the counter has not been created yet. This avoids
  // colliding with existing IDs such as GRV-RD-001.
  if (!currentCounter.exists) {
    const existing = await db.collection(RIDER_COLLECTION).select("riderId").get();
    for (const snapshot of existing.docs) {
      const match = /^GRV-RD-(\d+)$/i.exec(String(snapshot.get("riderId") || ""));
      if (match) existingMax = Math.max(existingMax, Number(match[1]));
    }
  }

  return db.runTransaction(async (transaction) => {
    const counterSnapshot = await transaction.get(counterRef);
    const stored = counterSnapshot.exists ?
      Number(counterSnapshot.get("lastSequence") || 0) :
      existingMax;
    const next = Math.max(stored, existingMax) + 1;

    transaction.set(counterRef, {
      lastSequence: next,
      updatedAt: FieldValue.serverTimestamp(),
    }, {merge: true});

    return `GRV-RD-${String(next).padStart(3, "0")}`;
  });
}

// ---------------------------------------------------------------------------
// Admin: create Firebase Authentication user + deliveryPartners document.
// ---------------------------------------------------------------------------
exports.createDeliveryPartner = onCall({region: REGION, enforceAppCheck: false}, async (request) => {
  const adminContext = requireAdmin(request);
  const name = requireText(request.data && request.data.name, "Rider name", 100);
  const email = normalizeEmail(request.data && request.data.email);
  const password = requireText(request.data && request.data.password, "Initial password", 128);
  const phoneNumber = normalizePhone(request.data && request.data.phoneNumber);
  const zoneId = normalizeZone(request.data && request.data.zoneId);

  if (password.length < 8) {
    throw new HttpsError("invalid-argument", "Initial password must contain at least 8 characters.");
  }

  const vehicleType = typeof request.data.vehicleType === "string" ?
    request.data.vehicleType.trim().slice(0, 60) :
    "";
  const vehicleNumber = typeof request.data.vehicleNumber === "string" ?
    request.data.vehicleNumber.trim().toUpperCase().slice(0, 30) :
    "";

  const riderId = await nextRiderId();
  let userRecord = null;

  try {
    userRecord = await auth.createUser({
      email,
      password,
      displayName: name,
      phoneNumber: toAuthPhone(phoneNumber),
      disabled: false,
      emailVerified: false,
    });

    await auth.setCustomUserClaims(userRecord.uid, {
      role: "delivery_partner",
      deliveryPartner: true,
      riderId,
    });

    const partnerData = {
      riderId,
      name,
      email,
      phoneNumber,
      role: "delivery_partner",
      accountStatus: "approved",
      isOnline: false,
      availabilityStatus: "OFFLINE",
      mustChangePassword: false,
      zoneId,
      codCollectedPaise: 0,
      codSettledPaise: 0,
      codDuePaise: 0,
      codPendingHandoverPaise: 0,
      codOverSettledPaise: 0,
      codBalanceReady: true,
      createdByUid: adminContext.uid,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    };

    if (vehicleType) partnerData.vehicleType = vehicleType;
    if (vehicleNumber) partnerData.vehicleNumber = vehicleNumber;

    await db.collection(RIDER_COLLECTION).doc(userRecord.uid).create(partnerData);

    // Audit logging must not trigger deletion of an otherwise-created account.
    await safeWriteAdminAudit({
      adminUid: adminContext.uid,
      action: "DELIVERY_PARTNER_CREATED",
      targetUid: userRecord.uid,
      details: {riderId, zoneId},
    });

    return {
      uid: userRecord.uid,
      riderId,
      accountStatus: "approved",
    };
  } catch (error) {
    // Compensate Auth creation if the Firestore profile/claims step fails.
    if (userRecord && userRecord.uid) {
      try {
        await auth.deleteUser(userRecord.uid);
      } catch (cleanupError) {
        logger.error("Failed to clean up partially created rider Auth user.", cleanupError);
      }
    }

    if (error instanceof HttpsError) throw error;
    logger.error("createDeliveryPartner failed.", error);
    if (error && error.code === "auth/email-already-exists") {
      throw new HttpsError("already-exists", "An account with this email address already exists.");
    }
    if (error && error.code === "auth/phone-number-already-exists") {
      throw new HttpsError("already-exists", "This phone number is already linked to another Firebase Authentication account.");
    }
    if (error && error.code === "auth/invalid-password") {
      throw new HttpsError("invalid-argument", "The initial password does not meet Firebase Authentication requirements.");
    }
    throw new HttpsError("internal", "Rider account could not be created. No rider profile was saved.");
  }
});

// ---------------------------------------------------------------------------
// Admin: edit safe rider profile fields. Role/claims cannot be changed here.
// ---------------------------------------------------------------------------
exports.updateDeliveryPartnerProfile = onCall({region: REGION}, async (request) => {
  const adminContext = requireAdmin(request);
  const uid = requireText(request.data && request.data.uid, "Rider UID", 128);
  const partnerRef = db.collection(RIDER_COLLECTION).doc(uid);
  const snapshot = await partnerRef.get();

  if (!snapshot.exists) {
    throw new HttpsError("not-found", "Rider profile was not found.");
  }

  const updates = {updatedAt: FieldValue.serverTimestamp()};
  const input = request.data || {};

  if (input.name !== undefined) updates.name = requireText(input.name, "Rider name", 100);
  if (input.phoneNumber !== undefined) updates.phoneNumber = normalizePhone(input.phoneNumber);
  if (input.zoneId !== undefined) updates.zoneId = normalizeZone(input.zoneId);
  if (input.vehicleType !== undefined) updates.vehicleType = String(input.vehicleType || "").trim().slice(0, 60);
  if (input.vehicleNumber !== undefined) updates.vehicleNumber = String(input.vehicleNumber || "").trim().toUpperCase().slice(0, 30);

  if (Object.keys(updates).length === 1) {
    throw new HttpsError("invalid-argument", "No editable profile fields were provided.");
  }

  // The Firestore profile is the portal's source of truth. Auth metadata is
  // synchronized separately; a metadata sync failure does not undo the profile.
  await partnerRef.update(updates);

  const authUpdates = {};
  if (updates.name) authUpdates.displayName = updates.name;
  if (updates.phoneNumber) {
    authUpdates.phoneNumber = toAuthPhone(updates.phoneNumber);
  }
  let authSyncPending = false;
  if (Object.keys(authUpdates).length) {
    try {
      await auth.updateUser(uid, authUpdates);
    } catch (authError) {
      authSyncPending = true;
      logger.error("Rider profile saved but Firebase Auth profile metadata could not be synchronized.", authError);
    }
  }

  await safeWriteAdminAudit({
    adminUid: adminContext.uid,
    action: "DELIVERY_PARTNER_PROFILE_UPDATED",
    targetUid: uid,
    details: Object.keys(updates).filter((key) => key !== "updatedAt"),
  });

  return {success: true, authSyncPending};
});

// ---------------------------------------------------------------------------
// Admin: suspend, deactivate, or reactivate without deleting history.
// ---------------------------------------------------------------------------
exports.setDeliveryPartnerAccountStatus = onCall({region: REGION}, async (request) => {
  const adminContext = requireAdmin(request);
  const uid = requireText(request.data && request.data.uid, "Rider UID", 128);
  const nextStatus = String(request.data && request.data.status || "").toLowerCase();

  if (!["approved", "suspended", "deactivated"].includes(nextStatus)) {
    throw new HttpsError("invalid-argument", "Status must be approved, suspended, or deactivated.");
  }

  const partnerRef = db.collection(RIDER_COLLECTION).doc(uid);
  const partnerSnapshot = await partnerRef.get();
  if (!partnerSnapshot.exists) throw new HttpsError("not-found", "Rider profile was not found.");

  const previousStatus = accountStatus(partnerSnapshot.data());
  if (previousStatus === nextStatus) return {success: true, status: nextStatus, unchanged: true};

  const disabled = nextStatus !== "approved";

  if (disabled) {
    // Firestore rider status is changed first, so rider callables can reject
    // new actions immediately even if Auth disabling needs a retry.
    await partnerRef.update({
      accountStatus: nextStatus,
      isOnline: false,
      availabilityStatus: "OFFLINE",
      lastStatusUpdatedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    await auth.updateUser(uid, {disabled: true});
    await auth.revokeRefreshTokens(uid);
  } else {
    // Enable Auth first. Rider callables still reject access until the Firestore
    // profile changes to approved.
    await auth.updateUser(uid, {disabled: false});
    await partnerRef.update({
      accountStatus: "approved",
      isOnline: false,
      availabilityStatus: "OFFLINE",
      lastStatusUpdatedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
  }

  await safeWriteAdminAudit({
    adminUid: adminContext.uid,
    action: nextStatus === "approved" ? "DELIVERY_PARTNER_REACTIVATED" : `DELIVERY_PARTNER_${nextStatus.toUpperCase()}`,
    targetUid: uid,
    details: {previousStatus, nextStatus},
  });

  return {success: true, status: nextStatus};
});

// ---------------------------------------------------------------------------
// Rider self-service: only the rider can toggle ON_DUTY / ON_BREAK / OFFLINE.
// DELIVERING is derived from active deliveryAssignments and cannot be selected.
// ---------------------------------------------------------------------------
exports.setDeliveryPartnerAvailability = onCall({region: REGION}, async (request) => {
  const riderAuth = requireAuth(request);
  const uid = riderAuth.uid;
  const next = String(request.data && request.data.availabilityStatus || "").toUpperCase();

  if (!["ON_DUTY", "ON_BREAK", "OFFLINE"].includes(next)) {
    throw new HttpsError("invalid-argument", "Availability must be ON_DUTY, ON_BREAK, or OFFLINE.");
  }

  const partnerRef = db.collection(RIDER_COLLECTION).doc(uid);

  await db.runTransaction(async (transaction) => {
    const snapshot = await transaction.get(partnerRef);
    if (!snapshot.exists) throw new HttpsError("not-found", "Rider profile was not found.");

    const data = snapshot.data();
    if (accountStatus(data) !== "approved") {
      throw new HttpsError("permission-denied", "Suspended or deactivated riders cannot change availability.");
    }

    transaction.update(partnerRef, {
      availabilityStatus: next,
      isOnline: next !== "OFFLINE",
      ...(next === "ON_DUTY" ? {lastOnlineAt: FieldValue.serverTimestamp()} : {}),
      lastStatusUpdatedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
  });

  return {success: true, availabilityStatus: next};
});

// ---------------------------------------------------------------------------
// Rider self-service: submit a partial COD cash handover.
// Due remains outstanding until an administrator confirms receipt.
// Submitted value is reserved to prevent duplicate/over-submission.
// ---------------------------------------------------------------------------
exports.submitRiderCashHandover = onCall({region: REGION}, async (request) => {
  const riderAuth = requireAuth(request);
  const uid = riderAuth.uid;
  const amountPaise = Number(request.data && request.data.amountPaise);
  const requestId = requireText(request.data && request.data.requestId, "Request ID", 80);
  const reference = typeof (request.data && request.data.reference) === "string" ?
    request.data.reference.trim().slice(0, 120) :
    "";

  if (!Number.isSafeInteger(amountPaise) || amountPaise <= 0) {
    throw new HttpsError("invalid-argument", "Handover amount must be a positive integer amount in paise.");
  }
  if (!/^[A-Za-z0-9_-]+$/.test(requestId)) {
    throw new HttpsError("invalid-argument", "Invalid request ID.");
  }

  const partnerRef = db.collection(RIDER_COLLECTION).doc(uid);
  const settlementId = `${uid}_${requestId}`;
  const settlementRef = db.collection(SETTLEMENT_COLLECTION).doc(settlementId);
  let riderId = "";

  await db.runTransaction(async (transaction) => {
    const [partnerSnapshot, existingSettlement] = await Promise.all([
      transaction.get(partnerRef),
      transaction.get(settlementRef),
    ]);

    if (!partnerSnapshot.exists) throw new HttpsError("not-found", "Rider profile was not found.");
    if (existingSettlement.exists) throw new HttpsError("already-exists", "This cash handover request has already been submitted.");

    const partner = partnerSnapshot.data();
    if (accountStatus(partner) !== "approved") {
      throw new HttpsError("permission-denied", "Your rider account is not active.");
    }
    if (partner.codBalanceReady !== true) {
      throw new HttpsError("failed-precondition", "Your COD balance has not been reconciled. Contact the administrator.");
    }

    const due = safePaise(partner.codDuePaise);
    const pending = safePaise(partner.codPendingHandoverPaise);
    const available = Math.max(0, due - pending);

    if (amountPaise > available) {
      throw new HttpsError("failed-precondition", "Handover amount exceeds the COD balance available for submission.");
    }

    riderId = String(partner.riderId || "");

    transaction.create(settlementRef, {
      riderUid: uid,
      riderId,
      amountPaise,
      amountRupees: amountPaise / 100,
      currency: "INR",
      status: "SUBMITTED",
      reference,
      submittedAt: FieldValue.serverTimestamp(),
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    transaction.update(partnerRef, {
      codPendingHandoverPaise: pending + amountPaise,
      codBalanceUpdatedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
  });

  return {success: true, settlementId, amountPaise, status: "SUBMITTED"};
});

// ---------------------------------------------------------------------------
// Admin: confirm or reject a rider's cash handover.
// ---------------------------------------------------------------------------
exports.reviewRiderCashSettlement = onCall({region: REGION}, async (request) => {
  const adminContext = requireAdmin(request);
  const settlementId = requireText(request.data && request.data.settlementId, "Settlement ID", 180);
  const decision = String(request.data && request.data.decision || "").toUpperCase();
  const note = typeof (request.data && request.data.note) === "string" ?
    request.data.note.trim().slice(0, 250) :
    "";

  if (!["CONFIRMED", "REJECTED"].includes(decision)) {
    throw new HttpsError("invalid-argument", "Decision must be CONFIRMED or REJECTED.");
  }

  const settlementRef = db.collection(SETTLEMENT_COLLECTION).doc(settlementId);
  let targetUid = "";
  let reviewedAmountPaise = 0;

  await db.runTransaction(async (transaction) => {
    const settlementSnapshot = await transaction.get(settlementRef);
    if (!settlementSnapshot.exists) throw new HttpsError("not-found", "Cash handover was not found.");

    const settlement = settlementSnapshot.data();
    if (settlement.status !== "SUBMITTED") {
      throw new HttpsError("failed-precondition", `This handover is already ${settlement.status || "processed"}.`);
    }

    targetUid = settlement.riderUid;
    reviewedAmountPaise = safePaise(settlement.amountPaise);

    const partnerRef = db.collection(RIDER_COLLECTION).doc(targetUid);
    const partnerSnapshot = await transaction.get(partnerRef);
    if (!partnerSnapshot.exists) throw new HttpsError("not-found", "Rider profile was not found.");

    const partner = partnerSnapshot.data();
    const due = safePaise(partner.codDuePaise);
    const pending = safePaise(partner.codPendingHandoverPaise);
    const collected = safePaise(partner.codCollectedPaise);
    const settled = safePaise(partner.codSettledPaise);

    if (pending < reviewedAmountPaise) {
      throw new HttpsError("failed-precondition", "Rider pending-handover balance is inconsistent. Reconcile COD before proceeding.");
    }

    const nextPending = pending - reviewedAmountPaise;
    let nextSettled = settled;
    let nextDue = due;

    if (decision === "CONFIRMED") {
      if (due < reviewedAmountPaise) {
        throw new HttpsError("failed-precondition", "COD due is lower than this submitted handover. Reconcile COD before proceeding.");
      }
      nextSettled += reviewedAmountPaise;
      nextDue = Math.max(0, collected - nextSettled);
    }

    transaction.update(settlementRef, {
      status: decision,
      reviewedByUid: adminContext.uid,
      reviewedAt: FieldValue.serverTimestamp(),
      receivedAt: decision === "CONFIRMED" ? FieldValue.serverTimestamp() : null,
      reviewNote: note,
      updatedAt: FieldValue.serverTimestamp(),
    });

    transaction.update(partnerRef, {
      codPendingHandoverPaise: nextPending,
      codSettledPaise: nextSettled,
      codDuePaise: nextDue,
      codOverSettledPaise: Math.max(0, nextSettled - collected),
      codBalanceUpdatedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
  });

  await safeWriteAdminAudit({
    adminUid: adminContext.uid,
    action: `RIDER_COD_HANDOVER_${decision}`,
    targetUid,
    details: {settlementId, amountPaise: reviewedAmountPaise, note},
  });

  return {success: true, settlementId, status: decision};
});

// ---------------------------------------------------------------------------
// Shared, idempotent assignment COD accounting.
// It is safe to run on every assignment write and during one-time backfill.
// ---------------------------------------------------------------------------
async function applyAssignmentCodAccounting(assignmentRef) {
  const accountingRef = assignmentRef.collection("_private").doc("codAccounting");

  return db.runTransaction(async (transaction) => {
    const [assignmentSnapshot, accountingSnapshot] = await Promise.all([
      transaction.get(assignmentRef),
      transaction.get(accountingRef),
    ]);

    const assignment = assignmentSnapshot.exists ? assignmentSnapshot.data() : null;
    const accounting = accountingSnapshot.exists ? accountingSnapshot.data() : {};

    const oldUid = typeof accounting.riderUid === "string" ? accounting.riderUid : "";
    const oldAmount = safePaise(accounting.amountPaise);

    let newUid = "";
    let newAmount = 0;

    if (assignment && assignment.paymentCollected === true) {
      if (typeof assignment.riderUid !== "string" || !assignment.riderUid) {
        throw new Error(`Assignment ${assignmentRef.id} is marked paymentCollected but has no riderUid.`);
      }
      const amount = assignment.collectedAmountPaise !== undefined ?
        safePaise(assignment.collectedAmountPaise) :
        rupeesToPaise(assignment.collectedAmount);
      if (amount === null || amount <= 0) {
        throw new Error(`Assignment ${assignmentRef.id} is marked paymentCollected but collectedAmount is missing or invalid.`);
      }
      newUid = assignment.riderUid;
      newAmount = amount;
    }

    if (oldUid === newUid && oldAmount === newAmount) return false;

    const affectedUids = [...new Set([oldUid, newUid].filter(Boolean))];
    const partnerRefs = affectedUids.map((uid) => db.collection(RIDER_COLLECTION).doc(uid));
    const partnerSnapshots = await Promise.all(partnerRefs.map((ref) => transaction.get(ref)));

    const partners = new Map();
    partnerSnapshots.forEach((snapshot, index) => {
      if (!snapshot.exists) {
        throw new Error(`COD accounting could not find delivery partner ${affectedUids[index]}.`);
      }
      partners.set(affectedUids[index], snapshot.data());
    });

    const deltas = new Map();
    if (oldUid) deltas.set(oldUid, (deltas.get(oldUid) || 0) - oldAmount);
    if (newUid) deltas.set(newUid, (deltas.get(newUid) || 0) + newAmount);

    for (const [uid, delta] of deltas.entries()) {
      if (!delta) continue;
      const partner = partners.get(uid);
      const collected = Math.max(0, safePaise(partner.codCollectedPaise) + delta);
      const settled = safePaise(partner.codSettledPaise);
      transaction.set(db.collection(RIDER_COLLECTION).doc(uid), {
        codCollectedPaise: collected,
        codDuePaise: Math.max(0, collected - settled),
        codOverSettledPaise: Math.max(0, settled - collected),
        codBalanceUpdatedAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      }, {merge: true});
    }

    if (assignmentSnapshot.exists) {
      transaction.set(accountingRef, {
        riderUid: newUid || null,
        amountPaise: newAmount,
        updatedAt: FieldValue.serverTimestamp(),
      });
    } else {
      transaction.delete(accountingRef);
    }

    return true;
  });
}

// Automatic accounting for new COD collections and assignment corrections.
exports.accountDeliveryAssignmentCod = onDocumentWritten(
    {document: "deliveryAssignments/{assignmentId}", region: REGION, retry: true},
    async (event) => {
      const assignmentId = event.params.assignmentId;
      const assignmentRef = db.collection(ASSIGNMENT_COLLECTION).doc(assignmentId);

      try {
        await applyAssignmentCodAccounting(assignmentRef);
      } catch (error) {
        logger.error("COD accounting failed for delivery assignment.", {
          assignmentId,
          error,
        });
        throw error;
      }
    },
);

// ---------------------------------------------------------------------------
// Admin: one-time/backfill reconciliation for an existing rider.
// This reads that rider's historical assignments only when the admin requests it.
// ---------------------------------------------------------------------------
exports.reconcileRiderCodBalance = onCall(
    {region: REGION, timeoutSeconds: 540, memory: "1GiB"},
    async (request) => {
      const adminContext = requireAdmin(request);
      const uid = requireText(request.data && request.data.uid, "Rider UID", 128);
      const partnerRef = db.collection(RIDER_COLLECTION).doc(uid);
      const partnerSnapshot = await partnerRef.get();

      if (!partnerSnapshot.exists) throw new HttpsError("not-found", "Rider profile was not found.");
      if (partnerSnapshot.get("codBalanceReady") === true) {
        return {success: true, alreadyReconciled: true, assignmentsProcessed: 0};
      }

      let cursor = null;
      let processed = 0;

      while (true) {
        let assignmentQuery = db.collection(ASSIGNMENT_COLLECTION)
            .where("riderUid", "==", uid)
            .orderBy(FieldPath.documentId())
            .limit(250);

        if (cursor) assignmentQuery = assignmentQuery.startAfter(cursor);

        const snapshot = await assignmentQuery.get();
        if (snapshot.empty) break;

        for (const assignment of snapshot.docs) {
          await applyAssignmentCodAccounting(assignment.ref);
          processed += 1;
          if (processed > MAX_RECONCILE_ASSIGNMENTS) {
            throw new HttpsError(
                "resource-exhausted",
                `This rider has more than ${MAX_RECONCILE_ASSIGNMENTS} assignments. Use a controlled migration for this account.`,
            );
          }
        }

        cursor = snapshot.docs[snapshot.docs.length - 1];
        if (snapshot.size < 250) break;
      }

      // Settlement collection is introduced with this feature. Sum its current
      // rows so a retry can repair aggregates without creating duplicate entries.
      let settlementCursor = null;
      let settledPaise = 0;
      let pendingPaise = 0;

      while (true) {
        let settlementQuery = db.collection(SETTLEMENT_COLLECTION)
            .where("riderUid", "==", uid)
            .orderBy(FieldPath.documentId())
            .limit(250);

        if (settlementCursor) settlementQuery = settlementQuery.startAfter(settlementCursor);

        const settlements = await settlementQuery.get();
        if (settlements.empty) break;

        for (const settlement of settlements.docs) {
          const data = settlement.data();
          const amount = safePaise(data.amountPaise);
          if (data.status === "CONFIRMED") settledPaise += amount;
          if (data.status === "SUBMITTED") pendingPaise += amount;
        }

        settlementCursor = settlements.docs[settlements.docs.length - 1];
        if (settlements.size < 250) break;
      }

      await db.runTransaction(async (transaction) => {
        const freshPartner = await transaction.get(partnerRef);
        if (!freshPartner.exists) throw new HttpsError("not-found", "Rider profile was not found.");
        const collected = safePaise(freshPartner.get("codCollectedPaise"));
        transaction.update(partnerRef, {
          codSettledPaise: settledPaise,
          codPendingHandoverPaise: pendingPaise,
          codDuePaise: Math.max(0, collected - settledPaise),
          codOverSettledPaise: Math.max(0, settledPaise - collected),
          codBalanceReady: true,
          codBalanceReconciledAt: FieldValue.serverTimestamp(),
          codBalanceUpdatedAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });
      });

      await safeWriteAdminAudit({
        adminUid: adminContext.uid,
        action: "RIDER_COD_BALANCE_RECONCILED",
        targetUid: uid,
        details: {assignmentsProcessed: processed},
      });

      return {success: true, assignmentsProcessed: processed};
    },
);
