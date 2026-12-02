package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AvdApplication
import com.example.data.network.NetworkSummary
import com.example.data.repository.DownloadRepository
import com.example.data.update.InAppUpdateManager
import com.example.data.update.UpdateCheckState
import com.example.model.DownloadOptions
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.Quality
import com.example.service.UpdateCheckJobService
import com.example.service.UpdateNotificationHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

enum class AppDestination(val label: String) {
    DOWNLOADER("Downloader"),
    BROWSER("Browser"),
    LIBRARY("Library")
}

enum class LibraryFilter(val label: String) {
    ALL("All"),
    VIDEO("Video"),
    AUDIO("Audio"),
    SUBTITLES("Subtitled")
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: DownloadRepository =
        (application as? AvdApplication)?.downloadRepository ?: DownloadRepository(application)

    val tasks: StateFlow<List<DownloadTask>> = repository.tasks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = emptyList()
    )

    private val _options = MutableStateFlow(DownloadOptions())
    val options: StateFlow<DownloadOptions> = _options.asStateFlow()

    private val _bdix = MutableStateFlow(false)
    val bdix: StateFlow<Boolean> = _bdix.asStateFlow()

    private val _merge = MutableStateFlow(false)
    val merge: StateFlow<Boolean> = _merge.asStateFlow()

    private val _mergeThreads = MutableStateFlow(4)
    val mergeThreads: StateFlow<Int> = _mergeThreads.asStateFlow()

    private val _speedLimitMb = MutableStateFlow(0)
    val speedLimitMb: StateFlow<Int> = _speedLimitMb.asStateFlow()

    val networkSummary: StateFlow<NetworkSummary> = repository.networkSummary

    private val _destination = MutableStateFlow(AppDestination.DOWNLOADER)
    val destination: StateFlow<AppDestination> = _destination.asStateFlow()

    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    private val _events = MutableSharedFlow<String>()
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val updateManager = InAppUpdateManager()
    private var autoCheckTriggered = false
    private var lastAutoCheckMs = 0L
    private var lastNotifiedVersion = ""

    private val _activePlayer = MutableStateFlow<Pair<DownloadTask, Uri>?>(null)
    val activePlayer: StateFlow<Pair<DownloadTask, Uri>?> = _activePlayer.asStateFlow()

    private val _browserUrl = MutableStateFlow("")
    val browserUrl: StateFlow<String> = _browserUrl.asStateFlow()

    private val _updateSource = MutableStateFlow("")
    val updateSource: StateFlow<String> = _updateSource.asStateFlow()

    private val _autoCheckUpdates = MutableStateFlow(true)
    val autoCheckUpdates: StateFlow<Boolean> = _autoCheckUpdates.asStateFlow()

    private val _updateState = MutableStateFlow<UpdateCheckState>(UpdateCheckState.Idle)
    val updateState: StateFlow<UpdateCheckState> = _updateState.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    private val _updateBannerDismissed = MutableStateFlow(false)
    val updateBannerDismissed: StateFlow<Boolean> = _updateBannerDismissed.asStateFlow()

    val completedTasks: StateFlow<List<DownloadTask>> = combine(
        tasks,
        _libraryFilter
    ) { all, filter ->
        val done = all.filter { it.status == DownloadStatus.COMPLETED }
        when (filter) {
            LibraryFilter.ALL -> done
            LibraryFilter.VIDEO -> done.filter { !it.isAudio }
            LibraryFilter.AUDIO -> done.filter { it.isAudio }
            LibraryFilter.SUBTITLES -> done.filter { it.subtitlePath != null }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = emptyList()
    )

    val totalActiveSpeedBps: StateFlow<Long> = tasks.combine(_merge) { list, _ ->
        list.filter { it.status == DownloadStatus.DOWNLOADING }
            .sumOf { it.speedBytesPerSec }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = 0L
    )

    init {
        viewModelScope.launch {
            repository.preferences.collect { pref ->
                _options.value = pref.options
                _bdix.value = pref.bdixMode
                _merge.value = pref.networkMerge
                _mergeThreads.value = pref.mergeThreads
                _speedLimitMb.value = pref.speedLimitMbPerSec
                _updateSource.value = pref.updateSource
                _autoCheckUpdates.value = pref.autoCheckUpdates
                lastNotifiedVersion = pref.lastNotifiedVersion
                if (!autoCheckTriggered) {
                    autoCheckTriggered = true
                    if (pref.autoCheckUpdates) {
                        lastAutoCheckMs = System.currentTimeMillis()
                        checkForUpdates(pref.updateSource, notifyIfAvailable = true)
                    }
                }
            }
        }
    }

    fun selectDestination(dest: AppDestination) {
        _destination.value = dest
    }

    fun setBrowserUrl(url: String) {
        _browserUrl.value = url
    }

    fun selectLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun setQuality(quality: Quality) {
        val updated = _options.value.copy(quality = quality)
        _options.value = updated
        viewModelScope.launch { repository.saveOptions(updated) }
    }

    fun toggleSubtitles() {
        val updated = _options.value.copy(subtitles = !_options.value.subtitles)
        _options.value = updated
        viewModelScope.launch { repository.saveOptions(updated) }
    }

    fun togglePlaylist() {
        val updated = _options.value.copy(playlist = !_options.value.playlist)
        _options.value = updated
        viewModelScope.launch { repository.saveOptions(updated) }
    }

    fun toggleEmbedThumb() {
        val updated = _options.value.copy(embedThumb = !_options.value.embedThumb)
        _options.value = updated
        viewModelScope.launch { repository.saveOptions(updated) }
    }

    fun toggleBdix() {
        val next = !_bdix.value
        _bdix.value = next
        viewModelScope.launch { repository.setBdixMode(next) }
    }

    fun toggleMerge() {
        val next = !_merge.value
        _merge.value = next
        viewModelScope.launch { repository.setNetworkMerge(next) }
    }

    fun setMergeThreads(threads: Int) {
        _mergeThreads.value = threads.coerceIn(2, 8)
        viewModelScope.launch { repository.setMergeThreads(threads) }
    }

    fun setSpeedLimitMb(limitMb: Int) {
        _speedLimitMb.value = limitMb.coerceIn(0, 50)
        viewModelScope.launch { repository.setSpeedLimitMbPerSec(limitMb) }
    }

    fun refreshNetwork() = repository.refreshNetwork()

    fun add(input: String) {
        val count = repository.enqueueBatch(
            rawInput = input,
            options = _options.value,
            bdixMode = _bdix.value,
            networkMerge = _merge.value,
            mergeThreads = _mergeThreads.value,
            speedLimitMbPerSec = _speedLimitMb.value
        )
        viewModelScope.launch {
            if (count == 0) {
                _events.emit("Enter at least one valid http:// or https:// link")
            } else {
                val suffix = if (count > 1) " ($count links queued)" else ""
                _events.emit("Download started$suffix")
            }
        }
    }

    fun addFromBrowser(
        url: String,
        suggestedTitle: String?,
        referer: String?,
        userAgent: String?,
        cookie: String?
    ) {
        val started = repository.enqueueFromBrowser(
            url = url,
            suggestedTitle = suggestedTitle,
            referer = referer,
            userAgent = userAgent,
            cookie = cookie,
            options = _options.value,
            bdixMode = _bdix.value,
            networkMerge = _merge.value,
            mergeThreads = _mergeThreads.value,
            speedLimitMbPerSec = _speedLimitMb.value
        )
        viewModelScope.launch {
            if (started) {
                _events.emit("Browser download started in app")
            } else {
                _events.emit("Unsupported download link")
            }
        }
    }

    fun onAppForegrounded() {
        if (!_autoCheckUpdates.value) return
        val now = System.currentTimeMillis()
        if (now - lastAutoCheckMs >= 60_000L) {
            lastAutoCheckMs = now
            checkForUpdates(_updateSource.value, notifyIfAvailable = true)
        }
    }

    fun openUpdateDialog() {
        _showUpdateDialog.value = true
        if (_updateState.value is UpdateCheckState.Idle) {
            checkForUpdates(_updateSource.value, notifyIfAvailable = false)
        }
    }

    fun dismissUpdateDialog() {
        _showUpdateDialog.value = false
    }

    fun dismissUpdateBanner() {
        _updateBannerDismissed.value = true
    }

    fun toggleAutoCheckUpdates() {
        val next = !_autoCheckUpdates.value
        _autoCheckUpdates.value = next
        viewModelScope.launch { repository.setAutoCheckUpdates(next) }
        val app = getApplication<Application>()
        if (next) UpdateCheckJobService.schedule(app) else UpdateCheckJobService.cancel(app)
    }

    fun saveAndCheckUpdates(source: String) {
        val clean = source.trim()
        _updateSource.value = clean
        viewModelScope.launch { repository.setUpdateSource(clean) }
        checkForUpdates(clean, notifyIfAvailable = false)
    }

    private fun checkForUpdates(source: String, notifyIfAvailable: Boolean) {
        viewModelScope.launch {
            _updateState.value = UpdateCheckState.Checking
            val result = updateManager.checkForUpdate(source, lastNotifiedVersion)
            _updateState.value = result
            val resolvedRepo = when (result) {
                is UpdateCheckState.Available -> result.info.resolvedRepo
                is UpdateCheckState.UpToDate -> result.resolvedRepo
                else -> ""
            }
            if (resolvedRepo.isNotBlank() && _updateSource.value.isBlank()) {
                _updateSource.value = resolvedRepo
                repository.setUpdateSource(resolvedRepo)
            }
            if (result is UpdateCheckState.Available) {
                _updateBannerDismissed.value = false
                if (notifyIfAvailable && result.info.latestVersion != lastNotifiedVersion) {
                    lastNotifiedVersion = result.info.latestVersion
                    repository.setLastNotifiedVersion(result.info.latestVersion)
                    UpdateNotificationHelper.notifyUpdateAvailable(getApplication(), result.info)
                    _events.emit("GitHub Update Available: v${result.info.latestVersion}")
                }
            }
        }
    }

    fun openExternalUrl(context: Context, url: String) {
        val clean = url.trim()
        if (!clean.startsWith("http://", true) && !clean.startsWith("https://", true)) {
            viewModelScope.launch { _events.emit("Invalid update URL") }
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            viewModelScope.launch { _events.emit("No browser installed to open link") }
        }
    }

    fun openApkPure(context: Context) {
        openExternalUrl(context, InAppUpdateManager.defaultStoreUrl())
    }

    fun openPlayStore(context: Context) {
        openExternalUrl(context, InAppUpdateManager.playStoreUrl())
    }

    fun pause(id: String) = repository.pause(id)

    fun resume(id: String) = repository.retryOrResume(
        id = id,
        options = _options.value,
        bdixMode = _bdix.value,
        networkMerge = _merge.value,
        mergeThreads = _mergeThreads.value,
        speedLimitMbPerSec = _speedLimitMb.value
    )

    fun cancel(id: String) = repository.cancel(id)

    fun delete(id: String) = repository.delete(id)

    fun clearFinished() {
        repository.clearFinished()
        viewModelScope.launch { _events.emit("Cleared finished downloads") }
    }

    fun openMedia(context: Context, task: DownloadTask) {
        val uri = resolveInternalPlayerUri(context, task) ?: run {
            viewModelScope.launch { _events.emit("File not found on device") }
            return
        }
        _activePlayer.value = task to uri
    }

    fun dismissPlayer() {
        _activePlayer.value = null
    }

    fun openMediaExternal(context: Context, task: DownloadTask) {
        val uri = resolveShareableUri(context, task) ?: run {
            viewModelScope.launch { _events.emit("File not found on device") }
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, task.mimeType.ifBlank { if (task.isAudio) "audio/*" else "video/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            viewModelScope.launch { _events.emit("No compatible media player installed") }
        }
    }

    fun shareMedia(context: Context, task: DownloadTask) {
        val uri = resolveShareableUri(context, task) ?: run {
            viewModelScope.launch { _events.emit("File not available to share") }
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = task.mimeType.ifBlank { if (task.isAudio) "audio/*" else "video/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, task.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share ${task.title}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }

    private fun resolveInternalPlayerUri(context: Context, task: DownloadTask): Uri? {
        val localFile = task.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        if (localFile != null) {
            val providerUri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", localFile)
            }.getOrNull()
            return providerUri ?: Uri.fromFile(localFile)
        }
        return task.mediaUri?.let { raw ->
            runCatching {
                val parsed = Uri.parse(raw)
                context.contentResolver.openFileDescriptor(parsed, "r")?.use { }
                parsed
            }.getOrNull()
        }
    }

    private fun resolveShareableUri(context: Context, task: DownloadTask): Uri? {
        val localFile = task.localFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        if (localFile != null) {
            val providerUri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", localFile)
            }.getOrNull()
            if (providerUri != null) return providerUri
        }
        return task.mediaUri?.let { raw ->
            runCatching {
                val parsed = Uri.parse(raw)
                context.contentResolver.openFileDescriptor(parsed, "r")?.use { }
                parsed
            }.getOrNull()
        }
    }
}
