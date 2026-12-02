package com.gravo.Meher.data.local;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "categories")
@Keep
public class CategoryEntity {
    public CategoryEntity() {
    }

    @NonNull
    @PrimaryKey
    public String categoryId;
    public String name;
    public String imageUrl;
    public long cachedAt;
}