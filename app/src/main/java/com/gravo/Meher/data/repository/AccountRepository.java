package com.gravo.Meher.data.repository;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.lifecycle.LiveData;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.SetOptions;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageReference;
import com.gravo.Meher.data.local.AppDatabase;
import com.gravo.Meher.data.local.CacheSyncDao;
import com.gravo.Meher.data.local.CacheSyncStateEntity;
import com.gravo.Meher.data.local.CachedOrderEntity;
import com.gravo.Meher.data.local.CachedOrderItemEntity;
import com.gravo.Meher.data.local.CachedWishlistItemEntity;
import com.gravo.Meher.data.local.OrderCacheDao;
import com.gravo.Meher.data.local.WishlistDao;
import com.gravo.Meher.data.local.UserLifetimeStatsDao;
import com.gravo.Meher.data.local.UserLifetimeStatsEntity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import com.gravo.Meher.models.Product;

public class AccountRepository {

    private static final String TAG = "AccountRepository";

    private static final Set<String> ONGOING_STATUSES = new HashSet<>();
    static {
        ONGOING_STATUSES.add("PENDING_CHECKOUT");
        ONGOING_STATUSES.add("AWAITING_PAYMENT");
        ONGOING_STATUSES.add("CONFIRMED");
        ONGOING_STATUSES.add("PROCESSING");
        ONGOING_STATUSES.add("SHIPPED");
        ONGOING_STATUSES.add("OUT_FOR_DELIVERY");
        ONGOING_STATUSES.add("PENDING");
    }

    private final AppDatabase db;
    private final WishlistDao wishlistDao;
    private final UserLifetimeStatsDao lifetimeStatsDao;
    private final OrderCacheDao orderCacheDao;
    private final CacheSyncDao cacheSyncDao;
    private final FirebaseFirestore firestore;
    private final FirebaseStorage storage;
    private final ExecutorService executorService;
    private final Handler mainHandler;
    private ListenerRegistration lifetimeStatsListener;

    public AccountRepository(Context context) {
        db = AppDatabase.getInstance(context.getApplicationContext());
        wishlistDao = db.wishlistDao();
        lifetimeStatsDao = db.userLifetimeStatsDao();
        orderCacheDao = db.orderCacheDao();
        cacheSyncDao = db.cacheSyncDao();
        firestore = FirebaseFirestore.getInstance();
        storage = FirebaseStorage.getInstance();
        executorService = Executors.newFixedThreadPool(4);
        mainHandler = new Handler(Looper.getMainLooper());
    }

    public interface UserProfileCallback {
        void onSuccess(UserProfile profile);
        void onFailure(Exception error);
    }

    public interface ActionCallback {
        void onSuccess();
        void onFailure(Exception error);
    }

    public interface WishlistPageCallback {
        void onSuccess(List<CachedWishlistItemEntity> items);
        void onFailure(Exception error);
    }

    public interface ProgressCallback {
        void onProgress(int progressPercent);
    }

    public static class UserProfile {
        public String userId;
        public String name;
        public String email;
        public String phone;
        public String avatarUrl;
        public String defaultAddressId;
        public long lifetimeSpendingPaise;
        public long lifetimeOrderCount;
    }

    // ==========================================
    // USER PROFILE MANAGEMENT
    // ==========================================
    public void getUserProfile(String userId, UserProfileCallback callback) {
        if (userId == null || userId.trim().isEmpty()) {
            mainHandler.post(() -> callback.onFailure(new IllegalArgumentException("Invalid user ID")));
            return;
        }
        new CustomerProfileRepository().getProfile(userId, new CustomerProfileRepository.ProfileCallback() {
            @Override public void onSuccess(CustomerProfileRepository.Profile source) {
                UserProfile profile = new UserProfile();
                profile.userId = source.uid;
                profile.name = source.name;
                profile.email = source.email;
                profile.phone = source.phone;
                profile.avatarUrl = source.avatarUrl;
                profile.defaultAddressId = source.defaultAddressId;
                callback.onSuccess(profile);
            }
            @Override public void onFailure(Exception error) { callback.onFailure(error); }
        });
    }

    public LiveData<UserLifetimeStatsEntity> observeLifetimeStats(String userId) {
        startLifetimeStatsListener(userId);
        return lifetimeStatsDao.observe(userId);
    }

    private void startLifetimeStatsListener(String userId) {
        stopLifetimeStatsListener();
        lifetimeStatsListener = firestore.collection("users").document(userId)
                .addSnapshotListener((snapshot, error) -> {
                    if (error != null) {
                        Log.w(TAG, "Lifetime stats listener failed", error);
                        return;
                    }
                    if (snapshot == null || !snapshot.exists()) return;
                    Map<String, Object> stats = (Map<String, Object>) snapshot.get("lifetimeStats");
                    if (stats == null) return;

                    UserLifetimeStatsEntity entity = new UserLifetimeStatsEntity();
                    entity.userId = userId;
                    Object spending = stats.get("lifetimeSpendingPaise");
                    Object count = stats.get("lifetimeOrderCount");
                    entity.lifetimeSpendingPaise = spending instanceof Number
                            ? ((Number) spending).longValue() : 0L;
                    entity.lifetimeOrderCount = count instanceof Number
                            ? ((Number) count).longValue() : 0L;
                    entity.updatedAt = System.currentTimeMillis();
                    executorService.execute(() -> lifetimeStatsDao.insert(entity));
                });
    }

    public void stopLifetimeStatsListener() {
        if (lifetimeStatsListener != null) {
            lifetimeStatsListener.remove();
            lifetimeStatsListener = null;
        }
    }

    public void updateUserProfile(String userId, String name, String phone, Uri imageUri,
                                  ProgressCallback progressCallback, ActionCallback callback) {
        if (userId == null || userId.trim().isEmpty()) {
            mainHandler.post(() -> callback.onFailure(new IllegalArgumentException("Invalid user ID")));
            return;
        }

        new CustomerProfileRepository().updateProfile(userId, name, phone, imageUri,
                progressCallback == null ? null : progressCallback::onProgress,
                new CustomerProfileRepository.ActionCallback() {
                    @Override public void onSuccess() { mainHandler.post(callback::onSuccess); }
                    @Override public void onFailure(Exception error) {
                        mainHandler.post(() -> callback.onFailure(error));
                    }
                });
    }

    // ==========================================
    // WISHLIST CACHE & SYNC
    // ==========================================
    public LiveData<List<CachedWishlistItemEntity>> getWishlistLiveData(String userId) {
        return wishlistDao.getWishlist(userId);
    }

    public void getWishlistPage(String userId, int limit, int offset,
                                WishlistPageCallback callback) {
        executorService.execute(() -> {
            try {
                List<CachedWishlistItemEntity> items = wishlistDao.getWishlistPage(userId, limit, offset);
                mainHandler.post(() -> callback.onSuccess(items));
            } catch (Exception e) {
                mainHandler.post(() -> callback.onFailure(e));
            }
        });
    }

    public void syncWishlist(String userId, ActionCallback callback) {
        if (userId == null || userId.trim().isEmpty()) return;

        executorService.execute(() -> {
            firestore.collection("users").document(userId).collection("wishlist").get()
                    .addOnSuccessListener(querySnapshot -> executorService.execute(() -> {
                        List<CachedWishlistItemEntity> entities = new ArrayList<>();
                        long now = System.currentTimeMillis();

                        if (querySnapshot != null && !querySnapshot.isEmpty()) {
                            List<String> productIds = new ArrayList<>();
                            Map<String, Long> addedTimes = new HashMap<>();

                            for (QueryDocumentSnapshot doc : querySnapshot) {
                                String pid = doc.getId();
                                productIds.add(pid);
                                Object ts = doc.get("timestamp");
                                long time = ts instanceof Timestamp
                                        ? ((Timestamp) ts).toDate().getTime()
                                        : now;
                                addedTimes.put(pid, time);
                            }

                            for (String pid : productIds) {
                                try {
                                    DocumentSnapshot prodSnap = Tasks.await(
                                            firestore.collection("products").document(pid).get());
                                    CachedWishlistItemEntity item = new CachedWishlistItemEntity();
                                    item.userId = userId;
                                    item.productId = pid;
                                    item.addedAt = addedTimes.containsKey(pid) ? addedTimes.get(pid) : now;
                                    item.updatedAt = now;
                                    item.lastSyncedAt = now;

                                    if (prodSnap != null && prodSnap.exists()) {
                                        item.productName = prodSnap.getString("name");
                                        if (item.productName == null) item.productName = prodSnap.getString("productName");
                                        item.productBrand = prodSnap.getString("brand");
                                        if (item.productBrand == null) item.productBrand = prodSnap.getString("categoryName");

                                        item.productImageUrl = getProductImageUrl(prodSnap);

                                        Object priceObj = prodSnap.get("price");
                                        if (priceObj instanceof Number) {
                                            item.currentSellingPrice = ((Number) priceObj).doubleValue();
                                        }
                                        Boolean active = prodSnap.getBoolean("isActive");
                                        item.productAvailability = active == null || Boolean.TRUE.equals(active);
                                    } else {
                                        item.productName = "Product #" + pid;
                                        item.productAvailability = false;
                                    }
                                    entities.add(item);
                                } catch (Exception e) {
                                    Log.w(TAG, "Failed to resolve product for wishlist: " + pid, e);
                                }
                            }
                        }

                        db.runInTransaction(() -> {
                            wishlistDao.deleteAllForUser(userId);
                            if (!entities.isEmpty()) {
                                wishlistDao.insertOrUpdateAll(entities);
                            }
                            CacheSyncStateEntity syncState = new CacheSyncStateEntity();
                            syncState.userId = userId;
                            syncState.datasetType = "WISHLIST";
                            syncState.lastSuccessfulSyncAt = now;
                            syncState.lastSyncedUpdatedAt = now;
                            cacheSyncDao.setSyncState(syncState);
                        });

                        if (callback != null) mainHandler.post(callback::onSuccess);
                    }))
                    .addOnFailureListener(e -> {
                        Log.e(TAG, "Wishlist sync failed", e);
                        if (callback != null) mainHandler.post(() -> callback.onFailure(e));
                    });
        });
    }

    public void removeFromWishlist(String userId, String productId, ActionCallback callback) {
        firestore.collection("users").document(userId)
                .collection("wishlist").document(productId)
                .delete()
                .addOnSuccessListener(aVoid -> executorService.execute(() -> {
                    wishlistDao.delete(userId, productId);
                    if (callback != null) mainHandler.post(callback::onSuccess);
                }))
                .addOnFailureListener(e -> {
                    if (callback != null) mainHandler.post(() -> callback.onFailure(e));
                });
    }

    // ==========================================
    // ORDERS CACHE & SYNC
    // ==========================================
    public LiveData<List<CachedOrderEntity>> getOngoingOrdersLiveData(String userId) {
        return orderCacheDao.getOngoingOrders(userId);
    }

    public LiveData<List<CachedOrderEntity>> getAllOrdersLiveData(String userId) {
        return orderCacheDao.getAllOrders(userId);
    }

    public void syncOrders(String userId, ActionCallback callback) {
        if (userId == null || userId.trim().isEmpty()) return;

        executorService.execute(() -> {
            firestore.collection("orders").whereEqualTo("userId", userId).get()
                    .addOnSuccessListener(querySnapshot -> executorService.execute(() -> {
                        List<CachedOrderEntity> orderEntities = new ArrayList<>();
                        List<CachedOrderItemEntity> itemEntities = new ArrayList<>();
                        long now = System.currentTimeMillis();

                        if (querySnapshot != null && !querySnapshot.isEmpty()) {
                            for (QueryDocumentSnapshot doc : querySnapshot) {
                                CachedOrderEntity order = new CachedOrderEntity();
                                order.userId = userId;
                                order.orderId = doc.getId();
                                order.orderStatus = doc.getString("orderStatus");
                                if (order.orderStatus == null) order.orderStatus = "PENDING";
                                order.paymentStatus = doc.getString("paymentStatus");
                                order.paymentMethod = doc.getString("paymentMethod");
                                order.deliveryType = doc.getString("deliveryType");
                                order.slot = doc.getString("slot");

                                Object totalObj = doc.get("grandTotalPaise");
                                if (totalObj instanceof Number) {
                                    order.grandTotalPaise = ((Number) totalObj).longValue();
                                } else {
                                    Object amountObj = doc.get("totalAmount");
                                    if (amountObj instanceof Number) {
                                        order.grandTotalPaise = Math.round(((Number) amountObj).doubleValue() * 100);
                                    }
                                }

                                Object createdObj = doc.get("createdAt");
                                if (createdObj instanceof Timestamp) {
                                    order.createdAt = ((Timestamp) createdObj).toDate().getTime();
                                } else {
                                    order.createdAt = now;
                                }

                                Object updatedObj = doc.get("updatedAt");
                                if (updatedObj instanceof Timestamp) {
                                    order.updatedAt = ((Timestamp) updatedObj).toDate().getTime();
                                } else {
                                    order.updatedAt = now;
                                }
                                order.lastSyncedAt = now;
                                order.isOngoing = ONGOING_STATUSES.contains(order.orderStatus.toUpperCase());

                                List<Map<String, Object>> rawItems = (List<Map<String, Object>>) doc.get("items");
                                if (rawItems != null && !rawItems.isEmpty()) {
                                    order.totalItems = rawItems.size();
                                    Map<String, Object> first = rawItems.get(0);
                                    order.firstProductName = getValidString(first, "productName", "name");
                                    order.firstProductImageUrl = getValidString(first, "imageUrl", "productImageUrl");
                                    JSONArray productNames = new JSONArray();
                                    JSONArray productImageUrls = new JSONArray();
                                    Map<String, DocumentSnapshot> productSnapshots = new HashMap<>();

                                    for (Map<String, Object> rawItem : rawItems) {
                                        CachedOrderItemEntity item = new CachedOrderItemEntity();
                                        item.userId = userId;
                                        item.orderId = order.orderId;
                                        item.productId = getValidString(rawItem, "productId", null);
                                        item.productName = getValidString(rawItem, "productName", "name");
                                        item.productImageUrl = getValidString(rawItem, "imageUrl", "productImageUrl");
                                        DocumentSnapshot productSnapshot = null;
                                        if (item.productId != null &&
                                                (!hasValidString(item.productName) || !hasValidString(item.productImageUrl))) {
                                            productSnapshot = productSnapshots.get(item.productId);
                                            if (productSnapshot == null) {
                                                try {
                                                    productSnapshot = Tasks.await(firestore.collection("products")
                                                            .document(item.productId).get());
                                                } catch (ExecutionException e) {
                                                    throw new RuntimeException(e);
                                                } catch (InterruptedException e) {
                                                    throw new RuntimeException(e);
                                                }
                                                productSnapshots.put(item.productId, productSnapshot);
                                            }
                                            if (productSnapshot.exists()) {
                                                if (!hasValidProductName(item.productName)) {
                                                    item.productName = getValidString(productSnapshot.getString("name"));
                                                    if (!hasValidProductName(item.productName)) {
                                                        item.productName = getValidString(productSnapshot.getString("productName"));
                                                    }
                                                }
                                                if (!hasValidString(item.productImageUrl)) {
                                                    item.productImageUrl = getProductImageUrl(productSnapshot);
                                                }
                                            }
                                        }
                                        if (!hasValidProductName(item.productName)) {
                                            item.productName = "Product name unavailable";
                                        }

                                        Object qObj = rawItem.get("quantity");
                                        item.quantity = qObj instanceof Number ? ((Number) qObj).intValue() : 1;

                                        Object unitObj = rawItem.get("unitPricePaise");
                                        item.unitPricePaise = unitObj instanceof Number ? ((Number) unitObj).longValue() : 0;

                                        Object lineObj = rawItem.get("lineTotalPaise");
                                        item.lineTotalPaise = lineObj instanceof Number ? ((Number) lineObj).longValue() : 0;
                                        productNames.put(item.productName);
                                        productImageUrls.put(item.productImageUrl);

                                        itemEntities.add(item);
                                    }
                                    order.firstProductName = getValidString(productNames.optString(0, null));
                                    order.firstProductImageUrl = getValidString(productImageUrls.optString(0, null));
                                    order.productNamesJson = productNames.toString();
                                    order.productImageUrlsJson = productImageUrls.toString();
                                }

                                orderEntities.add(order);
                            }
                        }

                        db.runInTransaction(() -> {
                            orderCacheDao.deleteAllOrdersForUser(userId);
                            orderCacheDao.deleteAllOrderItemsForUser(userId);
                            if (!orderEntities.isEmpty()) {
                                orderCacheDao.insertOrUpdateOrders(orderEntities);
                            }
                            if (!itemEntities.isEmpty()) {
                                orderCacheDao.insertOrUpdateOrderItems(itemEntities);
                            }
                            CacheSyncStateEntity syncState = new CacheSyncStateEntity();
                            syncState.userId = userId;
                            syncState.datasetType = "ORDERS";
                            syncState.lastSuccessfulSyncAt = now;
                            syncState.lastSyncedUpdatedAt = now;
                            cacheSyncDao.setSyncState(syncState);
                        });

                        if (callback != null) mainHandler.post(callback::onSuccess);
                    }))
                    .addOnFailureListener(e -> {
                        Log.e(TAG, "Orders sync failed", e);
                        if (callback != null) mainHandler.post(() -> callback.onFailure(e));
                    });
        });
    }

    // ==========================================
    // SUGGEST US / FEEDBACK SUBMISSION
    // ==========================================
    public void submitFeedback(String userId, String subject, String message, Uri imageUri,
                               ProgressCallback progressCallback, ActionCallback callback) {
        if (userId == null || userId.trim().isEmpty() || message == null || message.trim().isEmpty()) {
            mainHandler.post(() -> callback.onFailure(new IllegalArgumentException("Message is required.")));
            return;
        }

        String feedbackId = UUID.randomUUID().toString();

        if (imageUri != null) {
            String path = "users/" + userId + "/feedback/" + feedbackId + "/attachment.jpg";
            StorageReference ref = storage.getReference().child(path);
            ref.putFile(imageUri)
                    .addOnProgressListener(snapshot -> {
                        if (snapshot.getTotalByteCount() > 0 && progressCallback != null) {
                            int pct = (int) ((snapshot.getBytesTransferred() * 100) / snapshot.getTotalByteCount());
                            mainHandler.post(() -> progressCallback.onProgress(pct));
                        }
                    })
                    .addOnSuccessListener(taskSnapshot -> ref.getDownloadUrl().addOnSuccessListener(downloadUri -> {
                        saveFeedbackToFirestore(userId, feedbackId, subject, message, downloadUri.toString(), path, callback);
                    }).addOnFailureListener(e -> callback.onFailure(e)))
                    .addOnFailureListener(e -> callback.onFailure(e));
        } else {
            saveFeedbackToFirestore(userId, feedbackId, subject, message, null, null, callback);
        }
    }

    private void saveFeedbackToFirestore(String userId, String feedbackId, String subject, String message,
                                         String attachmentUrl, String attachmentPath, ActionCallback callback) {
        Map<String, Object> data = new HashMap<>();
        data.put("feedbackId", feedbackId);
        data.put("userId", userId);
        data.put("subject", subject != null ? subject.trim() : "General Suggestion");
        data.put("message", message.trim());
        data.put("attachmentUrl", attachmentUrl);
        data.put("attachmentPath", attachmentPath);
        data.put("status", "PENDING");
        data.put("createdAt", FieldValue.serverTimestamp());

        firestore.collection("feedback").document(feedbackId).set(data)
                .addOnSuccessListener(aVoid -> {
                    firestore.collection("users").document(userId)
                            .collection("feedback").document(feedbackId).set(data);
                    mainHandler.post(callback::onSuccess);
                })
                .addOnFailureListener(e -> mainHandler.post(() -> callback.onFailure(e)));
    }

    private String getValidString(Map<String, Object> map, String key1, String key2) {
        if (map == null) return null;
        Object val = map.get(key1);
        if (val == null && key2 != null) {
            val = map.get(key2);
        }
        if (val == null) return null;
        String str = String.valueOf(val).trim();
        if (str.isEmpty() || str.equalsIgnoreCase("null") || str.equalsIgnoreCase("product")) return null;
        return str;
    }

    private String getValidString(String value) {
        if (!hasValidString(value)) return null;
        return value.trim();
    }

    private boolean hasValidString(String value) {
        return value != null && !value.trim().isEmpty() && !value.trim().equalsIgnoreCase("null");
    }

    private boolean hasValidProductName(String value) {
        return hasValidString(value) && !value.trim().equalsIgnoreCase("product")
                && !value.trim().equalsIgnoreCase("product name unavailable");
    }

    private String getProductImageUrl(DocumentSnapshot snapshot) {
        String tUrl = getValidString(snapshot.getString("tUrl"));
        if (tUrl != null) return tUrl;

        Object urls = snapshot.get("imageUrls");
        if (urls instanceof List && !((List<?>) urls).isEmpty()) {
            Object first = ((List<?>) urls).get(0);
            if (first != null && hasValidString(String.valueOf(first))) {
                return String.valueOf(first).trim();
            }
        }
        String sUrl = getValidString(snapshot.getString("sUrl"));
        if (sUrl != null) return sUrl;

        return getValidString(snapshot.getString("imageUrl"));
    }

    // ==========================================
    // LOGOUT & CACHE ISOLATION
    // ==========================================
    public void clearUserCache(String userId) {
        if (userId == null) return;
        executorService.execute(() -> {
            wishlistDao.deleteAllForUser(userId);
            orderCacheDao.deleteAllOrdersForUser(userId);
            orderCacheDao.deleteAllOrderItemsForUser(userId);
            cacheSyncDao.deleteSyncStateForUser(userId);
        });
    }
}
