package com.gravo.Meher.data.local;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import com.gravo.Meher.data.local.CacheSyncStateEntity;

@Dao
public interface CacheSyncDao {

    @Query("SELECT * FROM cache_sync_state WHERE userId = :userId AND datasetType = :datasetType")
    CacheSyncStateEntity getSyncState(String userId, String datasetType);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void setSyncState(CacheSyncStateEntity state);

    @Query("DELETE FROM cache_sync_state WHERE userId = :userId")
    void deleteSyncStateForUser(String userId);
}
