package com.slate.tv.data.remote

import com.slate.tv.data.cloud.DefaultAccountRepository
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.source.MediaSourceAdapter
import com.slate.tv.data.source.MediaSourceRegistry
import com.slate.tv.data.source.SetupField
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.domain.DvrSmbConfig
import com.slate.tv.domain.SlateRepositoryContract

/*
 * What a filled-in setup form means, whether it came from the phone web page or from the form on a phone or
 * tablet. Fields are named as the web page names them.
 */

const val MISSING_FIELDS = "Please fill in all required fields."
const val BAD_MAC = "Enter a valid MAC address (for example, 00:1A:79:12:34:56)."
const val PASSPHRASE_MISSING = "Please enter an encryption passphrase."
const val RESTORE_FAILED = "Wrong passphrase or corrupted .slate backup payload."
const val SMB_MISSING = "Enter both the server address (IP or hostname) and share name."

sealed interface SetupCheck {
    data class Ready(val submission: PlaylistSetupSubmission) : SetupCheck
    data class Problem(val message: String) : SetupCheck
}

/** The form name of one of a personal source's fields. */
fun sourceInputName(protocol: String, field: SetupField): String = "${protocol}_${field.name}"

fun sourceFieldValues(adapter: MediaSourceAdapter, value: (String) -> String?): Map<String, String> =
    adapter.setupFields.associate { field ->
        val typed = value(sourceInputName(adapter.protocol, field)).orEmpty()
        field.name to if (field.type == "password") typed else typed.trim()
    }

fun missingRequired(adapter: MediaSourceAdapter, fields: Map<String, String>): Boolean =
    adapter.setupFields.any { it.required && fields[it.name].isNullOrBlank() }

/** [mode] is XTREAM, M3U, STALKER or a personal source's protocol. */
fun checkPlaylistSetup(
    mode: String,
    name: String,
    language: String,
    adapters: List<MediaSourceAdapter>,
    value: (String) -> String?,
): SetupCheck {
    fun text(key: String) = value(key)?.trim().orEmpty()
    val playlistName = name.trim().ifEmpty { "My Playlist" }
    val lang = language.trim().ifEmpty { "EN" }
    fun ready(submission: PlaylistSetupSubmission) = SetupCheck.Ready(submission)
    val missing = SetupCheck.Problem(MISSING_FIELDS)

    val adapter = adapters.firstOrNull { it.protocol.equals(mode, ignoreCase = true) }
    return when {
        adapter != null -> {
            val fields = sourceFieldValues(adapter, value)
            if (missingRequired(adapter, fields)) {
                missing
            } else {
                ready(PlaylistSetupSubmission.Source(playlistName, adapter.protocol, fields, lang))
            }
        }
        // A personal source without an adapter must not be read as Xtream
        SourceProtocol.PERSONAL.any { it.equals(mode, ignoreCase = true) } -> missing
        mode.equals("M3U", ignoreCase = true) -> {
            val m3uUrl = text("m3u_url")
            if (m3uUrl.isBlank()) {
                missing
            } else {
                ready(PlaylistSetupSubmission.M3u(playlistName, m3uUrl, text("xmltv_url"), lang))
            }
        }
        mode.equals("STALKER", ignoreCase = true) -> {
            val portalUrl = text("portal_url")
            val rawMac = text("mac_address")
            val mac = StalkerClient.normalizeMac(rawMac)
            when {
                portalUrl.isBlank() || rawMac.isBlank() -> missing
                mac.isEmpty() -> SetupCheck.Problem(BAD_MAC)
                else -> ready(
                    PlaylistSetupSubmission.Stalker(
                        name = playlistName,
                        portalUrl = StalkerClient.normalizePortalUrl(portalUrl),
                        macAddress = mac,
                        xmltvUrl = text("stalker_xmltv_url"),
                        preferredLanguage = lang,
                    ),
                )
            }
        }
        else -> {
            val host = text("host")
            val username = text("username")
            val password = text("password")
            if (host.isBlank() || username.isBlank() || password.isBlank()) {
                missing
            } else {
                ready(PlaylistSetupSubmission.Xtream(playlistName, host, username, password, lang))
            }
        }
    }
}

/** The recordings folder typed in, or null without both a server and a share. */
fun smbFolderFrom(value: (String) -> String?): DvrSmbConfig? {
    fun text(key: String) = value(key)?.trim().orEmpty()
    return DvrSmbConfig(
        host = text("smb_host"),
        share = text("smb_share"),
        folder = text("smb_folder").ifBlank { "SLATE Recordings" },
        username = text("smb_user"),
        password = value("smb_pass").orEmpty(),
        domain = text("smb_domain"),
    ).takeIf { it.isConfigured }
}

/** Only our own messages; a network failure's can carry the address. */
fun pairingProblem(error: Throwable): String =
    error.message?.takeIf { it.startsWith("Quick Connect") } ?: "Couldn't reach the server."

suspend fun SlateRepositoryContract.savePlaylist(submission: PlaylistSetupSubmission): PlaylistConfigEntity =
    when (submission) {
        is PlaylistSetupSubmission.Xtream -> saveXtreamPlaylist(
            name = submission.name,
            host = submission.host,
            username = submission.username,
            password = submission.password,
            preferredLanguage = submission.preferredLanguage,
        )
        is PlaylistSetupSubmission.M3u -> saveM3uPlaylist(
            name = submission.name,
            m3uUrl = submission.m3uUrl,
            xmltvUrl = submission.xmltvUrl,
            preferredLanguage = submission.preferredLanguage,
        )
        is PlaylistSetupSubmission.Stalker -> saveStalkerPlaylist(
            name = submission.name,
            portalUrl = submission.portalUrl,
            macAddress = submission.macAddress,
            xmltvUrl = submission.xmltvUrl,
            preferredLanguage = submission.preferredLanguage,
        )
        is PlaylistSetupSubmission.Source -> saveSourcePlaylist(
            protocol = submission.protocol,
            name = submission.name,
            fields = submission.fields,
            preferredLanguage = submission.preferredLanguage,
        )
    }

/** Why the plan does not allow this playlist to be added, or null. */
suspend fun DefaultAccountRepository.refusalFor(
    submission: PlaylistSetupSubmission,
    sources: MediaSourceRegistry,
): String? = when (submission) {
    is PlaylistSetupSubmission.Xtream -> refusalFor(submission.host, submission.username, "")
    is PlaylistSetupSubmission.M3u -> refusalFor("", "", submission.m3uUrl)
    is PlaylistSetupSubmission.Stalker -> refusalFor(submission.portalUrl, submission.macAddress, "")
    is PlaylistSetupSubmission.Source -> refusalForSource(submission.protocol) { existing ->
        sources[submission.protocol]?.isSameSource(existing, submission.fields) == true
    }
}

suspend fun SlateRepositoryContract.encryptedBackup(passphrase: String): String =
    exportEncryptedBackup(passphrase).also {
        require(it.isNotBlank()) { "Encrypted backup export produced an empty payload." }
    }
