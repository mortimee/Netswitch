package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [AppRuleEntity::class, TrafficEventEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class NetSwitchDatabase : RoomDatabase() {
    abstract fun appRuleDao(): AppRuleDao
    abstract fun trafficEventDao(): TrafficEventDao

    companion object {
        @Volatile
        private var INSTANCE: NetSwitchDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_rules ADD COLUMN uid INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE app_rules ADD COLUMN allowLan INTEGER NOT NULL DEFAULT 1")
                db.execSQL(
                    """
                    ALTER TABLE app_rules ADD COLUMN allowWifi INTEGER NOT NULL DEFAULT 1
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    ALTER TABLE app_rules ADD COLUMN allowData INTEGER NOT NULL DEFAULT 1
                    """.trimIndent(),
                )
                db.execSQL("ALTER TABLE app_rules ADD COLUMN bypassVpn INTEGER NOT NULL DEFAULT 0")
                // Backfill granular flags from legacy mode column
                db.execSQL("UPDATE app_rules SET allowWifi = 1, allowData = 0 WHERE mode = 'WIFI_ONLY'")
                db.execSQL("UPDATE app_rules SET allowWifi = 0, allowData = 1 WHERE mode = 'MOBILE_ONLY'")
                db.execSQL("UPDATE app_rules SET allowWifi = 0, allowData = 0 WHERE mode = 'BLOCKED'")
            }
        }

        fun getInstance(context: Context): NetSwitchDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NetSwitchDatabase::class.java,
                    "netswitch.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
