package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.room.Entity;

@Entity(tableName = "cached_orders", primaryKeys = {"userId", "orderId"})
@Keep
public class CachedOrderEntity {
    public CachedOrderEntity() {
    }


    @NonNull
    public String userId = "";

    @NonNull
    public String orderId = "";

    public String orderStatus;
    public String paymentStatus;
    public String paymentMethod;
    public String deliveryType;
    public String slot;
    public long grandTotalPaise;
    public int totalItems;
    public String firstProductName;
    public String firstProductImageUrl;
    public String productNamesJson;
    public String productImageUrlsJson;
    public long createdAt;
    public long updatedAt;
    public long lastSyncedAt;
    public boolean isOngoing;
}
