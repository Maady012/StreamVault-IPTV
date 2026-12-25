package com.streamvault.data.maddytv

import android.content.Context
import com.streamvault.domain.model.M3uConfig
import com.streamvault.domain.model.Result
import com.streamvault.domain.repository.ProviderRepository
import com.streamvault.domain.repository.ProviderSetupRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Owns the built-in "MaddyTV" channel source.
 *
 * The feed ships inside the APK as an obfuscated asset (maddytv/feed.b64). On first launch this
 * manager decodes it, writes a standard M3U into app storage, and registers it as an ordinary M3U
 * provider so the normal pipeline (groups, favorites, logos, EPG-by-tvg-id) works. [refresh]
 * rewrites the playlist file and re-syncs the provider.
 *
 * The provider id is remembered in a small private SharedPreferences file so we never create a
 * duplicate source. The playlist file lives in its own files/maddytv/ folder, which the app's
 * imported-M3U cleanup (files/m3u_*.m3u) never touches.
 *
 * NOTE: today [loadFeedText] reads the bundled asset, so [refresh] is idempotent. The in-app
 * scraper (next phase) will swap in a freshly scraped / downloaded feed here; nothing else changes.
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
     * Guarantees the MaddyTV provider exists. Creates it on first run; a no-op afterwards.
     * @return the provider id, or -1 if the feed could not be loaded/registered.
     */
    suspend fun ensurePreloaded(): Long = withContext(Dispatchers.IO) {
        val existing = providerId
        if (existing > 0 && providerRepository.getProvider(existing) != null) return@withContext existing
        createProvider()
    }

    /**
     * Rebuilds the playlist file from the current feed and re-syncs the provider.
     * @return true when the provider was refreshed (or created) successfully.
     */
    suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        var id = providerId
        if (id <= 0 || providerRepository.getProvider(id) == null) {
            id = createProvider()
            if (id <= 0) return@withContext false
        }
        val m3u = loadPlaylistText() ?: return@withContext false
        writePlaylist(m3u)
        when (providerRepository.refreshProviderData(id, force = true)) {
            is Result.Success -> true
            is Result.Error -> false
            Result.Loading -> false
        }
    }

    private suspend fun createProvider(): Long {
        val m3u = loadPlaylistText() ?: return -1L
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
                prefs.edit().putLong(KEY_PROVIDER_ID, result.data.id).apply()
                result.data.id
            }
            is Result.Error -> {
                // Roll back the orphan file so a failed setup does not leave clutter.
                if (playlistFile.exists()) playlistFile.delete()
                -1L
            }
            Result.Loading -> -1L
        }
    }

    /** Decodes the bundled feed and builds the M3U text, or null when the asset is unreadable. */
    private fun loadPlaylistText(): String? = runCatching {
        val feed = MaddyTVFeedDecoder.decode(loadFeedText())
        MaddyTVPlaylistBuilder.buildM3u(feed)
    }.getOrNull()

    /** The raw feed text. Reads the bundled asset; the in-app scraper will replace this source. */
    private fun loadFeedText(): String =
        context.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }

    /** Atomic replace: write a temp file then rename over the target. */
    private fun writePlaylist(m3u: String) {
        val temp = File(dir, "$PLAYLIST_NAME.tmp")
        temp.writeText(m3u, Charsets.UTF_8)
        if (!temp.renameTo(playlistFile)) {
            playlistFile.delete()
            temp.renameTo(playlistFile)
        }
    }

    companion object {
        const val PROVIDER_NAME = "MaddyTV"
        private const val PREFS_NAME = "maddytv_feed"
        private const val KEY_PROVIDER_ID = "provider_id"
        private const val DIR_NAME = "maddytv"
        private const val PLAYLIST_NAME = "maddytv.m3u"
        private const val ASSET_PATH = "maddytv/feed.b64"
    }
}