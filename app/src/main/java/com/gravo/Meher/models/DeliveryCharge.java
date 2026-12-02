package com.gravo.Meher.models;

import androidx.annotation.Keep;
import java.io.Serializable;

@Keep
public class DeliveryCharge implements Serializable {
    public DeliveryCharge() {
        this.pincode = null;
        this.serviceable = false;
        this.instantCharge = null;
        this.normalCharge = null;
    }

    private final String pincode;
    private final boolean serviceable;
    private final Double instantCharge;
    private final Double normalCharge;

    public DeliveryCharge(String pincode, boolean serviceable, Double instantCharge, Double normalCharge) {
        this.pincode = pincode;
        this.serviceable = serviceable;
        this.instantCharge = instantCharge;
        this.normalCharge = normalCharge;
    }

    public String getPincode() {
        return pincode;
    }

    public boolean isServiceable() {
        return serviceable;
    }

    public Double getInstantCharge() {
        return instantCharge;
    }

    public Double getNormalCharge() {
        return normalCharge;
    }

    public boolean hasChargeFor(boolean instantDelivery) {
        return (instantDelivery ? instantCharge : normalCharge) != null;
    }
}
