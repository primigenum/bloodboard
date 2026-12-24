package primigenum.blood.keyboard

// Pure-JVM installed pack layout, validation and signatures. No Android imports.

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

data class PackSignature(
    val id: String,
    val version: String,
    val manifestSize: Long,
    val manifestModifiedMs: Long,
)

data class InstalledPack(
    val id: String,
    val version: String,
    val layout: String,
    val dir: File,
    val signature: PackSignature,
)

enum class PackInstallStatus { NOT_INSTALLED, INSTALLED, UPDATE_AVAILABLE }

data class PackInstallState(
    val status: PackInstallStatus,
    val installedVersion: String? = null,
)

object PackStore {
    const val ROOT_DIR = "teclado_blood"
    const val LANG_DIR = "lang"
    const val DEFAULT_PACK_ID = "es"

    fun langDir(filesDir: File): File = File(File(filesDir, ROOT_DIR), LANG_DIR)

    fun packDir(filesDir: File, id: String): File = File(langDir(filesDir), id)

    fun readInstalledManifest(dir: File): PackManifest? {
        if (!dir.isDirectory) return null
        val manifestFile = File(dir, PackManifestParser.MANIFEST_FILE)
        if (!manifestFile.isFile) return null
        if (manifestFile.length() <= 0L || manifestFile.length() > PackImporter.MAX_MANIFEST_BYTES) return null
        return try {
            PackManifestParser.parse(manifestFile.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            null
        }
    }

    fun installedPack(filesDir: File, entry: CatalogPack): InstalledPack? {
        val dir = packDir(filesDir, entry.id)
        if (!dir.isDirectory) return null
        val manifest = readInstalledManifest(dir) ?: return null
        if (manifest.id != entry.id || manifest.layout != entry.layout) return null
        for (name in PackManifestParser.REQUIRED_PAYLOAD_FILES) {
            if (!File(dir, name).isFile) return null
        }
        val manifestFile = File(dir, PackManifestParser.MANIFEST_FILE)
        val signature = PackSignature(
            id = manifest.id,
            version = manifest.version,
            manifestSize = manifestFile.length(),
            manifestModifiedMs = manifestFile.lastModified(),
        )
        return InstalledPack(
            id = manifest.id,
            version = manifest.version,
            layout = manifest.layout,
            dir = dir,
            signature = signature,
        )
    }

    fun installedPacks(filesDir: File, catalog: Catalog): List<InstalledPack> =
        catalog.packs.mapNotNull { installedPack(filesDir, it) }

    /**
     * Resolves the pack to load: the requested active id when installed, otherwise the
     * default ES pack, otherwise the first installed pack in catalog order.
     */
    fun findInstalled(
        filesDir: File,
        catalog: Catalog,
        activeId: String? = null,
    ): InstalledPack? {
        if (!activeId.isNullOrEmpty()) {
            val activeEntry = catalog.packs.firstOrNull { it.id == activeId }
            if (activeEntry != null) {
                val activeInstalled = installedPack(filesDir, activeEntry)
                if (activeInstalled != null) return activeInstalled
            }
        }
        val defaultEntry = catalog.packs.firstOrNull { it.id == DEFAULT_PACK_ID }
        if (defaultEntry != null) {
            val defaultInstalled = installedPack(filesDir, defaultEntry)
            if (defaultInstalled != null) return defaultInstalled
        }
        return installedPacks(filesDir, catalog).firstOrNull()
    }

    /**
     * Next pack id in catalog order for the language switch key. With a single installed
     * pack the resolved id is returned (the caller treats it as a no-op); with none, null.
     */
    fun nextActiveId(filesDir: File, catalog: Catalog, currentId: String?): String? {
        val installed = installedPacks(filesDir, catalog)
        if (installed.isEmpty()) return null
        if (installed.size == 1) return installed.single().id
        val index = installed.indexOfFirst { it.id == currentId }
        return if (index >= 0) installed[(index + 1) % installed.size].id else installed.first().id
    }

    fun state(filesDir: File, entry: CatalogPack): PackInstallState {
        val installed = installedPack(filesDir, entry) ?: return PackInstallState(PackInstallStatus.NOT_INSTALLED)
        val status = if (installed.version == entry.version) {
            PackInstallStatus.INSTALLED
        } else {
            PackInstallStatus.UPDATE_AVAILABLE
        }
        return PackInstallState(status = status, installedVersion = installed.version)
    }

    /** Deletes a tree without following symlinks; returns true when the path is absent afterwards. */
    internal fun deleteTree(file: File): Boolean {
        val path = file.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return true
        return try {
            Files.walkFileTree(
                path,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        Files.delete(file)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        if (exc != null) throw exc
                        Files.delete(dir)
                        return FileVisitResult.CONTINUE
                    }
                }
            )
            true
        } catch (e: IOException) {
            false
        }
    }
}
