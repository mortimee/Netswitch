package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AppRuleDao {
    @Query("SELECT * FROM app_rules ORDER BY updatedAt DESC")
    fun observeAllRules(): Flow<List<AppRuleEntity>>

    @Query("SELECT * FROM app_rules")
    suspend fun getAllRulesOnce(): List<AppRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(rule: AppRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRules(rules: List<AppRuleEntity>)

    @Query("DELETE FROM app_rules WHERE packageName = :packageName")
    suspend fun deleteRule(packageName: String)

    @Query("DELETE FROM app_rules WHERE packageName IN (:packageNames)")
    suspend fun deleteRules(packageNames: List<String>)

    @Query("DELETE FROM app_rules")
    suspend fun clearAllRules()

    @Transaction
    suspend fun replaceAllRules(rules: List<AppRuleEntity>) {
        clearAllRules()
        if (rules.isNotEmpty()) {
            rules.chunked(500).forEach { chunk ->
                upsertRules(chunk)
            }
        }
    }
}
