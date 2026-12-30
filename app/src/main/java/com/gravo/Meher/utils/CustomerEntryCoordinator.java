package com.gravo.Meher.utils;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QuerySnapshot;
import com.gravo.Meher.data.repository.CustomerProfileRepository;
import com.gravo.Meher.models.Address;

/** The sole eligibility gate for entering Gravo's authenticated shopping experience. */
public final class CustomerEntryCoordinator {
    public static final String EXTRA_ELIGIBLE_UID = "customer_entry_eligible_uid";
    private static volatile String lastReadyUid;
    private static volatile Address lastVerifiedAddress;
    private static volatile DocumentSnapshot lastVerifiedPincodeDoc;

    public static boolean isVerifiedInCurrentProcess(String uid) {
        return uid != null && uid.equals(lastReadyUid);
    }

    public static Address getVerifiedAddress(String uid) {
        return isVerifiedInCurrentProcess(uid) ? lastVerifiedAddress : null;
    }

    public static DocumentSnapshot getVerifiedPincodeDoc(String uid) {
        return isVerifiedInCurrentProcess(uid) ? lastVerifiedPincodeDoc : null;
    }

    public enum State {
        UNAUTHENTICATED, AUTHENTICATING, OTP_REQUIRED, AUTHENTICATED,
        CHECKING_ACCOUNT_DELETION, ACCOUNT_DELETION_PENDING,
        CHECKING_CUSTOMER_PROFILE, PROFILE_REQUIRED, SAVING_PROFILE,
        CHECKING_ADDRESS, ADDRESS_REQUIRED, CHECKING_SERVICEABILITY,
        SERVICEABILITY_FAILED, PRELOADING_HOME, READY, ERROR
    }

    public interface Callback {
        void onState(State state, String message);
        void onReady(FirebaseUser user);
    }

    private final FirebaseAuth auth = FirebaseAuth.getInstance();
    private final FirebaseFirestore firestore = FirebaseFirestore.getInstance();
    private final CustomerProfileRepository profiles = new CustomerProfileRepository();
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean checking;

    public synchronized void check(Context context, Callback callback) {
        if (checking) return;
        FirebaseUser user = auth.getCurrentUser();
        if (user == null) {
            emit(callback, State.UNAUTHENTICATED, "Sign in to continue.");
            return;
        }
        checking = true;
        emit(callback, State.AUTHENTICATED, null);
        emit(callback, State.CHECKING_ACCOUNT_DELETION, "Checking account status...");

        user.reload().addOnSuccessListener(ignored -> {
            FirebaseUser refreshed = auth.getCurrentUser();
            if (refreshed == null || !user.getUid().equals(refreshed.getUid())) {
                fail(callback, "Your sign-in session expired. Please sign in again.");
                return;
            }
            checkAccountDeletionAndProceed(refreshed, callback);
        }).addOnFailureListener(error -> fail(callback,
                "We couldn't verify your sign-in session. Check your connection and retry."));
    }

    private void checkAccountDeletionAndProceed(FirebaseUser user, Callback callback) {
        firestore.collection("accountDeletionRequest")
                .document(user.getUid())
                .get(com.google.firebase.firestore.Source.SERVER)
                .addOnSuccessListener(documentSnapshot -> {
                    if (!activeUser(user)) { finish(); return; }
                    if (documentSnapshot.exists() && "pending".equals(documentSnapshot.getString("status"))) {
                        finish();
                        emit(callback, State.ACCOUNT_DELETION_PENDING, "Your account deletion request is pending.");
                        return;
                    }
                    verifyProfileAndAddressInParallel(user, callback);
                })
                .addOnFailureListener(error -> {
                    // Non-fatal if accountDeletionRequest query fails offline/network issue, proceed with profile/address
                    verifyProfileAndAddressInParallel(user, callback);
                });
    }

    private void verifyProfileAndAddressInParallel(FirebaseUser user, Callback callback) {
        emit(callback, State.CHECKING_CUSTOMER_PROFILE, "Checking your customer profile...");
        Task<CustomerProfileRepository.Profile> profileTask = profiles.ensureCustomerDocument(user);
        Task<QuerySnapshot> addressTask = firestore.collection("users").document(user.getUid())
                .collection("addresses").get(com.google.firebase.firestore.Source.SERVER);

        Tasks.whenAllComplete(profileTask, addressTask).addOnCompleteListener(all -> {
            if (!activeUser(user)) { finish(); return; }

            // 1. Check profile result
            if (!profileTask.isSuccessful()) {
                fail(callback, "We couldn't verify your account. Check your connection and retry.");
                return;
            }
            CustomerProfileRepository.Profile profile = profileTask.getResult();
            if (profile == null || !profile.complete) {
                finish();
                emit(callback, State.PROFILE_REQUIRED, null);
                return;
            }

            // 2. Check address result
            if (!addressTask.isSuccessful()) {
                fail(callback, "We couldn't verify your delivery address. Check your connection and retry.");
                return;
            }
            QuerySnapshot addresses = addressTask.getResult();
            DocumentSnapshot selectedDoc = null;
            if (addresses != null) {
                for (DocumentSnapshot addressDoc : addresses.getDocuments()) {
                    if (Boolean.TRUE.equals(addressDoc.getBoolean("default"))) {
                        selectedDoc = addressDoc;
                        break;
                    }
                }
            }
            if (selectedDoc == null) {
                finish();
                emit(callback, State.ADDRESS_REQUIRED, null);
                return;
            }

            String pincode = selectedDoc.getString("pincode");
            if (pincode == null || !pincode.matches("[0-9]{6}")) {
                finish();
                emit(callback, State.ADDRESS_REQUIRED, "Update your delivery address.");
                return;
            }

            Address verifiedAddress = selectedDoc.toObject(Address.class);
            if (verifiedAddress != null) {
                verifiedAddress.setAddressId(selectedDoc.getId());
            }

            checkServiceability(user, verifiedAddress, pincode, callback);
        });
    }

    private void checkServiceability(FirebaseUser user, Address verifiedAddress, String pincode, Callback callback) {
        emit(callback, State.CHECKING_SERVICEABILITY, "Checking delivery availability...");
        firestore.collection("analytics").document("pincode-" + pincode)
                .get(com.google.firebase.firestore.Source.SERVER)
                .addOnSuccessListener(document -> {
                    if (!activeUser(user)) { finish(); return; }
                    if (!document.exists() || !Boolean.TRUE.equals(document.getBoolean("isServiceable"))) {
                        finish();
                        emit(callback, State.SERVICEABILITY_FAILED,
                                "Delivery isn't available at your default address. Choose a serviceable address.");
                        return;
                    }
                    lastVerifiedAddress = verifiedAddress;
                    lastVerifiedPincodeDoc = document;
                    lastReadyUid = user.getUid();
                    synchronized (this) { checking = false; }
                    emit(callback, State.PRELOADING_HOME, "Preparing Gravo...");
                    emit(callback, State.READY, null);
                    main.post(() -> callback.onReady(user));
                })
                .addOnFailureListener(error -> fail(callback,
                        "We couldn't check delivery availability. Check your connection and retry."));
    }

    private boolean activeUser(FirebaseUser expected) {
        FirebaseUser current = auth.getCurrentUser();
        return current != null && expected.getUid().equals(current.getUid());
    }

    private void fail(Callback callback, String message) {
        finish();
        emit(callback, State.ERROR, message);
    }

    private synchronized void finish() { checking = false; }

    private void emit(Callback callback, State state, String message) {
        main.post(() -> callback.onState(state, message));
    }
}
