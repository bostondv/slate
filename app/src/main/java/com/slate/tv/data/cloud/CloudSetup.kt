package com.slate.tv.data.cloud

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.slate.tv.BuildConfig
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.drive.DriveCredentials
import com.slate.tv.data.drive.GoogleDriveRepository
import com.slate.tv.data.repo.SlateRepository
import com.slate.tv.data.sync.SyncActions
import com.slate.tv.domain.enumOr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** From server/keys/. */
private val PRODUCTION_KEY = "slate-production-1" to
    "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEmHMiQm5Lk_BZNx2hivAejSmfG9RzaHiEvkx2kckgpCHShu7DqF9iXH8GHLrQTclhkmVfCjmjV-nNN8UFY614Cw"
private val STAGING_KEY = "slate-staging-1" to
    "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE5i848pb2yWLbsOt1g52YQmIG5uWfDWZ6yipcEtWi76Ivp9aMNq36ZT9RrH-mCLKvhDqUPStvfaHKgKLpN-fwDA"

private class RepositorySyncActions(
    private val repository: SlateRepository,
    private val drive: GoogleDriveRepository?,
    private val scope: CoroutineScope,
) : SyncActions {
    override suspend fun deletePlaylist(id: Long) = repository.deletePlaylist(id)

    override suspend fun deleteProfile(id: Long) {
        repository.deleteProfile(id)
    }

    override fun settings(): Map<String, String> = repository.playbackSettings.value.let {
        mapOf(
            "preferred_language" to it.preferredLanguage,
            "audio_language" to it.preferredAudioLanguage,
            "subtitle_language" to it.preferredSubtitleLanguage,
            "loudness_normalization" to it.enableLoudnessNormalization.toString(),
            "ask_still_watching" to it.askStillWatching.toString(),
            "subtitle_size" to it.subtitleSize.name,
            "subtitle_style" to it.subtitleStyle.name,
        )
    }

    override suspend fun applySetting(name: String, value: String) {
        val current = repository.playbackSettings.value
        val next = when (name) {
            "preferred_language" -> current.copy(preferredLanguage = value)
            "audio_language" -> current.copy(preferredAudioLanguage = value)
            "subtitle_language" -> current.copy(preferredSubtitleLanguage = value)
            "loudness_normalization" -> current.copy(enableLoudnessNormalization = value.toBoolean())
            "ask_still_watching" -> current.copy(askStillWatching = value.toBoolean())
            "subtitle_size" -> current.copy(subtitleSize = enumOr(value, current.subtitleSize))
            "subtitle_style" -> current.copy(subtitleStyle = enumOr(value, current.subtitleStyle))
            else -> return
        }
        if (next != current) repository.updatePlaybackSettings(next)
    }

    override fun driveConnection(): DriveCredentials? = drive?.storedCredentials()

    override suspend fun applyDriveConnection(credentials: DriveCredentials?) {
        drive?.applySyncedCredentials(credentials)
    }

    override suspend fun onDataChanged(playlistsChanged: Boolean) {
        if (playlistsChanged) scope.launch { repository.syncAll(forceSnapshotRefresh = false) }
    }
}

fun createAccountRepository(
    context: Context,
    database: SlateDatabase,
    repository: SlateRepository,
    secrets: SecretStore,
    httpClient: OkHttpClient,
    scope: CoroutineScope,
    drive: GoogleDriveRepository? = null,
): DefaultAccountRepository {
    val config = CloudConfig(
        host = BuildConfig.CLOUD_HOST,
        // Release trusts only the production key
        publicKeys = if (BuildConfig.BUILD_TYPE == "release") mapOf(PRODUCTION_KEY) else mapOf(PRODUCTION_KEY, STAGING_KEY),
        playStore = BuildConfig.STORE == "play",
        versionName = BuildConfig.VERSION_NAME,
        deviceModel = Build.MODEL.orEmpty(),
        androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty(),
        ignoreLimits = BuildConfig.IGNORE_LIMITS,
    )
    return DefaultAccountRepository(
        config = config,
        transport = HttpCloudTransport(config.host, config.versionName, httpClient),
        secrets = secrets,
        prefs = context.getSharedPreferences("slate_account", Context.MODE_PRIVATE),
        database = database,
        actions = RepositorySyncActions(repository, drive, scope),
        scope = scope,
        onSignOut = { drive?.clearLocal() },
    )
}
