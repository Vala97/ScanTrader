package com.scantrader.app.data.export

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.db.CollectionEntity

/**
 * A collection sent to a friend. Same card fields as [CollectionBackup], plus
 * who sent it. `kind` is always [KIND] and `version` is [VERSION], so the
 * backup import (version 1) refuses it and it never lands among personal collections.
 * Manual prices are never written: only the market prices stored with each card.
 */
data class FriendShare(
    @field:SerializedName("kind") val kind: String = KIND,
    @field:SerializedName("version") val version: Int = VERSION,
    @field:SerializedName("exportedAt") val exportedAt: Long = System.currentTimeMillis(),
    @field:SerializedName("sharerId") val sharerId: String = "",
    @field:SerializedName("sharerName") val sharerName: String = "",
    @field:SerializedName("collections") val collections: List<BackupCollection> = emptyList(),
) {
    val copies: Int get() = collections.sumOf { c -> c.cards.sumOf { it.quantity.coerceAtLeast(1) } }

    companion object {
        const val KIND = "share"
        const val VERSION = 2
        const val INVALID = "File non valido: non è una collezione condivisa da ScanTrader."
        const val EMPTY = "Il file è vuoto."
        const val UNSUPPORTED = "Questa collezione è stata condivisa da una versione di ScanTrader più nuova. Aggiorna l'app."
        const val MISSING_SHARER = "Nel file manca chi l'ha condiviso."
        const val IS_BACKUP =
            "È un backup ScanTrader, non una collezione di un amico. Importalo da Impostazioni → Backup collezioni."
        const val NO_CARDS = "La collezione condivisa non contiene carte."
        const val OWN_SHARE = "È una tua collezione condivisa: non si importa tra gli amici."

        private val gson: Gson = GsonBuilder().serializeNulls().create()
        private val shareType: java.lang.reflect.Type = object : TypeToken<FriendShare>() {}.type

        /** True when [json] looks like a share file (used by the backup import to explain). */
        fun isShareElement(element: JsonElement): Boolean =
            element.isJsonObject && element.asJsonObject.get("kind")?.let {
                it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString == KIND
            } == true

        fun build(
            sharerId: String,
            sharerName: String,
            collections: List<CollectionEntity>,
            cardsByCollection: Map<Long, List<CardEntryEntity>>,
            now: Long = System.currentTimeMillis(),
        ): FriendShare = FriendShare(
            exportedAt = now,
            sharerId = sharerId,
            sharerName = sharerName.trim(),
            collections = collections.map { collection ->
                BackupCollection(
                    name = collection.name,
                    createdAt = collection.createdAt,
                    cards = cardsByCollection[collection.id].orEmpty().map { stripped(BackupCard.from(it)) },
                )
            },
        )

        /** Manual prices are the seller's own: never shared. */
        fun stripped(card: BackupCard): BackupCard = card.copy(manualPriceEur = null)

        fun toJson(share: FriendShare): String {
            val obj = gson.toJsonTree(share).asJsonObject
            // Constants can be inlined by R8: always write them by hand.
            obj.addProperty("kind", KIND)
            obj.addProperty("version", VERSION)
            return gson.toJson(obj)
        }

        fun parse(json: String): FriendShare {
            val trimmed = json.trim()
            if (trimmed.isEmpty()) throw IllegalArgumentException(EMPTY)
            val element = try {
                JsonParser.parseString(trimmed)
            } catch (e: RuntimeException) {
                throw IllegalArgumentException(INVALID, e)
            }
            if (element == null || element.isJsonNull || !element.isJsonObject) throw IllegalArgumentException(INVALID)
            val obj = element.asJsonObject
            if (!isShareElement(element)) {
                if (obj.has("collections") && obj.has("version")) throw IllegalArgumentException(IS_BACKUP)
                throw IllegalArgumentException(INVALID)
            }
            val versionEl = obj.get("version")
            val version = if (versionEl != null && versionEl.isJsonPrimitive && versionEl.asJsonPrimitive.isNumber) {
                versionEl.asInt
            } else {
                throw IllegalArgumentException(INVALID)
            }
            if (version > VERSION) throw IllegalArgumentException(UNSUPPORTED)
            if (version != VERSION) throw IllegalArgumentException(INVALID)
            val sharerEl = obj.get("sharerId")
            if (sharerEl == null || !sharerEl.isJsonPrimitive || sharerEl.asString.isBlank()) {
                throw IllegalArgumentException(MISSING_SHARER)
            }
            val collectionsEl = obj.get("collections")
            if (collectionsEl == null || !collectionsEl.isJsonArray) throw IllegalArgumentException(INVALID)
            for (item in collectionsEl.asJsonArray) {
                if (item == null || !item.isJsonObject) throw IllegalArgumentException(INVALID)
                val cardsEl = item.asJsonObject.get("cards")
                if (cardsEl == null || cardsEl.isJsonNull) continue
                if (!cardsEl.isJsonArray) throw IllegalArgumentException(INVALID)
                for (card in cardsEl.asJsonArray) {
                    if (card == null || !card.isJsonObject) throw IllegalArgumentException(INVALID)
                }
            }
            val share = try {
                gson.fromJson<FriendShare>(element, shareType)
            } catch (e: RuntimeException) {
                throw IllegalArgumentException(INVALID, e)
            } ?: throw IllegalArgumentException(INVALID)
            try {
                for (collection in share.collections) {
                    if ((collection as Any?) !is BackupCollection) throw IllegalArgumentException(INVALID)
                    for (card in collection.cards) {
                        if ((card as Any?) !is BackupCard) throw IllegalArgumentException(INVALID)
                    }
                }
            } catch (e: ClassCastException) {
                throw IllegalArgumentException(INVALID, e)
            }
            val clean = share.copy(
                sharerId = share.sharerId.trim(),
                sharerName = share.sharerName.trim(),
                collections = share.collections.map { c -> c.copy(cards = c.cards.map(::stripped)) },
            )
            if (clean.collections.all { it.cards.isEmpty() }) throw IllegalArgumentException(NO_CARDS)
            return clean
        }

        /** File name for the share sheet, from the sender's name. */
        fun fileName(sharerName: String): String {
            val slug = sharerName.trim().lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(32)
                .ifEmpty { "amico" }
            return "scantrader-collezione-$slug.json"
        }
    }
}
