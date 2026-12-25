package com.streamvault.data.maddytv

/**
 * Turns a decoded [MaddyTVFeed] into a standard M3U playlist that the app's existing M3U
 * pipeline (M3uParser + M3uPlaybackMetadata) consumes directly.
 *
 * Output contract (verified against the parser):
 *  - `#EXTINF:-1 tvg-id=".." tvg-logo=".." group-title="..",Name (Qp)`
 *    tvg-id -> EPG channel id, tvg-logo -> artwork, group-title -> category.
 *  - DASH channels get `#KODIPROP:inputstream.adaptive.manifest_type=mpd`; when a ClearKey key is
 *    present also `license_type=org.w3.clearkey` + `license_key=KIDHEX:KEYHEX` (the exact forms
 *    M3uPlaybackMetadata.parseDrmScheme / parseClearKeyPairs accept).
 *  - Every entry gets `#EXTVLCOPT:http-referrer=https://bhoomtv.me/` (the streams require it).
 */
object MaddyTVPlaylistBuilder {

    private const val REFERER = "https://bhoomtv.me/"
    private const val EXTINF = "#EXTINF:-1 "

    /** Extra category tag added on top of a channel's original group(s). */
    private const val PREMIUM_GROUP = "Premium"

    /**
     * Curated "Premium" channels — the major networks across Tamil, Infotainment and English.
     * Each gets an extra `Premium` category tag; they ALSO remain in their original groups.
     * Edit this set (by slug) to change what appears in the Premium folder.
     */
    private val PREMIUM_SLUGS: Set<String> = setOf(
        // Tamil premium networks
        "kollywood-plus",   // Sun TV HD
        "kollywood-tv",     // Star Vijay HD
        "colors-tamil-hd",  // Colors Tamil HD
        "tamil-thirai",     // Zee Thirai
        "jaya-tv-hd",       // Jaya TV HD
        "kalaignar-tv",     // Kalaignar TV
        "raj-digital-plus", // Raj Digital Plus
        "polimer-tv",       // Polimer TV
        // Discovery family
        "discovery-channel", "discovery-hd", "discovery-tamil", "discovery-tamil-2",
        "investigation-discovery-hd", "discovery-science", "discovery-turbo",
        "discovery-turbo-tv", "discovery-kids",
        // Animal Planet
        "animal-planet", "animal-planet-hd",
        // History family
        "history", "history-2", "history-tv18-hd", "history-warfare", "history-connect",
        "history-hunters", "modern-marvels", "alone-by-history",
        "modern-innovations-by-history", "xtreme-outdoor-by-history",
        // TLC / National Geographic / Food / Crime / Travel
        "tlc", "tlc-hd", "national-geographic", "food-network",
        "ae-crime-360", "crime-investigation", "travelxp-hd-eng", "travelxp-4k-hdr",
        // English premium
        "hallmark-channel", "hallmark-family", "hallmark-mystery", "lifetime"
    )

    /** Builds the full M3U document. Channels with a blank URL are skipped. */
    fun buildM3u(feed: MaddyTVFeed): String {
        val byGroup = HashMap<String, MutableList<MaddyTVChannel>>()
        for (ch in feed.channels) {
            if (ch.url.isBlank()) continue
            byGroup.getOrPut(ch.group) { mutableListOf() }.add(ch)
        }

        // Ordered groups from the feed, plus any group present on channels but missing from the list.
        val orderedGroups = ArrayList<String>(feed.groups.size + byGroup.size)
        orderedGroups.addAll(feed.groups)
        for (g in byGroup.keys) if (g !in orderedGroups) orderedGroups.add(g)

        val sb = StringBuilder(feed.channels.size * 160 + 16)
        sb.append("#EXTM3U\n")
        for (group in orderedGroups) {
            val channels = byGroup[group] ?: continue
            channels.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }
            for (ch in channels) {
                val qualitySuffix = ch.quality?.takeIf { it > 0 }?.let { " (${it}p)" }.orEmpty()
                val tvgId = sanitizeAttr(ch.tvgId.ifBlank { "bh.${ch.slug}" })
                val logo = sanitizeAttr(ch.logo)
                // Premium channels carry their original group PLUS a "Premium" secondary tag,
                // so they appear in the Premium folder and stay in their original folder.
                val groupTitleValue =
                    if (ch.slug in PREMIUM_SLUGS) "$group;$PREMIUM_GROUP" else group
                val groupTitle = sanitizeAttr(groupTitleValue)
                val name = sanitizeValue(ch.name.ifBlank { ch.slug })
                sb.append(EXTINF)
                    .append("tvg-id=\"").append(tvgId).append("\" ")
                    .append("tvg-logo=\"").append(logo).append("\" ")
                    .append("group-title=\"").append(groupTitle).append("\",")
                    .append(name).append(qualitySuffix).append('\n')
                if (ch.isDash) {
                    sb.append("#KODIPROP:inputstream.adaptive.manifest_type=mpd\n")
                    if (ch.hasClearKey) {
                        sb.append("#KODIPROP:inputstream.adaptive.license_type=org.w3.clearkey\n")
                        sb.append("#KODIPROP:inputstream.adaptive.license_key=")
                            .append(sanitizeValue(ch.key)).append('\n')
                    }
                }
                sb.append("#EXTVLCOPT:http-referrer=").append(REFERER).append('\n')
                sb.append(sanitizeValue(ch.url)).append('\n')
            }
        }
        return sb.toString()
    }

    /** Attribute values sit inside double quotes: drop newlines, swap any quote for a single quote. */
    private fun sanitizeAttr(value: String): String =
        value.replace("\r", "").replace("\n", "").replace("\"", "'")

    /** Free-text values (name, url, key): drop newlines and trim. */
    private fun sanitizeValue(value: String): String =
        value.replace("\r", "").replace("\n", "").trim()
}