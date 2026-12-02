package com.gravo.Meher.data.local;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;
import com.gravo.Meher.data.local.CachedWishlistItemEntity;

@Dao
public interface WishlistDao {

    @Query("SELECT * FROM cached_wishlist WHERE userId = :userId ORDER BY addedAt DESC")
    LiveData<List<CachedWishlistItemEntity>> getWishlist(String userId);

    @Query("SELECT * FROM cached_wishlist WHERE userId = :userId ORDER BY addedAt DESC")
    List<CachedWishlistItemEntity> getWishlistSync(String userId);

    @Query("SELECT * FROM cached_wishlist WHERE userId = :userId ORDER BY addedAt DESC LIMIT :limit OFFSET :offset")
    List<CachedWishlistItemEntity> getWishlistPage(String userId, int limit, int offset);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertOrUpdateAll(List<CachedWishlistItemEntity> items);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertOrUpdate(CachedWishlistItemEntity item);

    @Query("DELETE FROM cached_wishlist WHERE userId = :userId AND productId = :productId")
    void delete(String userId, String productId);

    @Query("DELETE FROM cached_wishlist WHERE userId = :userId")
    void deleteAllForUser(String userId);
}
