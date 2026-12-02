package com.gravo.Meher.models;

import androidx.annotation.Keep;
import com.google.firebase.Timestamp;

@Keep
public class NotificationItem {
    public NotificationItem() {
        this.orderId = null;
        this.otp = null;
        this.status = null;
        this.timestamp = null;
    }

    private final String orderId;
    private final String otp;
    private final String status;
    private final Timestamp timestamp;

    private NotificationItem(String orderId, String otp, String status, Timestamp timestamp) {
        this.orderId = orderId;
        this.otp = otp;
        this.status = status;
        this.timestamp = timestamp;
    }

    public static NotificationItem fromDocument(String orderId, String otp, String status,
                                                 Timestamp timestamp) {
        return new NotificationItem(orderId, otp, status, timestamp);
    }

    public boolean isOtp() {
        return otp != null && !otp.trim().isEmpty();
    }

    public String getOrderId() {
        return orderId;
    }

    public String getOtp() {
        return otp;
    }

    public String getStatus() {
        return status;
    }

    public Timestamp getTimestamp() {
        return timestamp;
    }
}
