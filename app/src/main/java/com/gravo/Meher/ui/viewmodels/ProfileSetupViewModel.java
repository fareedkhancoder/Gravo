package com.gravo.Meher.ui.viewmodels;

import android.app.Application;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageReference;
import com.gravo.Meher.data.repository.CustomerProfileRepository;

/** Retains a profile save across Activity recreation and rejects duplicate submissions. */
public final class ProfileSetupViewModel extends AndroidViewModel {
    private final CustomerProfileRepository repository = new CustomerProfileRepository();
    private final MutableLiveData<Boolean> saving = new MutableLiveData<>(false);
    private final MutableLiveData<Boolean> saved = new MutableLiveData<>(false);
    private final MutableLiveData<String> error = new MutableLiveData<>();

    public ProfileSetupViewModel(@NonNull Application application) { super(application); }
    public LiveData<Boolean> getSaving() { return saving; }
    public LiveData<Boolean> getSaved() { return saved; }
    public LiveData<String> getError() { return error; }

    public synchronized void save(FirebaseUser user, String fullName, Uri imageUri) {
        if (Boolean.TRUE.equals(saving.getValue())) return;
        if (user == null) {
            error.setValue("Your session ended. Please sign in again.");
            return;
        }
        String name = fullName == null ? "" : fullName.trim();
        if (name.isEmpty()) {
            error.setValue("Enter your full name.");
            return;
        }
        saving.setValue(true);
        error.setValue(null);
        if (imageUri == null) {
            persist(user, name, null);
            return;
        }
        StorageReference ref = FirebaseStorage.getInstance().getReference()
                .child("users/" + user.getUid() + "/profile/avatar_" + System.currentTimeMillis() + ".jpg");
        ref.putFile(imageUri).continueWithTask(task -> {
            if (!task.isSuccessful()) throw task.getException();
            return ref.getDownloadUrl();
        }).addOnSuccessListener(url -> persist(user, name, url.toString()))
                .addOnFailureListener(failure -> fail(
                        "We couldn't upload that picture. Try again or continue without it."));
    }

    private void persist(FirebaseUser user, String name, String avatarUrl) {
        repository.saveProfile(user, name, avatarUrl, null)
                .addOnSuccessListener(ignored -> {
                    saved.postValue(true);
                    saving.postValue(false);
                })
                .addOnFailureListener(failure -> fail(
                        "We couldn't save your profile. Your entries are still here; please retry."));
    }

    private void fail(String message) {
        error.postValue(message);
        saving.postValue(false);
    }
}
