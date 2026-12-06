package com.scantrader.app

import android.app.Application
import com.scantrader.app.data.db.AppDatabase
import com.scantrader.app.data.db.CollectionEntity
import com.scantrader.app.data.export.BackupCard
import com.scantrader.app.data.export.BackupCollection
import com.scantrader.app.data.export.CollectionImportMode
import com.scantrader.app.data.export.FriendShare
import com.scantrader.app.data.model.CardCondition
import com.scantrader.app.data.model.CardLanguage
import com.scantrader.app.data.model.Game
import com.scantrader.app.data.model.IdentifiedCard
import com.scantrader.app.data.repo.CardRepository
import com.scantrader.app.data.repo.FriendRepository
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class FriendRepositoryTest {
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

    private fun withDb(block: suspend (AppDatabase, CardRepository, FriendRepository) -> Unit) = runBlocking {
        val db = AppDatabase.create(context)
        try {
            block(db, CardRepository(db), FriendRepository(db))
        } finally {
            db.close()
        }
    }

    private fun card(name: String, number: String, quantity: Int = 1, manual: String? = null) = BackupCard(
        game = Game.MTG,
        name = name,
        setCode = "lea",
        setName = "Alpha",
        collectorNumber = number,
        scryfallId = "lea-$number",
        quantity = quantity,
        language = "English",
        condition = "Near Mint",
        priceEur = "1.00",
        manualPriceEur = manual,
    )

    private fun share(
        sharerId: String = "friend-1",
        name: String = "Marco",
        exportedAt: Long = 1_000L,
        vararg collections: BackupCollection,
    ) = FriendShare(
        exportedAt = exportedAt,
        sharerId = sharerId,
        sharerName = name,
        collections = collections.toList(),
    )

    private suspend fun savePersonal(repo: CardRepository, collectionId: Long, number: String = "161") {
        repo.saveCard(
            collectionId,
            IdentifiedCard(
                game = Game.MTG,
                name = "Lightning Bolt",
                setCode = "lea",
                setName = "Alpha",
                collectorNumber = number,
                scryfallId = "lea-$number",
            ),
            quantity = 1,
            language = CardLanguage.ENGLISH,
            condition = CardCondition.NEAR_MINT,
            foil = false,
        )
    }

    @Test
    fun importMergesCollectionsIntoOneFriendAndLeavesPersonalAlone() = withDb { db, repo, friends ->
        val personal = repo.createCollection("Binder")
        savePersonal(repo, personal)
        val result = friends.importShare(
            share(
                collections = arrayOf(
                    BackupCollection(name = "A", cards = listOf(card("Bolt", "161", 2, manual = "5.00"))),
                    BackupCollection(name = "B", cards = listOf(card("Bolt", "161", 1), card("Opt", "50"))),
                ),
            ),
            now = 2_000L,
        )
        assertFalse(result.replaced)
        assertEquals(4, result.copies)
        val friend = db.collections().byId(result.collectionId)!!
        assertTrue(friend.isFriend)
        assertEquals("Marco", friend.sharerName)
        assertEquals(1_000L, friend.createdAt)
        assertEquals(2_000L, friend.importedAt)
        val rows = db.cards().listByCollection(result.collectionId)
        assertEquals(2, rows.size)
        assertEquals(3, rows.first { it.collectorNumber == "161" }.quantity)
        assertTrue(rows.all { it.manualPriceEur == null })
        assertEquals(listOf(personal), db.collections().getPersonal().map { it.id })
        assertEquals(1, db.cards().listByCollection(personal).single().quantity)
        assertEquals(1, db.collections().count())
        assertEquals(2, friends.friendCards().first().size)
        assertEquals(1, friends.personalCards().first().size)
    }

    @Test
    fun reimportReplacesSnapshotAndKeepsInterests() = withDb { db, _, friends ->
        val first = friends.importShare(
            share(collections = arrayOf(BackupCollection(name = "A", cards = listOf(card("Bolt", "161"))))),
        )
        val key = db.cards().listByCollection(first.collectionId).single().copyKey
        friends.setInterest("friend-1", key, true)
        friends.importShare(
            share(collections = arrayOf(BackupCollection(name = "A", cards = listOf(card("Opt", "50"))))),
            now = 5L,
        )
        val other = friends.importShare(
            share(sharerId = "friend-2", name = "Luca", collections = arrayOf(BackupCollection(name = "X", cards = listOf(card("Bolt", "161"))))),
        )
        val second = friends.importShare(
            share(
                exportedAt = 3_000L,
                collections = arrayOf(BackupCollection(name = "A", cards = listOf(card("Bolt", "161", 4)))),
            ),
        )
        assertTrue(second.replaced)
        val mine = db.collections().friendsBySharer("friend-1")
        assertEquals(1, mine.size)
        assertEquals(3_000L, mine.single().createdAt)
        assertNull(db.collections().byId(first.collectionId))
        assertEquals(4, db.cards().listByCollection(second.collectionId).single().quantity)
        assertEquals(listOf(key), db.interests().getAll().filter { it.sharerId == "friend-1" }.map { it.copyKey })
        assertTrue(db.collections().byId(other.collectionId)!!.isFriend)
    }

    @Test
    fun deleteFriendRemovesCollectionAndInterests() = withDb { db, _, friends ->
        val a = friends.importShare(share(collections = arrayOf(BackupCollection(name = "A", cards = listOf(card("Bolt", "161"))))))
        friends.importShare(share(sharerId = "friend-2", name = "Luca", collections = arrayOf(BackupCollection(name = "B", cards = listOf(card("Opt", "50"))))))
        friends.setInterest("friend-1", db.cards().listByCollection(a.collectionId).single().copyKey, true)
        friends.setInterest("friend-2", "k", true)
        friends.deleteFriend("friend-1")
        assertTrue(db.collections().friendsBySharer("friend-1").isEmpty())
        assertTrue(db.cards().listByCollection(a.collectionId).isEmpty())
        assertEquals(listOf("friend-2"), db.interests().getAll().map { it.sharerId })
        assertEquals(1, db.collections().friendsBySharer("friend-2").size)
    }

    @Test
    fun backupSkipsFriendsAndReplaceKeepsThem() = withDb { db, repo, friends ->
        val personal = repo.createCollection("Binder")
        savePersonal(repo, personal)
        val friend = friends.importShare(share(collections = arrayOf(BackupCollection(name = "A", cards = listOf(card("Opt", "50"))))))
        val backup = repo.exportBackup()
        assertEquals(listOf("Binder"), backup.collections.map { it.name })
        repo.importBackup(backup, CollectionImportMode.Replace)
        assertEquals(listOf("Binder"), db.collections().getPersonal().map { it.name })
        assertEquals(1, db.cards().listByCollection(friend.collectionId).size)
        assertTrue(db.collections().byId(friend.collectionId)!!.isFriend)
    }

    @Test
    fun defaultCollectionIsCreatedEvenWithFriends() = withDb { db, repo, friends ->
        friends.importShare(share(collections = arrayOf(BackupCollection(name = "A", cards = listOf(card("Opt", "50"))))))
        repo.ensureDefaultCollection()
        assertEquals(listOf("Inventario"), db.collections().getPersonal().map { it.name })
        repo.ensureDefaultCollection()
        assertEquals(1, db.collections().getPersonal().size)
    }

    @Test
    fun friendCollectionIsReadOnlyForRepository() = withDb { db, repo, friends ->
        val friend = friends.importShare(share(collections = arrayOf(BackupCollection(name = "A", cards = listOf(card("Opt", "50"))))))
        savePersonal(repo, friend.collectionId, number = "161")
        assertEquals(1, db.cards().listByCollection(friend.collectionId).size)
    }

    @Test
    fun shareUsesOnlyChosenPersonalCollections() = withDb { db, repo, friends ->
        val binder = repo.createCollection("Binder")
        savePersonal(repo, binder)
        val mirror = repo.createCollection("Cardtrader")
        savePersonal(repo, mirror, number = "200")
        val other = repo.createCollection("Altro")
        val friend = friends.importShare(share(collections = arrayOf(BackupCollection(name = "A", cards = listOf(card("Opt", "50"))))))
        db.cards().listByCollection(binder).single().let { db.cards().update(it.copy(manualPriceEur = "8.00")) }
        val built = friends.buildShare(
            collectionIds = setOf(binder, mirror, friend.collectionId),
            excludeIds = setOf(mirror),
            sharerId = "me",
            sharerName = "Rak",
            now = 9L,
        )
        assertEquals(listOf("Binder"), built.collections.map { it.name })
        assertNull(built.collections.single().cards.single().manualPriceEur)
        assertFalse(other == binder)
        val parsed = FriendShare.parse(FriendShare.toJson(built))
        assertEquals("me", parsed.sharerId)
        assertEquals(1, parsed.copies)
    }

    @Test
    fun collectionEntityDefaultsArePersonal() {
        val c = CollectionEntity(name = "X")
        assertFalse(c.isFriend)
        assertNull(c.kind)
    }
}
