package com.gravo.Meher.data.local;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import java.util.List;
import com.gravo.Meher.data.local.CategoryEntity;

@Dao
public interface CategoryDao {
    @Query("SELECT * FROM categories")
    List<CategoryEntity> getAllCategories();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertCategories(List<CategoryEntity> categories);
}