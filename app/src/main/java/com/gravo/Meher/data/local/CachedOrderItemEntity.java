package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.room.Entity;

@Entity(tableName = "cached_order_items", primaryKeys = {"userId", "orderId", "productId"})
@Keep
public class CachedOrderItemEntity {
    public CachedOrderItemEntity() {
    }


    @NonNull
    public String userId = "";

    @NonNull
    public String orderId = "";

    @NonNull
    public String productId = "";

    public String productName;
    public String productImageUrl;
    public int quantity;
    public long unitPricePaise;
    public long lineTotalPaise;
}
