package com.scantrader.app

import android.app.Application
import com.scantrader.app.data.db.AppDatabase
import com.scantrader.app.data.export.BackupCard
import com.scantrader.app.data.export.BackupCollection
import com.scantrader.app.data.export.CollectionBackup
import com.scantrader.app.data.export.CollectionImportMode
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.IdentifiedCard
import com.scantrader.app.data.repo.CardRepository
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class CollectionBackupImportTest {
    private val context: Application
        get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun deleteDatabaseFile() {
        val file = context.getDatabasePath("scantrader.db")
        file.parentFile?.mkdirs()
        file.delete()
        File(file.path + "-wal").delete()
        File(file.path + "-shm").delete()
        File(file.path + "-journal").delete()
    }

    @Test
    fun collidingKeysInTheFileBecomeOneRow() = runBlocking {
        val db = AppDatabase.create(context)
        try {
            val repo = CardRepository(db)
            val backup = backupOf(
                BackupCollection(
                    name = "Binder",
                    cards = listOf(
                        card(name = "Bolt", scryfallId = "abc", quantity = 2),
                        card(name = "Lightning Bolt", scryfallId = "abc", quantity = 3),
                    ),
                ),
            )
            val result = repo.importBackup(backup, CollectionImportMode.Add)
            assertEquals(1, result.collections)
            assertEquals(2, result.cards)
            val rows = repo.cards(repo.collectionList().first().single { it.name == "Binder" }.id).first()
            assertEquals(1, rows.size)
            assertEquals(5, rows.single().quantity)
        } finally {
            db.close()
        }
    }

    @Test
    fun uniqueStoredKeysThatNowCollideAreMerged() = runBlocking {
        val db = AppDatabase.create(context)
        try {
            val repo = CardRepository(db)
            // Same English id via catalogScryfallId vs scryfallId; stored copyKeys
            // on the Pixel could differ, but StockKey.of() now matches.
            val backup = backupOf(
                BackupCollection(
                    name = "Inventario",
                    cards = listOf(
                        card(
                            name = "Bolt ITA",
                            scryfallId = "it-id",
                            catalogScryfallId = "en-id",
                            quantity = 1,
                        ),
                        card(
                            name = "Bolt ENG",
                            scryfallId = "en-id",
                            catalogScryfallId = null,
                            quantity = 2,
                        ),
                    ),
                ),
            )
            repo.importBackup(backup, CollectionImportMode.Add)
            val rows = repo.cards(repo.collectionList().first().single { it.name == "Inventario" }.id).first()
            assertEquals(1, rows.size)
            assertEquals(3, rows.single().quantity)
        } finally {
            db.close()
        }
    }

    @Test
    fun addKeepsDefaultInventario() = runBlocking {
        val db = AppDatabase.create(context)
        try {
            val repo = CardRepository(db)
            repo.ensureDefaultCollection()
            val inventario = repo.collectionList().first().single { it.name == "Inventario" }
            saveBolt(repo, inventario.id, quantity = 1)
            val result = repo.importBackup(
                backupOf(BackupCollection(name = "Inventario", cards = listOf(card(quantity = 4)))),
                CollectionImportMode.Add,
            )
            assertEquals(1, result.collections)
            val collections = repo.collectionList().first()
            assertEquals(setOf("Inventario", "Inventario (import)"), collections.map { it.name }.toSet())
            val original = collections.single { it.name == "Inventario" }
            val imported = collections.single { it.name == "Inventario (import)" }
            assertEquals(inventario.id, original.id)
            assertEquals(1, repo.cards(original.id).first().sumOf { it.quantity })
            assertEquals(4, repo.cards(imported.id).first().sumOf { it.quantity })
        } finally {
            db.close()
        }
    }

    @Test
    fun replaceDropsInventarioAndRestoresTheFile() = runBlocking {
        val db = AppDatabase.create(context)
        try {
            val repo = CardRepository(db)
            repo.ensureDefaultCollection()
            val inventario = repo.collectionList().first().single { it.name == "Inventario" }
            saveBolt(repo, inventario.id, quantity = 7)
            val mirror = repo.createCollection("Cardtrader")
            saveBolt(repo, mirror, name = "Mirror Bolt", scryfallId = "mirror", quantity = 1)
            repo.importBackup(
                backupOf(BackupCollection(name = "Binder", cards = listOf(card(quantity = 3)))),
                CollectionImportMode.Replace,
                excludeFromReplaceIds = setOf(mirror),
            )
            val collections = repo.collectionList().first()
            assertEquals(setOf("Binder", "Cardtrader"), collections.map { it.name }.toSet())
            assertEquals(3, repo.cards(collections.single { it.name == "Binder" }.id).first().sumOf { it.quantity })
            assertEquals(1, repo.cards(mirror).first().sumOf { it.quantity })
        } finally {
            db.close()
        }
    }

    @Test
    fun roundTripPreservesCards() = runBlocking {
        val db = AppDatabase.create(context)
        try {
            val repo = CardRepository(db)
            val source = repo.createCollection("Sorgente")
            saveBolt(repo, source, quantity = 2)
            saveBolt(
                repo,
                source,
                name = "Pikachu",
                game = Game.POKEMON,
                setCode = "base1",
                setName = "Base",
                number = "58",
                scryfallId = null,
                language = CardLanguage.ITALIAN,
                quantity = 1,
            )
            val exported = repo.exportBackup()
            val json = CollectionBackup.toJson(exported)
            val parsed = CollectionBackup.parse(json)
            // Fresh-looking database: add beside the source collection.
            val result = repo.importBackup(parsed, CollectionImportMode.Add)
            assertEquals(1, result.collections)
            val imported = repo.collectionList().first().single { it.name == "Sorgente (import)" }
            val original = repo.cards(source).first().sortedBy { it.name }
            val copy = repo.cards(imported.id).first().sortedBy { it.name }
            assertEquals(original.map { it.name to it.quantity }, copy.map { it.name to it.quantity })
            assertEquals(original.map { it.game }, copy.map { it.game })
        } finally {
            db.close()
        }
    }

    private fun backupOf(vararg collections: BackupCollection) = CollectionBackup(
        version = 1,
        exportedAt = 1L,
        collections = collections.toList(),
    )

    private fun card(
        name: String = "Lightning Bolt",
        game: Game = Game.MTG,
        setCode: String = "lea",
        setName: String = "Alpha",
        number: String = "161",
        scryfallId: String? = "lea-161",
        catalogScryfallId: String? = null,
        quantity: Int = 1,
        language: String = "English",
        condition: String = "Near Mint",
        foil: Boolean = false,
    ) = BackupCard(
        game = game,
        name = name,
        setCode = setCode,
        setName = setName,
        collectorNumber = number,
        scryfallId = scryfallId,
        catalogScryfallId = catalogScryfallId,
        quantity = quantity,
        language = language,
        condition = condition,
        foil = foil,
    )

    private suspend fun saveBolt(
        repo: CardRepository,
        collectionId: Long,
        name: String = "Lightning Bolt",
        game: Game = Game.MTG,
        setCode: String = "lea",
        setName: String = "Alpha",
        number: String = "161",
        scryfallId: String? = "lea-161",
        language: CardLanguage = CardLanguage.ENGLISH,
        quantity: Int = 1,
    ) {
        repo.saveCard(
            collectionId,
            IdentifiedCard(
                game = game,
                name = name,
                setCode = setCode,
                setName = setName,
                collectorNumber = number,
                scryfallId = scryfallId,
            ),
            quantity = quantity,
            language = language,
            condition = CardCondition.NEAR_MINT,
            foil = false,
        )
    }
}
