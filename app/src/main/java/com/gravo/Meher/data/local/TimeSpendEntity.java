package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "time_spends")
@Keep
public class TimeSpendEntity {
    public TimeSpendEntity() {
    }

    @PrimaryKey(autoGenerate = true)
    public long id;
    public String productId;
    public long timeSpentMs;
    public long timestamp;

    public TimeSpendEntity(String productId, long timeSpentMs, long timestamp) {
        this.productId = productId;
        this.timeSpentMs = timeSpentMs;
        this.timestamp = timestamp;
    }
}