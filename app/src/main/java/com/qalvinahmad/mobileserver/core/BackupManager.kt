package com.qalvinahmad.mobileserver.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A backup on this phone. [verified] is null until it was checked. */
data class BackupInfo(
    val file: File,
    val createdAt: Long,
    val bytes: Long,
    val automatic: Boolean,
    val verified: Boolean?,
    val checkedAt: Long,
)

data class BackupResult(
    val file: File,
    val projects: Int,
    val databases: Int,
    val bytes: Long,
)

/**
 * Archives project files, the project manifest, and MariaDB dumps into one `.tar.gz`.
 *
 * `.l2s.*` is how proot stores hard links; tar cannot open those, and reads the linked files fine.
 * Project dependency folders (`node_modules`, `vendor`, `.git`) are skipped because they are
 * large and reproducible. Restoring overwrites project folders with the archive contents and
 * imports the manifest, so the app regenerates nginx/Caddy/supervisor config afterwards.
 */
class BackupManager(
    private val paths: Paths,
    private val proot: Proot,
    private val projects: ProjectManager,
    private val rootfs: Rootfs,
) {
    private val backupDir = File(paths.rootfs, "root/.avps/backups")
    private val _list = MutableStateFlow<List<BackupInfo>>(emptyList())

    /** Newest first. */
    val list: StateFlow<List<BackupInfo>> = _list.asStateFlow()

    /** Reads the backups folder again. */
    fun refresh() {
        val files = backupDir.listFiles { f -> f.isFile && f.name.startsWith("avps-") && f.name.endsWith(".tar.gz") }.orEmpty()
        _list.value = files.map { f ->
            val check = File(f.path + ".ok")
            val failed = File(f.path + ".bad")
            BackupInfo(
                file = f,
                createdAt = stampOf(f.name) ?: f.lastModified(),
                bytes = f.length(),
                automatic = f.name.contains("-auto"),
                verified = when {
                    check.exists() -> true
                    failed.exists() -> false
                    else -> null
                },
                checkedAt = maxOf(check.lastModified(), failed.lastModified()),
            )
        }.sortedByDescending { it.createdAt }
    }

    /**
     * Reads the whole archive, which checks every gzip block, and compares it with the checksum
     * written when it was made. Leaves `.ok` or `.bad` next to it.
     */
    suspend fun verify(file: File): Result<Unit> = withContext(Dispatchers.IO) {
        val result = runCatching {
            val sum = checkArchive(file)
            val expected = File(file.path + ".sha256").takeIf { it.exists() }?.readText()?.trim()?.substringBefore(' ')
            if (expected != null && expected != sum) error("The checksum does not match: the file changed after it was made.")
            if (expected == null) File(file.path + ".sha256").writeText("$sum  ${file.name}\n")
        }
        File(file.path + ".ok").delete()
        File(file.path + ".bad").delete()
        File(file.path + if (result.isSuccess) ".ok" else ".bad").writeText((result.exceptionOrNull()?.message ?: "ok") + "\n")
        refresh()
        result
    }

    fun delete(file: File) {
        for (suffix in listOf("", ".sha256", ".ok", ".bad")) File(file.path + suffix).delete()
        refresh()
    }

    /** Keeps the [keep] newest backups and deletes the rest. Returns the names deleted. */
    fun prune(keep: Int): List<String> {
        refresh()
        val extra = _list.value.drop(keep.coerceAtLeast(1))
        for (b in extra) delete(b.file)
        return extra.map { it.file.name }
    }

    /** Creates a backup inside Debian and returns the host-side file. */
    suspend fun create(automatic: Boolean = false, onLine: (String) -> Unit = {}): Result<BackupResult> = withContext(Dispatchers.IO) {
        if (!rootfs.installed) return@withContext Result.failure(IllegalStateException("Install Debian first."))
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val name = "avps-$stamp${if (automatic) "-auto" else ""}.tar.gz"
        val manifest = File(paths.shared, "backup-manifest.json")
        manifest.writeText(projects.manifestJson())

        val script = """
            set -e
            B=/root/.avps/backups
            rm -rf "${'$'}B/stage"
            mkdir -p "${'$'}B/stage/db" /root/projects
            cp /mnt/shared/backup-manifest.json "${'$'}B/stage/manifest.json"
            if [ -f /root/.avps/mariadb.cnf ] && command -v mariadb-dump >/dev/null 2>&1; then
              mariadb --defaults-extra-file=/root/.avps/mariadb.cnf -N -e 'show databases' 2>/dev/null \
                | grep -Ev '^(information_schema|performance_schema|mysql|sys)${'$'}' \
                | while IFS= read -r db; do
                    [ -n "${'$'}db" ] || continue
                    mariadb-dump --defaults-extra-file=/root/.avps/mariadb.cnf \
                      --single-transaction --skip-lock-tables "${'$'}db" \
                      > "${'$'}B/stage/db/${'$'}db.sql" 2>/dev/null || rm -f "${'$'}B/stage/db/${'$'}db.sql"
                  done
            fi
            tar -czf "${'$'}B/${name}" \
              --exclude='*/node_modules' --exclude='*/vendor' --exclude='*/.git' --exclude='.l2s.*' \
              -C /root/projects . \
              -C "${'$'}B/stage" manifest.json db
            echo "DBS=${'$'}(ls -1 "${'$'}B/stage/db" 2>/dev/null | wc -l)"
            rm -rf "${'$'}B/stage"
            tar -tzf "${'$'}B/${name}" manifest.json >/dev/null
        """.trimIndent()

        val output = StringBuilder()
        val code = proot.shell(script) { line ->
            if (line.isNotBlank()) {
                output.appendLine(line)
                onLine(line)
            }
        }
        val file = File(backupDir, name)
        if (code != 0 || !file.exists()) {
            val detail = output.toString().trim().takeLast(300)
            return@withContext Result.failure(
                IllegalStateException(if (detail.isBlank()) "Backup failed (exit $code)." else detail),
            )
        }

        // The checksum is what later checks compare against.
        verify(file).onFailure {
            return@withContext Result.failure(IllegalStateException("The new backup did not pass its check: ${it.message}"))
        }
        val dbCount = output.lines()
            .firstOrNull { it.startsWith("DBS=") }
            ?.removePrefix("DBS=")
            ?.trim()
            ?.toIntOrNull() ?: 0
        Result.success(
            BackupResult(
                file = file,
                projects = projects.state.value.size,
                databases = dbCount,
                bytes = file.length(),
            ),
        )
    }

    /**
     * Restores a previously created archive. The archive is staged inside Debian, validated
     * for path traversal, then project folders are replaced and the manifest is imported.
     */
    suspend fun restore(archive: File, onLine: (String) -> Unit = {}): Result<Unit> = withContext(Dispatchers.IO) {
        if (!rootfs.installed) return@withContext Result.failure(IllegalStateException("Install Debian first."))
        val staged = File(paths.shared, "restore.tar.gz")
        runCatching { archive.copyTo(staged, overwrite = true) }
            .getOrElse { return@withContext Result.failure(it) }

        val listing = StringBuilder()
        val listCode = proot.shell("tar -tzf /mnt/shared/restore.tar.gz") { line ->
            listing.appendLine(line)
        }
        if (listCode != 0) {
            return@withContext Result.failure(IllegalStateException("That file is not a readable .tar.gz archive."))
        }
        val entries = listing.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (entries.any { it.startsWith("/") || it.split('/').contains("..") }) {
            return@withContext Result.failure(IllegalStateException("The archive contains unsafe paths."))
        }
        if (entries.none { it == "./manifest.json" || it == "manifest.json" }) {
            return@withContext Result.failure(IllegalStateException("The archive has no project manifest."))
        }

        val script = """
            set -e
            R=/root/.avps/restore
            rm -rf "${'$'}R"
            mkdir -p "${'$'}R"
            tar -xzf /mnt/shared/restore.tar.gz -C "${'$'}R"
            mkdir -p /root/projects
            for d in "${'$'}R"/*; do
              [ -e "${'$'}d" ] || continue
              name=${'$'}(basename "${'$'}d")
              case "${'$'}name" in
                manifest.json|db) continue ;;
              esac
              mkdir -p "/root/projects/${'$'}name"
              cp -a "${'$'}d/." "/root/projects/${'$'}name/"
              rm -rf "${'$'}d"
            done
            if [ -d "${'$'}R/db" ] && [ -f /root/.avps/mariadb.cnf ] && command -v mariadb >/dev/null 2>&1; then
              for f in "${'$'}R"/db/*.sql; do
                [ -e "${'$'}f" ] || continue
                db=${'$'}(basename "${'$'}f" .sql)
                mariadb --defaults-extra-file=/root/.avps/mariadb.cnf \
                  -e "CREATE DATABASE IF NOT EXISTS \`${'$'}db\`" 2>/dev/null || true
                mariadb --defaults-extra-file=/root/.avps/mariadb.cnf "${'$'}db" < "${'$'}f" 2>/dev/null || true
              done
            fi
        """.trimIndent()

        val output = StringBuilder()
        val code = proot.shell(script) { line ->
            if (line.isNotBlank()) {
                output.appendLine(line)
                onLine(line)
            }
        }
        if (code != 0) {
            val detail = output.toString().trim().takeLast(300)
            return@withContext Result.failure(
                IllegalStateException(if (detail.isBlank()) "Restore failed (exit $code)." else detail),
            )
        }

        val manifest = File(paths.rootfs, "root/.avps/restore/manifest.json")
        if (!manifest.exists()) {
            return@withContext Result.failure(IllegalStateException("The archive has no project manifest."))
        }
        val text = manifest.readText()
        // A backup made before any project existed has files only; the project list stays as it is.
        val empty = runCatching { org.json.JSONArray(text).length() == 0 }.getOrDefault(false)
        if (!empty) {
            val error = projects.importManifest(text)
            if (error != null) return@withContext Result.failure(IllegalStateException(error))
        }

        runCatching { File(paths.rootfs, "root/.avps/restore").deleteRecursively() }
        runCatching { staged.delete() }
        Result.success(Unit)
    }
}

/**
 * Reads a .tar.gz to the end, which checks the CRC of every gzip member, and returns the file's
 * SHA-256. Throws when the archive is cut short or damaged.
 */
internal fun checkArchive(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { raw ->
        val hashing = java.security.DigestInputStream(raw, digest)
        // Not closed on purpose: closing it would close [hashing] before the rest is read.
        val gz = GZIPInputStream(hashing, 64 * 1024)
        val buffer = ByteArray(64 * 1024)
        while (gz.read(buffer) >= 0) Unit
        // Trailing bytes after the gzip end still belong to the file.
        while (hashing.read(buffer) >= 0) Unit
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private val STAMP = Regex("""avps-(\d{8}-\d{6})""")

/** When a backup was made, from its name: a file that changed later keeps its place. */
internal fun stampOf(name: String): Long? = STAMP.find(name)?.groupValues?.get(1)?.let {
    runCatching {
        java.time.LocalDateTime.parse(it, java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrNull()
}
