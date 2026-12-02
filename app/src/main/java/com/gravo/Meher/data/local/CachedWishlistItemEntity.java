package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.room.Entity;

@Entity(tableName = "cached_wishlist", primaryKeys = {"userId", "productId"})
@Keep
public class CachedWishlistItemEntity {
    public CachedWishlistItemEntity() {
    }


    @NonNull
    public String userId = "";

    @NonNull
    public String productId = "";

    public String productName;
    public String productBrand;
    public String productImageUrl;
    public double currentSellingPrice;
    public boolean productAvailability;
    public long addedAt;
    public long updatedAt;
    public long lastSyncedAt;
}
