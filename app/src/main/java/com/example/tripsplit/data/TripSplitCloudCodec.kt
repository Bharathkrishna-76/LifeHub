package com.example.tripsplit.data

import com.example.tripsplit.domain.DestinationCover
import com.example.tripsplit.domain.ExpenseShare
import com.example.tripsplit.domain.SplitMode
import com.example.tripsplit.domain.TripCategory
import com.example.tripsplit.domain.WalletEntryType
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import org.json.JSONArray
import org.json.JSONObject

data class TripSplitBundle(
    val trip: TripEntity,
    val members: List<TripMemberEntity>,
    val expenses: List<TripExpenseEntity>,
    val walletEntries: List<WalletEntryEntity>,
    val settlements: List<SettlementEntity>
)

/**
 * Pure serializer/deserializer between local Room TripSplit entities and the
 * Firestore document schema enforced by /users/{userId}/tripsplit/{tripId}.
 */
object TripSplitCloudCodec {

    private const val PAYLOAD_VERSION = 1
    private const val MAX_EPOCH_MS = 4102444800000L

    fun encodePayloadJson(bundle: TripSplitBundle): String {
        val root = JSONObject()
        root.put("v", PAYLOAD_VERSION)

        val membersArray = JSONArray()
        bundle.members.forEach { m ->
            membersArray.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("name", m.name)
                    put("colorIndex", m.colorIndex)
                    put("isSelf", m.isSelf)
                }
            )
        }
        root.put("members", membersArray)

        val expensesArray = JSONArray()
        bundle.expenses.forEach { e ->
            val sharesArray = JSONArray()
            decodeShares(e.sharesEncoded).forEach { s ->
                sharesArray.put(
                    JSONObject().apply {
                        put("memberId", s.memberId)
                        put("amount", s.amount)
                    }
                )
            }
            expensesArray.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("title", e.title)
                    put("amount", e.amount)
                    put("categoryName", e.categoryName)
                    if (e.paidByMemberId != null) {
                        put("paidByMemberId", e.paidByMemberId)
                    } else {
                        put("paidByMemberId", JSONObject.NULL)
                    }
                    put("paidFromWallet", e.paidFromWallet)
                    put("splitModeName", e.splitModeName)
                    put("shares", sharesArray)
                    put("dateMillis", e.dateMillis)
                    put("locationNote", e.locationNote)
                }
            )
        }
        root.put("expenses", expensesArray)

        val walletArray = JSONArray()
        bundle.walletEntries.forEach { w ->
            walletArray.put(
                JSONObject().apply {
                    put("id", w.id)
                    put("memberId", w.memberId)
                    put("amount", w.amount)
                    put("typeName", w.typeName)
                    put("note", w.note)
                    put("createdAt", w.createdAt)
                }
            )
        }
        root.put("walletEntries", walletArray)

        val settlementsArray = JSONArray()
        bundle.settlements.forEach { s ->
            settlementsArray.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("fromMemberId", s.fromMemberId)
                    put("toMemberId", s.toMemberId)
                    put("amount", s.amount)
                    put("note", s.note)
                    put("createdAt", s.createdAt)
                }
            )
        }
        root.put("settlements", settlementsArray)

        return root.toString()
    }

    fun decodePayloadJson(tripId: String, payloadJson: String): DecodedTripChildren {
        if (payloadJson.isBlank()) {
            return DecodedTripChildren()
        }
        return runCatching {
            val root = JSONObject(payloadJson)

            val members = mutableListOf<TripMemberEntity>()
            val membersArr = root.optJSONArray("members")
            if (membersArr != null) {
                for (i in 0 until membersArr.length()) {
                    val obj = membersArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    if (id.isNotEmpty() && name.isNotEmpty()) {
                        members.add(
                            TripMemberEntity(
                                id = id,
                                tripId = tripId,
                                name = name.take(50),
                                colorIndex = obj.optInt("colorIndex", i % 6),
                                isSelf = obj.optBoolean("isSelf", i == 0)
                            )
                        )
                    }
                }
            }

            val expenses = mutableListOf<TripExpenseEntity>()
            val expensesArr = root.optJSONArray("expenses")
            if (expensesArr != null) {
                for (i in 0 until expensesArr.length()) {
                    val obj = expensesArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val title = obj.optString("title").trim()
                    val amount = obj.optDouble("amount", 0.0)
                    if (id.isNotEmpty() && title.isNotEmpty() && amount.isFinite() && amount > 0.0) {
                        val sharesList = mutableListOf<ExpenseShare>()
                        val sharesArr = obj.optJSONArray("shares")
                        if (sharesArr != null) {
                            for (j in 0 until sharesArr.length()) {
                                val sObj = sharesArr.optJSONObject(j) ?: continue
                                val mId = sObj.optString("memberId").trim()
                                val sAmt = sObj.optDouble("amount", 0.0)
                                if (mId.isNotEmpty() && sAmt.isFinite() && sAmt >= 0.0) {
                                    sharesList.add(ExpenseShare(memberId = mId, amount = sAmt))
                                }
                            }
                        }
                        val paidByRaw = if (obj.isNull("paidByMemberId")) null else obj.optString("paidByMemberId").takeIf { it.isNotBlank() }
                        expenses.add(
                            TripExpenseEntity(
                                id = id,
                                tripId = tripId,
                                title = title.take(80),
                                amount = amount,
                                categoryName = TripCategory.fromName(obj.optString("categoryName")).name,
                                paidByMemberId = paidByRaw,
                                paidFromWallet = obj.optBoolean("paidFromWallet", false),
                                splitModeName = SplitMode.fromName(obj.optString("splitModeName")).name,
                                sharesEncoded = encodeShares(sharesList),
                                dateMillis = obj.optLong("dateMillis", System.currentTimeMillis()).coerceAtLeast(1L),
                                locationNote = obj.optString("locationNote", "").take(120)
                            )
                        )
                    }
                }
            }

            val walletEntries = mutableListOf<WalletEntryEntity>()
            val walletArr = root.optJSONArray("walletEntries")
            if (walletArr != null) {
                for (i in 0 until walletArr.length()) {
                    val obj = walletArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val memberId = obj.optString("memberId").trim()
                    val amount = obj.optDouble("amount", 0.0)
                    if (id.isNotEmpty() && memberId.isNotEmpty() && amount.isFinite() && amount > 0.0) {
                        walletEntries.add(
                            WalletEntryEntity(
                                id = id,
                                tripId = tripId,
                                memberId = memberId,
                                amount = amount,
                                typeName = WalletEntryType.fromName(obj.optString("typeName")).name,
                                note = obj.optString("note", "").take(120),
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis()).coerceAtLeast(1L)
                            )
                        )
                    }
                }
            }

            val settlements = mutableListOf<SettlementEntity>()
            val settlementsArr = root.optJSONArray("settlements")
            if (settlementsArr != null) {
                for (i in 0 until settlementsArr.length()) {
                    val obj = settlementsArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val fromId = obj.optString("fromMemberId").trim()
                    val toId = obj.optString("toMemberId").trim()
                    val amount = obj.optDouble("amount", 0.0)
                    if (id.isNotEmpty() && fromId.isNotEmpty() && toId.isNotEmpty() && amount.isFinite() && amount > 0.0) {
                        settlements.add(
                            SettlementEntity(
                                id = id,
                                tripId = tripId,
                                fromMemberId = fromId,
                                toMemberId = toId,
                                amount = amount,
                                note = obj.optString("note", "").take(120),
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis()).coerceAtLeast(1L)
                            )
                        )
                    }
                }
            }

            DecodedTripChildren(
                members = members,
                expenses = expenses,
                walletEntries = walletEntries,
                settlements = settlements
            )
        }.getOrElse { DecodedTripChildren() }
    }

    fun buildCreateFields(
        userId: String,
        bundle: TripSplitBundle,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, Any> {
        val base = buildMutableFields(bundle, nowMs).toMutableMap()
        base["userId"] = userId
        base["createdAtMs"] = bundle.trip.createdAt.coerceIn(1L, MAX_EPOCH_MS)
        base["createdAt"] = FieldValue.serverTimestamp()
        return base
    }

    fun buildUpdateFields(
        bundle: TripSplitBundle,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, Any> = buildMutableFields(bundle, nowMs)

    private const val MAX_PAYLOAD_CHARS = 390_000

    fun encodePayloadJsonBounded(bundle: TripSplitBundle): String {
        val full = encodePayloadJson(bundle)
        if (full.length <= MAX_PAYLOAD_CHARS) return full

        // Trim optional notes first while keeping every single expense, member, wallet entry, and settlement
        val compactBundle = bundle.copy(
            expenses = bundle.expenses.map { it.copy(locationNote = "") },
            walletEntries = bundle.walletEntries.map { it.copy(note = "") },
            settlements = bundle.settlements.map { it.copy(note = "") }
        )
        val compact = encodePayloadJson(compactBundle)
        if (compact.length <= MAX_PAYLOAD_CHARS) return compact

        // As an extreme last resort, cap oldest expenses/entries while preserving valid JSON
        var expList = compactBundle.expenses.sortedByDescending { it.dateMillis }
        while (expList.size > 1) {
            expList = expList.dropLast(maxOf(1, expList.size / 4))
            val attempt = encodePayloadJson(compactBundle.copy(expenses = expList))
            if (attempt.length <= MAX_PAYLOAD_CHARS) return attempt
        }
        return encodePayloadJson(
            compactBundle.copy(
                expenses = emptyList(),
                walletEntries = compactBundle.walletEntries.take(200),
                settlements = compactBundle.settlements.take(200)
            )
        )
    }

    private fun buildMutableFields(
        bundle: TripSplitBundle,
        nowMs: Long
    ): Map<String, Any> {
        val trip = bundle.trip
        val cleanTitle = trip.title.trim().take(80).ifEmpty { "Trip" }
        val cleanDest = trip.destination.trim().take(80).ifEmpty { cleanTitle }
        val cleanOrigin = trip.origin.trim().take(80).ifEmpty { "Home Base" }
        val cleanBudget = if (trip.totalBudget.isFinite()) {
            trip.totalBudget.coerceIn(0.0, 100_000_000.0)
        } else {
            0.0
        }
        val cleanCurrency = trip.currencySymbol.trim().take(4).ifBlank { "₹" }
        val cleanCover = DestinationCover.fromName(trip.coverName).name
        val cleanWaypoints = trip.waypointsEncoded
            .split("|")
            .map { it.trim().take(60) }
            .filter { it.isNotEmpty() }
            .take(20)
        val payload = encodePayloadJsonBounded(bundle)

        return mapOf(
            "title" to cleanTitle,
            "destination" to cleanDest,
            "origin" to cleanOrigin,
            "startDateLabel" to trip.startDateLabel.trim().take(32),
            "endDateLabel" to trip.endDateLabel.trim().take(32),
            "totalBudget" to cleanBudget,
            "currencySymbol" to cleanCurrency,
            "coverName" to cleanCover,
            "waypoints" to cleanWaypoints,
            "updatedAtMs" to nowMs.coerceIn(1L, MAX_EPOCH_MS),
            "payloadJson" to payload,
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }

    fun fromDocument(doc: DocumentSnapshot): TripSplitBundle? {
        val tripId = doc.id.trim()
        if (tripId.isEmpty()) return null
        val title = doc.getString("title")?.trim().orEmpty()
        if (title.isEmpty()) return null
        val destination = doc.getString("destination")?.trim().orEmpty().ifEmpty { title }
        val origin = doc.getString("origin")?.trim().orEmpty().ifEmpty { "Home Base" }
        val startDateLabel = doc.getString("startDateLabel")?.trim().orEmpty().ifEmpty { "Flexible" }
        val endDateLabel = doc.getString("endDateLabel")?.trim().orEmpty().ifEmpty { "Open" }
        val totalBudget = (doc.getDouble("totalBudget") ?: 0.0).let { if (it.isFinite()) it.coerceAtLeast(0.0) else 0.0 }
        val currencySymbol = doc.getString("currencySymbol")?.trim().orEmpty().ifBlank { "₹" }
        val coverName = DestinationCover.fromName(doc.getString("coverName").orEmpty()).name
        val waypoints = (doc.get("waypoints") as? List<*>)
            ?.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?.take(20)
            .orEmpty()
        val createdAtMs = (doc.getLong("createdAtMs") ?: System.currentTimeMillis()).coerceAtLeast(1L)
        val payloadJson = doc.getString("payloadJson").orEmpty()

        val trip = TripEntity(
            id = tripId,
            title = title.take(80),
            destination = destination.take(80),
            origin = origin.take(80),
            startDateLabel = startDateLabel.take(32),
            endDateLabel = endDateLabel.take(32),
            totalBudget = totalBudget,
            currencySymbol = currencySymbol.take(4),
            coverName = coverName,
            waypointsEncoded = waypoints.joinToString("|"),
            createdAt = createdAtMs
        )
        val decoded = decodePayloadJson(tripId, payloadJson)
        return TripSplitBundle(
            trip = trip,
            members = decoded.members,
            expenses = decoded.expenses,
            walletEntries = decoded.walletEntries,
            settlements = decoded.settlements
        )
    }

    data class DecodedTripChildren(
        val members: List<TripMemberEntity> = emptyList(),
        val expenses: List<TripExpenseEntity> = emptyList(),
        val walletEntries: List<WalletEntryEntity> = emptyList(),
        val settlements: List<SettlementEntity> = emptyList()
    )
}
