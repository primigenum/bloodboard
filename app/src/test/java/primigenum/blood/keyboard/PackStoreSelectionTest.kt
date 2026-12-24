package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PackStoreSelectionTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun realCatalog(): Catalog = PackCatalog.parse(
        repoFile("teclado_blood_core/catalog.json").readText(Charsets.UTF_8)
    )

    private fun payloads(): LinkedHashMap<String, ByteArray> = linkedMapOf(
        "rules.json" to "{\"word_chars\":\"ab\"}\n".toByteArray(),
        "lexicon.txt" to "hola\t10\n".toByteArray(),
        "ngrams.txt" to "hola\tmundo\t1\n".toByteArray(),
    )

    private fun install(id: String, layout: String, version: String = "0.1.0") {
        val dir = PackStore.packDir(temp.root, id)
        assertTrue(dir.mkdirs())
        val files = payloads()
        for ((name, bytes) in files) File(dir, name).writeBytes(bytes)
        File(dir, "manifest.json").writeText(
            manifestJson(id = id, version = version, layout = layout, files = files),
        )
    }

    @Test
    fun findInstalledPrefersActiveThenDefaultSpanishThenFirstInstalled() {
        val catalog = realCatalog()
        assertNull(PackStore.findInstalled(temp.root, catalog, "es"))

        install("en", "qwerty_en")
        install("ru", "jcyuken")
        assertEquals("en", PackStore.findInstalled(temp.root, catalog, null)?.id)
        assertEquals("en", PackStore.findInstalled(temp.root, catalog, "es")?.id)
        assertEquals("en", PackStore.findInstalled(temp.root, catalog, "de")?.id)
        assertEquals("en", PackStore.findInstalled(temp.root, catalog, "en")?.id)
        assertEquals("ru", PackStore.findInstalled(temp.root, catalog, "ru")?.id)

        install("es", "qwerty_es", "0.2.1")
        assertEquals("es", PackStore.findInstalled(temp.root, catalog, null)?.id)
        assertEquals("es", PackStore.findInstalled(temp.root, catalog, "es")?.id)
        assertEquals("es", PackStore.findInstalled(temp.root, catalog, "fr")?.id)
        assertEquals("en", PackStore.findInstalled(temp.root, catalog, "en")?.id)
        assertEquals("ru", PackStore.findInstalled(temp.root, catalog, "ru")?.id)
    }

    @Test
    fun findInstalledFallsBackWhenActivePackDirectoryIsRemoved() {
        val catalog = realCatalog()
        install("es", "qwerty_es", "0.2.1")
        install("en", "qwerty_en")
        assertEquals("en", PackStore.findInstalled(temp.root, catalog, "en")?.id)
        assertTrue(PackStore.deleteTree(PackStore.packDir(temp.root, "en")))
        assertEquals("es", PackStore.findInstalled(temp.root, catalog, "en")?.id)
        assertTrue(PackStore.deleteTree(PackStore.packDir(temp.root, "es")))
        assertNull(PackStore.findInstalled(temp.root, catalog, "en"))
    }

    @Test
    fun nextActiveIdCyclesInstalledPacksInCatalogOrder() {
        val catalog = realCatalog()
        assertNull(PackStore.nextActiveId(temp.root, catalog, "es"))

        install("es", "qwerty_es", "0.2.1")
        assertEquals("es", PackStore.nextActiveId(temp.root, catalog, "es"))
        assertEquals("es", PackStore.nextActiveId(temp.root, catalog, null))
        assertEquals("es", PackStore.nextActiveId(temp.root, catalog, "en"))

        install("en", "qwerty_en")
        install("ru", "jcyuken")
        assertEquals("en", PackStore.nextActiveId(temp.root, catalog, "es"))
        assertEquals("ru", PackStore.nextActiveId(temp.root, catalog, "en"))
        assertEquals("es", PackStore.nextActiveId(temp.root, catalog, "ru"))
        assertEquals("es", PackStore.nextActiveId(temp.root, catalog, null))
        assertEquals("es", PackStore.nextActiveId(temp.root, catalog, "de"))

        assertTrue(PackStore.deleteTree(PackStore.packDir(temp.root, "en")))
        assertEquals("ru", PackStore.nextActiveId(temp.root, catalog, "es"))
        assertEquals("es", PackStore.nextActiveId(temp.root, catalog, "ru"))
        assertEquals("es", PackStore.nextActiveId(temp.root, catalog, "en"))
    }

    @Test
    fun installedPacksPreservesCatalogOrderAndSkipsBrokenOrMismatchedDirs() {
        val catalog = realCatalog()
        install("ru", "jcyuken")
        val broken = PackStore.packDir(temp.root, "es")
        assertTrue(broken.mkdirs())
        File(broken, "manifest.json").writeText("not-json")
        install("en", "qwerty_en")
        assertEquals(listOf("en", "ru"), PackStore.installedPacks(temp.root, catalog).map { it.id })
        val en = PackStore.installedPack(temp.root, catalog.packs.first { it.id == "en" })
        assertNotNull(en)
        assertEquals("qwerty_en", en?.layout)

        val ruDir = PackStore.packDir(temp.root, "ru")
        val files = payloads()
        File(ruDir, "manifest.json").writeText(
            manifestJson(id = "ru", version = "0.1.0", layout = "qwerty_es", files = files),
        )
        assertEquals(listOf("en"), PackStore.installedPacks(temp.root, catalog).map { it.id })
    }
}
