package com.example.tripsplit.data

import android.util.Log
import com.example.BuildConfig
import com.example.data.remote.NetworkMonitor
import com.example.tripsplit.domain.SettlementRecord
import com.example.tripsplit.domain.Trip
import com.example.tripsplit.domain.TripExpense
import com.example.tripsplit.domain.TripMember
import com.example.tripsplit.domain.WalletEntry
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class TripSplitRepository(
    private val dao: TripSplitDao,
    private val preferences: TripSplitPreferences? = null,
    private val firestore: FirebaseFirestore? = null,
    private val networkMonitor: NetworkMonitor? = null,
    private val authProvider: () -> FirebaseAuth? = { runCatching { Firebase.auth }.getOrNull() }
) {
    private val syncMutex = Mutex()
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var lastCloudSyncWallMs: Long = 0L

    fun observeTrips(): Flow<List<Trip>> =
        dao.observeTrips().map { list -> list.map { it.toDomain() } }

    fun observeAllMembers(): Flow<List<TripMember>> =
        dao.observeAllMembers().map { list -> list.map { it.toDomain() } }

    fun observeAllExpenses(): Flow<List<TripExpense>> =
        dao.observeAllExpenses().map { list -> list.map { it.toDomain() } }

    fun observeMembers(tripId: String): Flow<List<TripMember>> =
        dao.observeMembers(tripId).map { list -> list.map { it.toDomain() } }

    fun observeExpenses(tripId: String): Flow<List<TripExpense>> =
        dao.observeExpenses(tripId).map { list -> list.map { it.toDomain() } }

    fun observeWalletEntries(tripId: String): Flow<List<WalletEntry>> =
        dao.observeWalletEntries(tripId).map { list -> list.map { it.toDomain() } }

    fun observeSettlements(tripId: String): Flow<List<SettlementRecord>> =
        dao.observeSettlements(tripId).map { list -> list.map { it.toDomain() } }

    suspend fun createTripWithMembers(
        trip: Trip,
        members: List<TripMember>,
        initialWalletEntries: List<WalletEntry> = emptyList()
    ) {
        withContext(Dispatchers.IO + NonCancellable) {
            dao.createTripWithMembersAndWallet(
                trip = trip.toEntity(),
                members = members.map { it.toEntity() },
                walletEntries = initialWalletEntries.map { it.toEntity() }
            )
            preferences?.markTripDirty(trip.id)
        }
        triggerBackgroundTripPush(trip.id)
    }

    suspend fun updateTrip(trip: Trip) {
        withContext(Dispatchers.IO + NonCancellable) {
            dao.upsertTrip(trip.toEntity())
            preferences?.markTripDirty(trip.id)
        }
        triggerBackgroundTripPush(trip.id)
    }

    suspend fun deleteTrip(tripId: String) {
        withContext(Dispatchers.IO + NonCancellable) {
            dao.deleteTrip(tripId)
            preferences?.markTripDeleted(tripId)
        }
        triggerBackgroundTripDelete(tripId)
    }

    suspend fun upsertMember(member: TripMember) {
        withContext(Dispatchers.IO + NonCancellable) {
            dao.upsertMember(member.toEntity())
            preferences?.markTripDirty(member.tripId)
        }
        triggerBackgroundTripPush(member.tripId)
    }

    suspend fun deleteMember(memberId: String) {
        val tripId = withContext(Dispatchers.IO + NonCancellable) {
            val resolvedTripId = dao.getTripIdForMember(memberId)
            dao.deleteMember(memberId)
            if (resolvedTripId != null) preferences?.markTripDirty(resolvedTripId)
            resolvedTripId
        }
        if (tripId != null) triggerBackgroundTripPush(tripId)
    }

    suspend fun upsertExpense(expense: TripExpense) {
        withContext(Dispatchers.IO + NonCancellable) {
            dao.upsertExpense(expense.toEntity())
            preferences?.markTripDirty(expense.tripId)
        }
        triggerBackgroundTripPush(expense.tripId)
    }

    suspend fun deleteExpense(expenseId: String) {
        val tripId = withContext(Dispatchers.IO + NonCancellable) {
            val resolvedTripId = dao.getTripIdForExpense(expenseId)
            dao.deleteExpense(expenseId)
            if (resolvedTripId != null) preferences?.markTripDirty(resolvedTripId)
            resolvedTripId
        }
        if (tripId != null) triggerBackgroundTripPush(tripId)
    }

    suspend fun upsertWalletEntry(entry: WalletEntry) {
        withContext(Dispatchers.IO + NonCancellable) {
            dao.upsertWalletEntry(entry.toEntity())
            preferences?.markTripDirty(entry.tripId)
        }
        triggerBackgroundTripPush(entry.tripId)
    }

    suspend fun deleteWalletEntry(entryId: String) {
        val tripId = withContext(Dispatchers.IO + NonCancellable) {
            val resolvedTripId = dao.getTripIdForWalletEntry(entryId)
            dao.deleteWalletEntry(entryId)
            if (resolvedTripId != null) preferences?.markTripDirty(resolvedTripId)
            resolvedTripId
        }
        if (tripId != null) triggerBackgroundTripPush(tripId)
    }

    suspend fun upsertSettlement(settlement: SettlementRecord) {
        withContext(Dispatchers.IO + NonCancellable) {
            dao.upsertSettlement(settlement.toEntity())
            preferences?.markTripDirty(settlement.tripId)
        }
        triggerBackgroundTripPush(settlement.tripId)
    }

    suspend fun deleteSettlement(settlementId: String) {
        val tripId = withContext(Dispatchers.IO + NonCancellable) {
            val resolvedTripId = dao.getTripIdForSettlement(settlementId)
            dao.deleteSettlement(settlementId)
            if (resolvedTripId != null) preferences?.markTripDirty(resolvedTripId)
            resolvedTripId
        }
        if (tripId != null) triggerBackgroundTripPush(tripId)
    }

    /**
     * Two-way offline-first cloud sync for the currently signed-in user:
     * 1. Gates on online connectivity & bounded timeouts so offline Firestore await() never deadlocks syncMutex.
     * 2. Flushes pending local deletes and dirty local trips FIRST so cloud never overwrites offline work.
     * 3. Pulls up to 50 remote trips from /users/{uid}/tripsplit (1 single query) and applies them atomically.
     * 4. Uploads any local-only trips never yet synced to cloud; removes trips that were already synced
     *    previously, are clean locally, and were deleted on another device.
     */
    suspend fun syncFromCloud(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext false
        val uid = currentSignedInUid() ?: return@withContext false
        if (!isOnline()) return@withContext false

        syncMutex.withLock {
            if (!isOnline()) return@withLock false
            val now = System.currentTimeMillis()
            if (!force && lastCloudSyncWallMs > 0L && (now - lastCloudSyncWallMs) < CLOUD_SYNC_COOLDOWN_MS) {
                flushPendingLocked(db, uid)
                return@withLock true
            }

            try {
                // Step 1: Push pending deletes and dirty local trips FIRST
                flushPendingLocked(db, uid)

                // Step 2: Pull remote trips from Firestore with bounded timeout
                val snapshot = withTimeout(NETWORK_OP_TIMEOUT_MS) {
                    db.collection("users")
                        .document(uid)
                        .collection(COLLECTION_TRIPSPLIT)
                        .orderBy("createdAtMs", Query.Direction.DESCENDING)
                        .limit(MAX_REMOTE_TRIPS)
                        .get()
                        .await()
                }

                val remoteTripIds = mutableSetOf<String>()
                val stillDirty = preferences?.getDirtyTripIds().orEmpty()
                val pendingDeletes = preferences?.getDeletedTripIds().orEmpty()

                for (doc in snapshot.documents) {
                    val bundle = TripSplitCloudCodec.fromDocument(doc) ?: continue
                    val tripId = bundle.trip.id
                    remoteTripIds.add(tripId)
                    preferences?.markTripKnownInCloud(tripId)

                    // Never resurrect a locally deleted trip or clobber an unsynced local edit
                    if (tripId in pendingDeletes || tripId in stillDirty) continue

                    dao.replaceTripBundleFromCloud(
                        trip = bundle.trip,
                        members = bundle.members,
                        expenses = bundle.expenses,
                        walletEntries = bundle.walletEntries,
                        settlements = bundle.settlements
                    )
                }

                // Step 3: Reconcile local trips missing from remote snapshot
                val remoteListIsComplete = snapshot.documents.size.toLong() < MAX_REMOTE_TRIPS
                val localTrips = dao.getAllTripsOnce()
                for (localTrip in localTrips) {
                    val tripId = localTrip.id
                    if (tripId in remoteTripIds || tripId in pendingDeletes) continue

                    val knownInCloud = preferences?.isTripKnownInCloud(tripId) ?: false
                    if (!knownInCloud || tripId in stillDirty) {
                        // Local-only / pre-cloud-sync / offline-created trip -> back up to cloud!
                        pushSingleTripLocked(db, uid, tripId)
                    } else if (remoteListIsComplete) {
                        // Previously synced to cloud, clean locally, and deleted remotely on another device
                        dao.deleteTrip(tripId)
                        preferences?.clearTripKnownInCloud(tripId)
                    }
                }

                lastCloudSyncWallMs = System.currentTimeMillis()
                true
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "TripSplit cloud sync deferred: ${e.message}")
                }
                false
            }
        }
    }

    /**
     * Best-effort flush of all local dirty/unsynced trips and deletes to Firestore before sign-out.
     */
    suspend fun flushPendingToCloudBeforeSignOut() = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext
        val uid = currentSignedInUid() ?: return@withContext
        if (!isOnline()) return@withContext

        syncMutex.withLock {
            if (!isOnline()) return@withLock
            flushPendingLocked(db, uid)
            val deletedIds = preferences?.getDeletedTripIds().orEmpty()
            val localTrips = runCatching { dao.getAllTripsOnce() }.getOrDefault(emptyList())
            for (trip in localTrips) {
                val known = preferences?.isTripKnownInCloud(trip.id) ?: false
                if (!known && trip.id !in deletedIds) {
                    pushSingleTripLocked(db, uid, trip.id)
                }
            }
        }
    }

    fun clearSyncCooldown() {
        lastCloudSyncWallMs = 0L
    }

    private fun triggerBackgroundTripPush(tripId: String) {
        val db = firestore ?: return
        if (!isOnline()) return
        syncScope.launch {
            val uid = currentSignedInUid() ?: return@launch
            if (!isOnline()) return@launch
            syncMutex.withLock {
                if (!isOnline()) return@withLock
                pushSingleTripLocked(db, uid, tripId)
            }
        }
    }

    private fun triggerBackgroundTripDelete(tripId: String) {
        val db = firestore ?: return
        if (!isOnline()) return
        syncScope.launch {
            val uid = currentSignedInUid() ?: return@launch
            if (!isOnline()) return@launch
            syncMutex.withLock {
                if (!isOnline()) return@withLock
                deleteSingleTripLocked(db, uid, tripId)
            }
        }
    }

    private suspend fun flushPendingLocked(db: FirebaseFirestore, uid: String) {
        if (!isOnline()) return
        val deletedIds = preferences?.getDeletedTripIds().orEmpty()
        for (tripId in deletedIds) {
            if (!isOnline()) break
            deleteSingleTripLocked(db, uid, tripId)
        }
        val dirtyIds = preferences?.getDirtyTripIds().orEmpty()
        for (tripId in dirtyIds) {
            if (!isOnline()) break
            pushSingleTripLocked(db, uid, tripId)
        }
    }

    private suspend fun pushSingleTripLocked(
        db: FirebaseFirestore,
        uid: String,
        tripId: String
    ): Boolean {
        if (!isOnline()) return false
        val tripEntity = dao.getTripByIdOnce(tripId)
        if (tripEntity == null) {
            preferences?.clearTripDirty(tripId)
            return true
        }
        val bundle = TripSplitBundle(
            trip = tripEntity,
            members = dao.getMembersOnce(tripId),
            expenses = dao.getExpensesOnce(tripId),
            walletEntries = dao.getWalletEntriesOnce(tripId),
            settlements = dao.getSettlementsOnce(tripId)
        )
        val docRef = db.collection("users")
            .document(uid)
            .collection(COLLECTION_TRIPSPLIT)
            .document(tripId)
        val nowMs = System.currentTimeMillis()
        val knownInCloud = preferences?.isTripKnownInCloud(tripId) ?: false

        return try {
            withTimeout(NETWORK_OP_TIMEOUT_MS) {
                if (knownInCloud) {
                    try {
                        docRef.update(TripSplitCloudCodec.buildUpdateFields(bundle, nowMs)).await()
                    } catch (e: FirebaseFirestoreException) {
                        if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                            docRef.set(TripSplitCloudCodec.buildCreateFields(uid, bundle, nowMs)).await()
                        } else {
                            throw e
                        }
                    }
                } else {
                    try {
                        docRef.set(TripSplitCloudCodec.buildCreateFields(uid, bundle, nowMs)).await()
                    } catch (e: FirebaseFirestoreException) {
                        if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                            // Document already exists on server; update mutable fields while preserving immutable createdAt
                            docRef.update(TripSplitCloudCodec.buildUpdateFields(bundle, nowMs)).await()
                        } else {
                            throw e
                        }
                    }
                }
            }
            preferences?.markTripKnownInCloud(tripId)
            preferences?.clearTripDirty(tripId)
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "Deferred TripSplit push for $tripId: ${e.message}")
            }
            false
        }
    }

    private suspend fun deleteSingleTripLocked(
        db: FirebaseFirestore,
        uid: String,
        tripId: String
    ): Boolean {
        if (!isOnline()) return false
        val docRef = db.collection("users")
            .document(uid)
            .collection(COLLECTION_TRIPSPLIT)
            .document(tripId)
        return try {
            withTimeout(NETWORK_OP_TIMEOUT_MS) {
                docRef.delete().await()
            }
            preferences?.clearTripDeleted(tripId)
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.w(TAG, "Deferred TripSplit delete for $tripId: ${e.message}")
            }
            false
        }
    }

    private fun isOnline(): Boolean = networkMonitor?.isCurrentlyOnline() ?: true

    private fun currentSignedInUid(): String? =
        authProvider()?.currentUser?.uid?.takeIf { it.isNotBlank() }

    companion object {
        private const val TAG = "TripSplitSync"
        private const val COLLECTION_TRIPSPLIT = "tripsplit"
        private const val MAX_REMOTE_TRIPS = 50L
        private const val CLOUD_SYNC_COOLDOWN_MS = 20_000L
        private const val NETWORK_OP_TIMEOUT_MS = 10_000L
    }
}
