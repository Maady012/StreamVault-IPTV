package com.streamvault.data.maddytv

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MaddyTVFeedTest {

    private fun sampleFeed(): MaddyTVFeed = MaddyTVFeed(
        v = 1,
        generated = "2026-12-25T01:59:58+00:00",
        groups = listOf("Tamil", "Movies"),
        channels = listOf(
            MaddyTVChannel(
                slug = "aastha-tamil", name = "Aastha Tamil", group = "Tamil",
                groups = listOf("Tamil"), logo = "https://example.com/a.png",
                quality = 396, url = "https://example.com/a.m3u8", type = "hls",
                key = "", tvgId = "bh.aastha-tamil", kind = "jw", postId = "123",
                embed = "https://example.com/embed"
            ),
            MaddyTVChannel(
                slug = "kollywood-plus", name = "Sun TV HD", group = "Movies",
                groups = listOf("Movies"), logo = "https://example.com/s.png",
                quality = 1080, url = "https://example.com/sun.mpd", type = "dash",
                key = "3891557f1cb14dedb7545bf52499d748:fb662f742e5f5e0c61a7c1c66d2b019a",
                tvgId = "896", kind = "nxliv", postId = "456", embed = "https://example.com/e"
            )
        ),
        epg = "<tv></tv>",
        stats = MaddyTVStats(catalogued = 2, working = 2, realEpg = 1)
    )

    @Test
    fun `buildM3u emits the exact expected playlist`() {
        val m3u = MaddyTVPlaylistBuilder.buildM3u(sampleFeed())
        val expected = listOf(
            "#EXTM3U",
            "#EXTINF:-1 tvg-id=\"bh.aastha-tamil\" tvg-logo=\"https://example.com/a.png\" " +
                "group-title=\"Tamil\",Aastha Tamil (396p)",
            "#EXTVLCOPT:http-referrer=https://bhoomtv.me/",
            "https://example.com/a.m3u8",
            "#EXTINF:-1 tvg-id=\"896\" tvg-logo=\"https://example.com/s.png\" " +
                "group-title=\"Movies;Premium\",Sun TV HD (1080p)",
            "#KODIPROP:inputstream.adaptive.manifest_type=mpd",
            "#KODIPROP:inputstream.adaptive.license_type=org.w3.clearkey",
            "#KODIPROP:inputstream.adaptive.license_key=" +
                "3891557f1cb14dedb7545bf52499d748:fb662f742e5f5e0c61a7c1c66d2b019a",
            "#EXTVLCOPT:http-referrer=https://bhoomtv.me/",
            "https://example.com/sun.mpd"
        ).joinToString("\n") + "\n"
        assertThat(m3u).isEqualTo(expected)
    }

    @Test
    fun `buildM3u omits quality suffix when quality is null and groups by feed order`() {
        val feed = sampleFeed().copy(
            channels = sampleFeed().channels.map {
                if (it.slug == "aastha-tamil") it.copy(quality = null) else it
            }
        )
        val m3u = MaddyTVPlaylistBuilder.buildM3u(feed)
        assertThat(m3u).contains("group-title=\"Tamil\",Aastha Tamil\n")
        // Tamil group comes before Movies group.
        assertThat(m3u.indexOf("Aastha Tamil")).isLessThan(m3u.indexOf("Sun TV HD"))
    }

    @Test
    fun `premium channels get an extra Premium category and keep their original group`() {
        val m3u = MaddyTVPlaylistBuilder.buildM3u(sampleFeed())
        // kollywood-plus is a curated premium slug -> original group PLUS Premium.
        assertThat(m3u).contains("group-title=\"Movies;Premium\",Sun TV HD")
        // aastha-tamil is not premium -> its group is left untouched.
        assertThat(m3u).contains("group-title=\"Tamil\",Aastha Tamil")
        assertThat(m3u).doesNotContain("group-title=\"Tamil;Premium\"")
    }

    @Test
    fun `decode reverses encode (gzip + xor + base64 round trip)`() {
        val feed = sampleFeed()
        val encoded = MaddyTVFeedDecoder.encode(feed)
        val decoded = MaddyTVFeedDecoder.decode(encoded)
        assertThat(decoded.channels).isEqualTo(feed.channels)
        assertThat(decoded.groups).isEqualTo(feed.groups)
        assertThat(decoded.epg).isEqualTo(feed.epg)
        assertThat(decoded.stats).isEqualTo(feed.stats)
    }

    @Test
    fun `decode tolerates line breaks in the base64 text`() {
        val encoded = MaddyTVFeedDecoder.encode(sampleFeed())
        val wrapped = encoded.chunked(76).joinToString("\n")
        val decoded = MaddyTVFeedDecoder.decode(wrapped)
        assertThat(decoded.channels).hasSize(2)
    }
}