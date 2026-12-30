package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class ShareExportTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun createSymlinkOrSkip(link: File, target: File) {
        try {
            Files.createSymbolicLink(link.toPath(), target.toPath())
        } catch (e: UnsupportedOperationException) {
            Assume.assumeTrue("symbolic links are not supported on this filesystem", false)
        }
    }

    @Test
    fun selectionWithoutTraceEventsSharesOnlyDiagnostic() {
        val files = ShareExport.selection(0)
        assertEquals(1, files.size)
        assertEquals(ShareExport.DIAGNOSTIC_FILE_NAME, files[0].name)
        assertEquals("text/plain", files[0].mimeType)
    }

    @Test
    fun selectionWithNegativeCountSharesOnlyDiagnostic() {
        val files = ShareExport.selection(-1)
        assertEquals(listOf(ShareExport.DIAGNOSTIC_FILE_NAME), files.map { it.name })
    }

    @Test
    fun selectionWithTraceEventsSharesBothFiles() {
        val files = ShareExport.selection(2)
        assertEquals(
            listOf(ShareExport.DIAGNOSTIC_FILE_NAME, ShareExport.TRACES_FILE_NAME),
            files.map { it.name },
        )
        assertEquals(listOf("text/plain", "text/plain"), files.map { it.mimeType })
    }

    @Test
    fun shareDirIsCacheDirShare() {
        assertEquals(File(temp.root, "share"), ShareExport.shareDir(temp.root))
    }

    @Test
    fun resolveAcceptsOnlyKnownNamesDirectlyInsideShareDir() {
        val shareDir = ShareExport.shareDir(temp.root)
        val diag = ShareExport.resolveInShareDir(shareDir, ShareExport.DIAGNOSTIC_FILE_NAME)
        assertNotNull(diag)
        assertEquals(shareDir.canonicalFile, diag?.parentFile)
        assertEquals(ShareExport.DIAGNOSTIC_FILE_NAME, diag?.name)
        val traces = ShareExport.resolveInShareDir(shareDir, ShareExport.TRACES_FILE_NAME)
        assertNotNull(traces)
        assertEquals(shareDir.canonicalFile, traces?.parentFile)
    }

    @Test
    fun resolveRejectsTraversalNames() {
        val shareDir = ShareExport.shareDir(temp.root)
        assertNull(ShareExport.resolveInShareDir(shareDir, "../bloodboard-diagnostico.txt"))
        assertNull(ShareExport.resolveInShareDir(shareDir, "sub/bloodboard-diagnostico.txt"))
        assertNull(ShareExport.resolveInShareDir(shareDir, "sub\\bloodboard-diagnostico.txt"))
    }

    @Test
    fun resolveRejectsAbsolutePathsAndUnknownNames() {
        val shareDir = ShareExport.shareDir(temp.root)
        val outside = File(temp.root, ShareExport.DIAGNOSTIC_FILE_NAME)
        assertNull(ShareExport.resolveInShareDir(shareDir, outside.absolutePath))
        assertNull(ShareExport.resolveInShareDir(shareDir, "/etc/passwd"))
        assertNull(ShareExport.resolveInShareDir(shareDir, "other.txt"))
        assertNull(ShareExport.resolveInShareDir(shareDir, ""))
        assertNull(ShareExport.resolveInShareDir(shareDir, "."))
        assertNull(ShareExport.resolveInShareDir(shareDir, ".."))
    }

    @Test
    fun resolveRejectsSymlinkEscapingShareDir() {
        val shareDir = ShareExport.shareDir(temp.root)
        assertNotNull(shareDir.mkdirs())
        val outside = File(temp.root, "outside.txt").apply { writeText("secret") }
        val link = File(shareDir, ShareExport.DIAGNOSTIC_FILE_NAME)
        createSymlinkOrSkip(link, outside)
        assertNull(ShareExport.resolveInShareDir(shareDir, ShareExport.DIAGNOSTIC_FILE_NAME))
    }

    @Test
    fun resolveRejectsDanglingSymlinkEscapingShareDir() {
        val shareDir = ShareExport.shareDir(temp.root)
        assertNotNull(shareDir.mkdirs())
        val missingOutside = File(temp.root, "outside-missing.txt")
        val link = File(shareDir, ShareExport.DIAGNOSTIC_FILE_NAME)
        createSymlinkOrSkip(link, missingOutside)
        assertNull(ShareExport.resolveInShareDir(shareDir, ShareExport.DIAGNOSTIC_FILE_NAME))
    }

    @Test
    fun resolveRejectsSymlinkToFileInsideShareDir() {
        val shareDir = ShareExport.shareDir(temp.root)
        assertNotNull(shareDir.mkdirs())
        val real = File(shareDir, ShareExport.TRACES_FILE_NAME).apply { writeText("traces") }
        val link = File(shareDir, ShareExport.DIAGNOSTIC_FILE_NAME)
        createSymlinkOrSkip(link, real)
        assertNull(ShareExport.resolveInShareDir(shareDir, ShareExport.DIAGNOSTIC_FILE_NAME))
    }

    @Test
    fun resolveRejectsDirectoryWithAllowedName() {
        val shareDir = ShareExport.shareDir(temp.root)
        assertNotNull(shareDir.mkdirs())
        assertNotNull(File(shareDir, ShareExport.DIAGNOSTIC_FILE_NAME).mkdirs())
        assertNull(ShareExport.resolveInShareDir(shareDir, ShareExport.DIAGNOSTIC_FILE_NAME))
    }
}
