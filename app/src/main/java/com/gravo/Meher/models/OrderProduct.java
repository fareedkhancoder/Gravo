package com.gravo.Meher.models;

import androidx.annotation.Keep;
@Keep
public class OrderProduct {
    public OrderProduct() {
        this.productId = null;
        this.variant = null;
        this.quantity = 0;
        this.unitPrice = 0.0;
        this.lineTotal = 0.0;
    }

    private final String productId;
    private String name;
    private String imageUrl;
    private final String variant;
    private final int quantity;
    private final double unitPrice;
    private final double lineTotal;

    public OrderProduct(String productId, String name, String imageUrl, String variant,
                        int quantity, double unitPrice, double lineTotal) {
        this.productId = productId;
        this.name = name;
        this.imageUrl = imageUrl;
        this.variant = variant;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.lineTotal = lineTotal;
    }

    public String getProductId() { return productId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
    public String getVariant() { return variant; }
    public int getQuantity() { return quantity; }
    public double getUnitPrice() { return unitPrice; }
    public double getLineTotal() { return lineTotal; }
}
