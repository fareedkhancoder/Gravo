package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "trending_products")
@Keep
public class TrendingProductEntity {
    public TrendingProductEntity() {
    }


    @PrimaryKey
    @NonNull
    public String productId = "";

    public int clicks;

    public TrendingProductEntity(@NonNull String productId, int clicks) {
        this.productId = productId;
        this.clicks = clicks;
    }
}