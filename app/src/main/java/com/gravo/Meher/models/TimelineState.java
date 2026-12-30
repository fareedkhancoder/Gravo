package com.gravo.Meher.models;

import androidx.annotation.Keep;
@Keep
public class TimelineState {
    public TimelineState() {
        this.stage = 0;
        this.visible = false;
        this.timelineSubtitle = null;
        this.placedTime = null;
        this.confirmedTime = null;
        this.packedTime = null;
        this.assignedTime = null;
        this.pickedUpTime = null;
        this.outForDeliveryTime = null;
        this.deliveredTime = null;
    }

    private final int stage;
    private final boolean visible;
    private final String timelineSubtitle;
    private final String placedTime;
    private final String confirmedTime;
    private final String packedTime;
    private final String assignedTime;
    private final String pickedUpTime;
    private final String outForDeliveryTime;
    private final String deliveredTime;

    public TimelineState(int stage, boolean visible, String timelineSubtitle,
                         String placedTime, String confirmedTime, String packedTime,
                         String assignedTime, String pickedUpTime,
                         String outForDeliveryTime, String deliveredTime) {
        this.stage = stage;
        this.visible = visible;
        this.timelineSubtitle = timelineSubtitle;
        this.placedTime = placedTime;
        this.confirmedTime = confirmedTime;
        this.packedTime = packedTime;
        this.assignedTime = assignedTime;
        this.pickedUpTime = pickedUpTime;
        this.outForDeliveryTime = outForDeliveryTime;
        this.deliveredTime = deliveredTime;
    }

    public int getStage() { return stage; }
    public boolean isVisible() { return visible; }
    public String getTimelineSubtitle() { return timelineSubtitle; }
    public String getPlacedTime() { return placedTime; }
    public String getConfirmedTime() { return confirmedTime; }
    public String getPackedTime() { return packedTime; }
    public String getAssignedTime() { return assignedTime; }
    public String getPickedUpTime() { return pickedUpTime; }
    public String getOutForDeliveryTime() { return outForDeliveryTime; }
    public String getDeliveredTime() { return deliveredTime; }
}
