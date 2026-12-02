package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.text.TextUtils;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.firebase.FirebaseException;
import com.google.firebase.FirebaseNetworkException;
import com.google.firebase.FirebaseTooManyRequestsException;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException;
import com.google.firebase.auth.PhoneAuthCredential;
import com.google.firebase.auth.PhoneAuthOptions;
import com.google.firebase.auth.PhoneAuthProvider;
import com.gravo.Meher.data.repository.AuthRepository;
import java.util.concurrent.TimeUnit;
import com.gravo.Meher.utils.CustomerEntryRouter;
import com.gravo.Meher.utils.PhoneAuthSession;

public class OtpActivity extends AppCompatActivity {
    private static final String KEY_VERIFICATION_ID = "verification_id";
    private static final String KEY_PHONE = "phone_number";
    private static final String KEY_RESEND_DEADLINE = "resend_deadline";
    static OtpActivity currentInstance;
    private String verificationId;
    private String phoneNumber;
    private TextInputEditText otpInput;
    private MaterialButton verifyButton;
    private TextView resendButton, phoneLabel;
    private ProgressBar progress;
    private CountDownTimer resendTimer;
    private boolean verifying;
    private boolean resending;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_otp);
        verificationId = state == null ? getIntent().getStringExtra("verificationId")
                : state.getString(KEY_VERIFICATION_ID);
        phoneNumber = state == null ? getIntent().getStringExtra("phoneNumber")
                : state.getString(KEY_PHONE);
        if (PhoneAuthSession.verificationId != null) verificationId = PhoneAuthSession.verificationId;
        if (PhoneAuthSession.phoneNumber != null) phoneNumber = PhoneAuthSession.phoneNumber;
        if (state != null && PhoneAuthSession.resendAtElapsedRealtime == 0L)
            PhoneAuthSession.resendAtElapsedRealtime = state.getLong(KEY_RESEND_DEADLINE);
        otpInput = findViewById(R.id.otpEditText);
        verifyButton = findViewById(R.id.verifyButton);
        progress = findViewById(R.id.otpProgressBar);
        resendButton = findViewById(R.id.resendOtpButton);
        phoneLabel = findViewById(R.id.otpSubtitle);
        if (phoneLabel != null && !TextUtils.isEmpty(phoneNumber))
            phoneLabel.setText("Enter the 6-digit code sent to " + phoneNumber);
        if (verificationId == null || verificationId.trim().isEmpty()) {
            showError("Verification expired. Request a new code.");
            verifyButton.setEnabled(false);
        }
        verifyButton.setOnClickListener(v -> verifyCode());
        if (resendButton != null) resendButton.setOnClickListener(v -> resendCode());
        if (PhoneAuthSession.isSigningIn()) {
            verifying = true;
            setLoading(true);
        }
        startResendCountdown();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (verifying || resending) return;
                PhoneAuthSession.clear();
                finish();
            }
        });
    }

    @Override protected void onResume() { super.onResume(); currentInstance = this; }
    @Override protected void onPause() {
        if (currentInstance == this) currentInstance = null;
        super.onPause();
    }
    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        out.putString(KEY_VERIFICATION_ID, verificationId);
        out.putString(KEY_PHONE, phoneNumber);
        out.putLong(KEY_RESEND_DEADLINE, PhoneAuthSession.resendAtElapsedRealtime);
        super.onSaveInstanceState(out);
    }
    @Override protected void onDestroy() {
        if (resendTimer != null) resendTimer.cancel();
        super.onDestroy();
    }

    private void verifyCode() {
        if (verifying || resending) return;
        String code = otpInput.getText() == null ? "" : otpInput.getText().toString();
        if (!code.matches("[0-9]{6}")) {
            otpInput.setError("Enter the 6-digit code");
            otpInput.requestFocus();
            return;
        }
        if (TextUtils.isEmpty(verificationId)) {
            showError("Verification expired. Request a new code.");
            return;
        }
        if (!PhoneAuthSession.beginSignIn()) return;
        verifying = true;
        setLoading(true);
        try {
            PhoneAuthCredential credential = PhoneAuthProvider.getCredential(verificationId, code);
            new AuthRepository().signInWithPhone(credential)
                    .addOnCompleteListener(task -> {
                        PhoneAuthSession.finishSignIn();
                        OtpActivity active = currentInstance;
                        if (task.isSuccessful()) {
                            PhoneAuthSession.clear();
                            if (active != null) CustomerEntryRouter.restart(active);
                        } else {
                            if (active != null) {
                                active.verifying = false;
                                active.setLoading(false);
                                if (!active.signInQueuedAutomaticCredential())
                                    active.showError(active.authenticationError(task.getException()));
                            }
                        }
                    });
        } catch (IllegalArgumentException error) {
            PhoneAuthSession.finishSignIn();
            verifying = false;
            setLoading(false);
            showError("This verification session is invalid. Request a new code.");
        }
    }

    private void resendCode() {
        if (resending || verifying || TextUtils.isEmpty(phoneNumber)) return;
        resending = true;
        setLoading(true);
        resendButton.setEnabled(false);
        PhoneAuthSession.resendAtElapsedRealtime = android.os.SystemClock.elapsedRealtime() + 30_000L;
        startResendCountdown();
        PhoneAuthOptions.Builder optionsBuilder = PhoneAuthOptions.newBuilder(FirebaseAuth.getInstance())
                .setPhoneNumber(phoneNumber)
                .setTimeout(60L, TimeUnit.SECONDS)
                .setActivity(this)
                .setCallbacks(new PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
                    @Override public void onVerificationCompleted(@NonNull PhoneAuthCredential credential) {
                        if (!PhoneAuthSession.beginSignIn()) {
                            PhoneAuthSession.queueAutomaticCredential(credential);
                            return;
                        }
                        new AuthRepository().signInWithPhone(credential)
                                .addOnCompleteListener(task -> {
                                    PhoneAuthSession.finishSignIn();
                                    OtpActivity active = currentInstance;
                                    if (active != null) {
                                        active.resending = false;
                                        active.verifying = false;
                                        active.setLoading(false);
                                    }
                                    if (task.isSuccessful()) {
                                        PhoneAuthSession.clear();
                                        if (active != null) CustomerEntryRouter.restart(active);
                                    }
                                    else if (active != null) active.showError(active.authenticationError(task.getException()));
                                });
                    }
                    @Override public void onVerificationFailed(@NonNull FirebaseException error) {
                        resending = false;
                        setLoading(false);
                        startResendCountdown();
                        showError(authenticationError(error));
                    }
                    @Override public void onCodeSent(@NonNull String id,
                            @NonNull PhoneAuthProvider.ForceResendingToken token) {
                        verificationId = id;
                        PhoneAuthSession.verificationId = id;
                        PhoneAuthSession.resendToken = token;
                        PhoneAuthSession.resendAtElapsedRealtime = android.os.SystemClock.elapsedRealtime() + 30_000L;
                        resending = false;
                        setLoading(false);
                        startResendCountdown();
                        Toast.makeText(OtpActivity.this, "A new code was sent.", Toast.LENGTH_SHORT).show();
                    }
                    @Override public void onCodeAutoRetrievalTimeOut(@NonNull String id) {
                        verificationId = id;
                        PhoneAuthSession.verificationId = id;
                    }
                });
        if (PhoneAuthSession.resendToken != null)
            optionsBuilder.setForceResendingToken(PhoneAuthSession.resendToken);
        try {
            PhoneAuthProvider.verifyPhoneNumber(optionsBuilder.build());
        } catch (RuntimeException error) {
            resending = false;
            setLoading(false);
            startResendCountdown();
            showError("Couldn't resend the code. Please try again.");
        }
    }

    private void startResendCountdown() {
        if (resendTimer != null) resendTimer.cancel();
        if (resendButton == null) return;
        long remaining = Math.max(0L,
                PhoneAuthSession.resendAtElapsedRealtime - android.os.SystemClock.elapsedRealtime());
        if (remaining == 0L) PhoneAuthSession.resendAtElapsedRealtime = 0L;
        resendButton.setEnabled(false);
        if (remaining == 0L) {
            if (!resending) {
                resendButton.setText("Resend code");
                resendButton.setEnabled(true);
            }
            return;
        }
        resendTimer = new CountDownTimer(remaining, 1000) {
            @Override public void onTick(long millis) {
                resendButton.setText("Resend code in " + ((millis + 999) / 1000) + "s");
            }
            @Override public void onFinish() {
                if (!resending) {
                    PhoneAuthSession.resendAtElapsedRealtime = 0L;
                    resendButton.setText("Resend code");
                    resendButton.setEnabled(true);
                }
            }
        }.start();
    }

    private void setLoading(boolean loading) {
        progress.setVisibility(loading ? View.VISIBLE : View.GONE);
        verifyButton.setEnabled(!loading);
        if (resendButton != null && loading) resendButton.setEnabled(false);
    }

    private boolean signInQueuedAutomaticCredential() {
        PhoneAuthCredential automatic = PhoneAuthSession.takeAutomaticCredential();
        if (automatic == null) return false;
        if (!PhoneAuthSession.beginSignIn()) {
            PhoneAuthSession.queueAutomaticCredential(automatic);
            return false;
        }
        verifying = true;
        setLoading(true);
        new AuthRepository().signInWithPhone(automatic).addOnCompleteListener(task -> {
            PhoneAuthSession.finishSignIn();
            OtpActivity active = currentInstance;
            if (active == null) return;
            active.verifying = false;
            active.setLoading(false);
            if (task.isSuccessful()) {
                PhoneAuthSession.clear();
                CustomerEntryRouter.restart(active);
            } else active.showError(active.authenticationError(task.getException()));
        });
        return true;
    }

    private void showError(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private String authenticationError(Exception error) {
        if (error instanceof FirebaseTooManyRequestsException)
            return "Too many attempts. Wait a while before trying again.";
        if (error instanceof FirebaseNetworkException)
            return "Network unavailable. Check your connection and retry.";
        if (error instanceof FirebaseAuthInvalidCredentialsException) {
            String code = ((FirebaseAuthInvalidCredentialsException) error).getErrorCode();
            if (code != null && code.toLowerCase().contains("session-expired"))
                return "This code expired. Request a new code.";
            return "That code is incorrect. Check it and try again.";
        }
        return "Phone verification failed. Please try again.";
    }
}
