package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;
import androidx.room.TypeConverters;
import com.gravo.Meher.data.local.ProductConverters;

@Entity(tableName = "products")
@TypeConverters(ProductConverters.class)
@Keep
public class ProductEntity {
    public ProductEntity() {
    }

    @PrimaryKey
    @NonNull
    public String productId = "";
    public String name;
    public String description;
    public double price;
    public String brand;
    public int stockQuantity;
    public int maxBuyingLimit;
    public String availabilityStatus;
    public double discountPercent;
    public Double mrp;
    public Double averageRating;
    public Integer ratingCount;
    public Integer reviewCount;
    public String reviewMapJson;
    public String ratingMapJson;
    public String variantTitle;
    public String variantMapJson;
    public double costPrice;
    public String sellerId;
    public String categoryId;
    public String imageUrlsJson;
    public String tagsLowercaseJson;
    public boolean isNew;
    public boolean isActive = true;
    public int schemaVersion;
    public String specificationsJson;
    public long createdAt;
    public long updatedAt;
    public int clicks;
    public long cachedAt;
    public long expiresAt;
    public long serverUpdatedAt;
    public long lastAccessedAt;
    public long expiryDate;
}
