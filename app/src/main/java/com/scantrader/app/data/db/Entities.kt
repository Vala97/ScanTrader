package com.scantrader.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.scantrader.app.data.model.Game

@Entity(tableName = "collections")
data class CollectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** For a friend's collection: the date of the friend's share file. */
    val createdAt: Long = System.currentTimeMillis(),
    /** Null (or anything but [CollectionKind.FRIEND]) is a personal collection. */
    val kind: String? = null,
    /** Friend collections only: the sender's stable id from the share file. */
    val sharerId: String? = null,
    /** Friend collections only: the name the friend chose. */
    val sharerName: String? = null,
    /** Friend collections only: when this snapshot was imported here. */
    val importedAt: Long? = null,
) {
    val isFriend: Boolean get() = CollectionKind.isFriend(kind)
}

object CollectionKind {
    const val FRIEND = "friend"

    fun isFriend(kind: String?): Boolean = kind == FRIEND

    /** SQL condition for personal rows of `collections` (alias optional). */
    const val PERSONAL_SQL = "(kind IS NULL OR kind != 'friend')"
}

@Entity(
    tableName = "card_entries",
    foreignKeys = [
        ForeignKey(
            entity = CollectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["collectionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("collectionId"),
        Index(value = ["collectionId", "copyKey"], unique = true, name = CardStockMigration.INDEX),
    ],
)
data class CardEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val collectionId: Long,
    val game: Game,
    val name: String,
    val setCode: String,
    val setName: String,
    val collectorNumber: String,
    val scryfallId: String?,
    val tcgplayerId: String?,
    val imageUrl: String?,
    val quantity: Int,
    val language: String,
    val condition: String,
    val foil: Boolean,
    /** Cardmarket EUR (non-foil). Exported as CardTrader `price_cents`. */
    val priceEur: String? = null,
    val priceEurFoil: String? = null,
    val priceUsd: String? = null,
    val priceUsdFoil: String? = null,
    /** `EUR` or `USD`. */
    val priceCurrency: String? = null,
    /** `CardTrader`, `Scryfall`, or `Cardmarket`. */
    val priceSource: String? = null,
    /** English blueprint name written to the CardTrader `name` column. */
    val catalogName: String? = null,
    /** English printing's Scryfall id when [scryfallId] is a localized print. */
    val catalogScryfallId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** Finish without the foil bit (`etched`, `frame:showcase`, `promo:…`). Null for a normal print. */
    val variant: String? = null,
    /** TCGdex card id. Pokémon stock key when no Scryfall id is stored. */
    val tcgdexId: String? = null,
    /**
     * Merge key for this row inside [collectionId]. See [StockKey].
     * Empty only before [CardStockMigration] fills it.
     */
    val copyKey: String = "",
    /**
     * Seller price typed in the collection. When set, it replaces the automatic
     * EUR amount in the grid and in the CardTrader CSV. Null keeps [priceEur]
     * or [priceEurFoil]. Pokémon never stores a foil price.
     */
    val manualPriceEur: String? = null,
)

data class CollectionWithCount(
    val id: Long,
    val name: String,
    val createdAt: Long,
    /** Stock rows in the collection. */
    val rowCount: Int,
    /** Copies, the sum of those rows' quantities. */
    val cardCount: Int,
    val kind: String? = null,
    val sharerId: String? = null,
    val sharerName: String? = null,
    val importedAt: Long? = null,
) {
    val isFriend: Boolean get() = CollectionKind.isFriend(kind)
}

/**
 * «Mi interessa» on a friend's card. Local only, never in a share file.
 * Keyed by the friend's id and the stock key, so it survives a re-import
 * of the same friend.
 */
@Entity(tableName = "friend_interests", primaryKeys = ["sharerId", "copyKey"])
data class FriendInterestEntity(
    val sharerId: String,
    val copyKey: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** A card row with the name of its (personal) collection. */
data class PersonalCardRow(
    @androidx.room.Embedded val card: CardEntryEntity,
    val collectionName: String,
)

/** A friend's card with the friend it comes from. */
data class FriendCardRow(
    @androidx.room.Embedded val card: CardEntryEntity,
    val ownerId: String,
    val ownerName: String,
    val snapshotAt: Long,
)

/** CardTrader expansion from `GET /api/v2/expansions` (all games). */
@Entity(
    tableName = "ct_expansions",
    indices = [Index(value = ["gameId", "code"], unique = true)],
)
data class CtExpansionEntity(
    @PrimaryKey val id: Int,
    val gameId: Int,
    val code: String,
    val name: String,
)
