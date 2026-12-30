package com.gravo.Meher.models;

import androidx.annotation.Keep;

@Keep
public class DeliveryPartnerInfo {
    private final String name;
    private final String phoneNumber;
    private final String riderId;
    private final String zoneId;
    private final String assignmentStatus;

    public DeliveryPartnerInfo(String name, String phoneNumber, String riderId,
                               String zoneId, String assignmentStatus) {
        this.name = name;
        this.phoneNumber = phoneNumber;
        this.riderId = riderId;
        this.zoneId = zoneId;
        this.assignmentStatus = assignmentStatus;
    }

    public String getName() { return name; }
    public String getPhoneNumber() { return phoneNumber; }
    public String getRiderId() { return riderId; }
    public String getZoneId() { return zoneId; }
    public String getAssignmentStatus() { return assignmentStatus; }
}
