package com.scantrader.app.data.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object FriendShareIO {
    /** A share file bigger than this is not a ScanTrader collection. */
    const val MAX_BYTES = 32L * 1024 * 1024
    const val TOO_BIG = "Il file è troppo grande per essere una collezione ScanTrader."
    const val UNREADABLE = "Impossibile leggere il file."

    fun share(context: Context, share: FriendShare) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, FriendShare.fileName(share.sharerName))
        file.writeText(FriendShare.toJson(share), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Collezione ScanTrader di ${share.sharerName}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Condividi collezione"))
    }

    fun read(context: Context, uri: Uri): FriendShare {
        val json = context.contentResolver.openInputStream(uri)?.use { stream ->
            val bytes = stream.readNBytesCompat(MAX_BYTES + 1)
            if (bytes.size > MAX_BYTES) throw IllegalArgumentException(TOO_BIG)
            String(bytes, Charsets.UTF_8)
        } ?: throw IllegalArgumentException(UNREADABLE)
        return FriendShare.parse(json)
    }

    /** The file a VIEW or SEND intent carries, or null when it carries none. */
    fun incomingUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.data
            }
            else -> null
        }
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (total < limit) {
            val read = read(buffer, 0, minOf(buffer.size.toLong(), limit - total).toInt())
            if (read < 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }
}
