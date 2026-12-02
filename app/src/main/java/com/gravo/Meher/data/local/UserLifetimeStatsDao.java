package com.gravo.Meher.data.local;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import com.gravo.Meher.data.local.UserLifetimeStatsEntity;

@Dao
public interface UserLifetimeStatsDao {

    @Query("SELECT * FROM user_lifetime_stats WHERE userId = :userId LIMIT 1")
    LiveData<UserLifetimeStatsEntity> observe(String userId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insert(UserLifetimeStatsEntity stats);

    @Query("DELETE FROM user_lifetime_stats WHERE userId = :userId")
    void delete(String userId);
}
