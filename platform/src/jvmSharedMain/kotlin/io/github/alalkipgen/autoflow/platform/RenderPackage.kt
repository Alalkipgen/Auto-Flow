package io.github.alalkipgen.autoflow.platform

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Which files of a project a render reads. Everything in the folder except: `exports/`, `inbox/`,
 * `packages/` and every `.cache/` (made again), backups of `project.json`, half-written files, and artifacts that
 * nothing points at (old takes, versions and drafts the project moved on from). An artifact counts as used when its id
 * (`<kind>_<12 hex>`) is in a kept text file (`project.json`, lyrics…) or in a used text artifact (a story, a subtitle
 * version, a storyboard…); its `.meta.json` goes with it.
 */
object RenderPackage {
    const val KIND = "render-package"

    /**
     * The plan for one project folder [dir] as `<folder>/…`. An [extras] file replaces a project file at its path, and
     * extras in `fonts/` replace the project's whole `fonts/` folder (a package made from an unpacked package). [leave] =
     * files left out (a Config only package's videos); an artifact's `.meta.json` stays.
     */
    fun plan(dir: File, folder: String, extras: List<PackageFile> = emptyList(), leave: Set<String> = emptySet()): ProjectZip.Plan {
        val name = folder.trim('/').ifBlank { dir.name }
        val extraPaths = extras.map { it.path }.toSet()
        val newFonts = extras.any { it.path.startsWith("$FONTS/") }
        val files = dir.walkTopDown()
            .onEnter { it == dir || (!Files.isSymbolicLink(it.toPath()) && !skippedDir(it.relativeTo(dir).invariantSeparatorsPath)) }
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) && !ProjectZip.skipped(it.name) }
            .map { it.relativeTo(dir).invariantSeparatorsPath to it }
            .filter { (rel, _) -> rel !in SKIPPED_FILES && rel !in extraPaths && rel !in leave && !(newFonts && rel.startsWith("$FONTS/")) }
            .toList()
        val (artifacts, others) = files.partition { (rel, _) -> rel.startsWith("$ARTIFACTS/") && rel.count { it == '/' } == 1 }
        val byId = artifacts.groupBy { (rel, _) -> rel.substringAfter('/').substringBefore('.') }
        val used = used(others.map { it.second }, byId)
        val kept = others + artifacts.filter { (rel, _) -> rel.substringAfter('/').substringBefore('.') in used }
        val entries = kept.map { (rel, f) -> ProjectZip.Entry(f, "$name/$rel", f.length()) } +
            extras.map { e -> e.file?.let { File(it) }?.let { ProjectZip.Entry(it, "$name/${e.path}", it.length()) }
                ?: ProjectZip.Entry(null, "$name/${e.path}", e.bytes.size.toLong(), e.bytes) }
        val sorted = entries.sortedBy { it.path }
        return ProjectZip.Plan(sorted, listOf(ProjectZip.ProjectPlan(name, sorted.size, sorted.sumOf { it.size })), KIND)
    }

    /**
     * Open package over project: moves the unpacked package project [from] into the project folder [target]. Its
     * `project.json` is copied to `project.json.bak` first and replaced last, so a failure part way leaves the old
     * project readable. Files in `source/` and artifacts already there stay (the same video; an artifact never changes
     * under its id); the package's other files replace theirs; nothing in [target] is deleted.
     */
    fun over(from: File, target: File) {
        val main = File(target, PROJECT)
        if (main.isFile) {
            val tmp = File(target, "$BACKUP.tmp")
            Files.copy(main.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            RandomAccessFile(tmp, "rw").use { it.fd.sync() }
            move(tmp, File(target, BACKUP))
        }
        val files = from.walkTopDown().filter { it.isFile }.map { it.relativeTo(from).invariantSeparatorsPath }
            .filter { it != PROJECT && it !in SKIPPED_FILES }.toList()
        for (rel in files) {
            val to = File(target, rel)
            if ((rel.startsWith("$SOURCE/") || rel.startsWith("$ARTIFACTS/")) && to.exists()) continue
            to.parentFile.mkdirs()
            move(File(from, rel), to)
        }
        move(File(from, PROJECT), main)
    }

    private fun move(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Artifact ids reachable from [roots] through text files (breadth first; a file is read once). */
    private fun used(roots: List<File>, byId: Map<String, List<Pair<String, File>>>): Set<String> {
        val seen = mutableSetOf<String>()
        val queue = ArrayDeque(roots.filter(::isText))
        while (queue.isNotEmpty()) {
            val text = runCatching { queue.removeFirst().readText() }.getOrNull() ?: continue
            for (m in ID.findAll(text)) {
                val id = m.value
                if (!seen.add(id)) continue
                byId[id]?.forEach { (rel, f) -> if (!rel.endsWith(META) && isText(f)) queue.addLast(f) }
            }
        }
        return seen
    }

    private fun isText(f: File) = f.extension.lowercase() in TEXT && f.length() <= MAX_SCAN

    private fun skippedDir(rel: String): Boolean = rel.substringAfterLast('/') == ".cache" || rel in SKIPPED_DIRS

    /** Fonts a package carries (the font the render used), read before the Settings fonts ([PackageFile]). */
    const val FONTS = "fonts"
    private const val ARTIFACTS = "artifacts"
    private const val SOURCE = "source"
    private const val PROJECT = "project.json"
    private const val BACKUP = "project.json.bak"
    private const val META = ".meta.json"
    private const val MAX_SCAN = 64L shl 20
    private val SKIPPED_DIRS = setOf("exports", "inbox", "packages")
    private val SKIPPED_FILES = setOf("project.json.bak", "project.v1.bak.json", PackageFile.SOUND)
    private val TEXT = setOf("json", "txt", "lrc", "srt", "vtt", "ass")
    private val ID = Regex("""\b(?:an|sb|sp|pr|im|vd|au|tx|rg|rs|st)_[0-9a-f]{12}\b""")
}

/** [RenderPackages] on the JVM (desktop and Android): the zip is written next to [PackedProject.zip] as `.part` first. */
class JvmRenderPackages(private val now: () -> Instant = Instant::now) : RenderPackages {
    override suspend fun pack(projectDir: String, folder: String, extras: List<PackageFile>, zip: String,
        onProgress: (BackupProgress) -> Unit, leave: Set<String>): PlatformResult<PackedProject> = withContext(Dispatchers.IO) {
        val dir = File(projectDir)
        if (!File(dir, "project.json").isFile) return@withContext PlatformResult.Failed("This folder has no project.json")
        val plan = RenderPackage.plan(dir, folder, extras, leave)
        val target = File(zip)
        val part = File(target.parentFile, "${target.name}.part")
        val free = target.parentFile?.let { it.mkdirs(); it.usableSpace } ?: 0L
        if (free in 1 until plan.totalBytes + SPARE_BYTES) {
            return@withContext PlatformResult.Failed("Not enough free space: the package needs about ${mb(plan.totalBytes + SPARE_BYTES)}, ${mb(free)} free")
        }
        try {
            val size = part.outputStream().buffered().use { ProjectZip.write(plan, it, now().toString(), onProgress) }
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            PlatformResult.Ok(PackedProject(target.path, size, plan.entries.size, plan.totalBytes))
        } catch (e: CancellationException) {
            withContext(NonCancellable) { part.delete() }
            throw e
        } catch (e: Exception) {
            part.delete()
            PlatformResult.Failed("The render package was not written: ${e.message ?: e::class.simpleName}")
        }
    }

    override suspend fun unpack(zipPath: String, destDir: String): PlatformResult<List<RestoredProject>> = withContext(Dispatchers.IO) {
        try {
            val restored = FileInputStream(zipPath).buffered().use { ProjectZip.restore(it, File(destDir)) }
            // Sound in package is for a VM run, never part of the project.
            restored.forEach { File(File(destDir, it.folder), PackageFile.SOUND).delete() }
            PlatformResult.Ok(restored)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlatformResult.Failed("This package cannot be opened: ${e.message ?: e::class.simpleName}")
        }
    }

    override suspend fun unpackOver(zipPath: String, targetDir: String): PlatformResult<Unit> = withContext(Dispatchers.IO) {
        val target = File(targetDir).absoluteFile
        if (!File(target, "project.json").isFile) return@withContext PlatformResult.Failed("The project to replace is not there any more")
        // Unpacked next to the project, so moving its files in is a rename on the same disk; a hidden name is never listed.
        val staging = try {
            Files.createTempDirectory(target.parentFile.toPath(), ".package-")
        } catch (e: Exception) {
            return@withContext PlatformResult.Failed("This package cannot be opened: ${e.message ?: e::class.simpleName}")
        }
        try {
            val restored = FileInputStream(zipPath).buffered().use { ProjectZip.restore(it, staging.toFile()) }
            val one = restored.singleOrNull() ?: return@withContext PlatformResult.Failed("This package holds more than one project")
            withContext(NonCancellable) { RenderPackage.over(staging.resolve(one.folder).toFile(), target) }
            PlatformResult.Ok(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlatformResult.Failed("This package cannot be opened: ${e.message ?: e::class.simpleName}")
        } finally {
            withContext(NonCancellable) { ProjectZip.deleteTree(staging) }
        }
    }

    override suspend fun read(zipPath: String, name: String): PlatformResult<ByteArray?> = withContext(Dispatchers.IO) {
        try {
            ZipFile(zipPath).use { z ->
                val entry = z.entries().asSequence().firstOrNull { e -> !e.isDirectory && e.name.split('/').let { it.size == 2 && it[1] == name } }
                // The size a zip states is not trusted: the read stops at the cap too.
                PlatformResult.Ok(entry?.takeIf { it.size in 0..MAX_READ }?.let { e -> z.getInputStream(e).use(::readCapped) })
            }
        } catch (e: Exception) {
            PlatformResult.Failed("This package cannot be opened: ${e.message ?: e::class.simpleName}")
        }
    }

    /** [input] in full, or null once it gives more than [MAX_READ] bytes. */
    private fun readCapped(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > MAX_READ) return null
            out.write(buffer, 0, n)
        }
    }

    private fun mb(bytes: Long) = "${(bytes + 999_999) / 1_000_000} MB"

    private companion object {
        const val SPARE_BYTES = 50L * 1_000_000
        const val MAX_READ = 16L shl 20
    }
}
