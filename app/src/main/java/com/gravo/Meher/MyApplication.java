package com.gravo.Meher;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import com.gravo.Meher.data.local.AppDatabase;
import com.gravo.Meher.data.repository.ProductRepository;
import com.gravo.Meher.ui.activities.AccountDeletionPendingActivity;

public class MyApplication extends Application {
    private static AppDatabase database;
    private static ProductRepository productRepository;

    private static final String PREFS_NAME = "gravo_app_prefs";
    private static final String KEY_LAST_CLICK_SYNC = "last_click_sync_time";
    private static final long CLICK_SYNC_INTERVAL_MS = 30 * 60 * 1000L; // 30 minutes

    private boolean isCheckingDeletionStatus = false;
    private boolean deletionCheckCompletedThisSession = false;

    @Override
    public void onCreate() {
        super.onCreate();

        // Always force Light Mode regardless of system night mode setting
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);

        FirebaseApp.initializeApp(this);
        database = AppDatabase.getInstance(this);
        productRepository = new ProductRepository(this);
        productRepository.startSync();

        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityStarted(@NonNull Activity activity) {
                FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
                if (currentUser == null) {
                    deletionCheckCompletedThisSession = false;
                    return;
                }

                // 1. Check accountDeletionRequest/{uid}/status once per app session
                if (!deletionCheckCompletedThisSession
                        && !(activity instanceof AccountDeletionPendingActivity)) {
                    checkAccountDeletionStatus(activity, currentUser.getUid());
                }

                // 2. Sync local product clicks only if last sync is older than 30 minutes
                syncProductClicksIfDue();
            }

            @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {}
            @Override public void onActivityResumed(@NonNull Activity activity) {}
            @Override public void onActivityPaused(@NonNull Activity activity) {}
            @Override public void onActivityStopped(@NonNull Activity activity) {}
            @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @Nullable Bundle state) {}
            @Override public void onActivityDestroyed(@NonNull Activity activity) {}
        });
    }

    private void checkAccountDeletionStatus(Activity currentActivity, String uid) {
        if (isCheckingDeletionStatus) return;
        isCheckingDeletionStatus = true;

        FirebaseFirestore.getInstance()
                .collection("accountDeletionRequest")
                .document(uid)
                .get()
                .addOnSuccessListener(documentSnapshot -> {
                    isCheckingDeletionStatus = false;
                    deletionCheckCompletedThisSession = true;

                    if (documentSnapshot.exists()
                            && "pending".equals(documentSnapshot.getString("status"))) {
                        Intent intent = new Intent(currentActivity, AccountDeletionPendingActivity.class);
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        currentActivity.startActivity(intent);
                    }
                })
                .addOnFailureListener(e -> {
                    isCheckingDeletionStatus = false;
                });
    }

    private void syncProductClicksIfDue() {
        if (productRepository == null) return;

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        long lastSyncTime = prefs.getLong(KEY_LAST_CLICK_SYNC, 0L);
        long currentTime = System.currentTimeMillis();

        if (currentTime - lastSyncTime >= CLICK_SYNC_INTERVAL_MS) {
            prefs.edit().putLong(KEY_LAST_CLICK_SYNC, currentTime).apply();
            productRepository.syncPendingProductClicks();
        }
    }

    public static AppDatabase getDatabase() {
        return database;
    }

    public static ProductRepository getProductRepository() {
        return productRepository;
    }
}