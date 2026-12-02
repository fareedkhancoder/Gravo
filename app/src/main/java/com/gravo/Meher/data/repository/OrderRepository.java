package com.gravo.Meher.data.repository;

import android.util.Log;

import androidx.lifecycle.MutableLiveData;

import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;
import com.gravo.Meher.models.Order;

import java.util.ArrayList;
import java.util.List;

public class OrderRepository {

    private final FirebaseFirestore db = FirebaseFirestore.getInstance();
    private static final String TAG = "OrderRepository";

    public ListenerRegistration listenOrders(String userId,
                                             MutableLiveData<List<Order>> ordersLiveData,
                                             MutableLiveData<String> errorLiveData) {
        if (userId == null || userId.trim().isEmpty()) {
            if (errorLiveData != null) errorLiveData.postValue("User ID is required.");
            return null;
        }
        return db.collection("orders")
                .whereEqualTo("userId", userId)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .addSnapshotListener((snapshot, error) -> {
                    if (error != null) {
                        Log.w(TAG, "Realtime order listener failed", error);
                        if (errorLiveData != null) {
                            errorLiveData.postValue("Failed to listen for orders: " + error.getMessage());
                        }
                        return;
                    }
                    List<Order> result = new ArrayList<>();
                    if (snapshot != null) {
                        for (QueryDocumentSnapshot document : snapshot) {
                            Order order = document.toObject(Order.class);
                            order.setOrderId(document.getId());
                            result.add(order);
                        }
                    }
                    ordersLiveData.postValue(result);
                });
    }

    public void getOrders(String userId, MutableLiveData<List<Order>> ordersLiveData, MutableLiveData<String> errorLiveData) {
        if (userId == null || userId.trim().isEmpty()) {
            if (errorLiveData != null) errorLiveData.postValue("User ID is required.");
            return;
        }

        db.collection("orders")
                .whereEqualTo("userId", userId)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .get()
                .addOnSuccessListener(querySnapshot -> {
                    List<Order> orderList = new ArrayList<>();
                    if (querySnapshot != null && !querySnapshot.isEmpty()) {
                        for (QueryDocumentSnapshot document : querySnapshot) {
                            Order order = document.toObject(Order.class);
                            order.setOrderId(document.getId());
                            orderList.add(order);
                        }
                    }
                    ordersLiveData.postValue(orderList);
                })
                .addOnFailureListener(e -> {
                    Log.e(TAG, "Error fetching orders from root collection", e);
                    if (errorLiveData != null) {
                        errorLiveData.postValue(e.getMessage());
                    }
                });
    }
}
