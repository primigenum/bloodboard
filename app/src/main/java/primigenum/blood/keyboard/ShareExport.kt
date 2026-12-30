package primigenum.blood.keyboard

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

// Pure-JVM rules for the Settings share flow: which export files go into the
// share sheet and which names/paths the content provider may serve. No Android
// imports so selection and path checks stay unit-testable on the JVM.
object ShareExport {
    const val AUTHORITY = "primigenum.blood.keyboard.share"
    const val DIR_NAME = "share"
    const val DIAGNOSTIC_FILE_NAME = "bloodboard-diagnostico.txt"
    const val TRACES_FILE_NAME = "bloodboard-trazas.jsonl"
    const val MIME_TYPE = "text/plain"

    data class ShareFile(val name: String, val mimeType: String)

    // Diagnostic is always shared; traces only when at least one event exists,
    // matching the empty-trace guard of the SAF trace export.
    fun selection(traceEventCount: Int): List<ShareFile> {
        val files = ArrayList<ShareFile>(2)
        files.add(ShareFile(DIAGNOSTIC_FILE_NAME, MIME_TYPE))
        if (traceEventCount > 0) files.add(ShareFile(TRACES_FILE_NAME, MIME_TYPE))
        return files
    }

    fun shareDir(cacheDir: File): File = File(cacheDir, DIR_NAME)

    fun isAllowedName(name: String): Boolean =
        name == DIAGNOSTIC_FILE_NAME || name == TRACES_FILE_NAME

    // Resolves one of the known export names directly inside `dir`. Anything
    // else is rejected: unknown names, separators, "..", absolute paths, any
    // symlink (including dangling ones, which getCanonicalFile does not
    // resolve) and any non-regular entry.
    fun resolveInShareDir(dir: File, name: String): File? {
        if (!isAllowedName(name)) return null
        if (Files.isSymbolicLink(dir.toPath())) return null
        val canonicalDir = try {
            dir.canonicalFile
        } catch (e: IOException) {
            return null
        }
        val plain = File(canonicalDir, name)
        try {
            val attrs = Files.readAttributes(
                plain.toPath(),
                BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS,
            )
            if (attrs.isSymbolicLink || !attrs.isRegularFile) return null
        } catch (e: NoSuchFileException) {
            if (Files.isSymbolicLink(plain.toPath())) return null
        } catch (e: IOException) {
            return null
        }
        val candidate = try {
            plain.canonicalFile
        } catch (e: IOException) {
            return null
        }
        return if (candidate.parentFile == canonicalDir) candidate else null
    }
}
