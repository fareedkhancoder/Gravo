package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.room.Entity;

@Entity(tableName = "user_lifetime_stats", primaryKeys = {"userId"})
@Keep
public class UserLifetimeStatsEntity {
    public UserLifetimeStatsEntity() {
    }


    @NonNull
    public String userId = "";

    public long lifetimeSpendingPaise;
    public long lifetimeOrderCount;
    public long updatedAt;
}
