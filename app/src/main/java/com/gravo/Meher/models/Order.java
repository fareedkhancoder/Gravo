package com.gravo.Meher.models;

import androidx.annotation.Keep;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.Exclude;

import java.util.List;
import java.util.Map;

// This class represents an 'orders' document in Firestore
@Keep
public class Order {

    @Exclude
    private String orderId; // To store the document ID

    private String userId;
    private String orderStatus;
    private double totalAmount;
    private Timestamp orderDate;
    private String paymentMethod; // To store how the user paid
    private String paymentStatus;
    private String refundId;
    private String deliveryType;
    private String slot;
    private Timestamp createdAt;
    private Timestamp updatedAt;
    private Map<String, Boolean> reviewSummary;
    private Address shippingAddress; // To store the delivery address object
    private List<Map<String, Object>> items; // To store the list of purchased items

    public Order() {
        // Required for Firestore
    }

    // --- Getters ---
    public String getOrderId() {
        return orderId;
    }

    public String getUserId() {
        return userId;
    }

    public String getOrderStatus() {
        return orderStatus;
    }

    public double getTotalAmount() {
        return totalAmount;
    }

    public Timestamp getOrderDate() {
        return orderDate;
    }

    public String getPaymentMethod() {
        return paymentMethod;
    }

    public String getPaymentStatus() {
        return paymentStatus;
    }

    public String getRefundId() {
        return refundId;
    }

    public String getDeliveryType() {
        return deliveryType;
    }

    public String getSlot() {
        return slot;
    }

    public Timestamp getCreatedAt() {
        return createdAt;
    }

    public Timestamp getUpdatedAt() {
        return updatedAt;
    }

    public Map<String, Boolean> getReviewSummary() {
        return reviewSummary;
    }

    public Address getShippingAddress() {
        return shippingAddress;
    }

    public List<Map<String, Object>> getItems() {
        return items;
    }


    // --- Setters ---
    public void setOrderId(String orderId) {
        this.orderId = orderId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public void setOrderStatus(String orderStatus) {
        this.orderStatus = orderStatus;
    }

    public void setTotalAmount(double totalAmount) {
        this.totalAmount = totalAmount;
    }

    public void setOrderDate(Timestamp orderDate) {
        this.orderDate = orderDate;
    }

    public void setPaymentMethod(String paymentMethod) {
        this.paymentMethod = paymentMethod;
    }

    public void setPaymentStatus(String paymentStatus) {
        this.paymentStatus = paymentStatus;
    }

    public void setRefundId(String refundId) {
        this.refundId = refundId;
    }

    public void setDeliveryType(String deliveryType) {
        this.deliveryType = deliveryType;
    }

    public void setSlot(String slot) {
        this.slot = slot;
    }

    public void setCreatedAt(Timestamp createdAt) {
        this.createdAt = createdAt;
    }

    public void setUpdatedAt(Timestamp updatedAt) {
        this.updatedAt = updatedAt;
    }

    public void setReviewSummary(Map<String, Boolean> reviewSummary) {
        this.reviewSummary = reviewSummary;
    }

    public void setShippingAddress(Address shippingAddress) {
        this.shippingAddress = shippingAddress;
    }

    public void setItems(List<Map<String, Object>> items) {
        this.items = items;
    }
}
