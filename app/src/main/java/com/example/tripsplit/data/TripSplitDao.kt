package com.example.tripsplit.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TripSplitDao {

    @Query("SELECT * FROM ts_trips ORDER BY createdAt DESC")
    fun observeTrips(): Flow<List<TripEntity>>

    @Query("SELECT * FROM ts_trips ORDER BY createdAt DESC")
    suspend fun getAllTripsOnce(): List<TripEntity>

    @Query("SELECT * FROM ts_trips WHERE id = :tripId LIMIT 1")
    suspend fun getTripByIdOnce(tripId: String): TripEntity?

    // Uses @Upsert (INSERT ... ON CONFLICT DO UPDATE) instead of OnConflictStrategy.REPLACE
    // so updating an existing trip NEVER fires ForeignKey.CASCADE deletion of its expenses/members.
    @Upsert
    suspend fun upsertTrip(trip: TripEntity)

    @Query("DELETE FROM ts_trips WHERE id = :tripId")
    suspend fun deleteTrip(tripId: String)

    @Query("SELECT * FROM ts_members WHERE tripId = :tripId ORDER BY isSelf DESC, name ASC")
    fun observeMembers(tripId: String): Flow<List<TripMemberEntity>>

    @Query("SELECT * FROM ts_members WHERE tripId = :tripId ORDER BY isSelf DESC, name ASC")
    suspend fun getMembersOnce(tripId: String): List<TripMemberEntity>

    @Query("SELECT * FROM ts_members ORDER BY isSelf DESC, name ASC")
    fun observeAllMembers(): Flow<List<TripMemberEntity>>

    @Query("SELECT tripId FROM ts_members WHERE id = :memberId LIMIT 1")
    suspend fun getTripIdForMember(memberId: String): String?

    @Upsert
    suspend fun upsertMember(member: TripMemberEntity)

    @Upsert
    suspend fun upsertMembers(members: List<TripMemberEntity>)

    @Query("DELETE FROM ts_members WHERE id = :memberId")
    suspend fun deleteMember(memberId: String)

    @Query("DELETE FROM ts_members WHERE tripId = :tripId")
    suspend fun deleteMembersForTrip(tripId: String)

    @Query("SELECT * FROM ts_expenses WHERE tripId = :tripId ORDER BY dateMillis DESC")
    fun observeExpenses(tripId: String): Flow<List<TripExpenseEntity>>

    @Query("SELECT * FROM ts_expenses WHERE tripId = :tripId ORDER BY dateMillis DESC")
    suspend fun getExpensesOnce(tripId: String): List<TripExpenseEntity>

    @Query("SELECT * FROM ts_expenses ORDER BY dateMillis DESC")
    fun observeAllExpenses(): Flow<List<TripExpenseEntity>>

    @Query("SELECT tripId FROM ts_expenses WHERE id = :expenseId LIMIT 1")
    suspend fun getTripIdForExpense(expenseId: String): String?

    @Upsert
    suspend fun upsertExpense(expense: TripExpenseEntity)

    @Upsert
    suspend fun upsertExpenses(expenses: List<TripExpenseEntity>)

    @Query("DELETE FROM ts_expenses WHERE id = :expenseId")
    suspend fun deleteExpense(expenseId: String)

    @Query("DELETE FROM ts_expenses WHERE tripId = :tripId")
    suspend fun deleteExpensesForTrip(tripId: String)

    @Query("SELECT * FROM ts_wallet_entries WHERE tripId = :tripId ORDER BY createdAt DESC")
    fun observeWalletEntries(tripId: String): Flow<List<WalletEntryEntity>>

    @Query("SELECT * FROM ts_wallet_entries WHERE tripId = :tripId ORDER BY createdAt DESC")
    suspend fun getWalletEntriesOnce(tripId: String): List<WalletEntryEntity>

    @Query("SELECT tripId FROM ts_wallet_entries WHERE id = :entryId LIMIT 1")
    suspend fun getTripIdForWalletEntry(entryId: String): String?

    @Upsert
    suspend fun upsertWalletEntry(entry: WalletEntryEntity)

    @Upsert
    suspend fun upsertWalletEntries(entries: List<WalletEntryEntity>)

    @Query("DELETE FROM ts_wallet_entries WHERE id = :entryId")
    suspend fun deleteWalletEntry(entryId: String)

    @Query("DELETE FROM ts_wallet_entries WHERE tripId = :tripId")
    suspend fun deleteWalletEntriesForTrip(tripId: String)

    @Query("SELECT * FROM ts_settlements WHERE tripId = :tripId ORDER BY createdAt DESC")
    fun observeSettlements(tripId: String): Flow<List<SettlementEntity>>

    @Query("SELECT * FROM ts_settlements WHERE tripId = :tripId ORDER BY createdAt DESC")
    suspend fun getSettlementsOnce(tripId: String): List<SettlementEntity>

    @Query("SELECT tripId FROM ts_settlements WHERE id = :settlementId LIMIT 1")
    suspend fun getTripIdForSettlement(settlementId: String): String?

    @Upsert
    suspend fun upsertSettlement(settlement: SettlementEntity)

    @Upsert
    suspend fun upsertSettlements(settlements: List<SettlementEntity>)

    @Query("DELETE FROM ts_settlements WHERE id = :settlementId")
    suspend fun deleteSettlement(settlementId: String)

    @Query("DELETE FROM ts_settlements WHERE tripId = :tripId")
    suspend fun deleteSettlementsForTrip(tripId: String)

    @Transaction
    suspend fun createTripWithMembersAndWallet(
        trip: TripEntity,
        members: List<TripMemberEntity>,
        walletEntries: List<WalletEntryEntity> = emptyList()
    ) {
        upsertTrip(trip)
        if (members.isNotEmpty()) {
            upsertMembers(members)
        }
        if (walletEntries.isNotEmpty()) {
            upsertWalletEntries(walletEntries)
        }
    }

    @Transaction
    suspend fun replaceTripBundleFromCloud(
        trip: TripEntity,
        members: List<TripMemberEntity>,
        expenses: List<TripExpenseEntity>,
        walletEntries: List<WalletEntryEntity>,
        settlements: List<SettlementEntity>
    ) {
        upsertTrip(trip)
        deleteSettlementsForTrip(trip.id)
        deleteWalletEntriesForTrip(trip.id)
        deleteExpensesForTrip(trip.id)
        deleteMembersForTrip(trip.id)
        if (members.isNotEmpty()) upsertMembers(members)
        if (expenses.isNotEmpty()) upsertExpenses(expenses)
        if (walletEntries.isNotEmpty()) upsertWalletEntries(walletEntries)
        if (settlements.isNotEmpty()) upsertSettlements(settlements)
    }

    @Query("DELETE FROM ts_settlements")
    suspend fun clearSettlements()

    @Query("DELETE FROM ts_wallet_entries")
    suspend fun clearWalletEntries()

    @Query("DELETE FROM ts_expenses")
    suspend fun clearExpenses()

    @Query("DELETE FROM ts_members")
    suspend fun clearMembers()

    @Query("DELETE FROM ts_trips")
    suspend fun clearTrips()

    @Transaction
    suspend fun clearAllData() {
        clearSettlements()
        clearWalletEntries()
        clearExpenses()
        clearMembers()
        clearTrips()
    }
}
