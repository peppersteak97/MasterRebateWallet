/**
 * @file CreditCardDatabase.kt
 * @brief Room database definition for saved card records.
 *
 * Owns the singleton database instance and exposes the CreditCard DAO.
 */
package com.masterrebatebank.wallet.data

import android.content.Context
import androidx.room.Database
import androidx.room.migration.Migration
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * @brief Room database containing saved payment card entities.
 */
@Database(entities = [CreditCard::class], version = 5, exportSchema = false)
@TypeConverters(AidInfoListConverter::class)
abstract class CreditCardDatabase : RoomDatabase() {
    /**
     * @brief Get the DAO for card records.
     * @return CreditCardDao instance bound to this database.
     */
    abstract fun creditCardDao(): CreditCardDao

    companion object {
        @Volatile
        private var INSTANCE: CreditCardDatabase? = null

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            /**
             * @brief Add the custom-name marker while preserving existing card names.
             * @param db Database connection supplied by Room.
             */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE credit_cards ADD COLUMN isCustomName INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE credit_cards SET isCustomName = CASE WHEN cardName != '' THEN 1 ELSE 0 END")
            }
        }

        /**
         * @brief Get the singleton database instance.
         * @param context Android context used to create the database.
         * @return Shared CreditCardDatabase instance.
         */
        fun getDatabase(context: Context): CreditCardDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    CreditCardDatabase::class.java,
                    "credit_card_database"
                )
                    .addMigrations(MIGRATION_4_5)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
