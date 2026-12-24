package primigenum.blood.keyboard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class PackCatalogTest {

    private data class ExpectedPack(
        val id: String,
        val name: String,
        val version: String,
        val layout: String,
        val url: String,
        val size: Long,
        val sha256: String,
        val source: String,
        val zipName: String,
    )

    @Test
    fun realCatalogFilesAreIdenticalAndMatchCoreZips() {
        val coreCatalog = repoFile("teclado_blood_core/catalog.json")
        val appCatalog = repoFile("teclado_blood_app/app/src/main/assets/catalog.json")
        assertArrayEquals(coreCatalog.readBytes(), appCatalog.readBytes())

        val catalog = PackCatalog.parse(coreCatalog.readText(Charsets.UTF_8))
        assertEquals(PackCatalog.SCHEMA_VERSION, catalog.schemaVersion)
        val expected = listOf(
            ExpectedPack(
                id = "es",
                name = "Español",
                version = "0.2.1",
                layout = "qwerty_es",
                url = "https://github.com/primigenum/bloodboard/releases/download/v0.2.1/es-0.2.1.zip",
                size = 252922L,
                sha256 = "2af24ba4ce62ae0274edc86e7dfb4589617a7202f399bf0597a23591c907c849",
                source = "Tatoeba spa_sentences.tsv (CC BY 2.0 FR) + BloodBoard curated lexicon and n-grams",
                zipName = "es-0.2.1.zip",
            ),
            ExpectedPack(
                id = "en",
                name = "Inglés",
                version = "0.1.0",
                layout = "qwerty_en",
                url = "https://github.com/primigenum/bloodboard/releases/download/v0.1.0/en-0.1.0.zip",
                size = 273436L,
                sha256 = "725286ad8c5e495677e8bd31fc8c79a66e3b5ed9f8b6178726c7f4f1de9fe1bb",
                source = "Tatoeba eng_sentences.tsv (CC BY 2.0 FR) + BloodBoard curated lexicon and n-grams",
                zipName = "en-0.1.0.zip",
            ),
            ExpectedPack(
                id = "ru",
                name = "Ruso",
                version = "0.1.0",
                layout = "jcyuken",
                url = "https://github.com/primigenum/bloodboard/releases/download/v0.1.0/ru-0.1.0.zip",
                size = 307024L,
                sha256 = "ba2edc857c2357dc29684c4929e5390a5e0c701a25c58f587ec1526702007746",
                source = "Tatoeba rus_sentences.tsv (CC BY 2.0 FR) + BloodBoard curated lexicon and n-grams",
                zipName = "ru-0.1.0.zip",
            ),
        )
        assertEquals(expected.map { it.id }, catalog.packs.map { it.id })
        for ((entry, want) in catalog.packs.zip(expected)) {
            assertEquals(want.id, entry.id)
            assertEquals(want.name, entry.name)
            assertEquals(want.version, entry.version)
            assertEquals(want.layout, entry.layout)
            assertEquals(want.url, entry.url)
            assertEquals("https://github.com/primigenum/bloodboard", entry.page)
            assertEquals(want.size, entry.size)
            assertEquals(want.sha256, entry.sha256)
            assertEquals("CC-BY-2.0-FR", entry.license)
            assertEquals(want.source, entry.source)
            assertEquals(
                "Tatoeba contributors, CC BY 2.0 FR, https://tatoeba.org; BloodBoard project",
                entry.attribution,
            )

            val zip = repoFile("teclado_blood_core/build/packs/${want.zipName}")
            assertTrue("falta el zip ${want.zipName}", zip.isFile)
            assertEquals(want.size, zip.length())
            assertEquals(want.sha256, sha256Hex(zip.readBytes()))

            ZipFile(zip).use { archive ->
                val names = archive.entries().asSequence().map { it.name }.toSet()
                assertEquals(PackManifestParser.REQUIRED_ZIP_ENTRIES.toSet(), names)
                val manifestBytes = archive.getInputStream(archive.getEntry("manifest.json")).use {
                    it.readBytes()
                }
                val manifest = PackManifestParser.parse(manifestBytes.toString(Charsets.UTF_8))
                assertEquals(entry.id, manifest.id)
                assertEquals(entry.version, manifest.version)
                assertEquals(entry.layout, manifest.layout)
                assertEquals(entry.license, manifest.license)
                assertEquals(entry.source, manifest.source)
                assertEquals(entry.attribution, manifest.attribution)
                assertEquals(
                    PackManifestParser.REQUIRED_PAYLOAD_FILES.toSet(),
                    manifest.files.map { it.path }.toSet(),
                )
                for (file in manifest.files) {
                    val bytes = archive.getInputStream(archive.getEntry(file.path)).use { it.readBytes() }
                    assertEquals(file.path, file.size, bytes.size.toLong())
                    assertEquals(file.path, file.sha256, sha256Hex(bytes))
                }
            }
        }
    }

    @Test
    fun catalogRejectsMalformedJsonMissingFieldsAndDuplicates() {
        val invalid = listOf(
            "",
            "{}",
            """{"schema_version":1}""",
            """{"schema_version":1,"packs":[]}""",
            """{"schema_version":1,"packs":{}}""",
            """{"schema_version":1,"packs":[{"id":"es"}]}""",
            """{"schema_version":1,"schema_version":1,"packs":[]}""",
            """{"schema_version":1,"packs":[]} trailing""",
            """{"schema_version":1,"packs":[],}""",
            """{"schema_version":1.0,"packs":[]}""",
            """{"schema_version":1,"packs":[null]}""",
            "null",
        )
        for (json in invalid) {
            assertThrows(PackCatalogException::class.java) { PackCatalog.parse(json) }
        }
    }

    @Test
    fun catalogRejectsInvalidSchemaEntryFieldsAndDuplicateIds() {
        val invalid = listOf(
            catalogJson(schemaVersion = 2),
            catalogJson(schemaVersion = 0),
            catalogJson(id = "E"),
            catalogJson(id = "e"),
            catalogJson(id = "es_es"),
            catalogJson(id = "es1"),
            catalogJson(name = ""),
            catalogJson(version = " "),
            catalogJson(layout = ""),
            catalogJson(license = ""),
            catalogJson(source = ""),
            catalogJson(attribution = ""),
            catalogJson(size = 0),
            catalogJson(size = -1),
            catalogJson(sha256 = "A".repeat(64)),
            catalogJson(sha256 = "a".repeat(63)),
            catalogJson(sha256 = "g".repeat(64)),
            catalogJson(url = "http://github.com/primigenum/bloodboard"),
            catalogJson(url = "https://"),
            catalogJson(page = "http://github.com/primigenum/bloodboard"),
            catalogJson(page = "https://"),
        )
        for (json in invalid) {
            assertThrows(PackCatalogException::class.java) { PackCatalog.parse(json) }
        }

        val first = catalogJson()
        val pack = first.substringAfter("\"packs\":[").dropLast(2)
        val duplicateIds = """{"schema_version":1,"packs":[$pack,$pack]}"""
        val error = assertThrows(PackCatalogException::class.java) { PackCatalog.parse(duplicateIds) }
        assertTrue(error.message.orEmpty().contains("id duplicado"))
    }

    @Test
    fun schemaVersionComparisonsDoNotTruncate() {
        assertEquals(1, PackCatalog.parse(catalogJson()).schemaVersion)
        assertEquals(1, PackManifestParser.parse(manifestJson()).schemaVersion)
        for (value in listOf("4294967297", "4294967296", "-1")) {
            val badCatalog = catalogJson().replace("\"schema_version\":1", "\"schema_version\":$value")
            assertThrows(PackCatalogException::class.java) { PackCatalog.parse(badCatalog) }
            val badManifest = manifestJson().replace("\"schema_version\":1", "\"schema_version\":$value")
            assertThrows(PackManifestException::class.java) { PackManifestParser.parse(badManifest) }
        }
    }

    @Test
    fun manifestParserAcceptsValidManifestAndEncodesEveryFile() {
        val files = linkedMapOf(
            "rules.json" to "{\"rules\":true}\n".toByteArray(),
            "lexicon.txt" to "hola\t10\n".toByteArray(),
            "ngrams.txt" to "son\thola\tmuy\t1\n".toByteArray(),
        )
        val manifest = PackManifestParser.parse(manifestJson(files = files))
        assertEquals(1, manifest.schemaVersion)
        assertEquals("es", manifest.id)
        assertEquals("0.1.0", manifest.version)
        assertEquals("qwerty_es", manifest.layout)
        assertEquals("CC0-1.0", manifest.license)
        assertEquals(3, manifest.files.size)
        assertEquals(files.keys.toSet(), manifest.files.map { it.path }.toSet())
        for (file in manifest.files) {
            val bytes = files.getValue(file.path)
            assertEquals(bytes.size.toLong(), file.size)
            assertEquals(sha256Hex(bytes), file.sha256)
        }
        assertTrue(PackManifestParser.isSafeFileName("rules.json"))
        assertFalse(PackManifestParser.isSafeFileName("dir/rules.json"))
        assertFalse(PackManifestParser.isSafeFileName("manifest.json"))
    }

    @Test
    fun manifestParserRejectsInvalidMetadataAndUnsafeDuplicateFiles() {
        val validFiles = linkedMapOf(
            "rules.json" to "{}\n".toByteArray(),
            "lexicon.txt" to "hola\t10\n".toByteArray(),
            "ngrams.txt" to "son\thola\tmuy\t1\n".toByteArray(),
        )
        val invalid = listOf(
            "",
            "[]",
            "{}",
            manifestJson(schemaVersion = 2),
            manifestJson(id = ""),
            manifestJson(version = ""),
            manifestJson(layout = " "),
            manifestJson(files = emptyMap()),
            manifestJson(files = linkedMapOf("rules.json" to "{}\n".toByteArray())),
            manifestJson(
                files = linkedMapOf(
                    "rules.json" to "{}\n".toByteArray(),
                    "lexicon.txt" to "hola\t10\n".toByteArray(),
                    "ngrams.txt" to "son\thola\tmuy\t1\n".toByteArray(),
                    "extra.txt" to "x".toByteArray(),
                )
            ),
            manifestJson(
                files = linkedMapOf(
                    "rules.json" to "{}\n".toByteArray(),
                    "lexicon.txt" to "hola\t10\n".toByteArray(),
                    "ngrams.txt" to "son\thola\tmuy\t1\n".toByteArray(),
                    "manifest.json" to "{}".toByteArray(),
                )
            ),
            manifestJson().replace("\"rules.json\"", "\"../rules.json\""),
            manifestJson().replace("\"rules.json\"", "\"dir/rules.json\""),
            manifestJson().replace("\"rules.json\"", "\"dir\\\\rules.json\""),
            manifestJson().replace("\"rules.json\"", "\"/rules.json\""),
            manifestJson().replace("\"rules.json\"", "\"rules..json\""),
        )
        for (json in invalid) {
            assertThrows(PackManifestException::class.java) { PackManifestParser.parse(json) }
        }

        val duplicatePath = manifestJson().replace(
            "\"path\":\"rules.json\"",
            "\"path\":\"lexicon.txt\"",
        )
        val duplicateError = assertThrows(PackManifestException::class.java) {
            PackManifestParser.parse(duplicatePath)
        }
        assertTrue(duplicateError.message.orEmpty().contains("duplicado"))

        val duplicateKey = manifestJson().replaceFirst(
            "\"id\":\"es\"",
            "\"id\":\"es\",\"id\":\"es\"",
        )
        assertThrows(PackManifestException::class.java) {
            PackManifestParser.parse(duplicateKey)
        }

        val badHash = manifestJson().replaceFirst(
            Regex("\"sha256\":\"[0-9a-f]{64}\""),
            "\"sha256\":\"ZZ\"",
        )
        assertThrows(PackManifestException::class.java) {
            PackManifestParser.parse(badHash)
        }
        val zeroSize = manifestJson().replaceFirst(
            Regex("\"size\":[0-9]+"),
            "\"size\":0",
        )
        assertThrows(PackManifestException::class.java) {
            PackManifestParser.parse(zeroSize)
        }
        assertNotNull(PackManifestParser.parse(manifestJson(files = validFiles)))
    }

    @Test
    fun repoPathsResolveToExistingFiles() {
        val root: File = repoRoot()
        assertTrue(root.isDirectory)
        assertTrue(File(root, "teclado_blood_core/PACK_FORMAT.md").isFile)
        assertTrue(File(root, "teclado_blood_core/packs/es/manifest.json").isFile)
        assertTrue(File(root, "teclado_blood_core/packs/en/manifest.json").isFile)
        assertTrue(File(root, "teclado_blood_core/packs/ru/manifest.json").isFile)
    }
}
