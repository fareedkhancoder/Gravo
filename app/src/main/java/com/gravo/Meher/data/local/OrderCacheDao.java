package com.gravo.Meher.data.local;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;
import com.gravo.Meher.data.local.CachedOrderEntity;
import com.gravo.Meher.data.local.CachedOrderItemEntity;

@Dao
public interface OrderCacheDao {

    @Query("SELECT * FROM cached_orders WHERE userId = :userId AND isOngoing = 1 ORDER BY createdAt DESC")
    LiveData<List<CachedOrderEntity>> getOngoingOrders(String userId);

    @Query("SELECT * FROM cached_orders WHERE userId = :userId ORDER BY createdAt DESC")
    LiveData<List<CachedOrderEntity>> getAllOrders(String userId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertOrUpdateOrders(List<CachedOrderEntity> orders);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertOrUpdateOrderItems(List<CachedOrderItemEntity> items);

    @Query("SELECT * FROM cached_order_items WHERE userId = :userId AND orderId = :orderId")
    List<CachedOrderItemEntity> getOrderItems(String userId, String orderId);

    @Query("DELETE FROM cached_orders WHERE userId = :userId")
    void deleteAllOrdersForUser(String userId);

    @Query("DELETE FROM cached_order_items WHERE userId = :userId")
    void deleteAllOrderItemsForUser(String userId);
}
