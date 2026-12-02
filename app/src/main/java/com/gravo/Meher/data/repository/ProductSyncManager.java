package com.gravo.Meher.data.repository;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.gravo.Meher.data.local.ProductDao;
import com.gravo.Meher.data.local.ProductEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import com.gravo.Meher.models.Product;

public class ProductSyncManager {
    public static final long DEFAULT_TTL_MS = 24L * 60L * 60L * 1000L;
    private static final String TAG = "ProductSyncManager";
    private static final String PREFS_NAME = "GravoAppPrefs";
    private static final String KEY_LAST_SYNC = "last_sync_timestamp";

    private final FirebaseFirestore firestore;
    private final ProductDao dao;
    private final ExecutorService executor;
    private final long ttlMs;
    private final Context context;

    public ProductSyncManager(Context context, ProductDao dao) {
        this(context, dao, DEFAULT_TTL_MS);
    }

    public ProductSyncManager(Context context, ProductDao dao, long ttlMs) {
        this.context = context.getApplicationContext(); // Memory leak se bachne ke liye
        this.dao = dao;
        this.ttlMs = ttlMs;
        this.firestore = FirebaseFirestore.getInstance();
        this.executor = Executors.newSingleThreadExecutor();
    }

    /**
     * Yeh method pehle wale broad listener ko replace karta hai.
     * Isko app startup ya sync button par call kiya ja sakta hai.
     */
    public void performDeltaSync() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long lastSyncTime = prefs.getLong(KEY_LAST_SYNC, 0L);

        // 1. Agar lastSyncTime 0 hai, toh iska matlab app pehli baar chal rahi hai.
        // Faltu mein saara data lane ke bajaye, sirf timestamp save karein aur wapas laut jayein.
        if (lastSyncTime == 0L) {
            Log.d(TAG, "First launch detected (lastSyncTime is 0). Initializing timestamp and skipping delta fetch.");
            updateSyncTimestamp(prefs);
            return; // Yahi se execution rok dein, Firestore query nahi chalegi
        }

        Log.d(TAG, "Starting Delta Sync. Last sync time: " + lastSyncTime);

        // 2. Agar 0 nahi hai, tabhi sirf updated products mangwayein
        firestore.collection("products")
                .whereGreaterThan("updatedAt", lastSyncTime)
                .get()
                .addOnSuccessListener(queryDocumentSnapshots -> {
                    if (queryDocumentSnapshots.isEmpty()) {
                        Log.d(TAG, "No new updates found in Firestore.");
                        updateSyncTimestamp(prefs);
                        return;
                    }

                    Log.d(TAG, "Found " + queryDocumentSnapshots.size() + " updated products in Firestore.");

                    executor.execute(() -> {
                        long newSyncTime = System.currentTimeMillis();
                        List<ProductEntity> entitiesToUpdate = new ArrayList<>();

                        for (QueryDocumentSnapshot document : queryDocumentSnapshots) {
                            String productId = document.getId();

                            ProductEntity existingProduct = dao.getProduct(productId);

                            if (existingProduct != null) {
                                try {
                                    ProductEntity updatedEntity = ProductMapper.fromFirestore(document, System.currentTimeMillis(), ttlMs);
                                    if (updatedEntity != null) {
                                        updatedEntity.lastAccessedAt = existingProduct.lastAccessedAt;
                                        entitiesToUpdate.add(updatedEntity);
                                    }
                                } catch (RuntimeException e) {
                                    Log.e(TAG, "Could not map updated product " + productId, e);
                                }
                            } else {
                                Log.d(TAG, "Product " + productId + " not in local DB. Ignoring.");
                            }
                        }

                        if (!entitiesToUpdate.isEmpty()) {
                            dao.insertProducts(entitiesToUpdate);
                            Log.d(TAG, "Successfully updated " + entitiesToUpdate.size() + " products locally.");
                        }

                        // Update hone ke baad naya timestamp save karein
                        prefs.edit().putLong(KEY_LAST_SYNC, newSyncTime).apply();
                    });
                })
                .addOnFailureListener(e -> {
                    Log.e(TAG, "Failed to perform Delta Sync", e);
                });
    }

    private void updateSyncTimestamp(SharedPreferences prefs) {
        prefs.edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply();
    }

    public void remove(String productId) {
        if (productId != null) executor.execute(() -> dao.deleteProduct(productId));
    }

    // Purane code se compatibility maintain rakhne ke liye 'startProductListener'
    // ko sirf performDeltaSync() trigger karne ke liye use karein
    public synchronized void startProductListener() {
        performDeltaSync();
    }

    public synchronized void stopProductListener() {
        // Ab koi active listener bacha hi nahi hai jise stop karna pade!
        Log.d(TAG, "No real-time listener to stop. Running on Delta Sync.");
    }

    public void cleanupExpiredCache() {
        long now = System.currentTimeMillis();
        executor.execute(() -> dao.deleteExpiredProducts(now, now - 60L * 60L * 1000L));
    }

    public void shutdown() {
        executor.shutdown();
    }
}