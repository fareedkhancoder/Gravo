package com.gravo.Meher.ui.activities;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.gravo.Meher.R;

import java.util.HashMap;
import java.util.Map;

public class AccountDeletionPendingActivity extends AppCompatActivity {

    private MaterialButton cancelDeletionButton;
    private MaterialButton signOutButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_account_deletion_pending);

        // 1. Back button bypass ko block karein
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                moveTaskToBack(true);
            }
        });

        cancelDeletionButton = findViewById(R.id.cancelDeletionButton);
        signOutButton = findViewById(R.id.signOutButton);

        // 2. Cancel button par confirmation dialog dikhayein
        cancelDeletionButton.setOnClickListener(v -> showCancelConfirmationDialog());

        // 3. Sign out button par user ko log out karke MainActivity par bhejein
        signOutButton.setOnClickListener(v -> {
            FirebaseAuth.getInstance().signOut();
            navigateToMain();
        });
    }

    private void showCancelConfirmationDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Cancel Deletion Request?")
                .setMessage("Your account deletion request will be canceled and your Gravo account will remain active. Do you want to proceed?")
                .setNegativeButton("No", (dialog, which) -> dialog.dismiss())
                .setPositiveButton("Yes, Cancel Request", (dialog, which) -> cancelDeletionRequest())
                .show();
    }

    private void cancelDeletionRequest() {
        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser == null) {
            navigateToMain();
            return;
        }

        // Duplicate clicks aur race condition se bachne ke liye button disable karein
        cancelDeletionButton.setEnabled(false);
        cancelDeletionButton.setText("Canceling...");

        Map<String, Object> updates = new HashMap<>();
        updates.put("status", "canceled");
        updates.put("canceledAt", FieldValue.serverTimestamp());

        FirebaseFirestore.getInstance()
                .collection("accountDeletionRequest")
                .document(currentUser.getUid())
                .update(updates)
                .addOnSuccessListener(unused -> {
                    Toast.makeText(this, "Account deletion canceled.", Toast.LENGTH_SHORT).show();
                    navigateToMain();
                })
                .addOnFailureListener(e -> {
                    cancelDeletionButton.setEnabled(true);
                    cancelDeletionButton.setText("Cancel Deletion Request");
                    Toast.makeText(this, "Failed to cancel request. Please try again.", Toast.LENGTH_SHORT).show();
                });
    }

    private void navigateToMain() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }
}