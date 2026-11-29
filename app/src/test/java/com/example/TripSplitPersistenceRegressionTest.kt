package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.tripsplit.data.SettlementEntity
import com.example.tripsplit.data.TripEntity
import com.example.tripsplit.data.TripExpenseEntity
import com.example.tripsplit.data.TripMemberEntity
import com.example.tripsplit.data.TripSplitBundle
import com.example.tripsplit.data.TripSplitCloudCodec
import com.example.tripsplit.data.TripSplitDatabase
import com.example.tripsplit.data.TripSplitPreferences
import com.example.tripsplit.data.WalletEntryEntity
import com.example.tripsplit.data.encodeShares
import com.example.tripsplit.domain.DestinationCover
import com.example.tripsplit.domain.ExpenseShare
import com.example.tripsplit.domain.SplitMode
import com.example.tripsplit.domain.TripCategory
import com.example.tripsplit.domain.WalletEntryType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TripSplitPersistenceRegressionTest {

    private lateinit var context: Context
    private lateinit var db: TripSplitDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TripSplitDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun updatingExistingTripDoesNotCascadeDeleteChildExpensesOrMembers() = runBlocking {
        val dao = db.tripSplitDao()
        val trip = TripEntity(
            id = "trip-xyz-1",
            title = "xyz",
            destination = "Goa",
            origin = "Bengaluru",
            startDateLabel = "Dec 12",
            endDateLabel = "Dec 15",
            totalBudget = 25000.0,
            currencySymbol = "₹",
            coverName = DestinationCover.COASTAL.name,
            waypointsEncoded = "Panaji|Baga",
            createdAt = 1795500000000L
        )
        val memberYou = TripMemberEntity(
            id = "m-1",
            tripId = trip.id,
            name = "You",
            colorIndex = 0,
            isSelf = true
        )
        val memberSam = TripMemberEntity(
            id = "m-2",
            tripId = trip.id,
            name = "Sam",
            colorIndex = 1,
            isSelf = false
        )
        val wallet = WalletEntryEntity(
            id = "w-1",
            tripId = trip.id,
            memberId = memberYou.id,
            amount = 5000.0,
            typeName = WalletEntryType.DEPOSIT.name,
            note = "Initial pool",
            createdAt = 1795500001000L
        )
        val expense = TripExpenseEntity(
            id = "e-1",
            tripId = trip.id,
            title = "Beach Resort",
            amount = 4200.0,
            categoryName = TripCategory.STAY.name,
            paidByMemberId = memberYou.id,
            paidFromWallet = false,
            splitModeName = SplitMode.EQUAL.name,
            sharesEncoded = encodeShares(
                listOf(
                    ExpenseShare(memberYou.id, 2100.0),
                    ExpenseShare(memberSam.id, 2100.0)
                )
            ),
            dateMillis = 1795500002000L,
            locationNote = "North Goa"
        )
        val settlement = SettlementEntity(
            id = "s-1",
            tripId = trip.id,
            fromMemberId = memberSam.id,
            toMemberId = memberYou.id,
            amount = 1000.0,
            note = "UPI transfer",
            createdAt = 1795500003000L
        )

        dao.createTripWithMembersAndWallet(trip, listOf(memberYou, memberSam), listOf(wallet))
        dao.upsertExpense(expense)
        dao.upsertSettlement(settlement)

        // Updating the parent trip via @Upsert MUST NOT fire ON DELETE CASCADE on child tables
        dao.upsertTrip(trip.copy(title = "xyz updated", totalBudget = 30000.0))

        val loadedTrip = dao.getTripByIdOnce(trip.id)
        assertNotNull(loadedTrip)
        assertEquals("xyz updated", loadedTrip?.title)
        assertEquals(30000.0, loadedTrip?.totalBudget ?: 0.0, 0.01)
        assertEquals(2, dao.getMembersOnce(trip.id).size)
        assertEquals(1, dao.getExpensesOnce(trip.id).size)
        assertEquals("Beach Resort", dao.getExpensesOnce(trip.id).first().title)
        assertEquals(1, dao.getWalletEntriesOnce(trip.id).size)
        assertEquals(1, dao.getSettlementsOnce(trip.id).size)
    }

    @Test
    fun cloudCodecRoundTripPreservesAllTripChildrenAndMatchesFirestoreRulesSchema() {
        val trip = TripEntity(
            id = "trip-xyz-2",
            title = "xyz",
            destination = "Coorg",
            origin = "Mysuru",
            startDateLabel = "Jan 10",
            endDateLabel = "Jan 12",
            totalBudget = 18000.0,
            currencySymbol = "₹",
            coverName = DestinationCover.ALPINE.name,
            waypointsEncoded = "Madikeri|Abbey Falls",
            createdAt = 1795500000000L
        )
        val members = listOf(
            TripMemberEntity("m-1", trip.id, "Aarav", 0, true),
            TripMemberEntity("m-2", trip.id, "Diya", 1, false)
        )
        val expenses = listOf(
            TripExpenseEntity(
                id = "e-1",
                tripId = trip.id,
                title = "Coffee Estate Tour",
                amount = 1600.0,
                categoryName = TripCategory.ACTIVITIES.name,
                paidByMemberId = "m-1",
                paidFromWallet = false,
                splitModeName = SplitMode.EXACT.name,
                sharesEncoded = encodeShares(
                    listOf(
                        ExpenseShare("m-1", 1000.0),
                        ExpenseShare("m-2", 600.0)
                    )
                ),
                dateMillis = 1795500010000L,
                locationNote = "Estate Gate"
            ),
            TripExpenseEntity(
                id = "e-2",
                tripId = trip.id,
                title = "Fuel Pool",
                amount = 2000.0,
                categoryName = TripCategory.TRANSPORT.name,
                paidByMemberId = null,
                paidFromWallet = true,
                splitModeName = SplitMode.EQUAL.name,
                sharesEncoded = encodeShares(
                    listOf(
                        ExpenseShare("m-1", 1000.0),
                        ExpenseShare("m-2", 1000.0)
                    )
                ),
                dateMillis = 1795500020000L,
                locationNote = ""
            )
        )
        val walletEntries = listOf(
            WalletEntryEntity("w-1", trip.id, "m-1", 2500.0, WalletEntryType.DEPOSIT.name, "Pool", 1795500005000L)
        )
        val settlements = listOf(
            SettlementEntity("s-1", trip.id, "m-2", "m-1", 600.0, "Settled", 1795500030000L)
        )
        val bundle = TripSplitBundle(trip, members, expenses, walletEntries, settlements)

        val payloadJson = TripSplitCloudCodec.encodePayloadJson(bundle)
        val decoded = TripSplitCloudCodec.decodePayloadJson(trip.id, payloadJson)

        assertEquals(members, decoded.members)
        assertEquals(expenses, decoded.expenses)
        assertEquals(walletEntries, decoded.walletEntries)
        assertEquals(settlements, decoded.settlements)

        val createFields = TripSplitCloudCodec.buildCreateFields("uid_123", bundle, 1795500050000L)
        val expectedCreateKeys = setOf(
            "userId", "title", "destination", "origin", "startDateLabel", "endDateLabel",
            "totalBudget", "currencySymbol", "coverName", "waypoints",
            "createdAtMs", "updatedAtMs", "payloadJson", "createdAt", "updatedAt"
        )
        assertEquals(expectedCreateKeys, createFields.keys)

        val updateFields = TripSplitCloudCodec.buildUpdateFields(bundle, 1795500060000L)
        val expectedUpdateKeys = setOf(
            "title", "destination", "origin", "startDateLabel", "endDateLabel",
            "totalBudget", "currencySymbol", "coverName", "waypoints",
            "updatedAtMs", "payloadJson", "updatedAt"
        )
        assertEquals(expectedUpdateKeys, updateFields.keys)
    }

    @Test
    fun tripSplitPreferencesTracksOfflineDirtyAndDeletedTripsCleanly() {
        val prefs = TripSplitPreferences(context)
        prefs.clearAll()

        prefs.markTripDirty("trip-xyz")
        assertTrue("trip-xyz" in prefs.getDirtyTripIds())
        assertFalse("trip-xyz" in prefs.getDeletedTripIds())

        prefs.markTripKnownInCloud("trip-xyz")
        prefs.clearTripDirty("trip-xyz")
        assertFalse("trip-xyz" in prefs.getDirtyTripIds())
        assertTrue(prefs.isTripKnownInCloud("trip-xyz"))

        prefs.markTripDeleted("trip-xyz")
        assertTrue("trip-xyz" in prefs.getDeletedTripIds())
        assertFalse("trip-xyz" in prefs.getDirtyTripIds())

        prefs.clearTripDeleted("trip-xyz")
        assertFalse("trip-xyz" in prefs.getDeletedTripIds())
        assertFalse(prefs.isTripKnownInCloud("trip-xyz"))

        prefs.markTripKnownInCloud("trip-remote")
        assertTrue(prefs.isTripKnownInCloud("trip-remote"))
        prefs.clearTripKnownInCloud("trip-remote")
        assertFalse(prefs.isTripKnownInCloud("trip-remote"))
    }

    @Test
    fun boundedPayloadEncoderAlwaysProducesValidDecodableJsonUnderLimit() {
        val trip = TripEntity(
            id = "trip-huge",
            title = "Mega Roadtrip",
            destination = "Ladakh",
            origin = "Delhi",
            startDateLabel = "Jun 1",
            endDateLabel = "Jun 30",
            totalBudget = 250000.0,
            currencySymbol = "₹",
            coverName = DestinationCover.ALPINE.name,
            waypointsEncoded = "Manali|Leh",
            createdAt = 1795500000000L
        )
        val members = listOf(
            TripMemberEntity("m-1", trip.id, "You", 0, true),
            TripMemberEntity("m-2", trip.id, "Alex", 1, false)
        )
        val longNote = "Detailed receipt note ".repeat(40)
        val manyExpenses = (1..450).map { idx ->
            TripExpenseEntity(
                id = "e-$idx",
                tripId = trip.id,
                title = "Expense #$idx",
                amount = 100.0 + idx,
                categoryName = TripCategory.ACTIVITIES.name,
                paidByMemberId = "m-1",
                paidFromWallet = false,
                splitModeName = SplitMode.EQUAL.name,
                sharesEncoded = encodeShares(
                    listOf(
                        ExpenseShare("m-1", 50.0 + idx / 2.0),
                        ExpenseShare("m-2", 50.0 + idx / 2.0)
                    )
                ),
                dateMillis = 1795500000000L + idx * 1000L,
                locationNote = longNote
            )
        }
        val bundle = TripSplitBundle(trip, members, manyExpenses, emptyList(), emptyList())

        val rawSize = TripSplitCloudCodec.encodePayloadJson(bundle).length
        assertTrue("Expected raw payload to exceed cap so bounding runs", rawSize > 390_000)

        val bounded = TripSplitCloudCodec.encodePayloadJsonBounded(bundle)
        assertTrue("Bounded payload must stay <= 390_000 chars", bounded.length <= 390_000)

        val decoded = TripSplitCloudCodec.decodePayloadJson(trip.id, bounded)
        assertEquals(2, decoded.members.size)
        assertTrue("Decoded expenses must not be wiped by JSON parse error", decoded.expenses.isNotEmpty())
        assertEquals("Expense #450", decoded.expenses.maxBy { it.dateMillis }.title)
    }

    @Test
    fun replaceTripBundleFromCloudRestoresChildrenWithoutDeletingParentTrip() = runBlocking {
        val dao = db.tripSplitDao()
        val trip = TripEntity(
            id = "trip-restore",
            title = "xyz",
            destination = "Ooty",
            origin = "Chennai",
            startDateLabel = "Feb 1",
            endDateLabel = "Feb 4",
            totalBudget = 15000.0,
            currencySymbol = "₹",
            coverName = DestinationCover.COASTAL.name,
            waypointsEncoded = "",
            createdAt = 1795500000000L
        )
        val m1 = TripMemberEntity("m-1", trip.id, "You", 0, true)
        val e1 = TripExpenseEntity(
            id = "e-1",
            tripId = trip.id,
            title = "Hotel",
            amount = 3000.0,
            categoryName = TripCategory.STAY.name,
            paidByMemberId = "m-1",
            paidFromWallet = false,
            splitModeName = SplitMode.EQUAL.name,
            sharesEncoded = encodeShares(listOf(ExpenseShare("m-1", 3000.0))),
            dateMillis = 1795500001000L,
            locationNote = ""
        )

        dao.replaceTripBundleFromCloud(trip, listOf(m1), listOf(e1), emptyList(), emptyList())
        assertNotNull(dao.getTripByIdOnce(trip.id))
        assertEquals(1, dao.getExpensesOnce(trip.id).size)

        val e2 = e1.copy(id = "e-2", title = "Dinner", amount = 850.0)
        dao.replaceTripBundleFromCloud(trip.copy(title = "xyz synced"), listOf(m1), listOf(e1, e2), emptyList(), emptyList())

        val reloaded = dao.getTripByIdOnce(trip.id)
        assertEquals("xyz synced", reloaded?.title)
        assertEquals(2, dao.getExpensesOnce(trip.id).size)
    }
}
