package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.bumptech.glide.Glide;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.gravo.Meher.data.repository.AccountRepository;

import java.util.Map;
import com.gravo.Meher.ui.fragments.EditProfileBottomSheetFragment;

public class SettingsActivity extends AppCompatActivity {
    private static final String PRIVACY_POLICY_URL = "https://share.google/4yaCprvN7IeCUXZh9";
    private static final String TERMS_URL = "https://share.google/D1GtBTrVOSTWWjaCS";

    private FirebaseAuth auth;
    private AccountRepository accountRepository;
    private TextView nameView;
    private TextView emailView;
    private TextView phoneView;
    private TextView deletionStatusView;
    private android.view.View deleteButton;
    private ShapeableImageView avatarView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_settings);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        auth = FirebaseAuth.getInstance();
        accountRepository = new AccountRepository(this);
        if (auth.getCurrentUser() == null) {
            finish();
            return;
        }

        nameView = findViewById(R.id.settingsName);
        emailView = findViewById(R.id.settingsEmail);
        phoneView = findViewById(R.id.settingsPhone);
        deletionStatusView = findViewById(R.id.deletionStatus);
        deleteButton = findViewById(R.id.deleteAccountButton);
        avatarView = findViewById(R.id.settingsAvatar);

        findViewById(R.id.settingsBackButton).setOnClickListener(v -> finish());
        findViewById(R.id.editProfileButton).setOnClickListener(v ->
                new EditProfileBottomSheetFragment().show(getSupportFragmentManager(), "EditProfile"));
        findViewById(R.id.manageAddressesButton).setOnClickListener(v ->
                startActivity(new Intent(this, MyAddressesActivity.class)));
        findViewById(R.id.contactSupportButton).setOnClickListener(v -> openSupportEmail());
        View termsBtn = findViewById(R.id.termsOfUseButton);
        if (termsBtn != null) {
            termsBtn.setOnClickListener(v -> openLegalPage(TERMS_URL));
        }
        View privacyBtn = findViewById(R.id.privacyPolicyButton);
        if (privacyBtn != null) {
            privacyBtn.setOnClickListener(v -> openLegalPage(PRIVACY_POLICY_URL));
        }
        findViewById(R.id.logoutButton).setOnClickListener(v -> confirmLogout());
        deleteButton.setOnClickListener(v -> confirmDeletionRequest());

        loadProfile();
        loadDeletionStatus();
    }

    private void loadProfile() {
        FirebaseUser user = auth.getCurrentUser();
        if (user == null) return;
        accountRepository.getUserProfile(user.getUid(), new AccountRepository.UserProfileCallback() {
            @Override
            public void onSuccess(AccountRepository.UserProfile profile) {
                nameView.setText(profile.name == null || profile.name.trim().isEmpty()
                        ? "Gravo User" : profile.name);
                String email = profile.email == null ? "" : profile.email.trim();
                String phone = profile.phone == null ? "" : profile.phone.trim();
                emailView.setText(email);
                phoneView.setText(phone);
                emailView.setVisibility(email.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
                phoneView.setVisibility(phone.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
                if (profile.avatarUrl != null && !profile.avatarUrl.trim().isEmpty()) {
                    Glide.with(SettingsActivity.this)
                            .load(profile.avatarUrl)
                            .placeholder(R.drawable.ic_account)
                            .error(R.drawable.ic_account)
                            .into(avatarView);
                }
            }

            @Override
            public void onFailure(Exception error) {
                FirebaseUser current = auth.getCurrentUser();
                if (current != null) {
                    nameView.setText(current.getDisplayName() == null
                            ? "Gravo User" : current.getDisplayName());
                    String email = current.getEmail();
                    String phone = current.getPhoneNumber();
                    emailView.setText(email);
                    phoneView.setText(phone);
                    emailView.setVisibility(email == null ? android.view.View.GONE : android.view.View.VISIBLE);
                    phoneView.setVisibility(phone == null ? android.view.View.GONE : android.view.View.VISIBLE);
                }
            }
        });
    }

    private void loadDeletionStatus() {
        FirebaseFunctions.getInstance().getHttpsCallable("getAccountDeletionStatus").call()
                .addOnSuccessListener(result -> {
                    Object raw = result.getData();
                    if (!(raw instanceof Map)) return;
                    Object statusValue = ((Map<?, ?>) raw).get("status");
                    if ("PENDING".equals(statusValue)) {
                        deletionStatusView.setVisibility(android.view.View.VISIBLE);
                        deletionStatusView.setText("Deletion requested. Tap the deletion row to cancel it before the deadline.");
                        deleteButton.setOnClickListener(v -> cancelDeletionRequest());
                    }
                });
    }

    private void confirmDeletionRequest() {
        new AlertDialog.Builder(this)
                .setTitle("Request account deletion?")
                .setMessage("Your account and associated customer data will be permanently deleted after 7 days without account activity. This cannot be undone.")
                .setPositiveButton("Continue", (dialog, which) -> showDeletionReasonSheet())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showDeletionReasonSheet() {
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        sheet.setContentView(R.layout.deletion_reason_bottom_sheet);

        android.widget.RadioGroup reasonGroup = sheet.findViewById(R.id.deletionReasonGroup);
        MaterialButton sendButton = sheet.findViewById(R.id.sendDeletionRequestButton);
        if (reasonGroup == null || sendButton == null) {
            sheet.dismiss();
            Toast.makeText(this, "Unable to open deletion options.", Toast.LENGTH_SHORT).show();
            return;
        }

        reasonGroup.setOnCheckedChangeListener((group, checkedId) -> {
            sendButton.setEnabled(checkedId != -1);
            sendButton.setVisibility(android.view.View.VISIBLE);
        });
        sendButton.setOnClickListener(v -> {
            android.widget.RadioButton selected = sheet.findViewById(reasonGroup.getCheckedRadioButtonId());
            if (selected == null) return;
            sendButton.setEnabled(false);
            requestDeletion(selected.getText().toString(), sheet);
        });
        sheet.show();
    }

    private void requestDeletion(String reason, BottomSheetDialog sheet) {
        setBusy(true);
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("reason", reason);
        FirebaseFunctions.getInstance().getHttpsCallable("requestAccountDeletion").call(data)
                .addOnSuccessListener(result -> {
                    sheet.dismiss();
                    setBusy(false);
                    signOutToDeletionGuide();
                })
                .addOnFailureListener(error -> {
                    sheet.dismiss();
                    setBusy(false);
                    Toast.makeText(this, "Could not submit request. Please try again.", Toast.LENGTH_LONG).show();
                });
    }

    private void signOutToDeletionGuide() {
        FirebaseUser user = auth.getCurrentUser();
        if (user != null) accountRepository.clearUserCache(user.getUid());
        auth.signOut();
        Intent intent = new Intent(this, AccountDeletionPendingActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    private void cancelDeletionRequest() {
        setBusy(true);
        FirebaseFunctions.getInstance().getHttpsCallable("cancelAccountDeletion").call()
                .addOnSuccessListener(result -> {
                    setBusy(false);
                    deletionStatusView.setVisibility(android.view.View.GONE);
                    deleteButton.setOnClickListener(v -> confirmDeletionRequest());
                    Toast.makeText(this, "Deletion request cancelled", Toast.LENGTH_SHORT).show();
                })
                .addOnFailureListener(error -> {
                    setBusy(false);
                    Toast.makeText(this, "Could not cancel request. Please try again.", Toast.LENGTH_LONG).show();
                });
    }

    private void openSupportEmail() {
        Intent intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:gravo.shopping@gmail.com"));
        intent.putExtra(Intent.EXTRA_SUBJECT, "Gravo account support");
        try {
            startActivity(Intent.createChooser(intent, "Contact Gravo Support"));
        } catch (android.content.ActivityNotFoundException error) {
            Toast.makeText(this, "Support email: gravo.shopping@gmail.com", Toast.LENGTH_LONG).show();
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
            Toast.makeText(this, "Unable to open page", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("Log out")
                .setMessage("Are you sure you want to log out?")
                .setPositiveButton("Log out", (dialog, which) -> logout())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void logout() {
        FirebaseUser user = auth.getCurrentUser();
        if (user != null) accountRepository.clearUserCache(user.getUid());
        auth.signOut();
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    private void setBusy(boolean busy) {
        deleteButton.setEnabled(!busy);
        findViewById(R.id.logoutButton).setEnabled(!busy);
    }
}
