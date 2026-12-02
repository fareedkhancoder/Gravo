package com.gravo.Meher;

import android.app.Application;
import android.app.Activity;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatDelegate;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.functions.FirebaseFunctions;
import com.gravo.Meher.data.repository.ProductRepository;
import com.gravo.Meher.data.local.AppDatabase;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MyApplication extends Application {
    private static AppDatabase database;
    private static ProductRepository productRepository;
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private boolean initialClickSyncStarted;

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
            public void onActivityResumed(Activity activity) {
                if (FirebaseAuth.getInstance().getCurrentUser() != null) {
                    bgExecutor.execute(() -> {
                        try {
                            FirebaseFunctions.getInstance()
                                    .getHttpsCallable("recordAccountActivity")
                                    .call();
                        } catch (Exception ignored) {}
                    });
                }
            }

            @Override
            public void onActivityStarted(Activity activity) {
                if (!initialClickSyncStarted
                        && FirebaseAuth.getInstance().getCurrentUser() != null
                        && productRepository != null) {
                    initialClickSyncStarted = true;
                    productRepository.syncPendingProductClicks();
                }
            }

            @Override public void onActivityCreated(Activity activity, Bundle state) {}
            @Override public void onActivityPaused(Activity activity) {}
            @Override public void onActivityStopped(Activity activity) {}
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
            @Override public void onActivityDestroyed(Activity activity) {}
        });
    }

    public static AppDatabase getDatabase() { return database; }
    public static ProductRepository getProductRepository() { return productRepository; }
}