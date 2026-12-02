package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import androidx.core.content.ContextCompat;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.exceptions.NoCredentialException;
import com.google.android.libraries.identity.googleid.GetGoogleIdOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import com.google.firebase.FirebaseException;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException;
import com.google.firebase.auth.FirebaseAuthMissingActivityForRecaptchaException;
import com.google.firebase.FirebaseTooManyRequestsException;
import com.google.firebase.auth.PhoneAuthCredential;
import com.google.firebase.auth.PhoneAuthOptions;
import com.google.firebase.auth.PhoneAuthProvider;
import com.gravo.Meher.ui.viewmodels.LoginViewModel;

import java.util.concurrent.TimeUnit;
import com.gravo.Meher.data.repository.AuthRepository;
import com.gravo.Meher.utils.CustomerEntryRouter;
import com.gravo.Meher.utils.PhoneAuthSession;

public class MainActivity extends AppCompatActivity {

    private static MainActivity activeInstance;

    private static final String TAG = "MainActivity";
    private static final String PRIVACY_POLICY_URL = "https://share.google/4yaCprvN7IeCUXZh9";
    private static final String TERMS_URL = "https://share.google/D1GtBTrVOSTWWjaCS";
    private static final long PHONE_AUTH_TIMEOUT_SECONDS = 60L;

    private LoginViewModel viewModel;

    // Main authentication entry points.
    private LinearLayout btnGoogleLogin;
    private LinearLayout btnPhoneLogin;

    // Activity-level blocking loader. It is shown after the phone dialog closes.
    private FrameLayout authLoadingOverlay;
    private TextView tvAuthLoadingMessage;

    // Shared UI state guards. These prevent duplicate requests from rapid taps.
    private boolean isPhoneVerificationInProgress = false;
    private boolean isGoogleSignInInProgress = false;
    private boolean isViewModelLoading = false;
    private boolean isOtpScreenOpened = false;
    private boolean isNavigating = false;

    private String pendingPhoneNumber;

    // Credential Manager Google sign-in.
    private CredentialManager credentialManager;

    // Firebase Phone Auth.
    private PhoneAuthProvider.OnVerificationStateChangedCallbacks mCallbacks;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bindViews();
        viewModel = new ViewModelProvider(this).get(LoginViewModel.class);

        credentialManager = CredentialManager.create(this);
        initializePhoneAuthCallbacks();

        setupObservers();
        setupListeners();
        setupLegalLinks();

        // Keep the existing session check. Its loading state is observed below.
        viewModel.checkUserSession();
    }

    @Override protected void onResume() {
        super.onResume();
        activeInstance = this;
        if (FirebaseAuth.getInstance().getCurrentUser() != null) {
            navigateToCustomerEntry();
            return;
        }
        if (PhoneAuthSession.phoneNumber != null && PhoneAuthSession.verificationId == null) {
            pendingPhoneNumber = PhoneAuthSession.phoneNumber.startsWith("+91")
                    ? PhoneAuthSession.phoneNumber.substring(3) : PhoneAuthSession.phoneNumber;
            isPhoneVerificationInProgress = true;
            showAuthLoading("Sending verification code...");
            updateAuthButtonStates();
        } else if (PhoneAuthSession.verificationId != null && !isOtpScreenOpened) {
            openOtpScreen(PhoneAuthSession.verificationId);
        }
    }

    @Override protected void onPause() {
        if (activeInstance == this) activeInstance = null;
        super.onPause();
    }

    private void bindViews() {
        btnGoogleLogin = findViewById(R.id.btnContinueGoogle);
        btnPhoneLogin = findViewById(R.id.btnContinuePhone);
        authLoadingOverlay = findViewById(R.id.layoutAuthLoading);
        tvAuthLoadingMessage = findViewById(R.id.tvAuthLoadingMessage);

        if (btnGoogleLogin == null || btnPhoneLogin == null
                || authLoadingOverlay == null || tvAuthLoadingMessage == null) {
            throw new IllegalStateException(
                    "activity_main.xml is missing one or more required authentication views.");
        }
    }

    private void setupListeners() {
        btnGoogleLogin.setOnClickListener(v -> startGoogleSignIn());
        btnPhoneLogin.setOnClickListener(v -> showPhoneInputDialog());
    }

    private void setupObservers() {
        viewModel.getIsLoading().observe(this, isLoading -> {
            isViewModelLoading = Boolean.TRUE.equals(isLoading);
            updateAuthButtonStates();
        });

        viewModel.getAuthSuccess().observe(this, user -> {
            if (user == null || isFinishing() || isDestroyed()) {
                return;
            }
            PhoneAuthSession.clear();

            String displayName = user.getDisplayName();
            String message = (displayName == null || displayName.trim().isEmpty())
                    ? "Welcome to Gravo"
                    : "Welcome " + displayName;
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            navigateToCustomerEntry();
        });

        viewModel.getAuthError().observe(this, error -> {
            if (error == null || error.trim().isEmpty()) {
                return;
            }

            finishGoogleSignInAttempt();
            isPhoneVerificationInProgress = false;
            PhoneAuthSession.finishSignIn();
            hideAuthLoading();
            updateAuthButtonStates();
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        });
    }

    private void updateAuthButtonStates() {
        boolean busy = isPhoneVerificationInProgress
                || isGoogleSignInInProgress
                || isViewModelLoading;

        if (btnPhoneLogin != null) {
            btnPhoneLogin.setEnabled(!busy);
            btnPhoneLogin.setAlpha(busy ? 0.55f : 1.0f);
        }

        if (btnGoogleLogin != null) {
            btnGoogleLogin.setEnabled(!busy);
            btnGoogleLogin.setAlpha(busy ? 0.55f : 1.0f);
        }
    }

    private void showAuthLoading(String message) {
        if (isFinishing() || isDestroyed() || authLoadingOverlay == null) {
            return;
        }

        tvAuthLoadingMessage.setText(message);
        authLoadingOverlay.setVisibility(View.VISIBLE);
        authLoadingOverlay.bringToFront();
        authLoadingOverlay.requestFocus();
    }

    private void hideAuthLoading() {
        if (authLoadingOverlay != null) {
            authLoadingOverlay.setVisibility(View.GONE);
        }
    }

    // -------------------------------------------------------------------------
    // Legal links
    // -------------------------------------------------------------------------

    private void setupLegalLinks() {
        View privacyLink = findViewById(R.id.tvPrivacyPolicy);
        View termsLink = findViewById(R.id.tvTermsConditions);

        if (privacyLink != null) {
            privacyLink.setOnClickListener(v -> openLegalPage(PRIVACY_POLICY_URL));
        }
        if (termsLink != null) {
            termsLink.setOnClickListener(v -> openLegalPage(TERMS_URL));
        }
    }

    private void openLegalPage(String url) {
        if (url == null || url.trim().isEmpty()) {
            Toast.makeText(this, "Page link is unavailable", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            Uri uri = Uri.parse(url.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                Toast.makeText(this, "Invalid page link", Toast.LENGTH_SHORT).show();
                return;
            }

            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            try {
                startActivity(intent);
            } catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, "No browser available", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to open legal page", e);
            Toast.makeText(this, "Unable to open page", Toast.LENGTH_SHORT).show();
        }
    }

    // -------------------------------------------------------------------------
    // Google Credential Manager sign-in
    // -------------------------------------------------------------------------

    private void startGoogleSignIn() {
        if (isAuthBusy()) {
            return;
        }

        isGoogleSignInInProgress = true;
        updateAuthButtonStates();
        showAuthLoading("Connecting to Google...");

        requestGoogleCredential(true);
    }

    private void requestGoogleCredential(boolean authorizedOnly) {
        GetGoogleIdOption option = new GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(authorizedOnly)
                .setServerClientId(getString(R.string.default_web_client_id))
                .setAutoSelectEnabled(false)
                .build();
        GetCredentialRequest request = new GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build();
        credentialManager.getCredentialAsync(this, request, null,
                ContextCompat.getMainExecutor(this),
                new androidx.credentials.CredentialManagerCallback<GetCredentialResponse,
                        GetCredentialException>() {
                    @Override public void onResult(GetCredentialResponse response) {
                        if (isFinishing() || isDestroyed()) {
                            finishGoogleSignInAttempt();
                            return;
                        }
                        Credential credential = response.getCredential();
                        if (!(credential instanceof CustomCredential)
                                || !GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                                .equals(((CustomCredential) credential).getType())) {
                            finishGoogleSignInAttempt();
                            Toast.makeText(MainActivity.this,
                                    "Google didn't return a supported sign-in credential.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        try {
                            String token = GoogleIdTokenCredential
                                    .createFrom(credential.getData()).getIdToken();
                            if (token == null || token.trim().isEmpty()) {
                                finishGoogleSignInAttempt();
                                Toast.makeText(MainActivity.this,
                                        "Google didn't return an ID token. Please try again.", Toast.LENGTH_LONG).show();
                                return;
                            }
                            viewModel.firebaseAuthWithGoogle(token);
                        } catch (Exception error) {
                            finishGoogleSignInAttempt();
                            Toast.makeText(MainActivity.this,
                                    "Google sign-in returned invalid account data.", Toast.LENGTH_LONG).show();
                        }
                    }
                    @Override public void onError(@NonNull GetCredentialException error) {
                        if (authorizedOnly && error instanceof NoCredentialException) {
                            requestGoogleCredential(false);
                            return;
                        }
                        finishGoogleSignInAttempt();
                        if (!(error instanceof androidx.credentials.exceptions.GetCredentialCancellationException)) {
                            Toast.makeText(MainActivity.this,
                                    "Google sign-in is unavailable. Check your connection and try again.",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    private void finishGoogleSignInAttempt() {
        isGoogleSignInInProgress = false;
        updateAuthButtonStates();
        if (!isPhoneVerificationInProgress) {
            hideAuthLoading();
        }
    }

    // -------------------------------------------------------------------------
    // Phone number entry and Firebase Phone Authentication
    // -------------------------------------------------------------------------

    private void showPhoneInputDialog() {
        if (isAuthBusy()) {
            return;
        }

        View dialogView = LayoutInflater.from(this)
                .inflate(R.layout.dialog_phone_input, null, false);
        EditText etPhone = dialogView.findViewById(R.id.etPhoneInput);
        View btnVerify = dialogView.findViewById(R.id.btnVerify);
        View btnCancel = dialogView.findViewById(R.id.btnCancel);

        if (etPhone == null || btnVerify == null || btnCancel == null) {
            Log.e(TAG, "dialog_phone_input.xml is missing etPhoneInput, btnVerify, or btnCancel.");
            Toast.makeText(this, "Unable to open phone sign-in. Please try again.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (pendingPhoneNumber != null && pendingPhoneNumber.length() == 10) {
            etPhone.setText(pendingPhoneNumber);
            etPhone.setSelection(etPhone.getText().length());
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(dialogView)
                .create();

        btnVerify.setOnClickListener(v -> {
            if (isPhoneVerificationInProgress) {
                return;
            }

            String phone = etPhone.getText() == null
                    ? ""
                    : etPhone.getText().toString().trim();

            // Accept exactly 10 ASCII digits; country code is added below.
            if (!phone.matches("[0-9]{10}")) {
                etPhone.setError("Enter a valid 10-digit mobile number");
                etPhone.requestFocus();
                return;
            }

            // Disable the dialog action immediately; the Activity-level guard is a second layer.
            btnVerify.setEnabled(false);
            startPhoneNumberVerification(phone, dialog);
        });

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnShowListener(ignored -> {
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(
                        new ColorDrawable(android.graphics.Color.TRANSPARENT));
            }
        });
        dialog.show();
    }

    private boolean isAuthBusy() {
        return isPhoneVerificationInProgress
                || isGoogleSignInInProgress
                || isViewModelLoading
                || isNavigating;
    }

    private void startPhoneNumberVerification(String phoneNumber, AlertDialog phoneDialog) {
        if (isAuthBusy()) {
            return;
        }

        // Set the guard before dismissing the dialog so rapid taps cannot start multiple SMS requests.
        isPhoneVerificationInProgress = true;
        isOtpScreenOpened = false;
        pendingPhoneNumber = phoneNumber;
        PhoneAuthSession.phoneNumber = "+91" + phoneNumber;
        updateAuthButtonStates();
        showAuthLoading("Sending verification code...");

        if (phoneDialog != null && phoneDialog.isShowing()) {
            phoneDialog.dismiss();
        }

        try {
            String formattedPhoneNumber = "+91" + phoneNumber;

            PhoneAuthOptions options = PhoneAuthOptions.newBuilder(FirebaseAuth.getInstance())
                    .setPhoneNumber(formattedPhoneNumber)
                    .setTimeout(PHONE_AUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .setActivity(this)
                    .setCallbacks(mCallbacks)
                    .build();

            PhoneAuthProvider.verifyPhoneNumber(options);
        } catch (Exception e) {
            Log.w(TAG, "Phone verification request could not be initialized.");
            PhoneAuthSession.clear();
            handlePhoneVerificationFailure(e);
        }
    }

    private void initializePhoneAuthCallbacks() {
        mCallbacks = new PhoneAuthProvider.OnVerificationStateChangedCallbacks() {

            @Override
            public void onVerificationCompleted(@NonNull PhoneAuthCredential credential) {
                if (!PhoneAuthSession.beginSignIn()) {
                    PhoneAuthSession.queueAutomaticCredential(credential);
                    return;
                }
                MainActivity current = activeInstance;
                if (current != null) current.showAuthLoading("Verifying your phone number...");
                new com.gravo.Meher.data.repository.AuthRepository().signInWithPhone(credential)
                        .addOnSuccessListener(result -> {
                            PhoneAuthSession.clear();
                            MainActivity visible = activeInstance;
                            if (visible != null) visible.navigateToCustomerEntry();
                            else if (OtpActivity.currentInstance != null)
                                CustomerEntryRouter.restart(OtpActivity.currentInstance);
                        })
                        .addOnFailureListener(error -> {
                            PhoneAuthSession.finishSignIn();
                            MainActivity visible = activeInstance;
                            if (visible != null) visible.handlePhoneVerificationFailure(error);
                        });
            }

            @Override
            public void onVerificationFailed(@NonNull FirebaseException e) {
                PhoneAuthSession.clear();
                MainActivity current = activeInstance;
                if (current != null) current.runOnUiThread(() -> current.handlePhoneVerificationFailure(e));
            }

            @Override
            public void onCodeSent(@NonNull String verificationId,
                                   @NonNull PhoneAuthProvider.ForceResendingToken token) {
                PhoneAuthSession.verificationId = verificationId;
                PhoneAuthSession.phoneNumber = pendingPhoneNumber == null ? null : "+91" + pendingPhoneNumber;
                PhoneAuthSession.resendToken = token;
                PhoneAuthSession.resendAtElapsedRealtime = android.os.SystemClock.elapsedRealtime() + 30_000L;
                MainActivity current = activeInstance;
                if (current != null) current.runOnUiThread(() -> current.openOtpScreen(verificationId));
            }

            @Override
            public void onCodeAutoRetrievalTimeOut(@NonNull String verificationId) {
                // The OTP has already been sent and the OTP screen is open. Do not dismiss that screen.
                Log.d(TAG, "Phone auth auto-retrieval timed out; manual OTP entry remains available.");
            }
        };
    }

    private void openOtpScreen(String verificationId) {
        if (isFinishing() || isDestroyed() || isOtpScreenOpened) {
            return;
        }

        isOtpScreenOpened = true;
        isPhoneVerificationInProgress = false;
        hideAuthLoading();
        updateAuthButtonStates();

        try {
            Intent intent = new Intent(MainActivity.this, OtpActivity.class);
            intent.putExtra("verificationId", verificationId);
            intent.putExtra("phoneNumber", PhoneAuthSession.phoneNumber);
            startActivity(intent);
        } catch (Exception e) {
            isOtpScreenOpened = false;
            Log.e(TAG, "Unable to open OtpActivity. Check its manifest declaration.", e);
            Toast.makeText(this, "Code sent, but the verification screen could not be opened.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void handlePhoneVerificationFailure(Exception exception) {
        if (isFinishing() || isDestroyed()) {
            return;
        }

        isPhoneVerificationInProgress = false;
        isOtpScreenOpened = false;
        hideAuthLoading();
        updateAuthButtonStates();

        String friendlyMessage = getPhoneAuthErrorMessage(exception);
        Toast.makeText(this, friendlyMessage, Toast.LENGTH_LONG).show();
    }

    private String getPhoneAuthErrorMessage(Exception exception) {
        if (exception instanceof FirebaseAuthInvalidCredentialsException) {
            return "The mobile number is invalid. Please check and try again.";
        }

        if (exception instanceof FirebaseTooManyRequestsException) {
            return "Too many attempts. Please wait before trying again.";
        }

        if (exception instanceof FirebaseAuthMissingActivityForRecaptchaException) {
            return "Phone verification could not start. Please update the app and try again.";
        }

        if (exception instanceof FirebaseAuthException) {
            String code = ((FirebaseAuthException) exception).getErrorCode();
            if (code.toUpperCase().contains("OPERATION_NOT_ALLOWED")) {
                return "Phone sign-in is not enabled for this Firebase project. Please contact support.";
            }
        }

        String message = exception.getMessage();
        if (message != null && message.toLowerCase().contains("not allowed")) {
            return "Phone sign-in is not enabled for this Firebase project. Please contact support.";
        }

        return "Couldn't send the verification code. Please check your connection and try again.";
    }

    // -------------------------------------------------------------------------
    // Navigation
    // -------------------------------------------------------------------------

    private void navigateToCustomerEntry() {
        if (isNavigating || isFinishing() || isDestroyed()) {
            return;
        }

        isNavigating = true;
        isPhoneVerificationInProgress = false;
        isGoogleSignInInProgress = false;
        hideAuthLoading();
        updateAuthButtonStates();

        CustomerEntryRouter.restart(this);
    }
}
