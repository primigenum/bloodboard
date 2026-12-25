package primigenum.blood.keyboard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipOutputStream

class PackImporterTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun payloads(version: String = "0.1.0"): LinkedHashMap<String, ByteArray> = linkedMapOf(
        "rules.json" to "{\"pack\":\"es\",\"version\":\"$version\"}\n".toByteArray(),
        "lexicon.txt" to "hola\t10\nperro\t5\n$version\n".toByteArray(),
        "ngrams.txt" to "son\thola\tmuy\t1\n".toByteArray(),
    )

    private fun archive(
        id: String = "es",
        version: String = "0.1.0",
        layout: String = "qwerty_es",
        files: LinkedHashMap<String, ByteArray> = payloads(version),
        manifest: String = manifestJson(id = id, version = version, layout = layout, files = files),
        extraItems: List<ZipItem> = emptyList(),
        manifestItem: ZipItem = ZipItem("manifest.json", manifest.toByteArray()),
        payloadItems: List<ZipItem> = files.map { (name, bytes) -> ZipItem(name, bytes) },
    ): ByteArray = zipBytes(listOf(manifestItem) + payloadItems + extraItems)

    private fun entryFor(
        zip: ByteArray,
        id: String = "es",
        version: String = "0.1.0",
        layout: String = "qwerty_es",
        size: Long = zip.size.toLong(),
        sha256: String = sha256Hex(zip),
    ): CatalogPack = CatalogPack(
        id = id,
        name = "Español",
        version = version,
        layout = layout,
        url = "https://github.com/primigenum/bloodboard/releases/download/v0.1.0/es-0.1.0.zip",
        page = "https://github.com/primigenum/bloodboard",
        size = size,
        sha256 = sha256,
        license = "CC0-1.0",
        source = "creacion propia",
        attribution = "BloodBoard project (curated manually)",
    )

    private fun rawArchive(
        files: LinkedHashMap<String, ByteArray> = payloads(),
        manifest: String = manifestJson(files = files),
        versionMadeBy: (String) -> Int = { 20 },
        externalAttrs: (String) -> Int = { 0 },
        flags: Int = 0,
        localExtra: (String) -> ByteArray = { ByteArray(0) },
        centralExtra: (String) -> ByteArray = { ByteArray(0) },
        writeDescriptor: Boolean = true,
        descriptorSignature: Boolean = true,
    ): ByteArray {
        val items = ArrayList<ZipItem>()
        items.add(
            ZipItem(
                "manifest.json",
                manifest.toByteArray(),
                versionMadeBy = versionMadeBy("manifest.json"),
                externalAttrs = externalAttrs("manifest.json"),
                flags = flags,
                localExtra = localExtra("manifest.json"),
                centralExtra = centralExtra("manifest.json"),
                writeDescriptor = writeDescriptor,
                descriptorSignature = descriptorSignature,
            )
        )
        for ((name, bytes) in files) {
            items.add(
                ZipItem(
                    name,
                    bytes,
                    versionMadeBy = versionMadeBy(name),
                    externalAttrs = externalAttrs(name),
                    flags = flags,
                    localExtra = localExtra(name),
                    centralExtra = centralExtra(name),
                    writeDescriptor = writeDescriptor,
                    descriptorSignature = descriptorSignature,
                )
            )
        }
        return rawStoredZipBytes(items)
    }

    private fun rawRulesFirstArchive(
        files: LinkedHashMap<String, ByteArray> = payloads(),
        manifest: String = manifestJson(files = files),
        versionMadeBy: (String) -> Int = { 20 },
        externalAttrs: (String) -> Int = { 0 },
    ): ByteArray {
        val items = ArrayList<ZipItem>()
        items.add(
            ZipItem(
                "rules.json",
                files.getValue("rules.json"),
                versionMadeBy = versionMadeBy("rules.json"),
                externalAttrs = externalAttrs("rules.json"),
            )
        )
        items.add(
            ZipItem(
                "manifest.json",
                manifest.toByteArray(),
                versionMadeBy = versionMadeBy("manifest.json"),
                externalAttrs = externalAttrs("manifest.json"),
            )
        )
        for (name in listOf("lexicon.txt", "ngrams.txt")) {
            items.add(
                ZipItem(
                    name,
                    files.getValue(name),
                    versionMadeBy = versionMadeBy(name),
                    externalAttrs = externalAttrs(name),
                )
            )
        }
        return rawStoredZipBytes(items)
    }

    private fun catalog(vararg entries: CatalogPack): Catalog = Catalog(1, entries.toList())

    private fun newImporter(
        vararg entries: CatalogPack,
        suffix: String = "test",
        rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
    ): PackImporter = PackImporter(temp.root, catalog(*entries), { suffix }, rename)

    private fun packDir(): File = File(temp.root, "teclado_blood/lang/es")

    private fun assertNoTemporaries() {
        val root = File(temp.root, "teclado_blood")
        if (!root.exists()) return
        val leftovers = root.walkTopDown()
            .filter {
                it.name.startsWith(".tmp-") || it.name.startsWith(".bak-") ||
                    it.name.startsWith(".upload-")
            }
            .map { it.absolutePath }
            .toList()
        assertTrue("quedan temporales: $leftovers", leftovers.isEmpty())
    }

    private fun expectImportError(zip: ByteArray, vararg fragments: String): String {
        val entry = entryFor(zip)
        val importer = newImporter(entry)
        val error = assertThrows(PackImportException::class.java) {
            importer.importFromStream(ByteArrayInputStream(zip))
        }
        val message = error.message.orEmpty()
        for (fragment in fragments) {
            assertTrue("mensaje '$message' no contiene '$fragment'", message.contains(fragment, ignoreCase = true))
        }
        assertFalse(packDir().exists())
        assertNoTemporaries()
        return message
    }

    @Test
    fun validArchiveInstallsAtomicallyAndExposesInstalledState() {
        val files = payloads()
        val manifest = manifestJson(files = files)
        val zip = archive(files = files, manifest = manifest)
        val entry = entryFor(zip)
        val importer = newImporter(entry)

        val imported = importer.importFromStream(ByteArrayInputStream(zip))
        assertEquals(entry, imported)

        val dir = packDir()
        assertTrue(dir.isDirectory)
        assertArrayEquals(manifest.toByteArray(), File(dir, "manifest.json").readBytes())
        for ((name, bytes) in files) {
            assertArrayEquals(name, bytes, File(dir, name).readBytes())
        }
        assertEquals(PackInstallStatus.INSTALLED, importer.installedState(entry).status)
        assertEquals("0.1.0", importer.installedState(entry).installedVersion)
        val installed = PackStore.installedPack(temp.root, entry)
        assertNotNull(installed)
        assertEquals("0.1.0", installed?.version)
        assertEquals("qwerty_es", installed?.layout)
        assertNoTemporaries()
        assertEquals(listOf("es"), File(temp.root, "teclado_blood/lang").list()!!.toList())
    }

    @Test
    fun realCoreZipImportsAndDeletesWithRealCatalog() {
        val catalog = PackCatalog.parse(
            repoFile("teclado_blood_core/catalog.json").readText(Charsets.UTF_8)
        )
        val entry = catalog.packs.first { it.id == "es" }
        val coreZip = repoFile("teclado_blood_core/build/packs/es-0.2.2.zip")
        val importer = PackImporter(temp.root, catalog, tempSuffix = { "core" })

        val imported = importer.importFromFile(coreZip)
        assertEquals("es", imported.id)
        assertEquals("0.2.2", imported.version)

        val dir = packDir()
        assertTrue(dir.isDirectory)
        val files = listOf("manifest.json", "rules.json", "lexicon.txt", "ngrams.txt")
        for (name in files) {
            assertArrayEquals(
                "contenido distinto en $name",
                repoFile("teclado_blood_core/packs/es/$name").readBytes(),
                File(dir, name).readBytes(),
            )
        }
        assertEquals(PackInstallStatus.INSTALLED, PackStore.state(temp.root, entry).status)
        assertNotNull(PackStore.findInstalled(temp.root, catalog))
        assertTrue(importer.deleteInstalled(entry))
        assertFalse(dir.exists())
        assertNoTemporaries()
    }

    @Test
    fun dosZeroAndUnixRegularAttributesAreAccepted() {
        val files = payloads()
        val manifest = manifestJson(files = files)
        val dosZip = rawArchive(
            files = files,
            manifest = manifest,
            versionMadeBy = { 0x0014 },
            externalAttrs = { 0 },
        )
        val dosEntry = entryFor(dosZip)
        assertEquals(
            "es",
            newImporter(dosEntry, suffix = "dos").importFromStream(ByteArrayInputStream(dosZip)).id,
        )
        assertArrayEquals(files.getValue("rules.json"), File(packDir(), "rules.json").readBytes())
        assertArrayEquals(manifest.toByteArray(), File(packDir(), "manifest.json").readBytes())
        assertNoTemporaries()

        File(temp.root, "teclado_blood/lang").deleteRecursively()
        val unixZip = rawArchive(
            files = files,
            manifest = manifest,
            versionMadeBy = { 0x031E },
            externalAttrs = { 0x81A4 shl 16 },
        )
        val unixEntry = entryFor(unixZip)
        assertEquals(
            "es",
            newImporter(unixEntry, suffix = "unix").importFromStream(ByteArrayInputStream(unixZip)).id,
        )
        assertArrayEquals(manifest.toByteArray(), File(packDir(), "manifest.json").readBytes())
        assertTrue(File(packDir(), "rules.json").isFile)
        assertNoTemporaries()
    }

    @Test
    fun unixSymlinkEntryIsRejected() {
        val zip = rawArchive(
            versionMadeBy = { 0x031E },
            externalAttrs = { name -> if (name == "rules.json") 0xA1FF shl 16 else 0x81A4 shl 16 },
        )
        expectImportError(zip, "zip invalido", "symlink", "rules.json")
    }

    @Test
    fun unixDirectoryModeEntryWithoutSlashIsRejected() {
        val zip = rawArchive(
            versionMadeBy = { 0x031E },
            externalAttrs = { name -> if (name == "rules.json") 0x41ED shl 16 else 0x81A4 shl 16 },
        )
        expectImportError(zip, "zip invalido", "directorio", "rules.json")
    }

    @Test
    fun unixFifoAndOtherSpecialModesAreRejected() {
        val cases = listOf(
            0x11B6 to "fifo",
            0xC1FF to "socket",
            0x21B6 to "char",
            0x61B6 to "block",
        )
        for ((rawMode, expectedType) in cases) {
            val zip = rawArchive(
                versionMadeBy = { 0x031E },
                externalAttrs = { name -> if (name == "rules.json") rawMode shl 16 else 0x81A4 shl 16 },
            )
            expectImportError(zip, "zip invalido", expectedType, "rules.json")
        }
    }

    @Test
    fun symlinkAttributesAreRejectedForMacAndDosHosts() {
        for (host in listOf(0x131E, 0x0014)) {
            val zip = rawArchive(
                versionMadeBy = { host },
                externalAttrs = { name ->
                    if (name == "rules.json") 0xA1FF shl 16 else 0x81A4 shl 16
                },
            )
            expectImportError(zip, "zip invalido", "symlink", "rules.json")
        }
    }

    @Test
    fun dosDirectoryAttributeWithoutTrailingSlashIsRejected() {
        val zip = rawArchive(
            versionMadeBy = { 0x0014 },
            externalAttrs = { name -> if (name == "rules.json") 0x10 else 0 },
        )
        expectImportError(zip, "zip invalido", "directorio", "rules.json")
    }

    @Test
    fun localHeaderNameCrcAndSizesMustMatchCentralDirectory() {
        val base = rawRulesFirstArchive()

        val nameMismatch = base.copyOf()
        nameMismatch[34] = 'X'.code.toByte()
        expectImportError(nameMismatch, "zip invalido", "cabecera local", "rules.json")

        val badCrc = base.copyOf()
        putLe32(badCrc, 14, 0x12345678)
        expectImportError(badCrc, "zip invalido", "cabecera local", "rules.json")

        for (sizeOffset in listOf(18, 22)) {
            val badSize = base.copyOf()
            val current = readLe32(badSize, sizeOffset)
            putLe32(badSize, sizeOffset, (current + 1L).toInt())
            expectImportError(badSize, "zip invalido", "cabecera local", "rules.json")
        }
    }

    @Test
    fun corruptLocalHeaderSignatureAndOutOfRangeOffsetAreRejected() {
        val base = rawRulesFirstArchive()

        val badSignature = base.copyOf()
        putLe32(badSignature, 0, 0x04034b51)
        expectImportError(badSignature, "zip invalido", "cabecera local", "rules.json")

        val eocd = eocdOffset(base)
        val centralOffset = readLe32(base, eocd + 16).toInt()
        val outsideOffset = base.copyOf()
        putLe32(outsideOffset, centralOffset + 42, centralOffset - 10)
        expectImportError(outsideOffset, "zip invalido", "cabecera local", "rules.json")
    }

    @Test
    fun dataDescriptorFlagMustAgreeBetweenLocalAndCentralHeaders() {
        val base = rawRulesFirstArchive()
        val flagOnlyLocal = base.copyOf()
        putLe16(flagOnlyLocal, 6, 0x0008)
        expectImportError(flagOnlyLocal, "zip invalido", "cabecera local", "rules.json")
    }

    @Test
    fun zip64AndMultiDiskMarkersAreRejected() {
        val base = archive()
        val eocd = eocdOffset(base)

        val entriesSentinel = base.copyOf()
        putLe16(entriesSentinel, eocd + 8, 0xFFFF)
        putLe16(entriesSentinel, eocd + 10, 0xFFFF)
        expectImportError(entriesSentinel, "zip invalido", "ZIP64")

        val sizeSentinel = base.copyOf()
        putLe32(sizeSentinel, eocd + 12, 0xFFFFFFFF.toInt())
        expectImportError(sizeSentinel, "zip invalido", "ZIP64")

        val offsetSentinel = base.copyOf()
        putLe32(offsetSentinel, eocd + 16, 0xFFFFFFFF.toInt())
        expectImportError(offsetSentinel, "zip invalido", "ZIP64")

        val multiDisk = base.copyOf()
        putLe16(multiDisk, eocd + 4, 1)
        expectImportError(multiDisk, "zip invalido", "multi-disco")
    }

    @Test
    fun corruptCentralDirectoryIsRejected() {
        val base = archive()
        val eocd = eocdOffset(base)
        val centralOffset = readLe32(base, eocd + 16).toInt()

        val badSignature = base.copyOf()
        putLe32(badSignature, centralOffset, 0x02014b51)
        expectImportError(badSignature, "zip invalido", "directorio central")

        val wrongOffset = base.copyOf()
        putLe32(wrongOffset, eocd + 16, centralOffset - 1)
        expectImportError(wrongOffset, "zip invalido", "directorio central")

        val wrongSize = base.copyOf()
        val centralSize = readLe32(base, eocd + 12).toInt()
        putLe32(wrongSize, eocd + 12, centralSize - 1)
        expectImportError(wrongSize, "zip invalido", "directorio central")
    }

    @Test
    fun extraAndDuplicateCentralDirectoryEntriesAreRejected() {
        val files = payloads()
        val manifest = manifestJson(files = files)
        val baseItems = listOf(
            ZipItem("manifest.json", manifest.toByteArray()),
            ZipItem("rules.json", files.getValue("rules.json")),
            ZipItem("lexicon.txt", files.getValue("lexicon.txt")),
            ZipItem("ngrams.txt", files.getValue("ngrams.txt")),
        )
        expectImportError(
            rawStoredZipBytes(baseItems + ZipItem("extra.txt", "x".toByteArray())),
            "zip invalido",
            "entrada no permitida",
            "extra.txt",
        )
        expectImportError(
            rawStoredZipBytes(baseItems + ZipItem("rules.json", files.getValue("rules.json"))),
            "zip invalido",
            "entrada duplicada",
            "rules.json",
        )
    }

    @Test
    fun unknownHashOrSizeIsRejectedBeforeInstall() {
        val zip = archive()
        val wrongHash = entryFor(zip, sha256 = "0".repeat(64))
        val hashError = assertThrows(PackImportException::class.java) {
            newImporter(wrongHash).importFromStream(ByteArrayInputStream(zip))
        }
        assertTrue(hashError.message.orEmpty().contains("hash desconocido"))
        assertFalse(packDir().exists())
        assertNoTemporaries()

        val wrongSize = entryFor(zip, size = zip.size.toLong() + 1L)
        val sizeError = assertThrows(PackImportException::class.java) {
            newImporter(wrongSize).importFromStream(ByteArrayInputStream(zip))
        }
        assertTrue(sizeError.message.orEmpty().contains("hash desconocido"))
        assertFalse(packDir().exists())
        assertNoTemporaries()
    }

    @Test
    fun truncatedAndCorruptedArchivesAreRejected() {
        val valid = archive()
        val truncated = valid.copyOf(valid.size - 18)
        expectImportError(truncated, "zip", "corrupto")

        val storedPayload = "RULES-STORED-PAYLOAD-MARKER-0123456789".toByteArray()
        val files = linkedMapOf(
            "rules.json" to storedPayload,
            "lexicon.txt" to "hola\t10\n".toByteArray(),
            "ngrams.txt" to "son\thola\tmuy\t1\n".toByteArray(),
        )
        val manifest = manifestJson(files = files)
        val storedZip = archive(
            files = files,
            manifest = manifest,
            payloadItems = listOf(
                ZipItem("rules.json", storedPayload, method = ZipOutputStream.STORED),
                ZipItem("lexicon.txt", files.getValue("lexicon.txt")),
                ZipItem("ngrams.txt", files.getValue("ngrams.txt")),
            ),
        )
        val index = indexOf(storedZip, "RULES-STORED-PAYLOAD-MARKER".toByteArray())
        assertTrue("no se encontro el payload almacenado en el zip", index >= 0)
        val corrupt = storedZip.copyOf()
        corrupt[index] = (corrupt[index].toInt() xor 0x01).toByte()
        val corruptError = expectImportError(corrupt, "zip", "corrupto")
        assertFalse(corruptError.isBlank())
    }

    @Test
    fun invalidManifestMetadataAndCatalogMismatchAreRejected() {
        val invalidManifests = listOf(
            "{not-json",
            manifestJson(schemaVersion = 2),
            manifestJson(version = "9.9.9"),
            manifestJson(id = "en"),
            manifestJson(layout = "other_layout"),
            manifestJson(files = linkedMapOf("rules.json" to "{}\n".toByteArray())),
        )
        for (manifest in invalidManifests) {
            val files = payloads()
            val zip = archive(files = files, manifest = manifest)
            expectImportError(zip, "manifiesto invalido")
        }
    }

    @Test
    fun manifestPayloadHashOrSizeMismatchIsRejectedWithoutReplacingPreviousPack() {
        val oldFiles = payloads("0.1.0")
        val oldManifest = manifestJson(files = oldFiles)
        val oldZip = archive(files = oldFiles, manifest = oldManifest)
        val oldEntry = entryFor(oldZip)
        assertNotNull(newImporter(oldEntry, suffix = "old").importFromStream(ByteArrayInputStream(oldZip)))

        val originalRules = oldFiles.getValue("rules.json")
        val tamperedRules = originalRules.copyOf()
        tamperedRules[0] = (tamperedRules[0].toInt() xor 0x20).toByte()
        val tamperedFiles = linkedMapOf(
            "rules.json" to tamperedRules,
            "lexicon.txt" to oldFiles.getValue("lexicon.txt"),
            "ngrams.txt" to oldFiles.getValue("ngrams.txt"),
        )
        val tamperedManifest = manifestJson(files = oldFiles)
        val tamperedZip = archive(files = tamperedFiles, manifest = tamperedManifest)
        val tamperedEntry = entryFor(tamperedZip)
        val error = assertThrows(PackImportException::class.java) {
            newImporter(tamperedEntry, suffix = "tamper").importFromStream(ByteArrayInputStream(tamperedZip))
        }
        assertTrue(error.message.orEmpty().contains("manifiesto invalido"))
        assertTrue(error.message.orEmpty().contains("sha256"))

        assertArrayEquals(originalRules, File(packDir(), "rules.json").readBytes())
        assertArrayEquals(oldManifest.toByteArray(), File(packDir(), "manifest.json").readBytes())
        assertEquals("0.1.0", PackStore.state(temp.root, oldEntry).installedVersion)
        assertNoTemporaries()
    }

    @Test
    fun extraEntriesAndDirectoriesAreRejected() {
        val extra = archive(extraItems = listOf(ZipItem("extra.txt", "x".toByteArray())))
        expectImportError(extra, "zip invalido", "entrada no permitida")

        val trailingDirectory = archive(extraItems = listOf(ZipItem("sub/", ByteArray(0))))
        expectImportError(trailingDirectory, "zip invalido", "directorio no permitido")

        val missingEntry = zipBytes(
            listOf(
                ZipItem("manifest.json", manifestJson().toByteArray()),
                ZipItem("rules.json", payloads().getValue("rules.json")),
                ZipItem("lexicon.txt", payloads().getValue("lexicon.txt")),
            )
        )
        expectImportError(missingEntry, "zip corrupto o truncado", "faltan")
    }

    @Test
    fun unsafeNamesAndDuplicatesAreRejected() {
        val unsafeNames = listOf(
            "../evil.txt",
            "/absolute.txt",
            "nested/file.txt",
            "nested\\file.txt",
            "odd..name.txt",
        )
        for (name in unsafeNames) {
            val zip = archive(extraItems = listOf(ZipItem(name, "x".toByteArray())))
            expectImportError(zip, "zip invalido", "ruta no permitida")
        }

        val files = payloads()
        val duplicate = rawStoredZipBytes(
            listOf(
                ZipItem("manifest.json", manifestJson(files = files).toByteArray()),
                ZipItem("rules.json", files.getValue("rules.json")),
                ZipItem("lexicon.txt", files.getValue("lexicon.txt")),
                ZipItem("ngrams.txt", files.getValue("ngrams.txt")),
                ZipItem("rules.json", files.getValue("rules.json")),
            )
        )
        expectImportError(duplicate, "zip invalido", "entrada duplicada")
    }

    @Test
    fun manifestSizeCapIsEnforced() {
        val files = payloads()
        val hugeManifest = manifestJson(files = files).toByteArray() +
            ByteArray((PackImporter.MAX_MANIFEST_BYTES + 1L).toInt()) { ' '.code.toByte() }
        val zip = archive(
            files = files,
            manifest = hugeManifest.toString(Charsets.UTF_8),
            manifestItem = ZipItem("manifest.json", hugeManifest),
        )
        expectImportError(zip, "tamano excesivo", "manifest.json")
    }

    @Test
    fun payloadSizeCapIsEnforced() {
        val hugeRules = ByteArray((PackImporter.MAX_FILE_BYTES + 1L).toInt()) { 'a'.code.toByte() }
        val files = linkedMapOf(
            "rules.json" to hugeRules,
            "lexicon.txt" to "hola\t10\n".toByteArray(),
            "ngrams.txt" to "son\thola\tmuy\t1\n".toByteArray(),
        )
        val zip = archive(files = files)
        expectImportError(zip, "tamano excesivo", "rules.json")
    }

    @Test
    fun totalExtractedSizeCapIsEnforced() {
        val each = ByteArray(1536 * 1024) { 'b'.code.toByte() }
        val files = linkedMapOf(
            "rules.json" to each,
            "lexicon.txt" to each.copyOf(),
            "ngrams.txt" to each.copyOf(),
        )
        val zip = archive(files = files)
        expectImportError(zip, "tamano excesivo", "contenido del zip")
    }

    @Test
    fun uploadSizeCapIsEnforced() {
        var produced = 0L
        val zeros = ByteArray(8192)
        val endless = object : InputStream() {
            override fun read(): Int = 0

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (length <= 0) return 0
                val chunk = minOf(length, zeros.size)
                System.arraycopy(zeros, 0, buffer, offset, chunk)
                produced += chunk
                return chunk
            }
        }
        val dummy = entryFor(ByteArray(0), sha256 = "0".repeat(64), size = 1L)
        val error = assertThrows(PackImportException::class.java) {
            newImporter(dummy, suffix = "endless").importFromStream(endless)
        }
        assertTrue(error.message.orEmpty().contains("tamano excesivo"))
        assertTrue(error.message.orEmpty().contains(PackImporter.MAX_ZIP_BYTES.toString()))
        assertTrue(produced > PackImporter.MAX_ZIP_BYTES)
        assertFalse(packDir().exists())
        assertNoTemporaries()
    }

    @Test
    fun failedFreshInstallRenameLeavesNoPartialState() {
        val zip = archive()
        val entry = entryFor(zip)
        val importer = newImporter(
            entry,
            suffix = "freshfail",
            rename = { from, to ->
                if (from.name.startsWith(".tmp-") && to.name == "es") false else from.renameTo(to)
            },
        )
        val error = assertThrows(PackImportException::class.java) {
            importer.importFromStream(ByteArrayInputStream(zip))
        }
        assertTrue(error.message.orEmpty().contains("no se pudo instalar"))
        assertFalse(packDir().exists())
        assertNoTemporaries()
    }

    @Test
    fun failedUpdateRestoresPreviousPackAndCleansTemporaries() {
        val oldFiles = payloads("0.1.0")
        val oldZip = archive(files = oldFiles, manifest = manifestJson(files = oldFiles))
        val oldEntry = entryFor(oldZip, version = "0.1.0")
        assertNotNull(newImporter(oldEntry, suffix = "v1").importFromStream(ByteArrayInputStream(oldZip)))
        val oldManifestBytes = File(packDir(), "manifest.json").readBytes()
        val oldRulesBytes = File(packDir(), "rules.json").readBytes()

        val newVersion = "0.2.0"
        val newFiles = payloads(newVersion)
        val newZip = archive(files = newFiles, manifest = manifestJson(version = newVersion, files = newFiles))
        val newEntry = entryFor(newZip, version = newVersion)
        val importer = newImporter(
            newEntry,
            suffix = "rollback",
            rename = { from, to ->
                if (from.name.startsWith(".tmp-") && to.name == "es") false else from.renameTo(to)
            },
        )
        val error = assertThrows(PackImportException::class.java) {
            importer.importFromStream(ByteArrayInputStream(newZip))
        }
        assertTrue(error.message.orEmpty().contains("no se pudo instalar"))

        assertArrayEquals(oldManifestBytes, File(packDir(), "manifest.json").readBytes())
        assertArrayEquals(oldRulesBytes, File(packDir(), "rules.json").readBytes())
        val state = PackStore.state(temp.root, newEntry)
        assertEquals(PackInstallStatus.UPDATE_AVAILABLE, state.status)
        assertEquals("0.1.0", state.installedVersion)
        // The previous pack lives at the target path again; no staging/backup directory may remain.
        assertNoTemporaries()
        assertFalse(File(temp.root, "teclado_blood/lang/.bak-es-rollback").exists())
    }

    @Test
    fun reimportReplacesPackAndUpdatesSignature() {
        val oldFiles = payloads("0.1.0")
        val oldZip = archive(files = oldFiles, manifest = manifestJson(files = oldFiles))
        val oldEntry = entryFor(oldZip, version = "0.1.0")
        val first = newImporter(oldEntry, suffix = "first")
        first.importFromStream(ByteArrayInputStream(oldZip))
        val oldInstalled = PackStore.installedPack(temp.root, oldEntry)
        assertNotNull(oldInstalled)
        val oldSignature = oldInstalled!!.signature
        assertEquals("es", oldSignature.id)
        assertEquals("0.1.0", oldSignature.version)
        assertEquals(File(packDir(), "manifest.json").length(), oldSignature.manifestSize)
        assertEquals(File(packDir(), "manifest.json").lastModified(), oldSignature.manifestModifiedMs)

        val newVersion = "0.2.0"
        val newFiles = payloads(newVersion)
        val newZip = archive(files = newFiles, manifest = manifestJson(version = newVersion, files = newFiles))
        val newEntry = entryFor(newZip, version = newVersion)
        val second = newImporter(newEntry, suffix = "second")
        second.importFromStream(ByteArrayInputStream(newZip))

        assertEquals(newVersion, PackStore.state(temp.root, newEntry).installedVersion)
        assertArrayEquals(
            newFiles.getValue("rules.json"),
            File(packDir(), "rules.json").readBytes(),
        )
        val newInstalled = PackStore.installedPack(temp.root, newEntry)
        assertNotNull(newInstalled)
        assertNotEquals(oldSignature, newInstalled!!.signature)
        assertNoTemporaries()
    }

    @Test
    fun signatureChangesWhenManifestMtimeChanges() {
        val zip = archive()
        val entry = entryFor(zip)
        newImporter(entry, suffix = "sig").importFromStream(ByteArrayInputStream(zip))
        val manifestFile = File(packDir(), "manifest.json")
        val before = PackStore.installedPack(temp.root, entry)!!.signature
        val oldTime = manifestFile.lastModified()
        assertTrue(manifestFile.setLastModified(oldTime - 5000L))
        val after = PackStore.installedPack(temp.root, entry)!!.signature
        assertEquals(beforeId(before), beforeId(after))
        assertEquals(before.version, after.version)
        assertEquals(before.manifestSize, after.manifestSize)
        assertNotEquals(before.manifestModifiedMs, after.manifestModifiedMs)

        assertTrue(PackStore.deleteTree(packDir()))
        assertNull(PackStore.installedPack(temp.root, entry))
    }

    private fun beforeId(signature: PackSignature): String = signature.id

    @Test
    fun stateDistinguishesInstalledUpdateAvailableAndNotInstalled() {
        val zip = archive()
        val entry = entryFor(zip)
        assertEquals(PackInstallStatus.NOT_INSTALLED, PackStore.state(temp.root, entry).status)

        val dir = packDir()
        assertTrue(dir.mkdirs())
        File(dir, "manifest.json").writeText("not-json")
        assertEquals(PackInstallStatus.NOT_INSTALLED, PackStore.state(temp.root, entry).status)

        val files = payloads()
        File(dir, "manifest.json").writeText(manifestJson(files = files))
        assertEquals(PackInstallStatus.NOT_INSTALLED, PackStore.state(temp.root, entry).status)
        for ((name, bytes) in files) File(dir, name).writeBytes(bytes)
        assertEquals(PackInstallStatus.INSTALLED, PackStore.state(temp.root, entry).status)

        val newer = entry.copy(version = "0.2.0")
        val updateState = PackStore.state(temp.root, newer)
        assertEquals(PackInstallStatus.UPDATE_AVAILABLE, updateState.status)
        assertEquals("0.1.0", updateState.installedVersion)
        assertNotNull(PackStore.findInstalled(temp.root, catalog(newer)))

        val otherId = entry.copy(id = "en")
        assertEquals(PackInstallStatus.NOT_INSTALLED, PackStore.state(temp.root, otherId).status)
    }

    @Test
    fun deleteInstalledOnlyRemovesCatalogLangDirectoryAndDoesNotFollowSymlink() {
        val zip = archive()
        val entry = entryFor(zip)
        val importer = newImporter(entry, suffix = "del")
        importer.importFromStream(ByteArrayInputStream(zip))

        val lang = File(temp.root, "teclado_blood/lang")
        val sibling = File(lang, "xx")
        assertTrue(sibling.mkdirs())
        File(sibling, "keep.txt").writeText("keep")
        val foreignDir = File(lang, "en")
        assertTrue(foreignDir.mkdirs())
        File(foreignDir, "keep.txt").writeText("foreign")
        val outside = File(temp.root, "outside")
        assertTrue(outside.mkdirs())
        File(outside, "secret.txt").writeText("secret")

        // An id not present in the catalog is never deleted.
        assertFalse(importer.deleteInstalled(entry.copy(id = "en")))
        assertTrue(foreignDir.exists())
        assertFalse(importer.deleteInstalled(entry.copy(id = "../outside")))
        assertTrue(outside.exists())

        assertTrue(importer.deleteInstalled(entry))
        assertFalse(packDir().exists())
        assertFalse(importer.deleteInstalled(entry))

        assertTrue(File(sibling, "keep.txt").isFile)
        assertTrue(File(foreignDir, "keep.txt").isFile)
        assertTrue(File(outside, "secret.txt").isFile)
        assertTrue(lang.isDirectory)

        // A symlink at the catalog target must be removed as a link, not followed outside.
        Files.createSymbolicLink(packDir().toPath(), outside.toPath())
        assertTrue(importer.deleteInstalled(entry))
        assertFalse(Files.exists(packDir().toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue(File(outside, "secret.txt").isFile)
    }

    @Test
    fun embeddedLocalHeaderAndSharedDataStartAreRejectedAsOverlap() {
        val shared = "SHARED-PAYLOAD\n".toByteArray()
        val lexicon = "hola\t10\n".toByteArray()
        val files = linkedMapOf(
            "rules.json" to shared,
            "lexicon.txt" to lexicon,
            "ngrams.txt" to shared,
        )
        val manifest = manifestJson(files = files).toByteArray()
        val innerHeader = rawStoredLocalHeader("ngrams.txt", shared)
        val rulesExtra = extraBlock(0xCAFE, innerHeader)
        val embeddedOffset = 30 + "rules.json".toByteArray(Charsets.UTF_8).size + 4
        val zip = rawStoredZipBytes(
            listOf(
                ZipItem("rules.json", shared, localExtra = rulesExtra),
                ZipItem(
                    "ngrams.txt",
                    shared,
                    writeLocal = false,
                    localOffsetOverride = embeddedOffset,
                ),
                ZipItem("manifest.json", manifest),
                ZipItem("lexicon.txt", lexicon),
            )
        )
        expectImportError(zip, "zip invalido", "entradas solapadas")
    }

    @Test
    fun partialDataOverlapIsRejected() {
        val files = payloads()
        val base = rawRulesFirstArchive(files = files)
        val eocd = eocdOffset(base)
        val centralOffset = readLe32(base, eocd + 16).toInt()
        val rulesSize = files.getValue("rules.json").size
        val overlap = base.copyOf()
        putLe32(overlap, 18, rulesSize + 1)
        putLe32(overlap, centralOffset + 20, rulesSize + 1)
        expectImportError(overlap, "zip invalido", "entradas solapadas")
    }

    @Test
    fun dataDescriptorWithAndWithoutSignatureAreAccepted() {
        for (withSignature in listOf(true, false)) {
            File(temp.root, "teclado_blood").deleteRecursively()
            val files = payloads()
            val manifest = manifestJson(files = files)
            val zip = rawArchive(
                files = files,
                manifest = manifest,
                flags = 0x0008,
                descriptorSignature = withSignature,
            )
            val entry = entryFor(zip)
            val result = newImporter(entry, suffix = if (withSignature) "sig" else "nosig")
                .importFromStream(ByteArrayInputStream(zip))
            assertEquals("es", result.id)
            assertArrayEquals(files.getValue("rules.json"), File(packDir(), "rules.json").readBytes())
            assertArrayEquals(manifest.toByteArray(), File(packDir(), "manifest.json").readBytes())
            assertNoTemporaries()
        }
    }

    @Test
    fun missingOrCorruptDataDescriptorIsRejected() {
        val files = payloads()
        val manifest = manifestJson(files = files)
        val missing = rawArchive(
            files = files,
            manifest = manifest,
            flags = 0x0008,
            writeDescriptor = false,
        )
        expectImportError(missing, "zip invalido", "data descriptor corrupto")

        val signed = rawArchive(files = files, manifest = manifest, flags = 0x0008)
        val descriptor = firstEntryDescriptorOffset(signed)
        val badCrc = signed.copyOf()
        putLe32(badCrc, descriptor + 4, 0x12345678)
        expectImportError(badCrc, "zip invalido", "data descriptor corrupto", "manifest.json")

        val badCompressed = signed.copyOf()
        putLe32(
            badCompressed,
            descriptor + 8,
            (readLe32(signed, descriptor + 8) + 1L).toInt(),
        )
        expectImportError(badCompressed, "zip invalido", "data descriptor corrupto")

        val badUncompressed = signed.copyOf()
        putLe32(
            badUncompressed,
            descriptor + 12,
            (readLe32(signed, descriptor + 12) + 1L).toInt(),
        )
        expectImportError(badUncompressed, "zip invalido", "data descriptor corrupto")

        val unsigned = rawArchive(
            files = files,
            manifest = manifest,
            flags = 0x0008,
            descriptorSignature = false,
        )
        val unsignedDescriptor = firstEntryDescriptorOffset(unsigned)
        val badUnsigned = unsigned.copyOf()
        putLe32(badUnsigned, unsignedDescriptor, 0x12345678)
        expectImportError(badUnsigned, "zip invalido", "data descriptor corrupto")
    }

    @Test
    fun zip64ExtraBlocksAndTruncatedExtrasAreRejected() {
        val zip64 = byteArrayOf(0x01, 0x00, 0x00, 0x00)
        expectImportError(
            rawArchive(localExtra = { name -> if (name == "rules.json") zip64 else ByteArray(0) }),
            "zip invalido",
            "ZIP64",
        )
        expectImportError(
            rawArchive(centralExtra = { name -> if (name == "rules.json") zip64 else ByteArray(0) }),
            "zip invalido",
            "ZIP64",
        )
        val truncated = byteArrayOf(0x99.toByte(), 0x99.toByte(), 0x05, 0x00, 0x01)
        expectImportError(
            rawArchive(localExtra = { name -> if (name == "rules.json") truncated else ByteArray(0) }),
            "zip invalido",
            "extra truncado",
        )
        expectImportError(
            rawArchive(centralExtra = { name -> if (name == "rules.json") truncated else ByteArray(0) }),
            "zip invalido",
            "extra truncado",
        )
    }

    @Test
    fun localFlagsMustMatchCentralDirectory() {
        val base = rawArchive()
        val bit11 = base.copyOf()
        putLe16(bit11, 6, 0x0800)
        expectImportError(bit11, "zip invalido", "cabecera local", "flags")
    }

    @Test
    fun dataEndPastCentralDirectoryAndDuplicateLocalOffsetsAreRejected() {
        val files = payloads()
        val base = rawRulesFirstArchive(files = files)
        val eocd = eocdOffset(base)
        val centralOffset = readLe32(base, eocd + 16).toInt()
        val pastCentral = base.copyOf()
        putLe32(pastCentral, 18, centralOffset)
        putLe32(pastCentral, centralOffset + 20, centralOffset)
        expectImportError(pastCentral, "zip invalido", "fuera de rango", "rules.json")

        val firstCentralSize = 46 + "rules.json".toByteArray(Charsets.UTF_8).size
        val duplicateOffset = base.copyOf()
        putLe32(duplicateOffset, centralOffset + firstCentralSize + 42, 0)
        expectImportError(duplicateOffset, "zip invalido", "entradas solapadas")
    }

    private fun extraBlock(id: Int, payload: ByteArray): ByteArray {
        val out = ByteArray(4 + payload.size)
        putLe16(out, 0, id)
        putLe16(out, 2, payload.size)
        payload.copyInto(out, 4)
        return out
    }

    private fun firstEntryDescriptorOffset(zip: ByteArray): Int {
        val eocd = eocdOffset(zip)
        val centralOffset = readLe32(zip, eocd + 16).toInt()
        val compressedSize = readLe32(zip, centralOffset + 20).toInt()
        val nameLength = readLe16(zip, 26)
        val extraLength = readLe16(zip, 28)
        return 30 + nameLength + extraLength + compressedSize
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty()) return 0
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
