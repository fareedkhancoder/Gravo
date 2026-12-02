package com.gravo.Meher.models;

import androidx.annotation.Keep;
@Keep
public class ProductTimeSpendSum {
    public ProductTimeSpendSum() {
    }

    public String productId;
    public long totalTimeSpentMs;
    public long lastViewedAt;
}