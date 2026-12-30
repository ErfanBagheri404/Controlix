package com.erfanbagheri.controlix.data

/**
 * Categories where the automatic power sweep can leave a heating or fan
 * appliance running unattended, so setup never sends a code by itself.
 * TVs, ACs and the rest keep the existing sweep ritual.
 */
object ManualSafety {
    val categories: Set<String> = setOf("fans", "heaters", "fireplaces")

    fun appliesTo(categorySlug: String): Boolean =
        categorySlug.trim().lowercase() in categories

    /** After an accepted power test: fan/heater/fireplace remotes with speed move on to the speed test. */
    fun nextStage(hasSpeed: Boolean): Stage =
        if (hasSpeed) Stage.Speed else Stage.Done

    enum class Stage { Speed, Done }
}
