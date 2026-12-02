const {onCall} = require("firebase-functions/v2/https");
const {onSchedule} = require("firebase-functions/v2/scheduler");
const {HttpsError} = require("firebase-functions/v2/https");
const {FieldValue, Timestamp} = require("firebase-admin/firestore");

const ACCOUNT_DELETION_DAYS = 7;

/**
 * Returns the authenticated Firebase UID or rejects unauthenticated calls.
 * @param {Object} request Callable function request.
 * @return {string} Authenticated UID.
 */
function requireAuthenticated(request) {
  if (!request.auth || !request.auth.uid) {
    throw new HttpsError("unauthenticated", "Sign-in is required.");
  }
  return request.auth.uid;
}

/**
 * Sends deletion-request notifications through configured providers.
 * @param {Object} userRecord Firebase Auth user record.
 * @param {Timestamp} deleteAfter Scheduled deletion timestamp.
 * @return {Promise<string[]>} Channels that accepted the notification.
 */
async function notifyDeletionRequest(userRecord, deleteAfter) {
  const deadline = deleteAfter.toDate().toISOString();
  const message = `Your Gravo account deletion request was received. ` +
    `Your account will be deleted after ${deadline} unless you sign in ` +
    `before then to cancel the request.`;
  const results = [];

  if (userRecord.email && process.env.SENDGRID_API_KEY &&
      process.env.NOTIFICATION_FROM_EMAIL) {
    const response = await fetch("https://api.sendgrid.com/v3/mail/send", {
      method: "POST",
      headers: {
        "Authorization": "Bearer " + process.env.SENDGRID_API_KEY,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        personalizations: [{to: [{email: userRecord.email}]}],
        from: {email: process.env.NOTIFICATION_FROM_EMAIL, name: "Gravo"},
        subject: "Gravo account deletion request",
        content: [{type: "text/plain", value: message}],
      }),
    });
    if (!response.ok) throw new Error(`SendGrid returned ${response.status}`);
    results.push("EMAIL");
  }

  if (userRecord.phoneNumber && process.env.TWILIO_ACCOUNT_SID &&
      process.env.TWILIO_AUTH_TOKEN && process.env.TWILIO_WHATSAPP_FROM) {
    const body = new URLSearchParams({
      From: `whatsapp:${process.env.TWILIO_WHATSAPP_FROM}`,
      To: `whatsapp:${userRecord.phoneNumber}`,
      Body: message,
    });
    const credentials = Buffer.from(
        `${process.env.TWILIO_ACCOUNT_SID}:${process.env.TWILIO_AUTH_TOKEN}`,
    ).toString("base64");
    const response = await fetch(
        `https://api.twilio.com/2010-04-01/Accounts/` +
        `${process.env.TWILIO_ACCOUNT_SID}/Messages.json`,
        {
          method: "POST",
          headers: {
            "Authorization": "Basic " + credentials,
            "Content-Type": "application/x-www-form-urlencoded",
          },
          body,
        },
    );
    if (!response.ok) throw new Error(`Twilio returned ${response.status}`);
    results.push("WHATSAPP");
  }
  return results;
}

/**
 * Creates account activity and deletion lifecycle functions.
 * @param {Object} db Firestore admin instance.
 * @param {Object} auth Auth admin instance.
 * @param {Object} storage Storage admin instance.
 * @param {Object} logger Firebase Functions logger.
 * @return {Object} Cloud Function handlers.
 */
function createAccountLifecycleFunctions(db, auth, storage, logger) {
  const recordAccountActivity = onCall(async (request) => {
    const uid = requireAuthenticated(request);
    const userRef = db.collection("users").doc(uid);
    await userRef.set(
        {lastActiveAt: FieldValue.serverTimestamp()},
        {merge: true},
    );

    const deletionRef = db.collection("accountDeletionRequests").doc(uid);
    const deletion = await deletionRef.get();
    if (deletion.exists && deletion.get("status") === "PENDING") {
      await deletionRef.set({
        status: "CANCELLED",
        cancelledAt: FieldValue.serverTimestamp(),
        cancellationReason: "Account activity detected",
        updatedAt: FieldValue.serverTimestamp(),
      }, {merge: true});
      await userRef.set(
          {deletionRequestedAt: FieldValue.delete()},
          {merge: true},
      );
    }
    return {success: true};
  });

  const requestAccountDeletion = onCall(async (request) => {
    const uid = requireAuthenticated(request);
    const deletionRef = db.collection("accountDeletionRequests").doc(uid);
    const existing = await deletionRef.get();
    if (existing.exists && existing.get("status") === "PENDING") {
      return {success: true, alreadyRequested: true};
    }

    const userRecord = await auth.getUser(uid);
    const deleteAfter = Timestamp.fromMillis(
        Date.now() + ACCOUNT_DELETION_DAYS * 24 * 60 * 60 * 1000,
    );
    await deletionRef.set({
      uid,
      status: "PENDING",
      reason: request.data && typeof request.data.reason === "string" ?
        request.data.reason.trim().slice(0, 200) : "Prefer not to say",
      requestedAt: FieldValue.serverTimestamp(),
      deleteAfter,
      email: userRecord.email || null,
      phoneNumber: userRecord.phoneNumber || null,
      notificationStatus: "QUEUED",
      updatedAt: FieldValue.serverTimestamp(),
    });
    await db.collection("users").doc(uid).set({
      deletionRequestedAt: FieldValue.serverTimestamp(),
    }, {merge: true});

    let notificationStatus = "UNCONFIGURED";
    try {
      const channels = await notifyDeletionRequest(userRecord, deleteAfter);
      if (channels.length > 0) notificationStatus = channels.join(",");
    } catch (error) {
      notificationStatus = "FAILED";
      logger.error("Account deletion notification failed", {
        uid,
        error: error.message,
      });
    }
    await deletionRef.set({
      notificationStatus,
      updatedAt: FieldValue.serverTimestamp(),
    }, {merge: true});
    return {success: true, deleteAfter: deleteAfter.toMillis()};
  });

  const cancelAccountDeletion = onCall(async (request) => {
    const uid = requireAuthenticated(request);
    const deletionRef = db.collection("accountDeletionRequests").doc(uid);
    const deletion = await deletionRef.get();
    if (!deletion.exists || deletion.get("status") !== "PENDING") {
      return {success: true, alreadyCancelled: true};
    }
    await deletionRef.set({
      status: "CANCELLED",
      cancelledAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    }, {merge: true});
    await db.collection("users").doc(uid).set({
      deletionRequestedAt: FieldValue.delete(),
    }, {merge: true});
    return {success: true};
  });

  const getAccountDeletionStatus = onCall(async (request) => {
    const uid = requireAuthenticated(request);
    const snapshot = await db.collection("accountDeletionRequests")
        .doc(uid).get();
    if (!snapshot.exists) return {status: "NONE"};
    const data = snapshot.data();
    return {
      status: data.status || "NONE",
      deleteAfter: data.deleteAfter ? data.deleteAfter.toMillis() : null,
    };
  });

  const processAccountDeletionRequests = onSchedule(
      {schedule: "every 24 hours", timeZone: "UTC", retryCount: 3},
      async () => {
        const snapshot = await db.collection("accountDeletionRequests")
            .where("status", "==", "PENDING")
            .where("deleteAfter", "<=", Timestamp.now())
            .limit(50)
            .get();

        for (const request of snapshot.docs) {
          const uid = request.id;
          const userRef = db.collection("users").doc(uid);
          const user = await userRef.get();
          const lastActiveAt = user.get("lastActiveAt");
          const requestedAt = request.get("requestedAt");
          if (lastActiveAt && requestedAt &&
              lastActiveAt.toMillis() > requestedAt.toMillis()) {
            await request.ref.set({
              status: "CANCELLED",
              cancelledAt: FieldValue.serverTimestamp(),
              cancellationReason: "Account activity detected",
              updatedAt: FieldValue.serverTimestamp(),
            }, {merge: true});
            continue;
          }

          await request.ref.set({
            status: "PROCESSING",
            processingAt: FieldValue.serverTimestamp(),
            updatedAt: FieldValue.serverTimestamp(),
          }, {merge: true});
          try {
            await db.recursiveDelete(userRef);
            await storage.bucket().deleteFiles({prefix: `users/${uid}/`});
            await auth.deleteUser(uid);
            await request.ref.set({
              status: "COMPLETED",
              completedAt: FieldValue.serverTimestamp(),
              updatedAt: FieldValue.serverTimestamp(),
            }, {merge: true});
          } catch (error) {
            logger.error("Account deletion failed", {
              uid,
              error: error.message,
            });
            await request.ref.set({
              status: "FAILED",
              error: error.message,
              updatedAt: FieldValue.serverTimestamp(),
            }, {merge: true});
          }
        }
      },
  );

  return {
    recordAccountActivity,
    requestAccountDeletion,
    cancelAccountDeletion,
    getAccountDeletionStatus,
    processAccountDeletionRequests,
  };
}

module.exports = {createAccountLifecycleFunctions};
