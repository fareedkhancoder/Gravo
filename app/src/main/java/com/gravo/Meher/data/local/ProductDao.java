package com.gravo.Meher.data.local;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import java.util.List;
import com.gravo.Meher.data.local.ProductEntity;

@Dao
public interface ProductDao {
    @Query("SELECT * FROM products WHERE productId = :productId LIMIT 1")
    LiveData<ProductEntity> observeProduct(String productId);

    @Query("SELECT * FROM products WHERE productId = :productId LIMIT 1")
    ProductEntity getProduct(String productId);

    @Query("SELECT * FROM products WHERE productId IN (:productIds)")
    List<ProductEntity> getProducts(List<String> productIds);

    @Query("SELECT * FROM products WHERE categoryId = :categoryId ORDER BY name")
    List<ProductEntity> getProductsByCategory(String categoryId);

    @Query("SELECT * FROM products ORDER BY lastAccessedAt DESC")
    List<ProductEntity> getAllProducts();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertProduct(ProductEntity product);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertProducts(List<ProductEntity> products);

    @Query("DELETE FROM products WHERE productId = :productId")
    void deleteProduct(String productId);

    @Query("DELETE FROM products WHERE (expiryDate > 0 AND expiryDate < :now) OR lastAccessedAt < :activeSince")
    int deleteExpiredProducts(long now, long activeSince);

    @Query("SELECT productId FROM products")
    List<String> getCachedProductIds();
}
