package com.optimint.sandbox.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import com.optimint.sandbox.crypto.TeeKeystoreVault
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import java.time.Instant

@Entity(tableName = "minted_leaves")
data class MintedLeafEntity(
    @PrimaryKey val nonceHash: String,
    val voucherId: String,
    val holderId: String,
    val leafIndex: Int,
    val nonce: String,
    val leafHash: String,
    val merkleRoot: String,
    val merkleProofJson: String = "[]",
    val hopChainJson: String = "[]",
    val issuerSignature: String,
    val issuerPublicKeyPem: String,
    val amountInr: Int = 1,
    val spent: Boolean = false,
    val mintedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "spent_nonces")
data class SpentNonceEntity(
    @PrimaryKey val nonceHash: String,
    val voucherId: String,
    val holderId: String,
    val amountInr: Int,
    val hopChainJson: String,
    val settledAtIso: String,
    val settlementLatencyNs: Long,
    val syncedToCloud: Boolean = false
)

@Entity(tableName = "local_ledger")
data class LocalLedgerEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val holderId: String,
    val entryType: String,
    val deltaInr: Int,
    val balanceAfterInr: Int,
    val hopChainJson: String,
    val note: String,
    val timestampMs: Long
)

@Entity(tableName = "due_bills")
data class DueBillEntity(
    @PrimaryKey val itemId: String,
    val holderId: String,
    val title: String,
    val billerTag: String, // Electricity | Water | Mobile | Internet | Loan | Other
    val amountInr: Int,
    val dueDate: String,
    val status: String, // Due | Pending provider | Paid
    val paidChannel: String = "",
    val autoPayEnabled: Boolean = false,
    val watchNotified: Boolean = false,
    val updatedAtIso: String
)

@Entity(tableName = "contacts")
data class ContactEntity(
    @PrimaryKey val upiId: String,
    val holderId: String,
    val name: String,
    val phoneNumber: String,
    val colorHex: Long
)

@Entity(tableName = "pending_sync")
data class PendingSyncItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val holderId: String,
    val kind: String,
    val payloadJson: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val attempts: Int = 0,
    val lastError: String = ""
)

@Entity(tableName = "holder_metrics")
data class HolderMetricsEntity(
    @PrimaryKey val holderId: String,
    val blockedReplayCount: Int = 0,
    val cloudBlockedReplayCount: Int = 0,
    val protectedPrincipalFloorInr: Int = 1500,
    val setAsideForBillsInr: Int = 0,
    val totalSweptSimulatedInr: Int = 0,
    val lastSyncedAtMs: Long = 0L
)

sealed class AtomicBurnResult {
    data class Success(
        val nonceHashes: List<String>,
        val elapsedNs: Long,
        val amountInr: Int
    ) : AtomicBurnResult()

    data class ReplayBlocked(
        val duplicateNonceHash: String,
        val elapsedNs: Long,
        val blockedReplayCount: Int
    ) : AtomicBurnResult()
}

@Dao
interface OptiMintDao {

    @Query("SELECT * FROM minted_leaves WHERE holderId = :holderId AND spent = 0 ORDER BY mintedAtMs ASC, leafIndex ASC")
    fun observeUnspentLeaves(holderId: String): Flow<List<MintedLeafEntity>>

    @Query("SELECT COUNT(*) FROM minted_leaves WHERE holderId = :holderId AND spent = 0")
    fun observeUnspentLeafCount(holderId: String): Flow<Int>

    @Query("SELECT * FROM minted_leaves WHERE holderId = :holderId AND spent = 0 ORDER BY mintedAtMs ASC, leafIndex ASC LIMIT :limit")
    suspend fun getUnspentLeaves(holderId: String, limit: Int): List<MintedLeafEntity>

    @Query("SELECT COUNT(*) FROM minted_leaves WHERE holderId = :holderId AND spent = 0")
    suspend fun countUnspentLeaves(holderId: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLeavesIgnore(leaves: List<MintedLeafEntity>)

    @Query("UPDATE minted_leaves SET spent = 1 WHERE nonceHash IN (:nonceHashes)")
    suspend fun markLeavesSpent(nonceHashes: List<String>)

    @Query("SELECT * FROM minted_leaves WHERE nonceHash = :nonceHash LIMIT 1")
    suspend fun findLeafByNonceHash(nonceHash: String): MintedLeafEntity?

    @Query("SELECT * FROM minted_leaves WHERE holderId = :holderId AND spent = 1 ORDER BY mintedAtMs DESC, leafIndex DESC LIMIT 1")
    suspend fun getMostRecentSpentLeaf(holderId: String): MintedLeafEntity?

    @Query("SELECT * FROM spent_nonces WHERE holderId = :holderId ORDER BY settledAtIso DESC")
    fun observeSpentNonces(holderId: String): Flow<List<SpentNonceEntity>>

    @Query("SELECT * FROM spent_nonces WHERE nonceHash = :nonceHash LIMIT 1")
    suspend fun findSpentNonce(nonceHash: String): SpentNonceEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSpentNonce(entity: SpentNonceEntity)

    @Query("UPDATE spent_nonces SET syncedToCloud = 1 WHERE nonceHash = :nonceHash")
    suspend fun markNonceSynced(nonceHash: String)

    @Query("SELECT * FROM local_ledger WHERE holderId = :holderId ORDER BY timestampMs DESC, id DESC")
    fun observeLedger(holderId: String): Flow<List<LocalLedgerEntryEntity>>

    @Query("SELECT * FROM local_ledger WHERE holderId = :holderId ORDER BY timestampMs ASC, id ASC")
    suspend fun getLedgerChronological(holderId: String): List<LocalLedgerEntryEntity>

    @Insert
    suspend fun insertLedgerEntry(entry: LocalLedgerEntryEntity)

    @Query("SELECT * FROM due_bills WHERE holderId = :holderId ORDER BY dueDate ASC")
    fun observeDueBills(holderId: String): Flow<List<DueBillEntity>>

    @Query("SELECT * FROM due_bills WHERE holderId = :holderId")
    suspend fun getDueBills(holderId: String): List<DueBillEntity>

    @Query("UPDATE due_bills SET autoPayEnabled = :enabled WHERE itemId = :itemId")
    suspend fun setBillAutoPay(itemId: String, enabled: Boolean)

    @Query("UPDATE due_bills SET amountInr = :amountInr, dueDate = :dueDate, updatedAtIso = :updatedAtIso WHERE itemId = :itemId")
    suspend fun updateDueBillTerms(itemId: String, amountInr: Int, dueDate: String, updatedAtIso: String)

    @Query("DELETE FROM due_bills WHERE itemId = :itemId")
    suspend fun deleteDueBill(itemId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDueBills(bills: List<DueBillEntity>)

    @Query("SELECT * FROM contacts WHERE holderId = :holderId ORDER BY name ASC")
    fun observeContacts(holderId: String): Flow<List<ContactEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertContacts(contacts: List<ContactEntity>)

    @Query("SELECT * FROM pending_sync WHERE holderId = :holderId ORDER BY id ASC")
    fun observePendingSync(holderId: String): Flow<List<PendingSyncItemEntity>>

    @Query("SELECT * FROM pending_sync ORDER BY id ASC")
    suspend fun getAllPendingSync(): List<PendingSyncItemEntity>

    @Insert
    suspend fun enqueueSyncItem(item: PendingSyncItemEntity): Long

    @Query("DELETE FROM pending_sync WHERE id = :id")
    suspend fun deletePendingSyncById(id: Long)

    @Query("UPDATE pending_sync SET attempts = attempts + 1, lastError = :err WHERE id = :id")
    suspend fun markSyncAttemptFailed(id: Long, err: String)

    @Query("SELECT * FROM holder_metrics WHERE holderId = :holderId LIMIT 1")
    fun observeMetrics(holderId: String): Flow<HolderMetricsEntity?>

    @Query("SELECT * FROM holder_metrics WHERE holderId = :holderId LIMIT 1")
    suspend fun getMetrics(holderId: String): HolderMetricsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMetrics(metrics: HolderMetricsEntity)

    @Transaction
    suspend fun recordMintedBundle(
        holderId: String,
        leaves: List<MintedLeafEntity>,
        note: String = "Added ₹${leaves.size} to Vault"
    ) {
        insertLeavesIgnore(leaves)
        val unspentTotal = countUnspentLeaves(holderId)
        insertLedgerEntry(
            LocalLedgerEntryEntity(
                holderId = holderId,
                entryType = "MINT",
                deltaInr = leaves.size,
                balanceAfterInr = unspentTotal,
                hopChainJson = "[]",
                note = note,
                timestampMs = System.currentTimeMillis()
            )
        )
    }

    @Transaction
    suspend fun burnNoncesAtomically(
        holderId: String,
        voucherId: String,
        nonces: List<String>,
        amountInr: Int,
        hopChain: List<String>,
        isIncomingTransfer: Boolean,
        note: String
    ): AtomicBurnResult {
        val startNs = System.nanoTime()
        val hashes = nonces.map { TeeKeystoreVault.computeNonceHash(it) }

        for (h in hashes) {
            val existingSpent = findSpentNonce(h)
            val existingLeaf = findLeafByNonceHash(h)
            if (existingSpent != null || (existingLeaf != null && existingLeaf.spent)) {
                val elapsedNs = System.nanoTime() - startNs
                val current = getMetrics(holderId) ?: HolderMetricsEntity(holderId = holderId)
                val updatedCount = current.blockedReplayCount + 1
                upsertMetrics(current.copy(blockedReplayCount = updatedCount))
                return AtomicBurnResult.ReplayBlocked(
                    duplicateNonceHash = h,
                    elapsedNs = elapsedNs,
                    blockedReplayCount = updatedCount
                )
            }
        }

        val nowIso = Instant.now().toString()
        val hopsJson = JSONArray(hopChain).toString()
        val elapsedNs = System.nanoTime() - startNs

        hashes.forEach { h ->
            val leafAmount = if (hashes.size == 1) amountInr else 1
            insertSpentNonce(
                SpentNonceEntity(
                    nonceHash = h,
                    voucherId = voucherId,
                    holderId = holderId,
                    amountInr = leafAmount,
                    hopChainJson = hopsJson,
                    settledAtIso = nowIso,
                    settlementLatencyNs = elapsedNs,
                    syncedToCloud = false
                )
            )
        }
        hashes.chunked(450).forEach { chunk -> markLeavesSpent(chunk) }

        val unspentAfter = countUnspentLeaves(holderId)
        val delta = if (isIncomingTransfer) amountInr else -amountInr
        insertLedgerEntry(
            LocalLedgerEntryEntity(
                holderId = holderId,
                entryType = if (isIncomingTransfer) "RECEIVE_OFFLINE" else "SEND_OFFLINE",
                deltaInr = delta,
                balanceAfterInr = unspentAfter,
                hopChainJson = hopsJson,
                note = note,
                timestampMs = System.currentTimeMillis()
            )
        )
        return AtomicBurnResult.Success(
            nonceHashes = hashes,
            elapsedNs = elapsedNs,
            amountInr = amountInr
        )
    }

    /**
     * Atomically verifies and settles an incoming OptiBeam / BLE offline transfer:
     * 1) Rejects replay if any packet nonce already exists in spent_nonces (incrementing blockedReplayCount).
     * 2) Records packet nonces in spent_nonces to prevent future screenshot/video replay.
     * 3) Credits exact [amountInr] individual unspent ₹1 leaves for [holderId] and writes the ledger entry.
     */
    @Transaction
    suspend fun ingestIncomingTransferAtomically(
        holderId: String,
        voucherId: String,
        primaryNonce: String,
        replayCheckNonces: List<String>,
        amountInr: Int,
        hopChain: List<String>,
        merkleRoot: String,
        merkleProofJson: String,
        issuerSignature: String,
        issuerPublicKeyPem: String,
        note: String
    ): AtomicBurnResult {
        val startNs = System.nanoTime()
        val distinctNonces = (replayCheckNonces + primaryNonce).distinct().filter { it.isNotBlank() }
        val replayHashes = distinctNonces.map { TeeKeystoreVault.computeNonceHash(it) }

        for (h in replayHashes) {
            val existingSpent = findSpentNonce(h)
            if (existingSpent != null) {
                val elapsedNs = System.nanoTime() - startNs
                val current = getMetrics(holderId) ?: HolderMetricsEntity(holderId = holderId)
                val updatedCount = current.blockedReplayCount + 1
                upsertMetrics(current.copy(blockedReplayCount = updatedCount))
                return AtomicBurnResult.ReplayBlocked(
                    duplicateNonceHash = h,
                    elapsedNs = elapsedNs,
                    blockedReplayCount = updatedCount
                )
            }
        }

        val nowIso = Instant.now().toString()
        val nowMs = System.currentTimeMillis()
        val hopsJson = JSONArray(hopChain).toString()
        val elapsedNs = System.nanoTime() - startNs

        replayHashes.forEach { h ->
            val leafAmount = if (replayHashes.size == 1) amountInr else 1
            insertSpentNonce(
                SpentNonceEntity(
                    nonceHash = h,
                    voucherId = voucherId,
                    holderId = holderId,
                    amountInr = leafAmount,
                    hopChainJson = hopsJson,
                    settledAtIso = nowIso,
                    settlementLatencyNs = elapsedNs,
                    syncedToCloud = false
                )
            )
        }

        val incomingLeaves = ArrayList<MintedLeafEntity>(amountInr)
        for (idx in 0 until amountInr) {
            val rxNonce = "${primaryNonce}-rx-$idx-${holderId.takeLast(4)}"
            val rxHash = TeeKeystoreVault.computeNonceHash(rxNonce)
            val leafHash = TeeKeystoreVault.computeLeafHash(voucherId, idx, rxNonce, 1)
            incomingLeaves.add(
                MintedLeafEntity(
                    nonceHash = rxHash,
                    voucherId = voucherId,
                    holderId = holderId,
                    leafIndex = idx,
                    nonce = rxNonce,
                    leafHash = leafHash,
                    merkleRoot = merkleRoot,
                    merkleProofJson = if (idx == 0) merkleProofJson else "[]",
                    hopChainJson = hopsJson,
                    issuerSignature = issuerSignature,
                    issuerPublicKeyPem = issuerPublicKeyPem,
                    amountInr = 1,
                    spent = false,
                    mintedAtMs = nowMs
                )
            )
        }
        incomingLeaves.chunked(450).forEach { chunk -> insertLeavesIgnore(chunk) }

        val unspentAfter = countUnspentLeaves(holderId)
        insertLedgerEntry(
            LocalLedgerEntryEntity(
                holderId = holderId,
                entryType = "RECEIVE_OFFLINE",
                deltaInr = amountInr,
                balanceAfterInr = unspentAfter,
                hopChainJson = hopsJson,
                note = note,
                timestampMs = nowMs
            )
        )
        return AtomicBurnResult.Success(
            nonceHashes = replayHashes,
            elapsedNs = elapsedNs,
            amountInr = amountInr
        )
    }

    suspend fun seedInitialDemoPortfolioIfEmpty(holderId: String) {
        val existingLeaves = countUnspentLeaves(holderId)
        val existingBills = getDueBills(holderId)
        val existingLedger = getLedgerChronological(holderId)
        if (existingLeaves > 0 || existingBills.isNotEmpty() || existingLedger.isNotEmpty()) return

        val now = System.currentTimeMillis()
        val sampleCount = 4850
        val voucherId = "vch-wallet-${holderId.takeLast(6)}"
        val pubPem = TeeKeystoreVault.getHolderPublicKeyPem()
        val hopJson = JSONArray(listOf(holderId)).toString()
        val mintedAt = now - 21L * 24L * 3600L * 1000L
        val leaves = ArrayList<MintedLeafEntity>(sampleCount)
        val hashes = ArrayList<String>(sampleCount)
        for (i in 0 until sampleCount) {
            val nonce = "$voucherId-L$i-${i * 7919}"
            val nh = TeeKeystoreVault.computeNonceHash(nonce)
            val lh = TeeKeystoreVault.computeLeafHash(voucherId, i, nonce, 1)
            hashes.add(lh)
            leaves.add(
                MintedLeafEntity(
                    nonceHash = nh,
                    voucherId = voucherId,
                    holderId = holderId,
                    leafIndex = i,
                    nonce = nonce,
                    leafHash = lh,
                    merkleRoot = "",
                    merkleProofJson = "[]",
                    hopChainJson = hopJson,
                    issuerSignature = "",
                    issuerPublicKeyPem = pubPem,
                    amountInr = 1,
                    spent = false,
                    mintedAtMs = mintedAt
                )
            )
        }
        val root = TeeKeystoreVault.buildMerkleRoot(hashes)
        val rootedLeaves = leaves.map { it.copy(merkleRoot = root) }
        commitDemoPortfolio(holderId, rootedLeaves, now)
    }

    @Transaction
    suspend fun commitDemoPortfolio(holderId: String, leaves: List<MintedLeafEntity>, now: Long) {
        if (countUnspentLeaves(holderId) > 0 || getDueBills(holderId).isNotEmpty()) return
        insertLeavesIgnore(leaves)

        upsertContacts(
            listOf(
                ContactEntity("aarav@optimint", holderId, "Aarav", "9876543210", 0xFF1A73E8),
                ContactEntity("meera@optimint", holderId, "Meera", "9840123456", 0xFF1E8E3E),
                ContactEntity("karthik@optimint", holderId, "Karthik", "9880112233", 0xFF7C3AED),
                ContactEntity("priya@optimint", holderId, "Priya", "9820445566", 0xFFD97706),
                ContactEntity("rohan@optimint", holderId, "Rohan", "9811998877", 0xFF0D9488)
            )
        )

        val nowIso = Instant.now().toString()
        upsertDueBills(
            listOf(
                DueBillEntity("bill-elec-01", holderId, "Electricity bill", "Electricity", 840, "2026-12-22", "Due", autoPayEnabled = true, watchNotified = true, updatedAtIso = nowIso),
                DueBillEntity("bill-water-02", holderId, "Water bill", "Water", 240, "2026-12-24", "Due", autoPayEnabled = false, watchNotified = true, updatedAtIso = nowIso),
                DueBillEntity("bill-mobile-03", holderId, "Mobile recharge", "Mobile", 299, "2026-12-25", "Due", autoPayEnabled = true, watchNotified = false, updatedAtIso = nowIso),
                DueBillEntity("bill-net-04", holderId, "Internet bill", "Internet", 699, "2026-12-27", "Due", autoPayEnabled = false, watchNotified = false, updatedAtIso = nowIso),
                DueBillEntity("bill-loan-05", holderId, "Home loan instalment", "Loan", 1450, "2026-12-30", "Due", autoPayEnabled = false, watchNotified = false, updatedAtIso = nowIso)
            )
        )

        insertLedgerEntry(
            LocalLedgerEntryEntity(
                holderId = holderId,
                entryType = "MINT",
                deltaInr = 5000,
                balanceAfterInr = 5000,
                hopChainJson = "[]",
                note = "Added money from bank account",
                timestampMs = now - 21L * 24L * 3600L * 1000L
            )
        )
        insertLedgerEntry(
            LocalLedgerEntryEntity(
                holderId = holderId,
                entryType = "SEND_OFFLINE",
                deltaInr = -110,
                balanceAfterInr = 4890,
                hopChainJson = "[]",
                note = "Paid Meera",
                timestampMs = now - 5L * 24L * 3600L * 1000L
            )
        )
        insertLedgerEntry(
            LocalLedgerEntryEntity(
                holderId = holderId,
                entryType = "BILL_PAY",
                deltaInr = -40,
                balanceAfterInr = 4850,
                hopChainJson = "[]",
                note = "Paid Dairy Booth",
                timestampMs = now - 2L * 24L * 3600L * 1000L
            )
        )
        upsertMetrics(
            HolderMetricsEntity(
                holderId = holderId,
                protectedPrincipalFloorInr = 2000,
                setAsideForBillsInr = 1200
            )
        )
    }
}

@Database(
    entities = [
        MintedLeafEntity::class,
        SpentNonceEntity::class,
        LocalLedgerEntryEntity::class,
        DueBillEntity::class,
        ContactEntity::class,
        PendingSyncItemEntity::class,
        HolderMetricsEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class OptiMintDatabase : RoomDatabase() {
    abstract fun dao(): OptiMintDao

    companion object {
        @Volatile
        private var INSTANCE: OptiMintDatabase? = null

        fun getInstance(context: Context): OptiMintDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    OptiMintDatabase::class.java,
                    "optimint_sandbox.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
        }
    }
}
