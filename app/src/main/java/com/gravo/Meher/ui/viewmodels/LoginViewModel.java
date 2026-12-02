package com.gravo.Meher.ui.viewmodels;

import android.app.Application;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.FirebaseAuthUserCollisionException;
import com.google.firebase.auth.PhoneAuthCredential;
import com.gravo.Meher.data.repository.AuthRepository;

public class LoginViewModel extends AndroidViewModel {

    private final AuthRepository repository;
    private final MutableLiveData<Boolean> isLoading = new MutableLiveData<>(false);
    private final MutableLiveData<String> authError = new MutableLiveData<>();
    private final MutableLiveData<FirebaseUser> authSuccess = new MutableLiveData<>();

    public LoginViewModel(@NonNull Application application) {
        super(application);
        repository = new AuthRepository();
    }

    // Getters for LiveData
    public LiveData<Boolean> getIsLoading() { return isLoading; }
    public LiveData<String> getAuthError() { return authError; }
    public LiveData<FirebaseUser> getAuthSuccess() { return authSuccess; }

    public void checkUserSession() {
        if (repository.getCurrentUser() != null) {
            authSuccess.setValue(repository.getCurrentUser());
        }
    }

    public void firebaseAuthWithGoogle(String idToken) {
        isLoading.setValue(true);
        repository.signInWithGoogle(idToken).addOnCompleteListener(task -> {
            isLoading.setValue(false);
            if (task.isSuccessful()) {
                FirebaseUser user = task.getResult().getUser();
                authSuccess.setValue(user);
            } else {
                Exception error = task.getException();
                if (error instanceof FirebaseAuthUserCollisionException
                        || (error != null && error.getMessage() != null
                        && error.getMessage().contains("account-exists-with-different-credential"))) {
                    authError.setValue("An account already exists with these details using another sign-in method. Sign in with that method; Gravo keeps phone and Google accounts separate.");
                } else {
                    authError.setValue("Google sign-in failed. Check your connection and try again.");
                }
            }
        });
    }

    public void signInWithPhoneCredential(PhoneAuthCredential credential) {
        if (Boolean.TRUE.equals(isLoading.getValue())) return;
        isLoading.setValue(true);
        repository.signInWithPhone(credential).addOnCompleteListener(task -> {
            isLoading.setValue(false);
            if (task.isSuccessful()) authSuccess.setValue(task.getResult().getUser());
            else authError.setValue("Phone verification failed. Check the code or try again.");
        });
    }
}
