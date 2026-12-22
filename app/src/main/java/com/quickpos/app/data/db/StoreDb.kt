package com.quickpos.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        Product::class,
        Category::class,
        Cart::class,
        Sale::class,
        Line::class,
        Pending::class,
        Prefs::class,
        Scanned::class,
        QuickItem::class,
        ManualItem::class,
        BarcodeCache::class,
        SyncTombstone::class
    ],
    version = 1,
    exportSchema = true
)
abstract class StoreDb : RoomDatabase() {
    abstract fun dao(): StoreDao

    companion object {
        @Volatile
        private var instance: StoreDb? = null

        fun open(context: Context): StoreDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                StoreDb::class.java,
                "pos.db"
            ).build().also { instance = it }
        }
    }
}
