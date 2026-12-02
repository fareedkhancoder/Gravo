package com.gravo.Meher.models;

import androidx.annotation.Keep;
@Keep
public class ReviewItem {
    public ReviewItem() {
        this.productId = null;
        this.name = null;
        this.imageUrl = null;
        this.variant = null;
    }

    private final String productId;
    private final String name;
    private final String imageUrl;
    private final String variant;
    private int rating;
    private String text;
    private boolean submitted;
    private boolean saving;

    public ReviewItem(String productId, String name, String imageUrl, String variant) {
        this.productId = productId;
        this.name = name;
        this.imageUrl = imageUrl;
        this.variant = variant;
    }

    public String getProductId() { return productId; }
    public String getName() { return name; }
    public String getImageUrl() { return imageUrl; }
    public String getVariant() { return variant; }
    public int getRating() { return rating; }
    public void setRating(int rating) { this.rating = rating; }
    public String getText() { return text == null ? "" : text; }
    public void setText(String text) { this.text = text; }
    public boolean isSubmitted() { return submitted; }
    public void setSubmitted(boolean submitted) { this.submitted = submitted; }
    public boolean isSaving() { return saving; }
    public void setSaving(boolean saving) { this.saving = saving; }
}
