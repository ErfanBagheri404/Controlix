package com.erfanbagheri.controlix.feature

import android.content.Intent

/**
 * Issue #53/#28 — the parsed form of one `com.erfanbagheri.controlix.TRANSMIT`
 * broadcast.
 *
 * Two shapes are accepted, and both are validated here so [ExternalReceiver]
 * never has to guess:
 *  - button: a remote (`remote_id` or `remote_name`) plus `button`
 *  - raw: a `carrier_hz` (or its `frequency` alias) plus a `pattern` of
 *    positive microsecond durations starting with a mark
 *
 * Raw limits follow IR Blaster's published contract: 10-100 kHz, 1-4096
 * durations, under 2 s total, 32,768-character pattern text. A pattern may
 * end on a mark; the transmit path pads it.
 *
 * Parsing is pure: [Extras] is the only thing that touches an Intent, so the
 * rules are unit-tested without Robolectric and every malformed broadcast
 * returns null instead of throwing.
 */
data class ExternalCommand(
    val remoteName: String?,
    val remoteId: Int?,
    val buttonName: String?,
    val carrierHz: Int?,
    val pattern: IntArray?,
    val repeat: Int,
) {
    /** True when this fires a stored button rather than a raw burst. */
    val isButton: Boolean get() = !buttonName.isNullOrBlank() && (remoteId != null || !remoteName.isNullOrBlank())

    /** The extras of one broadcast. Ints may also arrive as strings. */
    interface Extras {
        fun string(key: String): String?
        fun int(key: String): Int?
        fun intArray(key: String): IntArray?
    }

    override fun equals(other: Any?): Boolean = this === other ||
        other is ExternalCommand && remoteName == other.remoteName && remoteId == other.remoteId &&
            buttonName == other.buttonName && carrierHz == other.carrierHz &&
            pattern.contentEquals(other.pattern) && repeat == other.repeat

    override fun hashCode(): Int {
        var h = remoteName?.hashCode() ?: 0
        h = h * 31 + (remoteId ?: 0)
        h = h * 31 + (buttonName?.hashCode() ?: 0)
        h = h * 31 + (carrierHz ?: 0)
        h = h * 31 + (pattern?.contentHashCode() ?: 0)
        return h * 31 + repeat
    }

    companion object {
        const val ACTION = "com.erfanbagheri.controlix.TRANSMIT"
        const val MIN_CARRIER_HZ = 10_000
        const val MAX_CARRIER_HZ = 100_000
        const val MAX_REPEAT = 10

        /** Longest accepted burst. */
        const val MAX_PATTERN_LEN = 4_096

        /** Shell-friendly text extras cannot exceed this many characters. */
        const val MAX_PATTERN_TEXT = 32_768

        /** One raw burst must finish inside ConsumerIrManager's 2 s window. */
        const val MAX_BURST_US = 2_000_000

        /** Reads the extras off an Intent. Ints may also arrive as strings. */
        fun parse(intent: Intent): ExternalCommand? = parse(
            object : Extras {
                override fun string(key: String) = intent.getStringExtra(key)?.trim()

                // adb `--es repeat 3` and Tasker's string extras both land
                // here, so a numeric string counts as the int it spells.
                override fun int(key: String) =
                    intent.getStringExtra(key)?.trim()?.toIntOrNull() ?: intent.getIntExtra(key, Int.MIN_VALUE)
                        .takeUnless { it == Int.MIN_VALUE }

                override fun intArray(key: String) =
                    intent.getIntArrayExtra(key) ?: intent.getStringExtra(key)?.let(::parsePatternText)
            },
        )

        /** Null for anything malformed — never throws on hostile extras. */
        fun parse(extras: Extras): ExternalCommand? {
            val remoteName = extras.string(EXTRA_REMOTE_NAME)?.takeIf { it.isNotBlank() }
            val remoteId = extras.int(EXTRA_REMOTE_ID)?.takeIf { it > 0 }
            val buttonName = extras.string(EXTRA_BUTTON)?.takeIf { it.isNotBlank() }
            // `frequency` is what IR Blaster tasks send; `carrier_hz` stays
            // canonical for existing Controlix tasks.
            val carrierHz = extras.int(EXTRA_CARRIER_HZ) ?: extras.int(EXTRA_FREQUENCY)
            val pattern = extras.intArray(EXTRA_PATTERN)?.takeIf(::isValidPattern)
            val repeat = (extras.int(EXTRA_REPEAT) ?: 1).coerceIn(1, MAX_REPEAT)

            val button = buttonName != null && (remoteId != null || remoteName != null)
            val raw = carrierHz != null &&
                carrierHz in MIN_CARRIER_HZ..MAX_CARRIER_HZ && pattern != null
            if (!button && !raw) return null

            return ExternalCommand(remoteName, remoteId, buttonName, carrierHz, pattern, repeat)
        }

        const val EXTRA_REMOTE_ID = "remote_id"
        const val EXTRA_REMOTE_NAME = "remote_name"
        const val EXTRA_BUTTON = "button"
        const val EXTRA_CARRIER_HZ = "carrier_hz"
        const val EXTRA_FREQUENCY = "frequency"
        const val EXTRA_PATTERN = "pattern"
        const val EXTRA_REPEAT = "repeat"
        const val EXTRA_TOKEN = "token"

        /**
         * Issue #95 — the receiver is exported, so a gate any app can reach is
         * no gate at all. When the user sets a token, every broadcast must
         * carry it. An empty expected token keeps the pre-#95 behaviour, so
         * existing Tasker tasks keep working until the user opts in.
         *
         * Compared via [java.security.MessageDigest.isEqual] (constant time) so
         * a wrong guess leaks nothing about the right token. Pure: unit-tested
         * off-device.
         */
        fun tokenMatches(expected: String, supplied: String?): Boolean =
            expected.isEmpty() ||
                (supplied != null &&
                    java.security.MessageDigest.isEqual(
                        expected.toByteArray(Charsets.UTF_8),
                        supplied.toByteArray(Charsets.UTF_8),
                    ))

        /**
         * 1..MAX_PATTERN_LEN strictly positive durations, total under 2 s.
         * Odd lengths are allowed (a burst ending on a mark); the transmit
         * path pads the trailing gap.
         */
        fun isValidPattern(pattern: IntArray?): Boolean {
            if (pattern == null || pattern.size !in 1..MAX_PATTERN_LEN) return false
            var total = 0L
            for (duration in pattern) {
                if (duration <= 0) return false
                total += duration
                if (total > MAX_BURST_US) return false
            }
            return true
        }

        /**
         * `adb shell` cannot pass an int array, so `--es pattern "100,200,300"`
         * is the shell-friendly form. Commas and whitespace both separate.
         * Bad tokens fail the whole burst; text and token counts are capped.
         */
        internal fun parsePatternText(raw: String): IntArray? {
            if (raw.length > MAX_PATTERN_TEXT) return null
            val tokens = raw.split(',', ' ', '\t', '\n', '\r').filter { it.isNotBlank() }
            if (tokens.isEmpty() || tokens.size > MAX_PATTERN_LEN) return null
            val out = IntArray(tokens.size)
            for (i in tokens.indices) out[i] = tokens[i].trim().toIntOrNull() ?: return null
            return out
        }
    }
}
