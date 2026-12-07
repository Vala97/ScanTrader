package com.scantrader.app.data.catalog

import com.scantrader.app.data.model.CardCondition

/**
 * Highest share of the Near Mint price each worse condition may show.
 * Values never grow going worse: SP >= MP >= HP >= Poor. Near Mint is always 100.
 */
data class ConditionCaps(
    val slightlyPlayed: Int = DEFAULT_SP,
    val moderatelyPlayed: Int = DEFAULT_MP,
    val heavilyPlayed: Int = DEFAULT_HP,
    val poor: Int = DEFAULT_POOR,
) {
    fun percentFor(condition: CardCondition): Int = when (condition) {
        CardCondition.NEAR_MINT -> 100
        CardCondition.SLIGHTLY_PLAYED -> slightlyPlayed
        CardCondition.MODERATELY_PLAYED -> moderatelyPlayed
        CardCondition.HEAVILY_PLAYED -> heavilyPlayed
        CardCondition.DAMAGED -> poor
    }

    /** Clamped to [RANGE] and made non-increasing from SP down to Poor. */
    fun normalized(): ConditionCaps {
        val sp = slightlyPlayed.coerceIn(RANGE)
        val mp = moderatelyPlayed.coerceIn(RANGE).coerceAtMost(sp)
        val hp = heavilyPlayed.coerceIn(RANGE).coerceAtMost(mp)
        val poor = poor.coerceIn(RANGE).coerceAtMost(hp)
        return ConditionCaps(sp, mp, hp, poor)
    }

    /**
     * Sets one condition. A better condition below the new value is raised to it;
     * a worse condition above it is lowered, so the order always holds.
     */
    fun withPercent(condition: CardCondition, percent: Int): ConditionCaps {
        val value = percent.coerceIn(RANGE)
        val order = WORSE_CONDITIONS
        val index = order.indexOf(condition)
        if (index < 0) return this
        val values = order.map { percentFor(it) }.toMutableList()
        values[index] = value
        for (i in 0 until index) values[i] = maxOf(values[i], value)
        for (i in index + 1 until values.size) values[i] = minOf(values[i], value)
        return ConditionCaps(values[0], values[1], values[2], values[3])
    }

    companion object {
        const val DEFAULT_SP = 80
        const val DEFAULT_MP = 65
        const val DEFAULT_HP = 50
        const val DEFAULT_POOR = 35
        val RANGE = 1..100
        val DEFAULT = ConditionCaps()

        /** Conditions below Near Mint, best first. */
        val WORSE_CONDITIONS = listOf(
            CardCondition.SLIGHTLY_PLAYED,
            CardCondition.MODERATELY_PLAYED,
            CardCondition.HEAVILY_PLAYED,
            CardCondition.DAMAGED,
        )
    }
}

/**
 * CardTrader price per condition.
 *
 * One condition is the median of its cheapest [SAMPLE] listings, so a single
 * odd listing does not set the price. With an even count the lower middle value
 * is used, so a seller asking far too much cannot lift it.
 *
 * Then the condition rule: with a Near Mint price, a worse condition shows at most
 * its share of Near Mint (always computed on the Near Mint price). A real price
 * under that cap is kept. No condition ever costs more than a better one.
 * Without a Near Mint price none is invented; the worse conditions still never
 * exceed a better one.
 */
object ConditionPricing {
    const val SAMPLE = 5

    /** Median of the cheapest [SAMPLE] amounts in cents (lower middle on an even count). */
    fun medianOfCheapest(cents: List<Int>): Int? {
        val sample = cents.filter { it > 0 }.sorted().take(SAMPLE)
        if (sample.isEmpty()) return null
        return sample[(sample.size - 1) / 2]
    }

    /** Cap in cents for [condition] given the Near Mint price, rounded half up. */
    fun capCents(nearMintCents: Int, condition: CardCondition, caps: ConditionCaps): Int {
        val percent = caps.normalized().percentFor(condition)
        return ((nearMintCents.toLong() * percent + 50) / 100).toInt().coerceAtLeast(1)
    }

    /**
     * Applies the rule to the raw medians. Conditions with no listing stay absent.
     */
    fun apply(raw: Map<CardCondition, Int>, caps: ConditionCaps): Map<CardCondition, Int> {
        val out = linkedMapOf<CardCondition, Int>()
        val nearMint = raw[CardCondition.NEAR_MINT]?.takeIf { it > 0 }
        if (nearMint != null) out[CardCondition.NEAR_MINT] = nearMint
        var ceiling: Int? = nearMint
        for (condition in ConditionCaps.WORSE_CONDITIONS) {
            val price = raw[condition]?.takeIf { it > 0 } ?: continue
            var value = price
            if (nearMint != null) value = minOf(value, capCents(nearMint, condition, caps))
            ceiling?.let { value = minOf(value, it) }
            out[condition] = value
            ceiling = value
        }
        return out
    }
}
