package com.slate.tv.data.dvr

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.slate.tv.data.cloud.SecretStore
import com.slate.tv.data.db.DvrDao
import com.slate.tv.data.db.DvrRecordingEntity
import com.slate.tv.data.db.DvrScheduleEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.drive.DriveConnectionState
import com.slate.tv.data.drive.DriveFilesApi
import com.slate.tv.data.drive.DriveRecordingEntry
import com.slate.tv.data.drive.DriveUnauthorizedException
import com.slate.tv.data.drive.DriveUploads
import com.slate.tv.data.drive.GoogleDriveRepository
import com.slate.tv.data.sees
import com.slate.tv.data.visibleTo
import com.slate.tv.domain.DriveRecordingsState
import com.slate.tv.domain.DvrRecordingModel
import com.slate.tv.domain.DvrRecordingStatus
import com.slate.tv.domain.DvrRecurrence
import com.slate.tv.domain.DvrRepeatRule
import com.slate.tv.domain.DvrScheduleModel
import com.slate.tv.domain.DvrSettings
import com.slate.tv.domain.DvrSmbConfig
import com.slate.tv.domain.DvrStorageKind
import com.slate.tv.domain.DvrStorageVolume
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SourceOption
import com.slate.tv.domain.enumOr
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

data class PreparedScheduledRun(
    val recordingId: Long,
    val streamUrl: String,
    val endAtMs: Long,
)

/**
 * Single source of truth for SLATE Local Live TV DVR: instant/scheduled recordings,
 * recurring timers, local/USB/SMB storage volumes, single-connection conflict checks, and playback.
 */
class DvrRepository(
    private val context: Context,
    private val database: SlateDatabase,
    private val secrets: SecretStore,
    private val scope: CoroutineScope,
    /** Who is watching, which decides the recordings and schedules screens get. */
    private val profile: StateFlow<ProfileModel?>,
    /** Recording to Google Drive; null where this device can't. */
    private val uploads: DriveUploads? = null,
    /** Google Drive account for listing, playing and deleting Drive recordings on any Android device. */
    private val drive: GoogleDriveRepository? = null,
    driveHttpClient: OkHttpClient? = null,
    val storage: RecordingStorageProvider = LocalAndSmbRecordingStorage(context)
        .let { local -> if (uploads != null) DriveRecordingStorage(local, uploads) else local },
    private val scheduler: DvrScheduler = DvrScheduler(context),
    /**
     * Whether this device records. Phones and tablets don't: there, nothing starts or is scheduled, schedules
     * left by an earlier version are cancelled, and recordings already made still play and delete.
     */
    val canRecord: Boolean = true,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao: DvrDao get() = database.dvrDao()
    private val prefs: SharedPreferences = context.getSharedPreferences("slate_dvr", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<DvrSettings> = _settings.asStateFlow()

    private val _storageVolumes = MutableStateFlow<List<DvrStorageVolume>>(emptyList())
    val storageVolumes: StateFlow<List<DvrStorageVolume>> = _storageVolumes.asStateFlow()

    private val driveApi: DriveFilesApi? =
        if (drive != null && driveHttpClient != null) DriveFilesApi(driveHttpClient, drive.config.apiBaseUrl) else null
    private val driveRefreshLock = Mutex()
    private val remoteIdMap = ConcurrentHashMap<String, Long>()
    private val nextRemoteId = AtomicLong(-1L)

    private val _driveEntries = MutableStateFlow<List<DriveRecordingEntry>>(emptyList())
    private val _driveListState = MutableStateFlow(DriveRecordingsState.IDLE)
    val driveListState: StateFlow<DriveRecordingsState> = _driveListState.asStateFlow()

    private val _driveError = MutableStateFlow<String?>(null)
    val driveError: StateFlow<String?> = _driveError.asStateFlow()

    /** The recordings the active profile sees (local merged with Google Drive, deduplicated). */
    val recordings: StateFlow<List<DvrRecordingModel>> = combine(
        dao.observeRecordings(),
        uploads?.states ?: MutableStateFlow(emptyMap<Long, com.slate.tv.domain.DvrUpload>()),
        profile.filterNotNull(),
        database.profileDao().observeAll(),
        _driveEntries,
        _driveListState,
    ) { args ->
        @Suppress("UNCHECKED_CAST")
        val rows = args[0] as List<DvrRecordingEntity>
        @Suppress("UNCHECKED_CAST")
        val states = args[1] as Map<Long, com.slate.tv.domain.DvrUpload>
        val active = args[2] as ProfileModel
        @Suppress("UNCHECKED_CAST")
        val profiles = args[3] as List<com.slate.tv.data.db.ProfileEntity>
        @Suppress("UNCHECKED_CAST")
        val driveEntries = args[4] as List<DriveRecordingEntry>
        val listState = args[5] as DriveRecordingsState

        val activeSyncId = profiles.firstOrNull { it.id == active.id }?.syncId.orEmpty()
        val localDriveIds = rows.mapNotNullTo(HashSet()) { row ->
            row.filePath.removePrefix(DriveUploads.FILE_PREFIX)
                .takeIf { row.storageKind == DvrStorageKind.GOOGLE_DRIVE.name && row.filePath.startsWith(DriveUploads.FILE_PREFIX) }
        }
        val liveDriveIds = if (listState == DriveRecordingsState.LOADED) {
            driveEntries.mapTo(HashSet()) { it.fileId }
        } else {
            null
        }
        val localVisible = rows
            .filter { active.sees(it.ownerProfileId) }
            .map { row ->
                val model = row.toModel().copy(upload = states[row.id])
                val fileId = model.driveFileId
                if (liveDriveIds != null && fileId != null && fileId !in liveDriveIds) {
                    model.copy(
                        missingFromDrive = true,
                        errorMessage = model.errorMessage.ifBlank { "Removed from Google Drive." },
                    )
                } else {
                    model
                }
            }
        val remoteVisible = driveEntries
            .filter { entry -> entry.fileId !in localDriveIds }
            .filter { entry ->
                !active.isKids || (entry.profileSyncId.isNotBlank() && entry.profileSyncId == activeSyncId)
            }
            .map { entry -> entry.toModel(remoteIdFor(entry.fileId)) }
        (localVisible + remoteVisible).sortedWith(
            compareBy<DvrRecordingModel> { if (it.isRecording) 0 else 1 }
                .thenByDescending { it.startMs },
        )
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Every profile's: each holds a connection, whoever may see it. */
    private val everyRecording: StateFlow<List<DvrRecordingModel>> = dao.observeRecordings()
        .map { rows -> rows.map { it.toModel() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val schedules: StateFlow<List<DvrScheduleModel>> = dao.observeSchedules()
        .visibleTo(profile) { it.ownerProfileId }
        .map { rows -> rows.map { it.toModel() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val smbProxy: SmbPlaybackProxy by lazy {
        SmbPlaybackProxy(
            openStream = { storageId, filePath, offset ->
                storage.openReadStream(storageId, filePath, offset, _settings.value.smb)
            },
            fileLength = { storageId, filePath ->
                storage.fileSize(storageId, filePath, _settings.value.smb)
            },
        )
    }

    fun start() {
        startup = scope.launch(Dispatchers.IO) {
            // Any row left as RECORDING from a hard power loss becomes COMPLETED (if bytes exist) or FAILED
            dao.getActiveRecordings().forEach { stale ->
                val status = if (stale.bytesWritten > 0L) DvrRecordingStatus.COMPLETED else DvrRecordingStatus.FAILED
                dao.finishRecording(
                    id = stale.id,
                    status = status.name,
                    actualEndMs = stale.actualEndMs.takeIf { it > 0L } ?: clock(),
                    bytesWritten = stale.bytesWritten,
                    durationMs = stale.durationMs,
                    errorMessage = if (status == DvrRecordingStatus.FAILED) "Interrupted before saving." else "",
                )
            }
            rescheduleAllPending()
            refreshStorageVolumes()
        }
        uploads?.let { driveUploads ->
            driveUploads.makeRoom = ::deleteOldestWatchedOnDrive
            scope.launch(Dispatchers.IO) {
                startup?.join()
                driveUploads.connection.collect { state ->
                    _settings.value = loadSettings()
                    refreshStorageVolumes()
                    if (state is DriveConnectionState.Connected) driveUploads.onConnected()
                }
            }
        }
        drive?.let { driveRepo ->
            scope.launch(Dispatchers.IO) {
                startup?.join()
                driveRepo.connection.collect { state ->
                    when (state) {
                        DriveConnectionState.NotConfigured -> {
                            _driveEntries.value = emptyList()
                            _driveListState.value = DriveRecordingsState.IDLE
                            _driveError.value = null
                        }
                        DriveConnectionState.Disconnected -> {
                            _driveEntries.value = emptyList()
                            _driveListState.value = DriveRecordingsState.DISCONNECTED
                            _driveError.value = null
                        }
                        is DriveConnectionState.NeedsReconnect -> {
                            _driveEntries.value = emptyList()
                            _driveListState.value = DriveRecordingsState.NEEDS_RECONNECT
                            _driveError.value = null
                        }
                        is DriveConnectionState.Connected -> {
                            refreshDriveRecordings()
                        }
                    }
                }
            }
        }
        if (!canRecord) return
        // Not before the recovery above, which would close off a recording this had just started
        scope.launch(Dispatchers.IO) {
            startup?.join()
            startOnTimeWhileOpen()
        }
    }

    @Volatile
    private var startup: Job? = null

    private val _scheduleAdded = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** A recording was set for later, so its timing matters. */
    val scheduleAdded: SharedFlow<Unit> = _scheduleAdded.asSharedFlow()

    /** Without exact alarms the alarm can run late, so while the app is up it keeps time itself. */
    private suspend fun startOnTimeWhileOpen() {
        val tried = HashSet<Pair<Long, Long>>()
        dao.observeSchedules().collectLatest { rows ->
            while (!canScheduleExactAlarms(context)) {
                startDueSchedules(rows) { tried.add(it.id to it.startMs) }
                val next = nextScheduledStart(rows, clock()) ?: break
                delay(next - clock())
            }
        }
    }

    /** The app came to the front, where it may start a recording the alarm could not. */
    fun onForeground() {
        if (!canRecord || canScheduleExactAlarms(context)) return
        scope.launch(Dispatchers.IO) {
            startup?.join()
            startDueSchedules(dao.getEnabledSchedules()) { true }
        }
    }

    private suspend fun startDueSchedules(rows: List<DvrScheduleEntity>, wanted: (DvrScheduleEntity) -> Boolean) {
        val recording = dao.getActiveRecordings().mapNotNullTo(HashSet()) { it.scheduleId }
        dueSchedules(rows, clock(), recording).filter(wanted)
            .forEach { DvrRecordingService.startScheduled(context, it.id) }
    }

    /** Android would not let a scheduled recording start: say so, so it can still be started by opening Slate. */
    suspend fun reportMissedStart(scheduleId: Long) {
        val sched = dao.getSchedule(scheduleId)?.takeIf { it.enabled } ?: return
        val title = sched.title.takeIf { profile.value?.sees(sched.ownerProfileId) == true }
        DvrRecordingService.notifyMissed(context, title, scheduleId)
    }

    /** The service never got going for this recording; don't leave it looking as if it runs. */
    fun failStart(recordingId: Long) {
        scope.launch(Dispatchers.IO) {
            dao.finishRecording(
                id = recordingId,
                status = DvrRecordingStatus.FAILED.name,
                actualEndMs = clock(),
                bytesWritten = 0L,
                durationMs = 0L,
                errorMessage = "Android didn't let Slate start recording.",
            )
        }
    }

    suspend fun refreshStorageVolumes() {
        _storageVolumes.value = runCatching { storage.listVolumes(_settings.value.smb) }.getOrDefault(emptyList())
    }

    /** Fetches the account's finished recordings from Google Drive (source of truth; no Room rows synced). */
    suspend fun refreshDriveRecordings() = withContext(Dispatchers.IO) {
        val repo = drive ?: return@withContext
        val api = driveApi ?: return@withContext
        if (!repo.isConfigured) {
            _driveEntries.value = emptyList()
            _driveListState.value = DriveRecordingsState.IDLE
            _driveError.value = null
            return@withContext
        }
        when (repo.connection.value) {
            DriveConnectionState.NotConfigured -> {
                _driveEntries.value = emptyList()
                _driveListState.value = DriveRecordingsState.IDLE
                _driveError.value = null
                return@withContext
            }
            DriveConnectionState.Disconnected -> {
                _driveEntries.value = emptyList()
                _driveListState.value = DriveRecordingsState.DISCONNECTED
                _driveError.value = null
                return@withContext
            }
            is DriveConnectionState.NeedsReconnect -> {
                _driveEntries.value = emptyList()
                _driveListState.value = DriveRecordingsState.NEEDS_RECONNECT
                _driveError.value = null
                return@withContext
            }
            is DriveConnectionState.Connected -> Unit
        }
        driveRefreshLock.withLock {
            _driveListState.value = DriveRecordingsState.LOADING
            _driveError.value = null
            try {
                val entries = driveAuthorized(repo) { token -> api.listRecordings(token) }
                _driveEntries.value = entries
                _driveListState.value = DriveRecordingsState.LOADED
            } catch (_: DriveUnauthorizedException) {
                _driveEntries.value = emptyList()
                _driveListState.value = DriveRecordingsState.NEEDS_RECONNECT
            } catch (_: IOException) {
                _driveListState.value = DriveRecordingsState.OFFLINE
            } catch (_: Exception) {
                _driveListState.value = DriveRecordingsState.ERROR
                _driveError.value = "Couldn't load Google Drive recordings."
            }
        }
    }

    /** Deletes a recording (local, Drive-backed local, or remote-only Drive file). */
    suspend fun deleteRecording(recordingId: Long) = withContext(Dispatchers.IO) {
        if (recordingId < 0L) {
            val fileId = remoteIdMap.entries.firstOrNull { it.value == recordingId }?.key ?: return@withContext
            val repo = drive ?: return@withContext
            val api = driveApi ?: return@withContext
            try {
                driveAuthorized(repo) { token -> api.delete(token, fileId) }
                _driveEntries.update { list -> list.filterNot { it.fileId == fileId } }
                _driveError.value = null
            } catch (_: DriveUnauthorizedException) {
                _driveListState.value = DriveRecordingsState.NEEDS_RECONNECT
                _driveError.value = "Reconnect Google Drive to delete this recording."
            } catch (_: IOException) {
                _driveError.value = "Couldn't delete it from Google Drive. Check the connection and try again."
            }
            return@withContext
        }
        val row = dao.getRecording(recordingId) ?: return@withContext
        if (row.status == DvrRecordingStatus.RECORDING.name) {
            DvrRecordingService.stopRecording(context, recordingId)
        }
        if (row.storageKind == DvrStorageKind.GOOGLE_DRIVE.name) {
            val fileId = row.filePath.removePrefix(DriveUploads.FILE_PREFIX)
                .takeIf { row.filePath.startsWith(DriveUploads.FILE_PREFIX) }
            val deleted = when {
                uploads != null -> uploads.delete(recordingId, row.filePath)
                fileId != null && drive != null && driveApi != null -> try {
                    driveAuthorized(drive) { token -> driveApi.delete(token, fileId) }
                    true
                } catch (_: IOException) {
                    false
                }
                else -> fileId == null
            }
            if (!deleted) {
                dao.setRecordingError(recordingId, "Couldn't delete it from Google Drive. Check the connection and try again.")
                return@withContext
            }
            if (fileId != null) {
                _driveEntries.update { list -> list.filterNot { it.fileId == fileId } }
            }
        } else if (row.filePath.isNotBlank()) {
            storage.deleteFile(row.storageId, row.filePath, _settings.value.smb)
        }
        dao.deleteRecording(recordingId)
        refreshStorageVolumes()
    }

    fun activeVolume(): DvrStorageVolume? {
        val list = _storageVolumes.value
        val wanted = _settings.value.storageId
        return list.firstOrNull { it.id == wanted && it.available }
            ?: list.firstOrNull { it.id == DvrSettings.INTERNAL_STORAGE_ID }
            ?: list.firstOrNull()
    }

    fun activeRecordingsNow(): List<DvrRecordingModel> = everyRecording.value.filter { it.isRecording }

    fun activeRecordingForChannel(channelKey: String): DvrRecordingModel? =
        recordings.value.firstOrNull { it.isRecording && it.channelKey == channelKey }

    /**
     * Returns an active recording that conflicts with tuning [targetChannelKey] under the user's
     * configured [DvrSettings.maxConnections], or null when tuning is safe.
     */
    fun tuningConflict(targetChannelKey: String): DvrRecordingModel? {
        val active = activeRecordingsNow()
        if (active.isEmpty()) return null
        if (active.any { it.channelKey == targetChannelKey }) return null
        val maxConn = _settings.value.maxConnections.coerceAtLeast(1)
        return if (active.size >= maxConn) active.first() else null
    }

    /** Starts an instant recording of [channel] right now until [endAtMs] (plus end padding). -1 where [canRecord] is off. */
    suspend fun startInstantRecording(
        channel: LiveCardModel,
        title: String,
        description: String = "",
        endAtMs: Long,
    ): Long = withContext(Dispatchers.IO) {
        if (!canRecord) return@withContext -1L
        val now = clock()
        val s = _settings.value
        val paddedEnd = (endAtMs + s.endPaddingMin * 60_000L).coerceAtLeast(now + 15 * 60_000L)
        if (_storageVolumes.value.isEmpty()) refreshStorageVolumes()
        val vol = activeVolume()
        val storageId = vol?.id ?: DvrSettings.INTERNAL_STORAGE_ID
        val storageKind = vol?.kind ?: DvrStorageKind.INTERNAL
        val id = dao.insertRecording(
            DvrRecordingEntity(
                channelKey = channel.channelKey,
                channelName = channel.channelName,
                channelLogoUrl = channel.logoUrl,
                title = title.ifBlank { channel.nowTitle.ifBlank { channel.channelName } },
                description = description,
                startMs = now,
                endMs = paddedEnd,
                actualStartMs = now,
                filePath = "",
                storageId = storageId,
                storageKind = storageKind.name,
                status = DvrRecordingStatus.RECORDING.name,
                ownerProfileId = profile.value?.id,
            ),
        )
        if (!DvrRecordingService.startInstant(context, id, channel.streamUrl, paddedEnd)) failStart(id)
        id
    }

    /** Schedules an EPG programme (or starts immediately if already airing). -1 where [canRecord] is off. */
    suspend fun scheduleProgramme(
        channelKey: String,
        channelName: String,
        channelLogoUrl: String,
        streamUrl: String,
        epgChannelId: String,
        title: String,
        description: String,
        startMs: Long,
        endMs: Long,
        startPaddingMin: Int = _settings.value.startPaddingMin,
        endPaddingMin: Int = _settings.value.endPaddingMin,
        repeatRule: DvrRepeatRule = DvrRepeatRule.ONCE,
    ): Long = withContext(Dispatchers.IO) {
        if (!canRecord) return@withContext -1L
        val now = clock()
        val entity = DvrScheduleEntity(
            channelKey = channelKey,
            channelName = channelName,
            channelLogoUrl = channelLogoUrl,
            streamUrl = streamUrl,
            epgChannelId = epgChannelId,
            title = title.ifBlank { channelName },
            description = description,
            startMs = startMs,
            endMs = endMs.coerceAtLeast(startMs + 60_000L),
            startPaddingMin = startPaddingMin.coerceAtLeast(0),
            endPaddingMin = endPaddingMin.coerceAtLeast(0),
            repeatRule = repeatRule.name,
            enabled = true,
            createdAtMs = now,
            ownerProfileId = profile.value?.id,
        )
        val id = dao.insertSchedule(entity)
        val saved = entity.copy(id = id)
        val triggerAt = saved.startMs - saved.startPaddingMin * 60_000L
        val startsNow = triggerAt <= now && saved.endMs + saved.endPaddingMin * 60_000L > now
        if (startsNow) {
            DvrRecordingService.startScheduled(context, id)
        } else {
            scheduler.schedule(saved, now)
        }
        if (!startsNow || repeatRule != DvrRepeatRule.ONCE) _scheduleAdded.tryEmit(Unit)
        id
    }

    fun stopRecording(recordingId: Long) {
        DvrRecordingService.stopRecording(context, recordingId)
    }

    suspend fun cancelSchedule(scheduleId: Long) = withContext(Dispatchers.IO) {
        scheduler.cancel(scheduleId)
        dao.deleteSchedule(scheduleId)
    }

    /** One at a time: the alarm and the app can both ask for the same show. */
    private val preparing = Mutex()

    suspend fun prepareScheduledRecording(scheduleId: Long): PreparedScheduledRun? = withContext(Dispatchers.IO) {
        preparing.withLock { prepare(scheduleId) }
    }

    private suspend fun prepare(scheduleId: Long): PreparedScheduledRun? {
        if (!canRecord) return null
        val sched = dao.getSchedule(scheduleId) ?: return null
        if (!sched.enabled) return null
        val now = clock()
        val endAt = sched.endMs + sched.endPaddingMin * 60_000L
        if (endAt <= now) {
            advanceScheduleAfterRun(scheduleId)
            return null
        }
        val active = dao.getActiveRecordings()
        if (active.any { it.scheduleId == scheduleId }) return null
        // Respect maxConnections: don't start an overlapping scheduled recording if already at cap
        if (active.size >= _settings.value.maxConnections.coerceAtLeast(1)) {
            return null
        }
        if (_storageVolumes.value.isEmpty()) refreshStorageVolumes()
        val vol = activeVolume()
        val storageId = vol?.id ?: DvrSettings.INTERNAL_STORAGE_ID
        val storageKind = vol?.kind ?: DvrStorageKind.INTERNAL
        val recId = dao.insertRecording(
            DvrRecordingEntity(
                scheduleId = sched.id,
                channelKey = sched.channelKey,
                channelName = sched.channelName,
                channelLogoUrl = sched.channelLogoUrl,
                title = sched.title,
                description = sched.description,
                startMs = sched.startMs,
                endMs = endAt,
                actualStartMs = now,
                filePath = "",
                storageId = storageId,
                storageKind = storageKind.name,
                status = DvrRecordingStatus.RECORDING.name,
                ownerProfileId = sched.ownerProfileId,
            ),
        )
        return PreparedScheduledRun(recId, sched.streamUrl, endAt)
    }

    suspend fun advanceScheduleAfterRun(scheduleId: Long) = withContext(Dispatchers.IO) {
        val sched = dao.getSchedule(scheduleId) ?: return@withContext
        val now = clock()
        val rule = enumOr(sched.repeatRule, DvrRepeatRule.ONCE)
        if (rule == DvrRepeatRule.ONCE) {
            scheduler.cancel(scheduleId)
            dao.disableSchedule(scheduleId)
            return@withContext
        }
        val upcoming = if (rule == DvrRepeatRule.SERIES && sched.epgChannelId.isNotBlank()) {
            database.epgDao()
                .getProgrammesForChannels(listOf(sched.epgChannelId), now, now + 14L * 24 * 60 * 60 * 1000L)
                .map {
                    GuideProgrammeModel(
                        epgChannelId = it.epgChannelId,
                        title = it.title,
                        description = it.description,
                        startMs = it.startEpochMs,
                        endMs = it.endEpochMs,
                    )
                }
        } else {
            emptyList()
        }
        val next = DvrRecurrence.nextWindow(
            title = sched.title,
            currentStartMs = sched.startMs,
            currentEndMs = sched.endMs,
            repeatRule = rule,
            afterMs = maxOf(now, sched.endMs),
            upcomingProgrammes = upcoming,
        )
        if (next == null) {
            scheduler.cancel(scheduleId)
            dao.disableSchedule(scheduleId)
        } else {
            dao.updateScheduleWindow(
                id = sched.id,
                startMs = next.first,
                endMs = next.second,
                lastTriggeredMs = now,
                enabled = true,
            )
            scheduler.schedule(sched.copy(startMs = next.first, endMs = next.second), now)
        }
    }

    /** Arms every schedule's alarm again, or cancels them all where [canRecord] is off. */
    suspend fun rescheduleAllPending() = withContext(Dispatchers.IO) {
        if (!canRecord) {
            dao.getEnabledSchedules().forEach { cancelSchedule(it.id) }
            return@withContext
        }
        val now = clock()
        dao.getEnabledSchedules().forEach { sched ->
            val endAt = sched.endMs + sched.endPaddingMin * 60_000L
            if (endAt <= now) {
                advanceScheduleAfterRun(sched.id)
            } else {
                scheduler.schedule(sched, now)
            }
        }
    }

    /** If auto-delete is enabled and free space is low, deletes oldest watched recordings until space clears. */
    suspend fun reclaimSpaceIfNeeded() = withContext(Dispatchers.IO) {
        refreshStorageVolumes()
        var guard = 0
        while (guard++ < 10) {
            val volume = activeVolume() ?: return@withContext
            if (volume.freeBytes > DvrSettings.MIN_FREE_SPACE_BYTES * 2) return@withContext
            val oldest = dao.getOldestWatchedRecording(volume.kind == DvrStorageKind.GOOGLE_DRIVE) ?: return@withContext
            deleteRecording(oldest.id)
        }
    }

    private suspend fun deleteOldestWatchedOnDrive(): Boolean {
        if (!_settings.value.autoDeleteOldestWatched) return false
        val oldest = dao.getOldestWatchedRecording(onDrive = true) ?: return false
        deleteRecording(oldest.id)
        return dao.getRecording(oldest.id) == null
    }

    fun retryUpload(recordingId: Long) {
        scope.launch(Dispatchers.IO) { uploads?.retry(recordingId) }
    }

    /** The service opened a sink for this recording at [entity]'s path. */
    suspend fun onCaptureStarted(entity: DvrRecordingEntity) {
        if (entity.storageKind == DvrStorageKind.GOOGLE_DRIVE.name) uploads?.register(entity.filePath, entity)
    }

    fun onCaptureEnded(recordingId: Long) {
        uploads?.captureEnded(recordingId)
    }

    fun clearDriveError() {
        _driveError.value = null
    }

    private fun remoteIdFor(fileId: String): Long =
        remoteIdMap.getOrPut(fileId) { nextRemoteId.getAndDecrement() }

    private suspend fun <T> driveAuthorized(repo: GoogleDriveRepository, call: suspend (String) -> T): T {
        val firstToken = repo.accessToken(false)
            ?: if (repo.connection.value is DriveConnectionState.Connected) {
                throw IOException("Couldn't reach Google.")
            } else {
                throw DriveUnauthorizedException()
            }
        return try {
            call(firstToken)
        } catch (_: DriveUnauthorizedException) {
            val refreshed = repo.accessToken(true)
                ?: if (repo.connection.value is DriveConnectionState.Connected) {
                    throw IOException("Couldn't reach Google.")
                } else {
                    throw DriveUnauthorizedException()
                }
            call(refreshed)
        }
    }

    fun buildPlaybackRequest(recording: DvrRecordingModel): PlaybackRequest? {
        if (recording.filePath.isBlank()) return null
        if (recording.inDrive) {
            if (recording.missingFromDrive) return null
            val api = driveApi ?: return null
            val fileId = recording.driveFileId ?: return null
            val url = api.mediaUrl(fileId)
            val subtitle = buildString {
                if (recording.channelName.isNotBlank()) append(recording.channelName).append(" · ")
                append("Google Drive")
            }
            return PlaybackRequest(
                itemKey = "$RECORDING_KEY_PREFIX${recording.id}",
                title = recording.title,
                subtitle = subtitle,
                mediaType = MediaType.MOVIE,
                sources = listOf(
                    SourceOption(
                        sourceId = "drive:$fileId",
                        streamUrl = url,
                        label = listOfNotNull(
                            recording.channelName.takeIf { it.isNotBlank() },
                            "(Google Drive)",
                        ).joinToString(" "),
                        rawTitle = recording.title,
                        languageTag = "",
                        qualityLabel = "DVR",
                        isCam = false,
                        isPrimary = true,
                    ),
                ),
                startPositionMs = if (recording.watched) 0L else recording.positionMs,
                posterUrl = recording.channelLogoUrl,
                isCatchUp = false,
            )
        }
        val url = if (recording.storageId == DvrSettings.SMB_STORAGE_ID ||
            recording.storageId == DvrSettings.DRIVE_STORAGE_ID
        ) {
            smbProxy.prepareUrl(recording.storageId, recording.filePath)
        } else {
            val file = storage.localFile(recording.storageId, recording.filePath) ?: return null
            if (!file.exists()) return null
            Uri.fromFile(file).toString()
        }
        val subtitle = buildString {
            append(recording.channelName)
            if (recording.isRecording) append(" · Recording in progress") else append(" · Recorded")
        }
        return PlaybackRequest(
            itemKey = "$RECORDING_KEY_PREFIX${recording.id}",
            title = recording.title,
            subtitle = subtitle,
            mediaType = MediaType.MOVIE,
            sources = listOf(
                SourceOption(
                    sourceId = "dvr:${recording.id}",
                    streamUrl = url,
                    label = "${recording.channelName} (${recording.storageKind.label})",
                    rawTitle = recording.title,
                    languageTag = "",
                    qualityLabel = "DVR",
                    isCam = false,
                    isPrimary = true,
                ),
            ),
            startPositionMs = if (recording.isRecording || recording.watched) 0L else recording.positionMs,
            posterUrl = recording.channelLogoUrl,
            isCatchUp = false,
        )
    }

    suspend fun updatePlaybackProgress(recordingId: Long, positionMs: Long, durationMs: Long) =
        withContext(Dispatchers.IO) {
            // Remote-only Drive recordings aren't stored in Room; resume position isn't shared across devices.
            if (recordingId <= 0L) return@withContext
            val watched = durationMs > 0L && positionMs >= (durationMs * 0.92).toLong()
            dao.updatePlaybackProgress(recordingId, positionMs, durationMs, watched)
        }

    fun updateSettings(next: DvrSettings) {
        prefs.edit()
            .apply {
                // Only a change counts as the viewer picking, or saving another setting would pin the default
                if (next.storageId != _settings.value.storageId) {
                    putString(KEY_STORAGE_ID, next.storageId).putBoolean(KEY_STORAGE_PICKED, true)
                }
            }
            .putInt(KEY_START_PAD, next.startPaddingMin)
            .putInt(KEY_END_PAD, next.endPaddingMin)
            .putInt(KEY_MAX_CONN, next.maxConnections)
            .putBoolean(KEY_AUTO_DELETE, next.autoDeleteOldestWatched)
            .putString(KEY_SMB_HOST, next.smb.host.trim())
            .putString(KEY_SMB_SHARE, next.smb.share.trim())
            .putString(KEY_SMB_FOLDER, next.smb.folder.trim())
            .putString(KEY_SMB_USER, next.smb.username.trim())
            .putString(KEY_SMB_DOMAIN, next.smb.domain.trim())
            .apply()
        secrets.put(SECRET_SMB_PASS, next.smb.password.ifEmpty { null })
        _settings.value = next
        scope.launch { refreshStorageVolumes() }
    }

    suspend fun testAndSaveSmb(config: DvrSmbConfig, selectAsDefault: Boolean = true): Result<DvrStorageVolume> {
        val tested = storage.testSmb(config)
        if (tested.isSuccess) {
            val current = _settings.value
            updateSettings(
                current.copy(
                    smb = config,
                    storageId = if (selectAsDefault) DvrSettings.SMB_STORAGE_ID else current.storageId,
                ),
            )
            refreshStorageVolumes()
        }
        return tested
    }

    fun clearSmb() {
        val current = _settings.value
        updateSettings(
            current.copy(
                smb = DvrSmbConfig(),
                storageId = if (current.storageId == DvrSettings.SMB_STORAGE_ID) DvrSettings.INTERNAL_STORAGE_ID else current.storageId,
            ),
        )
        // Removing the folder is no choice of another place: back to the default
        if (current.storageId == DvrSettings.SMB_STORAGE_ID) {
            prefs.edit().remove(KEY_STORAGE_ID).remove(KEY_STORAGE_PICKED).apply()
            _settings.value = loadSettings()
        }
    }

    fun close() {
        runCatching { smbProxy.stop() }
    }

    private fun loadSettings(): DvrSettings = DvrSettings(
        storageId = storedStorageId(),
        startPaddingMin = prefs.getInt(KEY_START_PAD, 1),
        endPaddingMin = prefs.getInt(KEY_END_PAD, 5),
        maxConnections = prefs.getInt(KEY_MAX_CONN, 1),
        autoDeleteOldestWatched = prefs.getBoolean(KEY_AUTO_DELETE, false),
        smb = DvrSmbConfig(
            host = prefs.getString(KEY_SMB_HOST, "").orEmpty(),
            share = prefs.getString(KEY_SMB_SHARE, "").orEmpty(),
            folder = prefs.getString(KEY_SMB_FOLDER, "SLATE Recordings").orEmpty(),
            username = prefs.getString(KEY_SMB_USER, "").orEmpty(),
            password = secrets.get(SECRET_SMB_PASS).orEmpty(),
            domain = prefs.getString(KEY_SMB_DOMAIN, "").orEmpty(),
        ),
    )

    /** What the viewer picked; until they have, Google Drive once it is connected. */
    private fun storedStorageId(): String {
        val stored = prefs.getString(KEY_STORAGE_ID, null) ?: DvrSettings.INTERNAL_STORAGE_ID
        // Versions before the flag wrote "internal" whenever any setting was saved
        val picked = prefs.getBoolean(KEY_STORAGE_PICKED, false) || stored != DvrSettings.INTERNAL_STORAGE_ID
        return if (!picked && canRecord && uploads?.connection?.value is DriveConnectionState.Connected) {
            DvrSettings.DRIVE_STORAGE_ID
        } else {
            stored
        }
    }

    companion object {
        const val RECORDING_KEY_PREFIX = "DVR:"
        private const val KEY_STORAGE_ID = "storage_id"
        private const val KEY_STORAGE_PICKED = "storage_picked"
        private const val KEY_START_PAD = "start_padding_min"
        private const val KEY_END_PAD = "end_padding_min"
        private const val KEY_MAX_CONN = "max_connections"
        private const val KEY_AUTO_DELETE = "auto_delete_watched"
        private const val KEY_SMB_HOST = "smb_host"
        private const val KEY_SMB_SHARE = "smb_share"
        private const val KEY_SMB_FOLDER = "smb_folder"
        private const val KEY_SMB_USER = "smb_user"
        private const val KEY_SMB_DOMAIN = "smb_domain"
        private const val SECRET_SMB_PASS = "dvr_smb_password"

        fun recordingIdFromItemKey(itemKey: String): Long? =
            if (itemKey.startsWith(RECORDING_KEY_PREFIX)) {
                itemKey.removePrefix(RECORDING_KEY_PREFIX).toLongOrNull()
            } else {
                null
            }
    }
}

private fun DriveRecordingEntry.toModel(id: Long) = DvrRecordingModel(
    id = id,
    scheduleId = null,
    channelKey = "",
    channelName = channelName,
    channelLogoUrl = "",
    title = title,
    description = description,
    startMs = startMs,
    endMs = endMs,
    actualStartMs = startMs,
    actualEndMs = endMs,
    filePath = DriveUploads.FILE_PREFIX + fileId,
    storageId = DvrSettings.DRIVE_STORAGE_ID,
    storageKind = DvrStorageKind.GOOGLE_DRIVE,
    bytesWritten = sizeBytes,
    status = DvrRecordingStatus.COMPLETED,
    errorMessage = "",
    positionMs = 0L,
    durationMs = (endMs - startMs).coerceAtLeast(0L),
    watched = false,
)

private fun DvrRecordingEntity.toModel() = DvrRecordingModel(
    id = id,
    scheduleId = scheduleId,
    channelKey = channelKey,
    channelName = channelName,
    channelLogoUrl = channelLogoUrl,
    title = title,
    description = description,
    startMs = startMs,
    endMs = endMs,
    actualStartMs = actualStartMs,
    actualEndMs = actualEndMs,
    filePath = filePath,
    storageId = storageId,
    storageKind = enumOr(storageKind, DvrStorageKind.INTERNAL),
    bytesWritten = bytesWritten,
    status = enumOr(status, DvrRecordingStatus.COMPLETED),
    errorMessage = errorMessage,
    positionMs = positionMs,
    durationMs = durationMs,
    watched = watched,
)

private fun DvrScheduleEntity.toModel() = DvrScheduleModel(
    id = id,
    channelKey = channelKey,
    channelName = channelName,
    channelLogoUrl = channelLogoUrl,
    streamUrl = streamUrl,
    epgChannelId = epgChannelId,
    title = title,
    description = description,
    startMs = startMs,
    endMs = endMs,
    startPaddingMin = startPaddingMin,
    endPaddingMin = endPaddingMin,
    repeatRule = enumOr(repeatRule, DvrRepeatRule.ONCE),
    enabled = enabled,
    lastTriggeredMs = lastTriggeredMs,
)
