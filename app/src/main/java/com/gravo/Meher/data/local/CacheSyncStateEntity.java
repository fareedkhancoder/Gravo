package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.room.Entity;

@Entity(tableName = "cache_sync_state", primaryKeys = {"userId", "datasetType"})
@Keep
public class CacheSyncStateEntity {
    public CacheSyncStateEntity() {
    }


    @NonNull
    public String userId = "";

    @NonNull
    public String datasetType = ""; // "WISHLIST" or "ORDERS"

    public long lastSuccessfulSyncAt;
    public long lastSyncedUpdatedAt;
}
