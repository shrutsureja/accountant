package com.sureja.accountant.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [MemberEntity::class, CategoryEntity::class, AccountEntity::class, TransactionEntity::class, MerchantRuleEntity::class], version = 2, exportSchema = true)
@TypeConverters(Converters::class)
abstract class AccountantDatabase : RoomDatabase() {
    abstract fun dao(): AccountantDao

    companion object {
        /** Version 2 records whether an expense was added in the app or by an AI assistant. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN createdVia TEXT NOT NULL DEFAULT 'APP'")
            }
        }
    }
}

