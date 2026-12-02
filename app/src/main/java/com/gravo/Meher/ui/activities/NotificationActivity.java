package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.RecyclerView;

import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.WriteBatch;

import java.util.Date;
import java.util.ArrayList;
import java.util.List;
import com.gravo.Meher.ui.adapters.NotificationAdapter;
import com.gravo.Meher.models.NotificationItem;

public class NotificationActivity extends AppCompatActivity {
    private static final String TAG = "NotificationActivity";
    private static final long NOTIFICATION_RETENTION_MS = 7L * 24L * 60L * 60L * 1000L;

    private ListenerRegistration notificationListener;
    private FirebaseFirestore firestore;
    private NotificationAdapter notificationAdapter;
    private final List<NotificationItem> notificationItems = new ArrayList<>();
    private View emptyState;
    private RecyclerView notificationsRecyclerView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_notification);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        Toolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        notificationsRecyclerView = findViewById(R.id.rvNotifications);
        emptyState = findViewById(R.id.emptyStateContainer);
        notificationAdapter = new NotificationAdapter(notificationItems);
        notificationsRecyclerView.setAdapter(notificationAdapter);

        firestore = FirebaseFirestore.getInstance();
        attachNotificationListener();
    }

    private void attachNotificationListener() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) {
            Log.w(TAG, "Cannot attach notification listener without a signed-in user.");
            return;
        }

        String notificationPath = "users/" + user.getUid() + "/notification";
        Query notifications = firestore.collection(notificationPath);
        deleteExpiredNotifications(notifications, () -> {
            if (isFinishing() || isDestroyed()) return;
            deleteDeliveredNotifications(user.getUid(), notifications, () -> {
                if (isFinishing() || isDestroyed()) return;
                notificationListener = notifications.addSnapshotListener((snapshot, error) -> {
                    if (error != null) {
                        Log.w(TAG, "Notification listener failed", error);
                        return;
                    }
                    if (snapshot == null) return;
                    notificationItems.clear();
                    for (DocumentSnapshot document : snapshot.getDocuments()) {
                        Timestamp timestamp = document.getTimestamp("timestamp");
                        if (timestamp == null) continue;
                        notificationItems.add(NotificationItem.fromDocument(
                                document.getString("orderId"),
                                document.getString("otp"),
                                document.getString("status"),
                                timestamp));
                    }
                    notificationAdapter.notifyDataSetChanged();
                    boolean hasNotifications = !notificationItems.isEmpty();
                    notificationsRecyclerView.setVisibility(hasNotifications ? View.VISIBLE : View.GONE);
                    emptyState.setVisibility(hasNotifications ? View.GONE : View.VISIBLE);
                });
            });
        });
    }

    private void deleteDeliveredNotifications(String userId, Query notificationsQuery, Runnable onComplete) {
        firestore.collection("orders").whereEqualTo("userId", userId)
                .get()
                .addOnSuccessListener(orderSnapshot -> {
                    List<String> deliveredOrderIds = new ArrayList<>();
                    if (orderSnapshot != null) {
                        for (DocumentSnapshot doc : orderSnapshot.getDocuments()) {
                            String status = doc.getString("orderStatus");
                            if (status == null) {
                                status = doc.getString("status");
                            }
                            if (status != null) {
                                String trimmed = status.trim().toUpperCase(java.util.Locale.ROOT);
                                if ("DELIVERED".equals(trimmed) || "COMPLETED".equals(trimmed)) {
                                    deliveredOrderIds.add(doc.getId());
                                    String orderIdField = doc.getString("orderId");
                                    if (orderIdField != null && !orderIdField.isEmpty()) {
                                        deliveredOrderIds.add(orderIdField);
                                    }
                                }
                            }
                        }
                    }

                    notificationsQuery.get()
                            .addOnSuccessListener(notificationSnapshot -> {
                                List<DocumentSnapshot> toDelete = new ArrayList<>();
                                if (notificationSnapshot != null) {
                                    for (DocumentSnapshot notifDoc : notificationSnapshot.getDocuments()) {
                                        String notifOrderId = notifDoc.getString("orderId");
                                        String notifStatus = notifDoc.getString("status");

                                        boolean isDeliveredStatus = notifStatus != null &&
                                                (notifStatus.toUpperCase(java.util.Locale.ROOT).contains("DELIVERED") ||
                                                 notifStatus.toUpperCase(java.util.Locale.ROOT).contains("COMPLETED"));

                                        boolean isDeliveredOrderId = notifOrderId != null &&
                                                deliveredOrderIds.contains(notifOrderId);

                                        if (isDeliveredStatus || isDeliveredOrderId) {
                                            toDelete.add(notifDoc);
                                        }
                                    }
                                }

                                if (toDelete.isEmpty()) {
                                    onComplete.run();
                                } else {
                                    deleteDocumentsInBatches(toDelete, 0, onComplete);
                                }
                            })
                            .addOnFailureListener(error -> {
                                Log.w(TAG, "Failed to fetch notifications for delivered check.", error);
                                onComplete.run();
                            });
                })
                .addOnFailureListener(error -> {
                    Log.w(TAG, "Failed to fetch orders for delivered notification cleanup.", error);
                    notificationsQuery.get()
                            .addOnSuccessListener(notificationSnapshot -> {
                                List<DocumentSnapshot> toDelete = new ArrayList<>();
                                if (notificationSnapshot != null) {
                                    for (DocumentSnapshot notifDoc : notificationSnapshot.getDocuments()) {
                                        String notifStatus = notifDoc.getString("status");
                                        if (notifStatus != null &&
                                                (notifStatus.toUpperCase(java.util.Locale.ROOT).contains("DELIVERED") ||
                                                 notifStatus.toUpperCase(java.util.Locale.ROOT).contains("COMPLETED"))) {
                                            toDelete.add(notifDoc);
                                        }
                                    }
                                }
                                if (toDelete.isEmpty()) {
                                    onComplete.run();
                                } else {
                                    deleteDocumentsInBatches(toDelete, 0, onComplete);
                                }
                            })
                            .addOnFailureListener(e -> {
                                Log.w(TAG, "Failed to clean notifications by status.", e);
                                onComplete.run();
                            });
                });
    }

    private void deleteExpiredNotifications(Query notifications, Runnable onComplete) {
        Date cutoff = new Date(System.currentTimeMillis() - NOTIFICATION_RETENTION_MS);
        notifications.whereLessThan("timestamp", new Timestamp(cutoff))
                .get()
                .addOnSuccessListener(snapshot -> {
                    deleteDocumentsInBatches(snapshot.getDocuments(), 0, onComplete);
                })
                .addOnFailureListener(error -> {
                    Log.w(TAG, "Failed to clean expired notifications.", error);
                    onComplete.run();
                });
    }

    private void deleteDocumentsInBatches(List<DocumentSnapshot> documents,
                                           int startIndex,
                                           Runnable onComplete) {
        if (startIndex >= documents.size()) {
            onComplete.run();
            return;
        }

        int endIndex = Math.min(startIndex + 500, documents.size());
        WriteBatch batch = firestore.batch();
        for (int index = startIndex; index < endIndex; index++) {
            batch.delete(documents.get(index).getReference());
        }
        batch.commit()
                .addOnSuccessListener(ignored ->
                        deleteDocumentsInBatches(documents, endIndex, onComplete))
                .addOnFailureListener(error -> {
                    Log.w(TAG, "Failed to delete expired notifications.", error);
                    onComplete.run();
                });
    }

    @Override
    protected void onDestroy() {
        if (notificationListener != null) {
            notificationListener.remove();
            notificationListener = null;
        }
        super.onDestroy();
    }
}