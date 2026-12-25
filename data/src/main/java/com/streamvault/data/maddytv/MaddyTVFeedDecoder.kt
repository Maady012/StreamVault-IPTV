package com.streamvault.data.maddytv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.json.Json

/**
 * Decodes the obfuscated MaddyTV feed text into [MaddyTVFeed].
 *
 * Encoding (mirrors the scraper): gzip(JSON) -> XOR with [XKEY] -> base64.
 * Decoding reverses it: strip whitespace -> base64 -> XOR -> gunzip -> JSON.
 *
 * Uses [java.util.Base64] and [java.util.zip] streams, the same APIs the rest of the data
 * module uses (covered by core-library desugaring at runtime and natively in JVM tests).
 */
object MaddyTVFeedDecoder {

    /** XOR key shared with the feed scraper. Must stay in sync with scraper.py `XKEY`. */
    val XKEY: ByteArray = "maddy-tv-feed-v1-2026".toByteArray(Charsets.US_ASCII)

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    private val jsonEncodeDefaults = Json { encodeDefaults = true }

    /** Decodes feed text (with or without line breaks) into a [MaddyTVFeed]. */
    fun decode(base64Text: String): MaddyTVFeed {
        val cleaned = buildString(base64Text.length) {
            base64Text.forEach { ch -> if (!ch.isWhitespace()) append(ch) }
        }
        val xored = Base64.getDecoder().decode(cleaned)
        val raw = ByteArray(xored.size) { i ->
            (xored[i].toInt() xor XKEY[i % XKEY.size].toInt()).toByte()
        }
        val text = GZIPInputStream(ByteArrayInputStream(raw)).use { it.readBytes() }
            .toString(Charsets.UTF_8)
        return json.decodeFromString(MaddyTVFeed.serializer(), text)
    }

    /** Encodes a [MaddyTVFeed] back into feed text (used by tests and by the in-app scraper). */
    fun encode(feed: MaddyTVFeed): String {
        val jsonString = jsonEncodeDefaults.encodeToString(MaddyTVFeed.serializer(), feed)
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(jsonString.toByteArray(Charsets.UTF_8)) }
        val raw = out.toByteArray()
        val xored = ByteArray(raw.size) { i ->
            (raw[i].toInt() xor XKEY[i % XKEY.size].toInt()).toByte()
        }
        return Base64.getEncoder().encodeToString(xored)
    }
}