package com.scantrader.app.data.catalog

import com.scantrader.app.network.scryfall.ScryfallBusyException
import com.scantrader.app.network.scryfall.ScryfallMissException
import java.io.IOException
import java.net.SocketTimeoutException
import retrofit2.HttpException

/** Why a catalog lookup returned nothing. [log] is the word written in the `ScanTrader` log line. */
enum class CatalogFailureReason(val log: String, val transient: Boolean) {
    /** The online lookup did not answer within the time budget. */
    TIMEOUT("timeout", true),

    /** Scryfall rate-limit cooldown (HTTP 429). */
    BUSY("busy", true),

    /** No connection, DNS or socket error. */
    NETWORK("network", true),

    /** An HTTP error other than 404. */
    HTTP("http", true),

    /** Scryfall answered 404: the card is not there. */
    NOT_FOUND("404", false),

    /** The lookup finished and found nothing. */
    EMPTY("empty", false),
}

/** A Scryfall call failed for a reason that is not "the card does not exist". */
class ScryfallUnavailableException(
    val reason: CatalogFailureReason,
    cause: Throwable? = null,
) : RuntimeException(CatalogFailures.UNAVAILABLE_MESSAGE, cause)

object CatalogFailures {
    const val UNAVAILABLE_MESSAGE = "Scryfall non risponde, riprova"

    fun classify(t: Throwable): CatalogFailureReason = when (t) {
        is ScryfallUnavailableException -> t.reason
        is ScryfallBusyException -> CatalogFailureReason.BUSY
        is ScryfallMissException -> CatalogFailureReason.NOT_FOUND
        is HttpException -> if (t.code() == 404) CatalogFailureReason.NOT_FOUND else CatalogFailureReason.HTTP
        is SocketTimeoutException -> CatalogFailureReason.TIMEOUT
        is IOException -> CatalogFailureReason.NETWORK
        else -> CatalogFailureReason.NETWORK
    }

    /** 404 / cached miss: an honest "no such card", not a failure. */
    fun isMiss(t: Throwable): Boolean = classify(t) == CatalogFailureReason.NOT_FOUND

    /** Busy or unavailable: the user should retry, not fix the name. */
    fun isUnavailable(t: Throwable): Boolean =
        t is ScryfallBusyException || t is ScryfallUnavailableException

    /** Wraps a non-miss failure so callers can tell it from an empty result. */
    fun asUnavailable(t: Throwable): Throwable =
        if (t is ScryfallBusyException || t is ScryfallUnavailableException) t
        else ScryfallUnavailableException(classify(t), t)

    /**
     * One line, no tokens or collection data: game, reason, how long the lookup took, whether
     * another lookup was in flight (`none`, `other` identity, or `same` identity joined), what was asked.
     */
    fun logLine(
        game: String,
        reason: CatalogFailureReason,
        detail: String,
        elapsedMs: Long,
        inflight: String,
    ): String =
        "catalog: no result game=$game reason=${reason.log} ms=$elapsedMs inflight=$inflight $detail"
}