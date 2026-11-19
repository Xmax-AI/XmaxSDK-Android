//
//  QualityHistory.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.stream.quality

import ai.xmax.sdk.RtcProvider
import android.content.Context

/**
 * The successfully applied model and directional levels retained for one hour.
 *
 * Records are isolated by RTC vendor, model, and direction; L2 is used without a valid record.
 *
 * @property readValue The function reading a direction's saved quality record.
 * @property writeValue The function saving a direction's quality level and timestamp.
 * @property now The Unix millisecond clock used to expire history.
 */
internal class QualityHistory(
    private val readValue: (String) -> Entry? = { null },
    private val writeValue: (String, Entry) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
) {

    /**
     * The cached history records by direction.
     */
    private val values = mutableMapOf<String, Entry>()

    /**
     * The provider owning the active history records.
     */
    private var provider = RtcProvider.AGORA

    /**
     * Selects the provider for subsequent history reads and writes.
     *
     * @param provider The provider for the current session.
     */
    @Synchronized
    fun setProvider(provider: RtcProvider) {
        this.provider = provider
    }

    /**
     * Reads a direction's history, returning L2 if absent, expired, or invalid.
     *
     * @param downlink True for downlink, false for uplink.
     * @return The valid saved level, or L2 if absent, expired, or invalid.
     */
    @Synchronized
    fun read(
        downlink: Boolean,
    ): Int {
        val key = "${provider.id}:${if (downlink) "downlink" else "uplink"}"
        val entry = values[key] ?: runCatching { readValue(key) }.getOrNull() ?: return DEFAULT_LEVEL
        val currentTime = now()
        if (entry.level !in 1..QualityTiers.percentages.size || entry.savedAt <= 0 || currentTime < entry.savedAt) {
            return DEFAULT_LEVEL
        }

        return if (currentTime - entry.savedAt < EXPIRATION_MILLIS) entry.level else DEFAULT_LEVEL
    }

    /**
     * Saves a successfully applied level with a one-hour lifetime from now.
     *
     * @param downlink True for downlink, false for uplink.
     * @param level The quality level to apply or retain; 1 is highest.
     */
    @Synchronized
    fun write(
        downlink: Boolean,
        level: Int,
    ) {
        if (level !in 1..QualityTiers.percentages.size) return

        val key = "${provider.id}:${if (downlink) "downlink" else "uplink"}"
        val entry = Entry(
            level,
            now(),
        )
        values[key] = entry
        runCatching { writeValue(
            key,
            entry,
        ) }
    }

    /**
     * A quality history record and its Unix millisecond timestamp.
     *
     * @property level The quality level to apply or retain; 1 is highest.
     * @property savedAt The Unix millisecond timestamp when the level was saved.
     */
    data class Entry(
        val level: Int,
        val savedAt: Long,
    )

    /**
     * The quality history persistence and expiration settings.
     */
    companion object {

        /**
         * The adaptive quality level used without valid history.
         */
        private const val DEFAULT_LEVEL = 2

        /**
         * The maximum history age, in milliseconds.
         */
        private const val EXPIRATION_MILLIS = 60 * 60 * 1000L

        /**
         * Creates local quality history isolated by RTC vendor and model.
         *
         * @param context The Android context used for system services and media resources.
         * @param model The model defining server capabilities and input constraints.
         * @return History isolated by model and transmission direction.
         */
        fun create(
            context: Context,
            model: String,
        ): QualityHistory = runCatching {
            val preferences = context.applicationContext.getSharedPreferences(
                "xmax_quality_v1",
                Context.MODE_PRIVATE,
            )
            QualityHistory(
                readValue = { key ->
                    val storageKey = "${key.substringBefore(':')}:$model:${key.substringAfter(':')}"
                    Entry(
                        level = preferences.getInt(
                            storageKey,
                            DEFAULT_LEVEL,
                        ),
                        savedAt = preferences.getLong(
                            storageKey + ":saved_at",
                            0L,
                        ),
                    )
                },
                writeValue = { key, entry ->
                    val storageKey = "${key.substringBefore(':')}:$model:${key.substringAfter(':')}"
                    preferences.edit()
                        .putInt(
                            storageKey,
                            entry.level,
                        )
                        .putLong(
                            storageKey + ":saved_at",
                            entry.savedAt,
                        )
                        .apply()
                },
            )
        }.getOrElse { QualityHistory() }
    }
}
