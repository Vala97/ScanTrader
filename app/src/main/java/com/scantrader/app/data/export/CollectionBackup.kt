package com.scantrader.app.data.export

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import com.scantrader.app.data.db.CardEntryEntity
import com.scantrader.app.data.db.CollectionEntity
import com.scantrader.app.data.db.stamped
import com.scantrader.app.data.model.Game

enum class CollectionImportMode { Add, Replace }

data class CollectionBackup(
    val version: Int = VERSION,
    val exportedAt: Long = System.currentTimeMillis(),
    val collections: List<BackupCollection> = emptyList(),
) {
    companion object {
        const val VERSION = 1
        const val FILE_NAME = "scantrader-backup-v1.json"
        const val INVALID_JSON = "Backup JSON non valido."
        const val EMPTY_JSON = "Backup JSON vuoto."
        const val MISSING_VERSION = "Versione backup mancante o non valida."
        const val MISSING_COLLECTIONS = "Il backup non contiene una lista di collezioni."
        const val INVALID_COLLECTION = "Una collezione del backup non è valida."
        const val INVALID_CARD = "Una carta del backup non è valida."
        const val IMPORT_FAILED = "Importazione non riuscita."

        private val gson: Gson = GsonBuilder().serializeNulls().create()
        private val backupType: java.lang.reflect.Type =
            object : TypeToken<CollectionBackup>() {}.type

        fun toJson(backup: CollectionBackup): String = gson.toJson(backup)

        fun parse(json: String): CollectionBackup {
            val trimmed = json.trim()
            if (trimmed.isEmpty()) throw IllegalArgumentException(EMPTY_JSON)
            val element = try {
                JsonParser.parseString(trimmed)
            } catch (e: JsonSyntaxException) {
                throw IllegalArgumentException(INVALID_JSON, e)
            } catch (e: RuntimeException) {
                throw IllegalArgumentException(INVALID_JSON, e)
            }
            if (element == null || element.isJsonNull) throw IllegalArgumentException(EMPTY_JSON)
            validateElement(element)
            val backup = try {
                gson.fromJson<CollectionBackup>(element, backupType)
            } catch (e: JsonSyntaxException) {
                throw IllegalArgumentException(INVALID_JSON, e)
            } catch (e: ClassCastException) {
                throw IllegalArgumentException(INVALID_JSON, e)
            } catch (e: IllegalStateException) {
                throw IllegalArgumentException(INVALID_JSON, e)
            } ?: throw IllegalArgumentException(EMPTY_JSON)
            try {
                validateBackup(backup)
            } catch (e: ClassCastException) {
                throw IllegalArgumentException(INVALID_JSON, e)
            }
            return backup
        }

        /** Human-facing import error: never show a raw SQLite message. */
        fun importUserMessage(error: Throwable): String {
            val chain = generateSequence(error) { it.cause }.toList()
            if (chain.any { it.javaClass.simpleName.contains("SQLite", ignoreCase = true) }) {
                return IMPORT_FAILED
            }
            val message = error.message?.trim().orEmpty()
            if (message.isEmpty()) return IMPORT_FAILED
            val lower = message.lowercase()
            if ("constraint" in lower || "sqlite" in lower) return IMPORT_FAILED
            return message
        }

        fun unsupportedVersionMessage(version: Int): String =
            "Versione backup non supportata ($version)."

        private fun validateElement(element: JsonElement) {
            if (!element.isJsonObject) throw IllegalArgumentException(INVALID_JSON)
            val obj = element.asJsonObject
            val versionEl = obj.get("version") ?: throw IllegalArgumentException(MISSING_VERSION)
            val version = try {
                if (!versionEl.isJsonPrimitive || !versionEl.asJsonPrimitive.isNumber) {
                    throw IllegalArgumentException(MISSING_VERSION)
                }
                versionEl.asInt
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (e: RuntimeException) {
                throw IllegalArgumentException(MISSING_VERSION, e)
            }
            if (version != VERSION) throw IllegalArgumentException(unsupportedVersionMessage(version))
            val collectionsEl = obj.get("collections") ?: throw IllegalArgumentException(MISSING_COLLECTIONS)
            if (!collectionsEl.isJsonArray) throw IllegalArgumentException(MISSING_COLLECTIONS)
            for (item in collectionsEl.asJsonArray) {
                if (item == null || !item.isJsonObject) throw IllegalArgumentException(INVALID_COLLECTION)
                val cardsEl = item.asJsonObject.get("cards")
                if (cardsEl == null || cardsEl.isJsonNull) continue
                if (!cardsEl.isJsonArray) throw IllegalArgumentException(INVALID_COLLECTION)
                for (card in cardsEl.asJsonArray) {
                    if (card == null || !card.isJsonObject) throw IllegalArgumentException(INVALID_CARD)
                }
            }
        }

        private fun validateBackup(backup: CollectionBackup) {
            if (backup.version != VERSION) {
                throw IllegalArgumentException(unsupportedVersionMessage(backup.version))
            }
            // Touch every typed element so a leftover LinkedTreeMap fails here,
            // with an Italian message, not later in the Settings dialog.
            for (collection in backup.collections) {
                requireBackupCollection(collection)
                for (card in collection.cards) {
                    requireBackupCard(card)
                }
            }
        }

        private fun requireBackupCollection(value: Any?) {
            if (value !is BackupCollection) throw IllegalArgumentException(INVALID_COLLECTION)
        }

        private fun requireBackupCard(value: Any?) {
            if (value !is BackupCard) throw IllegalArgumentException(INVALID_CARD)
        }

        fun fromEntities(
            collections: List<CollectionEntity>,
            cardsByCollection: Map<Long, List<CardEntryEntity>>,
            now: Long = System.currentTimeMillis(),
        ): CollectionBackup = CollectionBackup(
            version = VERSION,
            exportedAt = now,
            collections = collections.map { collection ->
                BackupCollection(
                    name = collection.name,
                    createdAt = collection.createdAt,
                    cards = cardsByCollection[collection.id].orEmpty().map { BackupCard.from(it) },
                )
            },
        )

        /** Unique name when adding beside existing collections (case-insensitive). */
        fun uniqueImportName(desired: String, taken: Set<String>): String {
            val base = desired.trim().ifBlank { "Collezione" }
            val lowerTaken = taken.map { it.trim().lowercase() }.toMutableSet()
            if (base.lowercase() !in lowerTaken) return base
            var candidate = "$base (import)"
            var n = 2
            while (candidate.lowercase() in lowerTaken) {
                candidate = "$base (import $n)"
                n++
            }
            return candidate
        }
    }
}

data class BackupCollection(
    val name: String = "",
    val createdAt: Long = 0L,
    val cards: List<BackupCard> = emptyList(),
)

/** Card fields without Room ids. */
data class BackupCard(
    val game: Game = Game.MTG,
    val name: String = "",
    val setCode: String = "",
    val setName: String = "",
    val collectorNumber: String = "",
    val scryfallId: String? = null,
    val tcgplayerId: String? = null,
    val imageUrl: String? = null,
    val quantity: Int = 1,
    val language: String = "",
    val condition: String = "",
    val foil: Boolean = false,
    val priceEur: String? = null,
    val priceEurFoil: String? = null,
    val priceUsd: String? = null,
    val priceUsdFoil: String? = null,
    val priceCurrency: String? = null,
    val priceSource: String? = null,
    val catalogName: String? = null,
    val catalogScryfallId: String? = null,
    val createdAt: Long = 0L,
    val variant: String? = null,
    val tcgdexId: String? = null,
    val manualPriceEur: String? = null,
) {
    fun toEntity(collectionId: Long): CardEntryEntity = CardEntryEntity(
        collectionId = collectionId,
        game = game,
        name = name,
        setCode = setCode,
        setName = setName,
        collectorNumber = collectorNumber,
        scryfallId = scryfallId,
        tcgplayerId = tcgplayerId,
        imageUrl = imageUrl,
        quantity = quantity.coerceAtLeast(1),
        language = language,
        condition = condition,
        foil = foil && game != Game.POKEMON,
        priceEur = priceEur,
        priceEurFoil = if (game == Game.POKEMON) null else priceEurFoil,
        priceUsd = priceUsd,
        priceUsdFoil = if (game == Game.POKEMON) null else priceUsdFoil,
        priceCurrency = priceCurrency,
        priceSource = priceSource,
        catalogName = catalogName,
        catalogScryfallId = catalogScryfallId,
        createdAt = createdAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
        variant = variant,
        tcgdexId = tcgdexId,
        manualPriceEur = manualPriceEur,
    ).stamped()

    companion object {
        fun from(entry: CardEntryEntity) = BackupCard(
            game = entry.game,
            name = entry.name,
            setCode = entry.setCode,
            setName = entry.setName,
            collectorNumber = entry.collectorNumber,
            scryfallId = entry.scryfallId,
            tcgplayerId = entry.tcgplayerId,
            imageUrl = entry.imageUrl,
            quantity = entry.quantity,
            language = entry.language,
            condition = entry.condition,
            foil = entry.foil,
            priceEur = entry.priceEur,
            priceEurFoil = entry.priceEurFoil,
            priceUsd = entry.priceUsd,
            priceUsdFoil = entry.priceUsdFoil,
            priceCurrency = entry.priceCurrency,
            priceSource = entry.priceSource,
            catalogName = entry.catalogName,
            catalogScryfallId = entry.catalogScryfallId,
            createdAt = entry.createdAt,
            variant = entry.variant,
            tcgdexId = entry.tcgdexId,
            manualPriceEur = entry.manualPriceEur,
        )
    }
}
