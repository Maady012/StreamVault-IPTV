package com.streamvault.data.maddytv

import android.content.Context
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.ProviderSetupRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Owns the built-in "MaddyTV" channel source.
 *
 * The feed ships inside the APK as an obfuscated asset (maddytv/feed.b64). On first launch this
 * manager decodes it, writes a standard M3U into app storage, and registers it as an ordinary M3U
 * provider so the normal pipeline (groups, favorites, logos, EPG-by-tvg-id) works.
 *
 * On every launch it checks whether the bundled feed or the playlist-builder logic changed
 * (feed hash + [PLAYLIST_VERSION]); if so it rewrites the playlist file and re-syncs the provider,
 * so updates reach devices that already have the source installed. [refresh] forces the same.
 *
 * The provider id is remembered in a small private SharedPreferences file so we never create a
 * duplicate source. The playlist file lives in its own files/maddytv/ folder, which the app's
 * imported-M3U cleanup (files/m3u_*.m3u) never touches.
 */
@Singleton
class MaddyTVFeedManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val providerRepository: ProviderRepository
) {

    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    private val dir: File by lazy {
        File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }
    }

    private val playlistFile: File by lazy { File(dir, PLAYLIST_NAME) }

    /** The remembered provider id, or -1 when nothing has been preloaded yet. */
    val providerId: Long get() = prefs.getLong(KEY_PROVIDER_ID, -1L)

    /** True once a MaddyTV provider exists and is still present in the database. */
    suspend fun hasProvider(): Boolean {
        val id = providerId
        return id > 0 && providerRepository.getProvider(id) != null
    }

    /**
     * Guarantees the MaddyTV provider exists and its playlist matches the current feed + builder.
     * Creates it on first run; re-syncs in place when the feed or builder version changed.
     * @return the provider id, or -1 if the feed could not be loaded/registered.
     */
    suspend fun ensurePreloaded(): Long = withContext(Dispatchers.IO) {
        val id = providerId
        if (id <= 0 || providerRepository.getProvider(id) == null) return@withContext createProvider()

        // Provider exists — only redo the work when something actually changed.
        val feedText = runCatching { loadFeedText() }.getOrNull() ?: return@withContext id
        val feedHash = sha256(feedText)
        val stale = prefs.getString(KEY_FEED_HASH, null) != feedHash ||
            prefs.getInt(KEY_PLAYLIST_VERSION, 0) != PLAYLIST_VERSION
        if (!stale) return@withContext id

        val m3u = buildM3u(feedText) ?: return@withContext id
        writePlaylist(m3u)
        providerRepository.refreshProviderData(id, force = true)
        remember(feedHash)
        id
    }

    /**
     * Rebuilds the playlist file from the current feed and re-syncs the provider, unconditionally.
     * @return true when the provider was refreshed (or created) successfully.
     */
    suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        var id = providerId
        if (id <= 0 || providerRepository.getProvider(id) == null) {
            id = createProvider()
            if (id <= 0) return@withContext false
        }
        val feedText = runCatching { loadFeedText() }.getOrNull() ?: return@withContext false
        val m3u = buildM3u(feedText) ?: return@withContext false
        writePlaylist(m3u)
        val ok = providerRepository.refreshProviderData(id, force = true) is Result.Success
        if (ok) remember(sha256(feedText))
        ok
    }

    private suspend fun createProvider(): Long {
        val feedText = runCatching { loadFeedText() }.getOrNull() ?: return -1L
        val m3u = buildM3u(feedText) ?: return -1L
        writePlaylist(m3u)
        val playlistUrl = "file://" + playlistFile.absolutePath.replace(File.separatorChar, '/')
        return when (
            val result = providerRepository.setupProvider(
                ProviderSetupRequest.Configured(
                    name = PROVIDER_NAME,
                    configuration = M3uConfig(playlistUrl = playlistUrl)
                )
            )
        ) {
            is Result.Success -> {
                prefs.edit()
                    .putLong(KEY_PROVIDER_ID, result.data.id)
                    .putInt(KEY_PLAYLIST_VERSION, PLAYLIST_VERSION)
                    .apply()
                remember(sha256(feedText))
                result.data.id
            }
            is Result.Error -> {
                if (playlistFile.exists()) playlistFile.delete()
                -1L
            }
            Result.Loading -> -1L
        }
    }

    private fun remember(feedHash: String) {
        prefs.edit()
            .putString(KEY_FEED_HASH, feedHash)
            .putInt(KEY_PLAYLIST_VERSION, PLAYLIST_VERSION)
            .apply()
    }

    /** The raw feed text. Reads the bundled asset; the in-app scraper will replace this source. */
    private fun loadFeedText(): String =
        context.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun buildM3u(feedText: String): String? = runCatching {
        MaddyTVPlaylistBuilder.buildM3u(MaddyTVFeedDecoder.decode(feedText))
    }.getOrNull()

    /** Atomic replace: write a temp file then rename over the target. */
    private fun writePlaylist(m3u: String) {
        val temp = File(dir, "$PLAYLIST_NAME.tmp")
        temp.writeText(m3u, Charsets.UTF_8)
        if (!temp.renameTo(playlistFile)) {
            playlistFile.delete()
            temp.renameTo(playlistFile)
        }
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val PROVIDER_NAME = "MaddyTV"

        /**
         * Bump whenever the playlist-builder output format changes (new categories, attribute
         * changes, etc.) so already-installed sources get rebuilt on next launch.
         */
        const val PLAYLIST_VERSION = 1

        private const val PREFS_NAME = "maddytv_feed"
        private const val KEY_PROVIDER_ID = "provider_id"
        private const val KEY_FEED_HASH = "feed_hash"
        private const val KEY_PLAYLIST_VERSION = "playlist_version"
        private const val DIR_NAME = "maddytv"
        private const val PLAYLIST_NAME = "maddytv.m3u"
        private const val ASSET_PATH = "maddytv/feed.b64"
    }
}