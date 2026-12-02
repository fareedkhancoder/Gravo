package com.gravo.Meher.data.repository;

import com.google.android.gms.tasks.Task;
import com.google.firebase.auth.FirebaseUser;
import android.net.Uri;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;
import java.util.HashMap;
import java.util.Map;

/** Owns creation and persistence of the canonical users/{uid} customer profile. */
public final class CustomerProfileRepository {
    private final FirebaseFirestore firestore;

    public CustomerProfileRepository() {
        firestore = FirebaseFirestore.getInstance();
    }

    public static final class Profile {
        public final String uid;
        public final String name;
        public final String email;
        public final String phone;
        public final String avatarUrl;
        public final boolean complete;
        public final String defaultAddressId;

        Profile(String uid, String name, String email, String phone, String avatarUrl,
                boolean complete, String defaultAddressId) {
            this.uid = uid;
            this.name = name;
            this.email = email;
            this.phone = phone;
            this.avatarUrl = avatarUrl;
            this.complete = complete;
            this.defaultAddressId = defaultAddressId;
        }
    }

    public interface ProfileCallback {
        void onSuccess(Profile profile);
        void onFailure(Exception error);
    }
    public interface ProgressCallback { void onProgress(int percent); }
    public interface ActionCallback {
        void onSuccess();
        void onFailure(Exception error);
    }

    public void getProfile(String uid, ProfileCallback callback) {
        if (blank(uid)) {
            callback.onFailure(new IllegalArgumentException("Invalid customer UID."));
            return;
        }
        firestore.collection("users").document(uid).get(com.google.firebase.firestore.Source.SERVER)
                .addOnSuccessListener(snapshot -> {
                    FirebaseUser user = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
                    if (user != null && !uid.equals(user.getUid())) user = null;
                    callback.onSuccess(profileFrom(snapshot, user, uid));
                }).addOnFailureListener(callback::onFailure);
    }

    public void updateProfile(String uid, String name, String phone, Uri imageUri,
                              ProgressCallback progress, ActionCallback callback) {
        FirebaseUser user = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
        if (user == null || !user.getUid().equals(uid)) {
            callback.onFailure(new IllegalStateException("Sign in again to update your profile."));
            return;
        }
        if (imageUri == null) {
            persistAccountProfile(uid, name, phone, null, callback);
            return;
        }
        StorageReference ref = FirebaseStorage.getInstance().getReference()
                .child("users/" + uid + "/profile/avatar_" + System.currentTimeMillis() + ".jpg");
        ref.putFile(imageUri).addOnProgressListener(snapshot -> {
            if (progress != null && snapshot.getTotalByteCount() > 0) {
                progress.onProgress((int) (snapshot.getBytesTransferred() * 100
                        / snapshot.getTotalByteCount()));
            }
        }).continueWithTask(task -> {
            if (!task.isSuccessful()) throw task.getException();
            return ref.getDownloadUrl();
        }).addOnSuccessListener(url -> persistAccountProfile(uid, name, phone, url.toString(), callback))
                .addOnFailureListener(callback::onFailure);
    }

    private void persistAccountProfile(String uid, String name, String phone, String avatar,
                                       ActionCallback callback) {
        Map<String, Object> values = new HashMap<>();
        if (name != null) values.put("name", name.trim());
        if (phone != null) values.put("phone", phone.trim());
        if (avatar != null) {
            values.put("avatarUrl", avatar);
            values.put("profileImage", avatar);
        }
        if (name != null && !name.trim().isEmpty()) {
            values.put("profileCompleted", true);
            values.put("profileSchemaVersion", 1);
        }
        values.put("uid", uid);
        values.put("updatedAt", FieldValue.serverTimestamp());
        firestore.collection("users").document(uid).set(values, SetOptions.merge())
                .addOnSuccessListener(ignored -> callback.onSuccess())
                .addOnFailureListener(callback::onFailure);
    }

    public Task<Profile> ensureCustomerDocument(FirebaseUser user) {
        if (user == null || user.getUid() == null || user.getUid().trim().isEmpty()) {
            throw new IllegalArgumentException("An authenticated customer is required.");
        }
        DocumentReference ref = firestore.collection("users").document(user.getUid());
        return ref.get(com.google.firebase.firestore.Source.SERVER).continueWithTask(task -> {
            if (!task.isSuccessful()) throw task.getException();
            DocumentSnapshot snapshot = task.getResult();
            String storedUid = snapshot.getString("uid");
            if (snapshot.exists() && !blank(storedUid) && !user.getUid().equals(storedUid)) {
                throw new IllegalStateException("Customer document identity does not match Firebase UID.");
            }
            Map<String, Object> updates = new HashMap<>();
            if (!snapshot.exists()) {
                updates.put("uid", user.getUid());
                updates.put("createdAt", FieldValue.serverTimestamp());
            } else if (!user.getUid().equals(snapshot.getString("uid"))) {
                updates.put("uid", user.getUid());
            }
            if (blank(snapshot.getString("name")) && !blank(user.getDisplayName()))
                updates.put("name", user.getDisplayName().trim());
            String existingName = snapshot.getString("name");
            String effectiveName = blank(existingName) ? user.getDisplayName() : existingName;
            if (!blank(effectiveName)) {
                if (!Boolean.TRUE.equals(snapshot.getBoolean("profileCompleted")))
                    updates.put("profileCompleted", true);
                if (snapshot.get("profileCompletedAt") == null)
                    updates.put("profileCompletedAt", FieldValue.serverTimestamp());
                if (snapshot.getLong("profileSchemaVersion") == null
                        || snapshot.getLong("profileSchemaVersion") < 1L)
                    updates.put("profileSchemaVersion", 1);
            }
            if (blank(snapshot.getString("email")) && !blank(user.getEmail()))
                updates.put("email", user.getEmail());
            if (blank(snapshot.getString("phone")) && !blank(user.getPhoneNumber()))
                updates.put("phone", user.getPhoneNumber());
            if (blank(snapshot.getString("avatarUrl")) && user.getPhotoUrl() != null)
                updates.put("avatarUrl", user.getPhotoUrl().toString());
            if (!updates.isEmpty()) {
                updates.put("updatedAt", FieldValue.serverTimestamp());
                return ref.set(updates, SetOptions.merge()).continueWith(save -> {
                    if (!save.isSuccessful()) throw save.getException();
                    return profileFrom(snapshot, user, user.getUid());
                });
            }
            return com.google.android.gms.tasks.Tasks.forResult(profileFrom(snapshot, user, user.getUid()));
        });
    }

    public Task<Void> saveProfile(FirebaseUser user, String fullName, String avatarUrl,
                                  String referralCode) {
        if (user == null) throw new IllegalArgumentException("Sign in again to continue.");
        FirebaseUser active = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
        if (active == null || !user.getUid().equals(active.getUid()))
            throw new IllegalStateException("Your sign-in session changed. Please sign in again.");
        String name = fullName == null ? "" : fullName.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Enter your full name.");
        Map<String, Object> values = new HashMap<>();
        values.put("uid", user.getUid());
        values.put("name", name);
        if (!blank(user.getEmail())) values.put("email", user.getEmail());
        if (!blank(user.getPhoneNumber())) values.put("phone", user.getPhoneNumber());
        if (!blank(avatarUrl)) {
            values.put("avatarUrl", avatarUrl);
            values.put("profileImage", avatarUrl);
        }
        // Referral functionality is present in the existing Firestore schema; preserve it only
        // when the customer actually supplies a code.
        if (!blank(referralCode)) values.put("referralCode", referralCode.trim());
        values.put("profileCompleted", true);
        values.put("profileCompletedAt", FieldValue.serverTimestamp());
        values.put("profileSchemaVersion", 1);
        values.put("updatedAt", FieldValue.serverTimestamp());
        return firestore.collection("users").document(user.getUid()).set(values, SetOptions.merge());
    }

    private Profile profileFrom(DocumentSnapshot snapshot, FirebaseUser user, String uid) {
        String name = snapshot.getString("name");
        if (blank(name) && user != null) name = user.getDisplayName();
        String email = snapshot.getString("email");
        if (blank(email) && user != null) email = user.getEmail();
        String phone = snapshot.getString("phone");
        if (blank(phone) && user != null) phone = user.getPhoneNumber();
        String avatar = snapshot.getString("avatarUrl");
        if (blank(avatar)) avatar = snapshot.getString("profileImage");
        if (blank(avatar) && user != null && user.getPhotoUrl() != null) avatar = user.getPhotoUrl().toString();
        String storedUid = snapshot.getString("uid");
        return new Profile(uid, name, email, phone, avatar,
                snapshot.exists() && (blank(storedUid) || uid.equals(storedUid)) && !blank(name),
                snapshot.getString("defaultAddressId"));
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
