package com.example.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "simulated_payments",
    indices = [
        Index(value = ["referenceCode"], unique = true),
        Index(value = ["timestampMs"]),
        Index(value = ["targetCurrency"])
    ]
)
data class SimulatedPaymentEntity(
    @androidx.room.PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val referenceCode: String,
    val amountUsd: Double,
    val convertedAmount: Double,
    val targetCurrency: String,
    val exchangeRate: Double,
    val paymentRailId: String,
    val paymentRailName: String,
    val feeText: String,
    val customerName: String,
    val country: String,
    val status: String = "SETTLED",
    val timestampMs: Long = System.currentTimeMillis()
)

@Dao
interface SimulatedPaymentDao {
    @Query("SELECT * FROM simulated_payments ORDER BY timestampMs DESC, id DESC")
    fun getAllSimulatedPayments(): Flow<List<SimulatedPaymentEntity>>

    @Query("SELECT * FROM simulated_payments WHERE targetCurrency = :currencyCode ORDER BY timestampMs DESC, id DESC")
    fun getSimulatedPaymentsByCurrency(currencyCode: String): Flow<List<SimulatedPaymentEntity>>

    @Query("SELECT * FROM simulated_payments WHERE id = :id LIMIT 1")
    fun getSimulatedPaymentById(id: Long): Flow<SimulatedPaymentEntity?>

    @Query("SELECT COUNT(*) FROM simulated_payments")
    fun getSimulatedPaymentCount(): Flow<Int>

    @Query("SELECT SUM(amountUsd) FROM simulated_payments")
    fun getTotalSimulatedVolumeUsd(): Flow<Double?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSimulatedPayment(payment: SimulatedPaymentEntity): Long

    @Delete
    suspend fun deleteSimulatedPayment(payment: SimulatedPaymentEntity)

    @Query("DELETE FROM simulated_payments WHERE id = :id")
    suspend fun deleteSimulatedPaymentById(id: Long)

    @Query("DELETE FROM simulated_payments")
    suspend fun clearAllSimulatedPayments()
}
