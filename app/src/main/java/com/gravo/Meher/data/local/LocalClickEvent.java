package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "local_click_events")
@Keep
public class LocalClickEvent {
    @PrimaryKey(autoGenerate = true)
    public long id;
    public String productId;
    public long timestamp;

    public LocalClickEvent() {
    }

    public LocalClickEvent(String productId, long timestamp) {
        this.productId = productId;
        this.timestamp = timestamp;
    }
}