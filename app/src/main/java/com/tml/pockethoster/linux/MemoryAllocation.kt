package com.tml.pockethoster.linux

/**
 * The RAM a server's .NET runtime may use (its `DOTNET_GCHeapHardLimit`), chosen per server in
 * Server settings → RAM allocation. Pure, so the clamping and the slider steps are unit-tested.
 *
 * - Automatic (no value saved): half of the phone's RAM that is free right now, rounded down to
 *   256 MiB, kept between 768 MiB and 4 GiB (2 GiB when the free RAM is unknown). Under PRoot on
 *   Android the GC needs a hard limit or its first reservation fails (0x8007000E).
 * - A chosen value: 768 MiB to 16 GiB, a fixed range that does not depend on the phone, in steps
 *   of 256 MiB up to 4 GiB and 512 MiB above. A value above ~70 % of the phone's RAM is allowed
 *   but warned about, and more strongly when it exceeds the phone's RAM.
 */
object MemoryAllocation {
    const val MIB = 1024L * 1024
    const val MIN_MB = 768
    const val MAX_MB = 16 * 1024
    const val FINE_STEP_MB = 256
    const val COARSE_STEP_MB = 512
    /** Up to here the slider moves in [FINE_STEP_MB]; above it in [COARSE_STEP_MB]. */
    const val FINE_UNTIL_MB = 4 * 1024

    const val AUTO_MIN_MB = 768
    const val AUTO_MAX_MB = 4 * 1024
    const val AUTO_MAX_32BIT_MB = 1536
    const val AUTO_UNKNOWN_RAM_MB = 2 * 1024

    /** Above this share of the phone's RAM the screen shows a warning. */
    const val HIGH_SHARE = 0.70

    enum class Warning { NONE, HIGH, ABOVE_DEVICE }

    /** Breakdown of device RAM into current usage, planned server allocation, and remaining free RAM. */
    data class Breakdown(
        val totalBytes: Long,
        val availableBytes: Long,
        val usedNowBytes: Long,
        val serverBytes: Long,
        val leftBytes: Long,
        val overAvailableBytes: Long,
        val usedFraction: Float,
        val serverFraction: Float,
        val leftFraction: Float,
    )

    fun breakdown(totalBytes: Long, availableBytes: Long, serverMb: Int): Breakdown {
        val safeTotal = totalBytes.coerceAtLeast(1L)
        val safeAvailable = availableBytes.coerceIn(0L, safeTotal)
        val usedNow = (safeTotal - safeAvailable).coerceAtLeast(0L)
        val server = (serverMb.toLong() * MIB).coerceAtLeast(0L)
        val left = (safeAvailable - server).coerceAtLeast(0L)
        val overAvailable = (server - safeAvailable).coerceAtLeast(0L)
        val barScale = maxOf(safeTotal, usedNow + server).coerceAtLeast(1L).toFloat()
        return Breakdown(
            totalBytes = safeTotal,
            availableBytes = safeAvailable,
            usedNowBytes = usedNow,
            serverBytes = server,
            leftBytes = left,
            overAvailableBytes = overAvailable,
            usedFraction = (usedNow / barScale).coerceIn(0f, 1f),
            serverFraction = (server / barScale).coerceIn(0f, 1f),
            leftFraction = (left / barScale).coerceIn(0f, 1f),
        )
    }

    /** Formats a byte count cleanly as MB (< 1 GB) or GB. */
    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return if (safe < 1024L * MIB) {
            "${safe / MIB} MB"
        } else {
            gb(safe, 1)
        }
    }

    /** Every value the slider offers, ascending: 512, 768, … 4096, 4608, … 16384. */
    val options: List<Int> by lazy {
        val list = mutableListOf<Int>()
        var mb = MIN_MB
        while (mb <= MAX_MB) {
            list += mb
            mb += if (mb < FINE_UNTIL_MB) FINE_STEP_MB else COARSE_STEP_MB
        }
        list
    }

    /** The automatic limit for a phone with [freeRamBytes] of RAM free now (null when unknown). */
    fun automaticMb(freeRamBytes: Long?, is32Bit: Boolean = false): Int {
        val maxMb = if (is32Bit) AUTO_MAX_32BIT_MB else AUTO_MAX_MB
        val free = freeRamBytes?.takeIf { it > 0 } ?: return minOf(AUTO_UNKNOWN_RAM_MB, maxMb)
        val halfMb = free / 2 / MIB
        val rounded = (halfMb / FINE_STEP_MB) * FINE_STEP_MB
        return rounded.coerceIn(AUTO_MIN_MB.toLong(), maxMb.toLong()).toInt()
    }

    /** [mb] clamped to the allowed range and snapped to the nearest slider step. */
    fun clamp(mb: Int): Int {
        val bounded = mb.coerceIn(MIN_MB, MAX_MB)
        return options.minByOrNull { kotlin.math.abs(it - bounded) } ?: bounded
    }

    /** The slider position of [mb] (after clamping). */
    fun indexOf(mb: Int): Int = options.indexOf(clamp(mb)).coerceAtLeast(0)

    /** The limit a run uses: the chosen value (clamped), or the automatic one from [freeRamBytes]. */
    fun effectiveMb(chosenMb: Int?, freeRamBytes: Long?, is32Bit: Boolean = false): Int =
        chosenMb?.let(::clamp) ?: automaticMb(freeRamBytes, is32Bit = is32Bit)

    /** `DOTNET_GCHeapHardLimit` for [mb], as the hex string .NET expects. */
    fun hex(mb: Int): String = "0x" + java.lang.Long.toHexString(mb.toLong() * MIB)

    fun warning(mb: Int, totalRamBytes: Long?): Warning {
        val total = totalRamBytes?.takeIf { it > 0 } ?: return Warning.NONE
        val bytes = mb.toLong() * MIB
        return when {
            bytes > total -> Warning.ABOVE_DEVICE
            bytes > total * HIGH_SHARE -> Warning.HIGH
            else -> Warning.NONE
        }
    }

    /** "512 MB", "1.75 GB", "16 GB": readable sizes for the screen and the console. */
    fun label(mb: Int): String = if (mb < 1024) "$mb MB" else gb(mb.toLong() * MIB)

    /** Bytes as GB with up to two decimals, trailing zeros dropped ("6 GB", "2.1 GB"). */
    fun gb(bytes: Long, decimals: Int = 2): String {
        val value = bytes.toDouble() / (1024.0 * MIB)
        val text = String.format(java.util.Locale.US, "%.${decimals}f", value).trimEnd('0').trimEnd('.')
        return "$text GB"
    }
}
