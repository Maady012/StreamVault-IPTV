package com.streamvault.data.maddytv

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Decoded contents of the obfuscated MaddyTV feed (feed.b64).
 *
 * The feed is produced by the companion scraper and consumed only by this app:
 * base64 -> XOR -> gzip -> this JSON. Field names mirror the scraper's payload exactly.
 * Every field has a safe default so a missing/renamed key never crashes a parse.
 */
@Serializable
data class MaddyTVFeed(
    val v: Int = 1,
    val generated: String = "",
    /** Ordered list of group display names used for playlist ordering. */
    val groups: List<String> = emptyList(),
    val channels: List<MaddyTVChannel> = emptyList(),
    /** XMLTV guide document (may be empty). */
    val epg: String = "",
    val stats: MaddyTVStats = MaddyTVStats()
)

@Serializable
data class MaddyTVStats(
    val catalogued: Int = 0,
    val working: Int = 0,
    @SerialName("real_epg") val realEpg: Int = 0
)

@Serializable
data class MaddyTVChannel(
    val slug: String = "",
    val name: String = "",
    /** Primary group display name (one entry of [MaddyTVFeed.groups]). */
    val group: String = "",
    /** Every group display name this channel belongs to. */
    val groups: List<String> = emptyList(),
    val logo: String = "",
    /** Measured video height in px, or null when unknown. */
    val quality: Int? = null,
    val url: String = "",
    /** "hls" or "dash". */
    val type: String = "hls",
    /** ClearKey as "KIDHEX:KEYHEX", or empty. */
    val key: String = "",
    @SerialName("tvg_id") val tvgId: String = "",
    val kind: String = "",
    @SerialName("post_id") val postId: String = "",
    /** Player embed page URL, used for on-demand token refresh. */
    val embed: String = "",
    /** True when this entry was carried over from a previous feed because it failed to refresh. */
    val stale: Boolean = false,
    @SerialName("stale_since") val staleSince: Double? = null
) {
    val isDash: Boolean
        get() = type.equals("dash", ignoreCase = true) || url.contains(".mpd", ignoreCase = true)

    val hasClearKey: Boolean
        get() = key.isNotBlank()
}