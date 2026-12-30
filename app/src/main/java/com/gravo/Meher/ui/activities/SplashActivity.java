package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.firebase.auth.FirebaseAuth;
import com.gravo.Meher.utils.CustomerEntryCoordinator;

/** Restores Firebase sessions through the same customer eligibility pipeline as sign-in. */
public class SplashActivity extends AppCompatActivity {
    private CustomerEntryCoordinator coordinator;
    private TextView status;
    private View retry;
    private boolean routing;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.initial);
        status = findViewById(R.id.splashStatus);
        retry = findViewById(R.id.splashRetry);
        coordinator = new CustomerEntryCoordinator();
        if (retry != null) retry.setOnClickListener(v -> beginEntryCheck());
        beginEntryCheck();
    }

    private void beginEntryCheck() {
        if (retry != null) retry.setVisibility(View.GONE);
        if (FirebaseAuth.getInstance().getCurrentUser() == null) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        coordinator.check(this, new CustomerEntryCoordinator.Callback() {
            @Override public void onState(CustomerEntryCoordinator.State state, String message) {
                if (isFinishing() || isDestroyed()) return;
                if (status != null && message != null) status.setText(message);
                if (state == CustomerEntryCoordinator.State.ERROR) {
                    if (status != null && message != null) status.setText(message);
                    if (retry != null) retry.setVisibility(View.VISIBLE);
                } else if (state == CustomerEntryCoordinator.State.ACCOUNT_DELETION_PENDING) {
                    routeToAccountDeletionPending();
                } else if (state == CustomerEntryCoordinator.State.SERVICEABILITY_FAILED) {
                    routeToDefaultAddress();
                } else if (state == CustomerEntryCoordinator.State.PROFILE_REQUIRED) {
                    routeToProfile();
                } else if (state == CustomerEntryCoordinator.State.ADDRESS_REQUIRED) {
                    routeToAddress();
                }
            }
            @Override public void onReady(com.google.firebase.auth.FirebaseUser user) {
                if (routing || isFinishing() || isDestroyed()) return;
                routing = true;
                Intent intent = new Intent(SplashActivity.this, HomeActivity.class);
                intent.putExtra(CustomerEntryCoordinator.EXTRA_ELIGIBLE_UID, user.getUid());
                intent.putExtra("OPEN_CART", getIntent().getBooleanExtra("ENTRY_OPEN_CART", false));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(intent);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            }
        });
    }

    private void routeToAccountDeletionPending() {
        if (routing) return;
        routing = true;
        Intent intent = new Intent(this, AccountDeletionPendingActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
    }

    private void routeToProfile() {
        if (routing) return;
        routing = true;
        Intent intent = new Intent(this, ProfileSetupActivity.class);
        intent.putExtra("ENTRY_OPEN_CART", getIntent().getBooleanExtra("ENTRY_OPEN_CART", false));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
    }

    private void routeToAddress() {
        if (routing) return;
        routing = true;
        Intent intent = new Intent(this, AddEditAddressActivity.class);
        intent.putExtra("ONBOARDING", true);
        intent.putExtra("ENTRY_OPEN_CART", getIntent().getBooleanExtra("ENTRY_OPEN_CART", false));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
    }

    private void routeToDefaultAddress() {
        if (routing) return;
        routing = true;
        Intent intent = new Intent(this, MyAddressesActivity.class);
        intent.putExtra("DEFAULT_SETTER_MODE", true);
        intent.putExtra("ONBOARDING", true);
        intent.putExtra("ENTRY_OPEN_CART", getIntent().getBooleanExtra("ENTRY_OPEN_CART", false));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
    }
}
