package com.gravo.Meher.models;

import androidx.annotation.Keep;
@Keep
public class OrderDetails {
    public OrderDetails() {
        this.rawOrder = null;
        this.orderId = null;
        this.displayOrderId = null;
        this.rawStatus = null;
        this.displayStatus = null;
        this.statusColorHex = null;
        this.orderDateText = null;
        this.deliveryHeadline = null;
        this.estimatedDelivery = null;
        this.recipientName = null;
        this.deliveryAddressText = null;
        this.recipientPhone = null;
        this.itemsTotalFormatted = null;
        this.deliveryFeeFormatted = null;
        this.discountFormatted = null;
        this.orderTotalFormatted = null;
        this.paymentMethodStatus = null;
        this.lastUpdatedText = null;
        this.canCancel = false;
    }

    private final Order rawOrder;
    private final String orderId;
    private final String displayOrderId;
    private final String rawStatus;
    private final String displayStatus;
    private final String statusColorHex;
    private final String orderDateText;
    private final String deliveryHeadline;
    private final String estimatedDelivery;
    private final String recipientName;
    private final String deliveryAddressText;
    private final String recipientPhone;
    private final String itemsTotalFormatted;
    private final String deliveryFeeFormatted;
    private final String discountFormatted;
    private final String orderTotalFormatted;
    private final String paymentMethodStatus;
    private final String lastUpdatedText;
    private final boolean canCancel;

    public OrderDetails(Order rawOrder, String orderId, String displayOrderId, String rawStatus,
                        String displayStatus, String statusColorHex, String orderDateText,
                        String deliveryHeadline, String estimatedDelivery, String recipientName,
                        String deliveryAddressText, String recipientPhone, String itemsTotalFormatted,
                        String deliveryFeeFormatted, String discountFormatted, String orderTotalFormatted,
                        String paymentMethodStatus, String lastUpdatedText, boolean canCancel) {
        this.rawOrder = rawOrder;
        this.orderId = orderId;
        this.displayOrderId = displayOrderId;
        this.rawStatus = rawStatus;
        this.displayStatus = displayStatus;
        this.statusColorHex = statusColorHex;
        this.orderDateText = orderDateText;
        this.deliveryHeadline = deliveryHeadline;
        this.estimatedDelivery = estimatedDelivery;
        this.recipientName = recipientName;
        this.deliveryAddressText = deliveryAddressText;
        this.recipientPhone = recipientPhone;
        this.itemsTotalFormatted = itemsTotalFormatted;
        this.deliveryFeeFormatted = deliveryFeeFormatted;
        this.discountFormatted = discountFormatted;
        this.orderTotalFormatted = orderTotalFormatted;
        this.paymentMethodStatus = paymentMethodStatus;
        this.lastUpdatedText = lastUpdatedText;
        this.canCancel = canCancel;
    }

    public Order getRawOrder() { return rawOrder; }
    public String getOrderId() { return orderId; }
    public String getDisplayOrderId() { return displayOrderId; }
    public String getRawStatus() { return rawStatus; }
    public String getDisplayStatus() { return displayStatus; }
    public String getStatusColorHex() { return statusColorHex; }
    public String getOrderDateText() { return orderDateText; }
    public String getDeliveryHeadline() { return deliveryHeadline; }
    public String getEstimatedDelivery() { return estimatedDelivery; }
    public String getRecipientName() { return recipientName; }
    public String getDeliveryAddressText() { return deliveryAddressText; }
    public String getRecipientPhone() { return recipientPhone; }
    public String getItemsTotalFormatted() { return itemsTotalFormatted; }
    public String getDeliveryFeeFormatted() { return deliveryFeeFormatted; }
    public String getDiscountFormatted() { return discountFormatted; }
    public String getOrderTotalFormatted() { return orderTotalFormatted; }
    public String getPaymentMethodStatus() { return paymentMethodStatus; }
    public String getLastUpdatedText() { return lastUpdatedText; }
    public boolean canCancel() { return canCancel; }
}
