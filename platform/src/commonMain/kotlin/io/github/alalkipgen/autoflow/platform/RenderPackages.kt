package io.github.alalkipgen.autoflow.platform

/**
 * A file made only for a render package, at [path] inside the project folder (`render.json`, `fonts/<file>`): its
 * [bytes], or the file at [file] when set (a large one, read while the zip is written).
 */
class PackageFile(val path: String, val bytes: ByteArray, val file: String? = null) {
    companion object {
        /** Sound in package: the left-out video's sound. Only a package has it: a project's own is never packed or kept. */
        const val SOUND = "sound.flac"
    }
}

/** A written render package: the zip at [zip], its size, and how many of the project's files it holds. */
data class PackedProject(val zip: String, val zipBytes: Long, val files: Int, val bytes: Long)

/**
 * Render package: one project as a zip with only what its render reads — `project.json`, `source/`, the
 * artifacts the project points at, and [PackageFile]s — no exports, inbox, cache or old versions. It is a backup zip of
 * one project (same manifest, `kind` = `render-package`), so [unpack] (and Settings → Restore on a phone) puts it back
 * safely; another phone, a Windows PC or a Linux server opens it and renders there.
 */
interface RenderPackages {
    /**
     * Writes [projectDir] as `<folder>/…` plus [extras] to [zip] (replaced only when complete). [leave] = project files
     * a Config only package leaves out (paths in the project folder, `source/movie.mp4`).
     */
    suspend fun pack(projectDir: String, folder: String, extras: List<PackageFile>, zip: String,
        onProgress: (BackupProgress) -> Unit = {}, leave: Set<String> = emptySet()): PlatformResult<PackedProject>

    /** The file [name] (`render.json`) of the package's project, read without unpacking; `Ok(null)` when it has none. */
    suspend fun read(zipPath: String, name: String): PlatformResult<ByteArray?> = PlatformResult.Unsupported("Reading a package is not available here")

    /**
     * Open package over project: puts the package's one project over the project folder [targetDir] (keeps its
     * `project.json` as `project.json.bak`, its videos and artifacts; nothing is deleted). A damaged package changes nothing.
     */
    suspend fun unpackOver(zipPath: String, targetDir: String): PlatformResult<Unit> = PlatformResult.Unsupported("Replacing a project is not available here")

    /** Puts the package's project into [destDir]; an existing folder is never replaced (`Name (restored).autoflow`). */
    suspend fun unpack(zipPath: String, destDir: String): PlatformResult<List<RestoredProject>>
}
