package com.scantrader.app.data.repo

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.scantrader.app.data.db.AppDatabase
import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.db.CollectionEntity
import com.scantrader.app.data.db.CollectionKind
import com.scantrader.app.data.db.FriendInterestEntity
import com.scantrader.app.data.db.StockMerge
import com.scantrader.app.data.export.FriendShare

data class FriendImportResult(
    val collectionId: Long,
    val sharerName: String,
    val copies: Int,
    /** True when an earlier snapshot of the same friend was replaced. */
    val replaced: Boolean,
)

/** Friends' collections: read-only snapshots, one per friend. */
class FriendRepository(private val db: AppDatabase) {
    fun interests() = db.interests().observeAll()
    fun friendCards() = db.cards().observeFriendCards()
    fun personalCards() = db.cards().observePersonalCards()

    /** The earlier snapshot of this friend, if any. */
    suspend fun existing(sharerId: String): CollectionEntity? =
        db.collections().friendsBySharer(sharerId).maxByOrNull { it.importedAt ?: 0L }

    /**
     * Builds the file for a friend from the chosen personal collections.
     * Friends' collections and [excludeIds] (the Cardtrader mirror) are never included.
     */
    suspend fun buildShare(
        collectionIds: Set<Long>,
        excludeIds: Set<Long>,
        sharerId: String,
        sharerName: String,
        now: Long = System.currentTimeMillis(),
    ): FriendShare {
        val chosen = db.collections().getPersonal()
            .filter { it.id in collectionIds && it.id !in excludeIds }
        val cards = chosen.associate { it.id to db.cards().listByCollection(it.id) }
        return FriendShare.build(sharerId, sharerName, chosen, cards, now)
    }

    /**
     * Imports [share] as one read-only collection. A snapshot of the same
     * sender is replaced; its «Mi interessa» marks stay.
     * All collections in the file become one friend collection: rows with the
     * same stock key are merged.
     */
    suspend fun importShare(share: FriendShare, now: Long = System.currentTimeMillis()): FriendImportResult {
        val sharerId = share.sharerId.trim()
        require(sharerId.isNotEmpty()) { FriendShare.MISSING_SHARER }
        val name = share.sharerName.trim().ifEmpty { "Amico" }
        return db.withTransaction {
            val replaced = db.collections().friendsBySharer(sharerId).isNotEmpty()
            db.collections().deleteFriend(sharerId)
            val id = db.collections().insert(
                CollectionEntity(
                    name = name,
                    createdAt = share.exportedAt.takeIf { it > 0L } ?: now,
                    kind = CollectionKind.FRIEND,
                    sharerId = sharerId,
                    sharerName = name,
                    importedAt = now,
                ),
            )
            val rows = share.collections.flatMap { c ->
                c.cards.map { FriendShare.stripped(it).toEntity(id) }
            }
            var copies = 0
            for (card in StockMerge.collapse(rows)) {
                insertMerged(card)
                copies += card.quantity
            }
            FriendImportResult(id, name, copies, replaced)
        }
    }

    /** Removes the friend's collection and its «Mi interessa» marks. */
    suspend fun deleteFriend(sharerId: String) {
        db.withTransaction {
            db.collections().deleteFriend(sharerId)
            db.interests().deleteBySharer(sharerId)
        }
    }

    suspend fun setInterest(sharerId: String, copyKey: String, interested: Boolean) {
        if (sharerId.isBlank() || copyKey.isBlank()) return
        if (interested) {
            db.interests().insert(FriendInterestEntity(sharerId = sharerId, copyKey = copyKey))
        } else {
            db.interests().delete(sharerId, copyKey)
        }
    }

    private suspend fun insertMerged(card: CardEntryEntity) {
        val existing = db.cards().findByCopyKey(card.collectionId, card.copyKey)
        if (existing != null) {
            db.cards().update(StockMerge.merge(listOf(existing, card)))
            return
        }
        try {
            db.cards().insert(card)
        } catch (e: SQLiteConstraintException) {
            val raced = db.cards().findByCopyKey(card.collectionId, card.copyKey) ?: throw e
            db.cards().update(StockMerge.merge(listOf(raced, card)))
        }
    }
}
