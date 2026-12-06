package com.scantrader.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CollectionDao {
    @Query(
        """
        SELECT c.id, c.name, c.createdAt, c.kind, c.sharerId, c.sharerName, c.importedAt,
               CAST(COUNT(e.id) AS INTEGER) AS rowCount,
               CAST(COALESCE(SUM(e.quantity), 0) AS INTEGER) AS cardCount
        FROM collections c
        LEFT JOIN card_entries e ON e.collectionId = c.id
        GROUP BY c.id
        ORDER BY c.createdAt DESC
        """,
    )
    fun observeCollections(): Flow<List<CollectionWithCount>>

    @Query("SELECT * FROM collections WHERE id = :id")
    fun observeCollection(id: Long): Flow<CollectionEntity?>

    @Query("SELECT * FROM collections ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<CollectionEntity>>

    @Query("SELECT * FROM collections ORDER BY createdAt DESC")
    suspend fun getAll(): List<CollectionEntity>

    /** Personal collections only (friends' snapshots excluded). */
    @Query("SELECT * FROM collections WHERE (kind IS NULL OR kind != 'friend') ORDER BY createdAt DESC")
    suspend fun getPersonal(): List<CollectionEntity>

    @Query("SELECT * FROM collections WHERE (kind IS NULL OR kind != 'friend') ORDER BY createdAt DESC")
    fun observePersonal(): Flow<List<CollectionEntity>>

    @Query("SELECT * FROM collections WHERE id = :id LIMIT 1")
    suspend fun byId(id: Long): CollectionEntity?

    @Query("SELECT * FROM collections WHERE kind = 'friend' AND sharerId = :sharerId")
    suspend fun friendsBySharer(sharerId: String): List<CollectionEntity>

    @Query("DELETE FROM collections WHERE kind = 'friend' AND sharerId = :sharerId")
    suspend fun deleteFriend(sharerId: String)

    /** Personal collections only: an empty friends list must still create «Inventario». */
    @Query("SELECT COUNT(*) FROM collections WHERE (kind IS NULL OR kind != 'friend')")
    suspend fun count(): Int

    @Insert
    suspend fun insert(entity: CollectionEntity): Long

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE collections SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    /** Personal collections only: a friend may be called like one of yours. */
    @Query(
        """
        SELECT id FROM collections
        WHERE LOWER(TRIM(name)) = LOWER(TRIM(:name)) AND (kind IS NULL OR kind != 'friend')
        LIMIT 1
        """,
    )
    suspend fun idWithName(name: String): Long?
}

@Dao
interface CardEntryDao {
    @Query("SELECT * FROM card_entries WHERE collectionId = :collectionId ORDER BY createdAt DESC")
    fun observeByCollection(collectionId: Long): Flow<List<CardEntryEntity>>

    @Query("SELECT * FROM card_entries WHERE collectionId = :collectionId ORDER BY createdAt DESC")
    suspend fun listByCollection(collectionId: Long): List<CardEntryEntity>

    @Query(
        """
        SELECT * FROM card_entries
        WHERE collectionId = :collectionId AND copyKey = :copyKey
        LIMIT 1
        """,
    )
    suspend fun findByCopyKey(collectionId: Long, copyKey: String): CardEntryEntity?

    /** Una riga dal suo id (lo scanner scala le carte vendute dalla riga da cui erano partite). */
    @Query("SELECT * FROM card_entries WHERE id = :id LIMIT 1")
    suspend fun byId(id: Long): CardEntryEntity?

    @Insert
    suspend fun insert(entity: CardEntryEntity): Long

    @Update
    suspend fun update(entity: CardEntryEntity)

    @Delete
    suspend fun delete(entity: CardEntryEntity)

    /** Every card of every personal collection, with the collection name. */
    @Query(
        """
        SELECT e.*, c.name AS collectionName FROM card_entries e
        JOIN collections c ON c.id = e.collectionId
        WHERE (c.kind IS NULL OR c.kind != 'friend')
        """,
    )
    fun observePersonalCards(): Flow<List<PersonalCardRow>>

    /** Every friend's card, with the friend it comes from. */
    @Query(
        """
        SELECT e.*, c.sharerId AS ownerId, COALESCE(c.sharerName, c.name) AS ownerName,
               c.createdAt AS snapshotAt
        FROM card_entries e
        JOIN collections c ON c.id = e.collectionId
        WHERE c.kind = 'friend' AND c.sharerId IS NOT NULL
        """,
    )
    fun observeFriendCards(): Flow<List<FriendCardRow>>
}

@Dao
interface FriendInterestDao {
    @Query("SELECT * FROM friend_interests")
    fun observeAll(): Flow<List<FriendInterestEntity>>

    @Query("SELECT * FROM friend_interests")
    suspend fun getAll(): List<FriendInterestEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: FriendInterestEntity)

    @Query("DELETE FROM friend_interests WHERE sharerId = :sharerId AND copyKey = :copyKey")
    suspend fun delete(sharerId: String, copyKey: String)

    @Query("DELETE FROM friend_interests WHERE sharerId = :sharerId")
    suspend fun deleteBySharer(sharerId: String)
}

@Dao
interface CtExpansionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<CtExpansionEntity>)

    @Query("SELECT * FROM ct_expansions")
    suspend fun getAll(): List<CtExpansionEntity>

    @Query("SELECT * FROM ct_expansions WHERE gameId = :gameId")
    suspend fun byGame(gameId: Int): List<CtExpansionEntity>

    @Query(
        """
        SELECT * FROM ct_expansions
        WHERE gameId = :gameId AND LOWER(code) = LOWER(:code)
        LIMIT 1
        """,
    )
    suspend fun findByCode(gameId: Int, code: String): CtExpansionEntity?

    @Query(
        """
        SELECT * FROM ct_expansions
        WHERE LOWER(code) = LOWER(:code)
        LIMIT 1
        """,
    )
    suspend fun findByCodeAny(code: String): CtExpansionEntity?

    @Query("SELECT COUNT(*) FROM ct_expansions")
    suspend fun count(): Int
}
