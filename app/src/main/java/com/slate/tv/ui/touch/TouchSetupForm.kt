package com.slate.tv.ui.touch

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewModelScope
import com.slate.tv.SlateApp
import com.slate.tv.data.remote.MISSING_FIELDS
import com.slate.tv.data.remote.PlaylistSetupSubmission
import com.slate.tv.data.remote.SetupCheck
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.data.remote.checkPlaylistSetup
import com.slate.tv.data.remote.missingRequired
import com.slate.tv.data.remote.pairingProblem
import com.slate.tv.data.remote.savePlaylist
import com.slate.tv.data.remote.sourceFieldValues
import com.slate.tv.data.remote.sourceInputName
import com.slate.tv.data.source.MediaSourceAdapter
import com.slate.tv.data.source.SetupPairing
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.SlateViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

const val NEEDS_SCHEME = "Enter the full address, starting with http:// or https://."

val PlaylistLanguages: List<Pair<String, String>> = listOf(
    "EN" to "English", "MULTI" to "Multi-audio", "ES" to "Spanish", "FR" to "French",
    "DE" to "German", "PT" to "Portuguese", "AR" to "Arabic",
)

fun playlistModes(adapters: List<MediaSourceAdapter>): List<String> =
    listOf("XTREAM", "M3U", "STALKER") + adapters.map { it.protocol }

fun playlistModeLabel(mode: String): String = when (mode) {
    "XTREAM" -> "Xtream"
    "M3U" -> "M3U"
    "STALKER" -> "MAC Portal"
    SourceProtocol.SMB -> "Shared folder"
    else -> SourceProtocol.label(mode)
}

@Composable
fun rememberPlaylistSetupForm(
    repository: SlateRepositoryContract,
    viewModel: SlateViewModel,
    device: String,
    key: Any = repository,
): TouchSetupForm {
    val context = LocalContext.current
    val app = context.applicationContext as? SlateApp
    return remember(key) {
        TouchSetupForm(
            repository = repository,
            adapters = app?.repository?.sources?.adapters.orEmpty(),
            refuse = { app?.refusePlaylist(it) },
            device = device,
            scope = viewModel.viewModelScope,
            onBusy = { viewModel.holdSetupOpen = it },
            onFinished = viewModel::finishSetup,
        ).also { made ->
            made.set("mac_address", StalkerClient.defaultVirtualMac(androidId(context)))
        }
    }
}

private fun androidId(context: Context): String =
    Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()

/** The add-a-playlist form: what is typed, and what sending it does. Fields are named as in the web form. */
class TouchSetupForm(
    private val repository: SlateRepositoryContract,
    val adapters: List<MediaSourceAdapter>,
    private val refuse: suspend (PlaylistSetupSubmission) -> String?,
    private val device: String,
    private val scope: CoroutineScope,
    /** True from just before saving until loading ends, so the screen stays to report it. */
    private val onBusy: (Boolean) -> Unit,
    private val onFinished: () -> Unit,
) {
    private val values = mutableStateMapOf<String, String>()

    var mode by mutableStateOf("XTREAM")
        private set
    var name by mutableStateOf("")
    var language by mutableStateOf("EN")
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    /** Required fields left empty, by form name. */
    var missing by mutableStateOf(emptySet<String>())
        private set
    var pairing by mutableStateOf<SetupPairing?>(null)
        private set
    var testResult by mutableStateOf<String?>(null)
        private set

    val adapter: MediaSourceAdapter? get() = adapters.firstOrNull { it.protocol == mode }

    fun value(key: String): String = values[key].orEmpty()

    fun set(key: String, value: String) {
        values[key] = value
        missing = missing - key
        testResult = null
    }

    fun pick(newMode: String) {
        if (busy) return
        mode = newMode
        problem = null
        missing = emptySet()
        testResult = null
    }

    private fun requiredKeys(): List<String> = adapter?.let { source ->
        source.setupFields.filter { it.required }.map { sourceInputName(source.protocol, it) }
    } ?: when (mode) {
        "M3U" -> listOf("m3u_url")
        "STALKER" -> listOf("portal_url", "mac_address")
        else -> listOf("host", "username", "password")
    }

    fun submit() {
        if (busy) return
        missing = requiredKeys().filter { value(it).isBlank() }.toSet()
        val check = checkPlaylistSetup(mode, name, language, adapters, values::get)
        val submission = when (check) {
            is SetupCheck.Problem -> {
                problem = check.message
                return
            }
            is SetupCheck.Ready -> check.submission
        }
        if (submission is PlaylistSetupSubmission.M3u && "://" !in submission.m3uUrl) {
            problem = NEEDS_SCHEME
            return
        }
        problem = null
        busy = true
        scope.launch {
            try {
                add(submission)
            } finally {
                busy = false
                pairing = null
                onBusy(false)
            }
        }
    }

    private suspend fun add(submission: PlaylistSetupSubmission) {
        refuse(submission)?.let {
            problem = touchWords(it, device)
            return
        }
        var sending = submission
        val source = adapter
        if (source != null && submission is PlaylistSetupSubmission.Source) {
            val paired = try {
                source.beginPairing(submission.fields)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = touchWords(pairingProblem(e), device)
                return
            }
            if (paired != null) {
                pairing = paired
                sending = submission.copy(fields = paired.fields)
            }
        }
        onBusy(true)
        val saved = try {
            repository.savePlaylist(sending)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = touchWords(saveProblem(e), device)
            return
        }
        pairing = null
        repository.syncAll(forceSnapshotRefresh = false)
        val error = repository.syncProgress.value.error
        // Another playlist failing to update must not hold up this one
        val loaded = repository.allPlaylists.value.any { it.id == saved.id && it.lastSyncEpochMs > 0 }
        if (error.isNullOrBlank() || loaded) {
            onFinished()
        } else {
            problem = "That didn't work: ${touchWords(error, device)}\nCheck the details, then try again."
        }
    }

    /** Tries a source's fields without saving them. */
    fun test() {
        val source = adapter?.takeIf { it.canTestConnection } ?: return
        if (busy) return
        val fields = sourceFieldValues(source, values::get)
        if (missingRequired(source, fields)) {
            problem = MISSING_FIELDS
            missing = requiredKeys().filter { value(it).isBlank() }.toSet()
            return
        }
        problem = null
        busy = true
        testResult = "Testing…"
        scope.launch {
            try {
                testResult = source.testConnection(fields)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                testResult = touchWords(e.message ?: "Couldn't reach the source.", device)
            } finally {
                busy = false
            }
        }
    }
}

/** An error's own words, unless they carry an address. */
private fun saveProblem(error: Exception): String =
    error.message?.takeIf { it.isNotBlank() && "://" !in it } ?: "Couldn't reach the server. Check the address and sign-in."
