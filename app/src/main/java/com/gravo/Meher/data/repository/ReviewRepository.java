package com.gravo.Meher.data.repository;

import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.google.android.gms.tasks.OnCompleteListener;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.functions.HttpsCallableResult;
import com.gravo.Meher.models.Order;
import com.gravo.Meher.models.ReviewItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.gravo.Meher.models.Product;

public class ReviewRepository {
    public interface LoadCallback {
        void onSuccess(List<ReviewItem> items);
        void onError(String message);
    }
    public interface SubmitCallback {
        void onSuccess();
        void onError(String message);
    }

    private final FirebaseFirestore firestore = FirebaseFirestore.getInstance();
    private final FirebaseFunctions functions = FirebaseFunctions.getInstance();

    public void load(String orderId, LoadCallback callback) {
        String uid = FirebaseAuth.getInstance().getCurrentUser() == null
                ? null : FirebaseAuth.getInstance().getCurrentUser().getUid();
        if (TextUtils.isEmpty(uid) || TextUtils.isEmpty(orderId)) {
            callback.onError("Please sign in to review this order.");
            return;
        }
        firestore.collection("orders").document(orderId).get()
                .addOnSuccessListener(orderSnapshot -> {
                    if (!orderSnapshot.exists()) {
                        callback.onError("Order not found.");
                        return;
                    }
                    Order order = orderSnapshot.toObject(Order.class);
                    if (order == null || !"DELIVERED".equalsIgnoreCase(order.getOrderStatus())) {
                        callback.onError("Reviews are available after delivery.");
                        return;
                    }
                    if (order.getUserId() != null && !uid.equals(order.getUserId())) {
                        callback.onError("You are not authorized to review this order.");
                        return;
                    }
                    firestore.collection("orders").document(orderId).collection("reviews").get()
                            .addOnSuccessListener(reviewSnapshot -> {
                                Map<String, DocumentSnapshot> submitted = new HashMap<>();
                                reviewSnapshot.getDocuments().forEach(doc ->
                                        submitted.put(doc.getId(), doc));
                                List<ReviewItem> items = new ArrayList<>();
                                if (order.getItems() != null) {
                                    for (Map<String, Object> raw : order.getItems()) {
                                        String productId = string(raw, "productId", "id");
                                        if (TextUtils.isEmpty(productId)) continue;
                                        ReviewItem item = new ReviewItem(productId,
                                                stringOr(raw, "productName", "name", "Product"),
                                                string(raw, "imageUrl", "image", "thumbnailUrl"),
                                                stringOr(raw, "variantTitle", "variant", ""));
                                        DocumentSnapshot review = submitted.get(productId);
                                        if (review != null && review.exists()) {
                                            item.setRating(number(review.get("rating")));
                                            item.setText(review.getString("text"));
                                            item.setSubmitted(true);
                                        }
                                        items.add(item);
                                    }
                                }
                                callback.onSuccess(items);
                            })
                            .addOnFailureListener(error -> callback.onError("Could not load review status."));
                })
                .addOnFailureListener(error -> callback.onError("Could not load this order."));
    }

    public void submit(String orderId, ReviewItem item, SubmitCallback callback) {
        Map<String, Object> data = new HashMap<>();
        data.put("orderId", orderId);
        data.put("productId", item.getProductId());
        data.put("rating", item.getRating());
        data.put("text", item.getText().trim());
        functions.getHttpsCallable("submitProductReview").call(data)
                .addOnCompleteListener(new OnCompleteListener<HttpsCallableResult>() {
                    @Override
                    public void onComplete(@NonNull com.google.android.gms.tasks.Task<HttpsCallableResult> task) {
                        if (task.isSuccessful()) callback.onSuccess();
                        else callback.onError(task.getException() == null
                                ? "Review could not be saved." : "Review could not be saved.");
                    }
                });
    }

    private static String string(Map<String, Object> map, String... keys) {
        for (String key : keys) if (map.get(key) != null) return String.valueOf(map.get(key));
        return "";
    }
    private static String stringOr(Map<String, Object> map, String key, String fallbackKey, String fallback) {
        String value = string(map, key, fallbackKey);
        return TextUtils.isEmpty(value) ? fallback : value;
    }
    private static int number(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }
}
