package com.qalvinahmad.mobileserver.core

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

enum class BackupSchedule(val key: String, val label: String) {
    OFF("off", "Off"),
    DAILY("daily", "Every day"),
    WEEKLY("weekly", "Every week");

    companion object {
        fun of(key: String) = values().firstOrNull { it.key == key } ?: OFF
    }
}

object BackupPlan {
    /**
     * When the next automatic backup is due: the first [hour] o'clock that is at least 4 hours
     * short of a day (or a week) after the last backup, so a backup made by hand in the evening
     * does not push the next morning's one back. A first backup is due at the next [hour]
     * o'clock. Null when switched off.
     */
    fun nextRun(schedule: BackupSchedule, hour: Int, lastAt: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (schedule == BackupSchedule.OFF) return null
        val base = if (lastAt > 0) {
            val last = Instant.ofEpochMilli(lastAt).atZone(zone)
            last.plusDays(if (schedule == BackupSchedule.DAILY) 1 else 7).minusHours(20)
        } else {
            Instant.ofEpochMilli(now).atZone(zone)
        }
        var at: ZonedDateTime = base.withHour(hour.coerceIn(0, 23)).withMinute(0).withSecond(0).withNano(0)
        if (at.isBefore(base)) at = at.plusDays(1)
        return at.toInstant().toEpochMilli()
    }
}

data class BackupScheduleState(
    val schedule: BackupSchedule = BackupSchedule.OFF,
    val hour: Int = 3,
    val keep: Int = 7,
    val lastAt: Long = 0,
    val nextAt: Long? = null,
    val folder: String = "",
    val running: Boolean = false,
    val message: String? = null,
)

/**
 * Makes backups on a schedule while the app runs, keeps the newest few, checks each one, and
 * copies it to a folder the user picked so a backup survives losing the app or the phone.
 * Waits while the phone is under critical pressure or the battery is low and not charging.
 */
class BackupScheduler(
    private val ctx: Context,
    private val settings: Settings,
    private val backups: BackupManager,
    private val resources: StateFlow<ResourceState>,
    private val onResult: (automatic: Boolean, result: Result<BackupResult>, pruned: List<String>) -> Unit,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(read())
    val state: StateFlow<BackupScheduleState> = _state.asStateFlow()

    private fun read() = BackupScheduleState(
        schedule = BackupSchedule.of(settings.backupSchedule),
        hour = settings.backupHour,
        keep = settings.backupKeep,
        lastAt = settings.backupLastAt,
        nextAt = BackupPlan.nextRun(BackupSchedule.of(settings.backupSchedule), settings.backupHour, settings.backupLastAt, System.currentTimeMillis()),
        folder = settings.backupFolder,
    )

    fun set(schedule: BackupSchedule, hour: Int, keep: Int) {
        settings.backupSchedule = schedule.key
        settings.backupHour = hour.coerceIn(0, 23)
        settings.backupKeep = keep.coerceIn(1, 60)
        _state.update { read().copy(running = it.running, message = it.message) }
    }

    fun setFolder(uri: String) {
        settings.backupFolder = uri
        _state.update { it.copy(folder = uri) }
    }

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            backups.refresh()
            while (isActive) {
                delay(CHECK_MS)
                val s = read()
                val due = s.nextAt?.let { System.currentTimeMillis() >= it } == true
                if (due && canRun()) runCatching { run(automatic = true) }
            }
        }
    }

    private fun canRun(): Boolean {
        val r = resources.value
        if (r.pressure == Pressure.CRITICAL) return false
        return r.reading.charging || r.reading.battery > 20
    }

    /** Makes a backup now, then prunes and copies it. */
    suspend fun run(automatic: Boolean, onLine: (String) -> Unit = {}): Result<BackupResult> = mutex.withLock {
        _state.update { it.copy(running = true, message = "Backing up…") }
        val result = backups.create(automatic, onLine)
        var pruned = emptyList<String>()
        var message: String
        if (result.isSuccess) {
            val made = result.getOrThrow()
            settings.backupLastAt = System.currentTimeMillis()
            pruned = backups.prune(settings.backupKeep)
            message = "Backed up ${AlertMonitor.size(made.bytes)} and checked it."
            val folder = settings.backupFolder
            if (folder.isNotEmpty()) {
                message += runCatching { copyOut(Uri.parse(folder), made.file); " Copied to your folder." }
                    .getOrElse { " Could not copy it to your folder: ${it.message}" }
            }
        } else {
            message = "Backup failed: ${result.exceptionOrNull()?.message}"
        }
        backups.refresh()
        _state.update { read().copy(running = false, message = message) }
        onResult(automatic, result, pruned)
        result
    }

    /** Writes [file] into the folder and keeps as many copies there as here. */
    private fun copyOut(tree: Uri, file: File) {
        val resolver = ctx.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(resolver, parent, "application/gzip", file.name)
            ?: error("The folder refused the file.")
        resolver.openOutputStream(doc)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("Could not write to the folder.")

        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = mutableListOf<Pair<String, String>>()
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (name.startsWith("avps-") && name.endsWith(".tar.gz")) found += c.getString(0) to name
            }
        }
        // Names sort by time, so the oldest come first.
        for ((id, _) in found.sortedByDescending { it.second }.drop(settings.backupKeep)) {
            runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
        }
    }

    companion object {
        private const val CHECK_MS = 5 * 60_000L
    }
}
