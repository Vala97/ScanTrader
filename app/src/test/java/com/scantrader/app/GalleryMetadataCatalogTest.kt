package com.scantrader.app

import com.scantrader.app.vision.CardMeta
import com.scantrader.app.vision.EmbeddingCatalog
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryMetadataCatalogTest {
    private val dim = EmbeddingCatalog.EMBED_DIM

    private fun embeddings(rows: Int) = FloatArray(rows * dim) { i -> if (i % dim == (i / dim) % dim) 1f else 0f }

    private fun meta(n: String) = CardMeta("Name $n", "set$n", "Set $n", n, "https://img/$n.webp")

    private fun temp(suffix: String) = File.createTempFile("gallery-meta", suffix).apply { deleteOnExit() }

    /** Version 1 file written the old way: no trailing block. */
    private fun legacyStcat(ids: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.write("STCAT10\u0000".toByteArray(Charsets.US_ASCII))
            d.writeInt(1)
            d.writeInt(ids.size)
            d.writeInt(dim)
            for (v in embeddings(ids.size)) d.writeFloat(v)
            for (id in ids) {
                val b = id.toByteArray()
                d.writeShort(b.size)
                d.write(b)
            }
        }
        return out.toByteArray()
    }

    private fun npyUnicode(values: List<String>): ByteArray {
        val width = maxOf(1, values.maxOfOrNull { it.length } ?: 1)
        val headerText = "{'descr': '<U$width', 'fortran_order': False, 'shape': (${values.size},), }"
        var header = headerText
        while ((10 + header.length + 1) % 64 != 0) header += " "
        header += "\n"
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x93.toByte(), 'N'.code.toByte(), 'U'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'Y'.code.toByte(), 1, 0))
        out.write(byteArrayOf((header.length and 0xff).toByte(), ((header.length shr 8) and 0xff).toByte()))
        out.write(header.toByteArray(Charsets.US_ASCII))
        for (v in values) {
            for (c in v) {
                val cp = c.code
                out.write(byteArrayOf(cp.toByte(), (cp shr 8).toByte(), 0, 0))
            }
            repeat(width - v.length) { out.write(byteArrayOf(0, 0, 0, 0)) }
        }
        return out.toByteArray()
    }

    private fun npyFloats(rows: Int): ByteArray {
        val headerText = "{'descr': '<f4', 'fortran_order': False, 'shape': ($rows, $dim), }"
        var header = headerText
        while ((10 + header.length + 1) % 64 != 0) header += " "
        header += "\n"
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x93.toByte(), 'N'.code.toByte(), 'U'.code.toByte(), 'M'.code.toByte(), 'P'.code.toByte(), 'Y'.code.toByte(), 1, 0))
        out.write(byteArrayOf((header.length and 0xff).toByte(), ((header.length shr 8) and 0xff).toByte()))
        out.write(header.toByteArray(Charsets.US_ASCII))
        val buf = ByteBuffer.allocate(rows * dim * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in embeddings(rows)) buf.putFloat(v)
        out.write(buf.array())
        return out.toByteArray()
    }

    private fun npz(ids: List<String>, metaColumns: Map<String, List<String>>?): File {
        val file = temp(".npz")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("embeddings.npy"))
            zip.write(npyFloats(ids.size))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("card_ids.npy"))
            zip.write(npyUnicode(ids))
            zip.closeEntry()
            metaColumns?.forEach { (name, values) ->
                zip.putNextEntry(ZipEntry("$name.npy"))
                zip.write(npyUnicode(values))
                zip.closeEntry()
            }
        }
        return file
    }

    @Test
    fun version1WithoutTailLoadsWithoutMetadata() {
        val file = temp(".stcat")
        file.writeBytes(legacyStcat(listOf("a", "b")))
        val loaded = EmbeddingCatalog.load(file)
        assertEquals(2, loaded.size)
        assertFalse(loaded.hasMetadata)
        assertNull(loaded.metadataFor("a"))
    }

    @Test
    fun saveWithoutMetadataWritesTheOldBytes() {
        val legacy = legacyStcat(listOf("a", "b"))
        val file = temp(".stcat")
        EmbeddingCatalog.create(arrayOf("a", "b"), embeddings(2), dim).save(file)
        assertArrayEquals(legacy, file.readBytes())
    }

    @Test
    fun tailRoundTripsThroughSaveAndLoad() {
        val file = temp(".stcat")
        val metas = listOf(meta("1"), null, meta("3"))
        EmbeddingCatalog.create(arrayOf("a", "b", "c"), embeddings(3), dim, metas).save(file)
        val bytes = file.readBytes()
        assertEquals(1, ByteBuffer.wrap(bytes, 8, 4).order(ByteOrder.BIG_ENDIAN).int)
        val loaded = EmbeddingCatalog.load(file)
        assertEquals(3, loaded.size)
        assertTrue(loaded.hasMetadata)
        assertEquals(meta("1"), loaded.metadataFor("a"))
        assertNull(loaded.metadataFor("b"))
        assertEquals(meta("3"), loaded.metadataFor("c"))
        // Search still works with the tail present.
        val hits = loaded.search(embeddings(3).copyOfRange(0, dim), topK = 1)
        assertEquals("a", hits.first().cardId)
    }

    @Test
    fun oldReaderShapeStillSeesIdsBeforeTheTail() {
        val file = temp(".stcat")
        EmbeddingCatalog.create(arrayOf("a", "b"), embeddings(2), dim, listOf(meta("1"), meta("2"))).save(file)
        val legacy = legacyStcat(listOf("a", "b"))
        assertArrayEquals(legacy, file.readBytes().copyOfRange(0, legacy.size))
    }

    @Test
    fun truncatedOrCorruptTailIsIgnored() {
        val file = temp(".stcat")
        EmbeddingCatalog.create(arrayOf("a", "b"), embeddings(2), dim, listOf(meta("1"), meta("2"))).save(file)
        val full = file.readBytes()
        val legacySize = legacyStcat(listOf("a", "b")).size

        val truncated = temp(".stcat")
        truncated.writeBytes(full.copyOfRange(0, full.size - 5))
        val a = EmbeddingCatalog.load(truncated)
        assertEquals(2, a.size)
        assertFalse(a.hasMetadata)

        val garbage = temp(".stcat")
        garbage.writeBytes(legacyStcat(listOf("a", "b")) + byteArrayOf(9, 9, 9, 9, 9, 9, 9, 9, 9, 9))
        val b = EmbeddingCatalog.load(garbage)
        assertEquals(2, b.size)
        assertFalse(b.hasMetadata)

        // Count mismatch in the block header.
        val wrongCount = full.copyOf()
        wrongCount[legacySize + 8] = 7
        val wc = temp(".stcat")
        wc.writeBytes(wrongCount)
        val c = EmbeddingCatalog.load(wc)
        assertEquals(2, c.size)
        assertFalse(c.hasMetadata)
    }

    @Test
    fun resavingKeepsMetadataLikeTheManualPokemonImport() {
        val source = temp(".stcat")
        EmbeddingCatalog.create(arrayOf("base1-1", "base1-2"), embeddings(2), dim, listOf(meta("1"), meta("2"))).save(source)
        val copy = temp(".stcat")
        EmbeddingCatalog.load(source).save(copy)
        val loaded = EmbeddingCatalog.load(copy)
        assertEquals(meta("1"), loaded.metadataFor("base1-1"))
        assertEquals(meta("2"), loaded.metadataFor("base1-2"))
    }

    @Test
    fun combineKeepsMetadataAndLaterCatalogWins() {
        val first = EmbeddingCatalog.create(arrayOf("x", "y"), embeddings(2), dim, listOf(meta("x"), meta("y")))
        val second = EmbeddingCatalog.create(arrayOf("y", "z"), embeddings(2), dim, listOf(meta("y2"), null))
        val plain = EmbeddingCatalog.create(arrayOf("w"), embeddings(1), dim)
        val combined = EmbeddingCatalog.combine(listOf(first, second, plain))!!
        assertEquals(listOf("x", "y", "z", "w"), combined.cardIds.toList())
        assertEquals(meta("x"), combined.metadataFor("x"))
        assertEquals(meta("y2"), combined.metadataFor("y"))
        assertNull(combined.metadataFor("z"))
        assertNull(combined.metadataFor("w"))
    }

    @Test
    fun npzWithoutMetadataArraysLoadsWithoutMetadata() {
        val loaded = EmbeddingCatalog.fromNpz(npz(listOf("id-1", "id-2"), null))
        assertEquals(2, loaded.size)
        assertFalse(loaded.hasMetadata)
    }

    @Test
    fun npzWithMetadataArraysKeepsThemThroughConversion() {
        val ids = listOf("id-1", "id-2")
        val columns = mapOf(
            "meta_names" to listOf("Lightning Bolt", ""),
            "meta_sets" to listOf("lea", "leb"),
            "meta_set_names" to listOf("Limited Edition Alpha", "Limited Edition Beta"),
            "meta_numbers" to listOf("161", "162"),
            "meta_images" to listOf("https://img/1.jpg", "https://img/2.jpg"),
        )
        val loaded = EmbeddingCatalog.fromNpz(npz(ids, columns))
        assertEquals(
            CardMeta("Lightning Bolt", "lea", "Limited Edition Alpha", "161", "https://img/1.jpg"),
            loaded.metadataFor("id-1"),
        )
        // Empty name: no metadata for that id, the gallery falls back to the network.
        assertNull(loaded.metadataFor("id-2"))
        val converted = temp(".stcat")
        loaded.save(converted)
        assertEquals(loaded.metadataFor("id-1"), EmbeddingCatalog.load(converted).metadataFor("id-1"))
    }

    private fun compactNpz(ids: List<String>, block: ByteArray, deflated: Boolean = true): File {
        val file = temp(".npz")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("embeddings.npy"))
            zip.write(npyFloats(ids.size))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("card_ids.npy"))
            zip.write(npyUnicode(ids))
            zip.closeEntry()
            val entry = ZipEntry(EmbeddingCatalog.NPZ_META_BLOCK_ENTRY)
            if (!deflated) {
                val crc = java.util.zip.CRC32().apply { update(block) }
                entry.method = ZipEntry.STORED
                entry.size = block.size.toLong()
                entry.compressedSize = block.size.toLong()
                entry.crc = crc.value
            }
            zip.putNextEntry(entry)
            zip.write(block)
            zip.closeEntry()
        }
        return file
    }

    private fun metaBlock(rows: List<CardMeta?>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("META1".toByteArray(Charsets.US_ASCII))
        DataOutputStream(out).use { d ->
            d.writeInt(rows.size)
            for (row in rows) {
                if (row == null) {
                    d.writeByte(0)
                    continue
                }
                d.writeByte(1)
                for (field in listOf(row.name, row.setCode, row.setName, row.collectorNumber, row.imageUrl)) {
                    val b = field.toByteArray(Charsets.UTF_8)
                    d.writeShort(b.size)
                    d.write(b)
                }
            }
        }
        return out.toByteArray()
    }

    @Test
    fun npzWithDeflatedCompactMetadataRoundTripsThroughConversion() {
        val ids = listOf("id-1", "id-2", "id-3")
        val rows = listOf(
            CardMeta("Lightning Bolt", "lea", "Limited Edition Alpha", "161", "https://img/1.jpg"),
            null,
            CardMeta("Fulmine è", "4ed", "Quarta Edizione", "162★", "https://img/3.jpg"),
        )
        for (deflated in listOf(true, false)) {
            val loaded = EmbeddingCatalog.fromNpz(compactNpz(ids, metaBlock(rows), deflated))
            assertEquals(rows[0], loaded.metadataFor("id-1"))
            assertNull(loaded.metadataFor("id-2"))
            assertEquals(rows[2], loaded.metadataFor("id-3"))
            val converted = temp(".stcat")
            loaded.save(converted)
            val reloaded = EmbeddingCatalog.load(converted)
            assertEquals(rows[0], reloaded.metadataFor("id-1"))
            assertNull(reloaded.metadataFor("id-2"))
            assertEquals(rows[2], reloaded.metadataFor("id-3"))
        }
    }

    @Test
    fun npzWithDamagedCompactMetadataLoadsWithoutMetadata() {
        val ids = listOf("id-1", "id-2")
        val block = metaBlock(listOf(meta("1"), meta("2")))
        val truncated = EmbeddingCatalog.fromNpz(compactNpz(ids, block.copyOf(block.size - 3)))
        assertEquals(2, truncated.size)
        assertFalse(truncated.hasMetadata)
        val wrongCount = EmbeddingCatalog.fromNpz(compactNpz(ids, metaBlock(listOf(meta("1")))))
        assertEquals(2, wrongCount.size)
        assertFalse(wrongCount.hasMetadata)
    }

    @Test
    fun npzWithPartialMetadataArraysIgnoresThem() {
        val columns = mapOf("meta_names" to listOf("A", "B"))
        val loaded = EmbeddingCatalog.fromNpz(npz(listOf("id-1", "id-2"), columns))
        assertEquals(2, loaded.size)
        assertFalse(loaded.hasMetadata)
    }
}
