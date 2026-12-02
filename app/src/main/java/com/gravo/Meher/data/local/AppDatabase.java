package com.gravo.Meher.data.local;

import android.content.Context;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.TypeConverters;
import com.gravo.Meher.data.local.AddressEntity;
import com.gravo.Meher.data.local.CacheSyncStateEntity;
import com.gravo.Meher.data.local.CachedOrderEntity;
import com.gravo.Meher.data.local.CachedOrderItemEntity;
import com.gravo.Meher.data.local.CachedWishlistItemEntity;
import com.gravo.Meher.data.local.CategoryEntity;
import com.gravo.Meher.data.local.LocalClickEvent;
import com.gravo.Meher.data.local.ProductClickCount;
import com.gravo.Meher.data.local.ProductEntity;
import com.gravo.Meher.data.local.TimeSpendEntity;
import com.gravo.Meher.data.local.TrendingProductEntity;
import com.gravo.Meher.data.local.UserLifetimeStatsEntity;

@Database(
        entities = {
                ProductEntity.class,
                AddressEntity.class,
                ProductClickCount.class,
                LocalClickEvent.class,
                TimeSpendEntity.class,
                TrendingProductEntity.class,
                CategoryEntity.class,
                CachedWishlistItemEntity.class,
                CachedOrderEntity.class,
                CachedOrderItemEntity.class,
                CacheSyncStateEntity.class,
                UserLifetimeStatsEntity.class
        },
        version = 9,
        exportSchema = false
)
@TypeConverters({ProductConverters.class})
public abstract class AppDatabase extends RoomDatabase {

    private static volatile AppDatabase INSTANCE;

    // DAOs
    public abstract ProductDao productDao();
    public abstract AddressDao addressDao();
    public abstract ClickDao clickDao();
    public abstract TimeSpendDao timeSpendDao();
    public abstract TrendingDao trendingDao();
    public abstract CategoryDao categoryDao();
    public abstract WishlistDao wishlistDao();
    public abstract OrderCacheDao orderCacheDao();
    public abstract CacheSyncDao cacheSyncDao();
    public abstract UserLifetimeStatsDao userLifetimeStatsDao();

    public static AppDatabase getInstance(Context context) {
        if (INSTANCE == null) {
            synchronized (AppDatabase.class) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(
                                    context.getApplicationContext(),
                                    AppDatabase.class,
                                    "gravo.db"
                            )
                            .fallbackToDestructiveMigration()
                            .build();
                }
            }
        }
        return INSTANCE;
    }
}
