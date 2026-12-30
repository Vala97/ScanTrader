package com.scantrader.app.vision

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipFile
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Card data stored next to a gallery id, so the gallery can propose the card
 * without asking Scryfall or TCGdex. English name only.
 */
data class CardMeta(
    val name: String,
    val setCode: String,
    val setName: String,
    val collectorNumber: String,
    val imageUrl: String,
)

/**
 * On-device nearest-neighbour gallery of L2-normalised Milo embeddings.
 * Packed as `.stcat` for fast reload after the first NPZ conversion.
 *
 * `.stcat` stays version 1. A catalog may carry an optional metadata block
 * after the ids (see [GalleryMetadata]). Readers that stop after the ids,
 * including every app already installed, ignore it.
 */
class EmbeddingCatalog private constructor(
    val cardIds: Array<String>,
    private val embeddings: FloatArray,
    val dim: Int,
    private val metadata: GalleryMetadata? = null,
) {
    val size: Int get() = cardIds.size

    /** True when at least one id has metadata. */
    val hasMetadata: Boolean get() = metadata != null && metadata.presentCount > 0

    private val indexById: HashMap<String, Int> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val map = HashMap<String, Int>(cardIds.size * 2)
        for (i in cardIds.indices) map.putIfAbsent(cardIds[i], i)
        map
    }

    /** Metadata for [cardId], or null when the catalog has none for it. */
    fun metadataFor(cardId: String): CardMeta? {
        val meta = metadata ?: return null
        val index = indexById[cardId] ?: return null
        return meta.get(index)
    }

    internal fun metadataAt(index: Int): CardMeta? = metadata?.get(index)

    data class Hit(val cardId: String, val score: Float)

    fun search(query: FloatArray, topK: Int = 8): List<Hit> {
        require(query.size == dim)
        val k = min(topK, size).coerceAtLeast(0)
        if (k == 0) return emptyList()
        val bestScores = FloatArray(k) { Float.NEGATIVE_INFINITY }
        val bestIndex = IntArray(k) { -1 }
        var threshold = Float.NEGATIVE_INFINITY
        for (i in 0 until size) {
            val base = i * dim
            var dot = 0f
            for (d in 0 until dim) {
                dot += embeddings[base + d] * query[d]
            }
            if (dot <= threshold && bestIndex[k - 1] >= 0) continue
            // Insert into sorted top-k (descending).
            var pos = k - 1
            while (pos > 0 && dot > bestScores[pos - 1]) {
                bestScores[pos] = bestScores[pos - 1]
                bestIndex[pos] = bestIndex[pos - 1]
                pos--
            }
            if (dot > bestScores[pos] || bestIndex[pos] < 0) {
                bestScores[pos] = dot
                bestIndex[pos] = i
            }
            threshold = bestScores[k - 1]
        }
        return (0 until k)
            .filter { bestIndex[it] >= 0 }
            .map { Hit(cardIds[bestIndex[it]], bestScores[it]) }
    }

    fun save(file: File) {
        DataOutputStream(FileOutputStream(file).buffered()).use { out ->
            val magic = MAGIC.toByteArray(Charsets.US_ASCII)
            require(magic.size == 8)
            out.write(magic)
            out.writeInt(VERSION)
            out.writeInt(size)
            out.writeInt(dim)
            for (v in embeddings) out.writeFloat(v)
            for (id in cardIds) {
                val bytes = id.toByteArray(Charsets.UTF_8)
                require(bytes.size <= 65535)
                out.writeShort(bytes.size)
                out.write(bytes)
            }
            val meta = metadata
            if (meta != null && meta.presentCount > 0) {
                out.write(meta.encode(size))
            }
        }
    }

    companion object {
        /** Exactly 8 ASCII bytes. */
        private const val MAGIC = "STCAT10\u0000"
        private const val VERSION = 1
        const val EMBED_DIM = 128

        /** Optional arrays in a Magic `.npz`, in [CardMeta] field order. */
        internal val NPZ_META_ENTRIES = listOf(
            "meta_names.npy",
            "meta_sets.npy",
            "meta_set_names.npy",
            "meta_numbers.npy",
            "meta_images.npy",
        )

        fun create(
            ids: Array<String>,
            embeddings: FloatArray,
            dim: Int,
            metadata: List<CardMeta?>? = null,
        ): EmbeddingCatalog =
            EmbeddingCatalog(ids, embeddings, dim, metadata?.let { GalleryMetadata.fromList(it, ids.size) })

        /**
         * One gallery from several catalogs of the same dimension.
         * Later catalogs override the same card id. A different dimension is skipped.
         * Metadata follows the catalog that wins the id.
         */
        fun combine(parts: List<EmbeddingCatalog>): EmbeddingCatalog? {
            val usable = parts.filter { it.size > 0 && it.dim > 0 }
            if (usable.isEmpty()) return null
            val dim = usable.first().dim
            val byId = LinkedHashMap<String, FloatArray>()
            val metaById = HashMap<String, CardMeta?>()
            for (cat in usable) {
                if (cat.dim != dim) continue
                for (i in cat.cardIds.indices) {
                    val from = i * dim
                    byId[cat.cardIds[i]] = cat.embeddings.copyOfRange(from, from + dim)
                    metaById[cat.cardIds[i]] = cat.metadataAt(i)
                }
            }
            if (byId.isEmpty()) return null
            val ids = byId.keys.toTypedArray()
            val flat = FloatArray(ids.size * dim)
            var offset = 0
            for (vec in byId.values) {
                System.arraycopy(vec, 0, flat, offset, dim)
                offset += dim
            }
            val metas = ids.map { metaById[it] }
            val meta = if (metas.any { it != null }) GalleryMetadata.fromList(metas, ids.size) else null
            return EmbeddingCatalog(ids, flat, dim, meta)
        }

        fun fromNpz(npzFile: File): EmbeddingCatalog {
            ZipFile(npzFile).use { zip ->
                val embEntry = zip.getEntry("embeddings.npy")
                    ?: error("embeddings.npy missing in ${npzFile.name}")
                val idsEntry = zip.getEntry("card_ids.npy")
                    ?: error("card_ids.npy missing in ${npzFile.name}")
                val matrix = zip.getInputStream(embEntry).use { NpyReader.readFloatMatrix(it) }
                val ids = zip.getInputStream(idsEntry).use { NpyReader.readUnicode1D(it) }
                require(matrix.rows == ids.size) {
                    "embeddings rows ${matrix.rows} != ids ${ids.size}"
                }
                require(matrix.cols == EMBED_DIM) { "Expected dim $EMBED_DIM, got ${matrix.cols}" }
                val meta = readNpzMetadata(zip, ids.size)
                return EmbeddingCatalog(ids, matrix.data, matrix.cols, meta)
            }
        }

        /** Deflated META1 block inside a Magic npz, same bytes as the .stcat tail. */
        internal const val NPZ_META_BLOCK_ENTRY = "gallery_meta.bin"

        /** Missing, partial, or mismatched metadata leaves the gallery without metadata. */
        private fun readNpzMetadata(zip: ZipFile, count: Int): GalleryMetadata? = try {
            val block = zip.getEntry(NPZ_META_BLOCK_ENTRY)
            if (block != null) {
                readNpzMetadataBlock(zip, block, count)
            } else {
                readNpzMetadataArrays(zip, count)
            }
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) throw t
            null
        }

        private fun readNpzMetadataBlock(zip: ZipFile, entry: java.util.zip.ZipEntry, count: Int): GalleryMetadata? {
            val data = zip.getInputStream(entry).use { it.readBytes() }
            if (data.size < GalleryMetadata.MARKER.size + 4) return null
            if (!GalleryMetadata.MARKER.indices.all { data[it] == GalleryMetadata.MARKER[it] }) return null
            val blockCount = java.nio.ByteBuffer.wrap(data, GalleryMetadata.MARKER.size, 4)
                .order(java.nio.ByteOrder.BIG_ENDIAN).int
            if (blockCount != count) return null
            return GalleryMetadata.decode(data.copyOfRange(GalleryMetadata.MARKER.size + 4, data.size), count)
        }

        /** Five unicode arrays written by the first, unreleased metadata build. */
        private fun readNpzMetadataArrays(zip: ZipFile, count: Int): GalleryMetadata? = try {
            val entries = NPZ_META_ENTRIES.map { zip.getEntry(it) }
            if (entries.any { it == null }) {
                null
            } else {
                val columns = entries.map { entry ->
                    zip.getInputStream(entry).use { NpyReader.readUnicode1D(it) }
                }
                if (columns.any { it.size != count }) {
                    null
                } else {
                    GalleryMetadata.fromList(
                        List(count) { i ->
                            CardMeta(
                                name = columns[0][i],
                                setCode = columns[1][i],
                                setName = columns[2][i],
                                collectorNumber = columns[3][i],
                                imageUrl = columns[4][i],
                            )
                        },
                        count,
                    )
                }
            }
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) throw t
            null
        }

        fun load(file: File): EmbeddingCatalog {
            DataInputStream(FileInputStream(file).buffered()).use { input ->
                val magicBytes = ByteArray(8)
                input.readFully(magicBytes)
                require(magicBytes.toString(Charsets.US_ASCII) == MAGIC) { "Bad stcat magic" }
                val version = input.readInt()
                require(version == VERSION) { "Unsupported stcat version $version" }
                val count = input.readInt()
                val dim = input.readInt()
                require(count >= 0 && dim > 0 && count.toLong() * dim <= Int.MAX_VALUE) {
                    "Bad stcat size $count x $dim"
                }
                // Bulk read: one readFloat per value took ~14 s for Magic.
                val embeddings = NpyReader.readFloats(input, count * dim, order = java.nio.ByteOrder.BIG_ENDIAN)
                val ids = Array(count) {
                    val len = input.readUnsignedShort()
                    val bytes = ByteArray(len)
                    input.readFully(bytes)
                    bytes.toString(Charsets.UTF_8)
                }
                val metadata = readTrailingMetadata(input, count)
                return EmbeddingCatalog(ids, embeddings, dim, metadata)
            }
        }

        /**
         * Optional block after the ids. Anything missing, truncated, or malformed
         * means "no metadata": the ids and embeddings are still used.
         */
        private fun readTrailingMetadata(input: DataInputStream, count: Int): GalleryMetadata? = try {
            val marker = ByteArray(GalleryMetadata.MARKER.size)
            input.readFully(marker)
            if (!marker.contentEquals(GalleryMetadata.MARKER)) {
                null
            } else {
                val blockCount = input.readInt()
                if (blockCount != count) {
                    null
                } else {
                    val blob = ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        blob.write(buffer, 0, n)
                    }
                    GalleryMetadata.decode(blob.toByteArray(), count)
                }
            }
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) throw t
            null
        }

        fun l2Normalize(vector: FloatArray): FloatArray {
            var sum = 0f
            for (v in vector) sum += v * v
            val inv = if (sum > 0f) 1f / sqrt(sum) else 0f
            return FloatArray(vector.size) { i -> vector[i] * inv }
        }
    }
}

/**
 * Metadata block, appended to a version 1 `.stcat` after the ids:
 *
 *     "META1" (5 ASCII bytes), int32 count (== catalog count),
 *     then count records, one per id in the same order:
 *       byte present (0 = no metadata for this id, 1 = five strings follow),
 *       if present: name, set, set name, collector number, image URL,
 *       each as uint16 UTF-8 byte length + bytes.
 *
 * Kept packed (UTF-8 bytes + offsets) so a 114k-card Magic gallery does not
 * hold five String objects per card; strings are built on lookup.
 */
internal class GalleryMetadata private constructor(
    private val blob: ByteArray,
    private val starts: IntArray,
    private val ends: IntArray,
    val presentCount: Int,
) {
    fun get(index: Int): CardMeta? {
        if (index < 0 || index >= starts.size) return null
        val start = starts[index]
        if (start < 0) return null
        return try {
            var p = start
            val fields = Array(5) { "" }
            for (f in 0 until 5) {
                val len = ((blob[p].toInt() and 0xff) shl 8) or (blob[p + 1].toInt() and 0xff)
                p += 2
                fields[f] = String(blob, p, len, Charsets.UTF_8)
                p += len
            }
            if (p > ends[index] || fields[0].isBlank()) {
                null
            } else {
                CardMeta(fields[0], fields[1], fields[2], fields[3], fields[4])
            }
        } catch (t: RuntimeException) {
            null
        }
    }

    fun encode(count: Int): ByteArray {
        val out = ByteArrayOutputStream(blob.size + count + 16)
        out.write(MARKER)
        out.write((count ushr 24) and 0xff)
        out.write((count ushr 16) and 0xff)
        out.write((count ushr 8) and 0xff)
        out.write(count and 0xff)
        for (i in 0 until count) {
            val start = if (i < starts.size) starts[i] else -1
            if (start < 0) {
                out.write(0)
            } else {
                out.write(1)
                out.write(blob, start, ends[i] - start)
            }
        }
        return out.toByteArray()
    }

    companion object {
        val MARKER = "META1".toByteArray(Charsets.US_ASCII)

        private fun writeField(out: ByteArrayOutputStream, value: String): Boolean {
            val bytes = value.toByteArray(Charsets.UTF_8)
            if (bytes.size > 65535) return false
            out.write((bytes.size ushr 8) and 0xff)
            out.write(bytes.size and 0xff)
            out.write(bytes)
            return true
        }

        fun fromList(items: List<CardMeta?>, count: Int): GalleryMetadata? {
            if (items.size != count) return null
            val blob = ByteArrayOutputStream()
            val starts = IntArray(count) { -1 }
            val ends = IntArray(count)
            var present = 0
            for (i in 0 until count) {
                val item = items[i] ?: continue
                if (item.name.isBlank()) continue
                val fields = listOf(item.name, item.setCode, item.setName, item.collectorNumber, item.imageUrl)
                if (fields.any { it.toByteArray(Charsets.UTF_8).size > 65535 }) continue
                val start = blob.size()
                for (field in fields) writeField(blob, field)
                starts[i] = start
                ends[i] = blob.size()
                present++
            }
            if (present == 0) return null
            return GalleryMetadata(blob.toByteArray(), starts, ends, present)
        }

        /** Decode the bytes after marker and count. Null when truncated or malformed. */
        fun decode(data: ByteArray, count: Int): GalleryMetadata? {
            val starts = IntArray(count) { -1 }
            val ends = IntArray(count)
            val blob = ByteArrayOutputStream()
            var p = 0
            var present = 0
            for (i in 0 until count) {
                if (p >= data.size) return null
                val flag = data[p].toInt() and 0xff
                p++
                if (flag == 0) continue
                if (flag != 1) return null
                starts[i] = blob.size()
                for (f in 0 until 5) {
                    if (p + 2 > data.size) return null
                    val len = ((data[p].toInt() and 0xff) shl 8) or (data[p + 1].toInt() and 0xff)
                    p += 2
                    if (p + len > data.size) return null
                    blob.write(len ushr 8)
                    blob.write(len and 0xff)
                    blob.write(data, p, len)
                    p += len
                }
                ends[i] = blob.size()
                present++
            }
            if (present == 0) return null
            return GalleryMetadata(blob.toByteArray(), starts, ends, present)
        }
    }
}
