package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class InstalledKnownWordsTest {

    private fun pairJson(pairs: List<Pair<String, String>>): String =
        pairs.joinToString(",") { (from, to) -> "{\"from\":\"$from\",\"to\":\"$to\"}" }

    private fun rulesJson(
        wordChars: String,
        fold: List<Pair<String, String>>,
        upper: List<Pair<String, String>>,
        acceptCapitalized: Boolean = true,
        acceptUppercase: Boolean = true,
        pluralRules: List<Pair<String, String>> = emptyList(),
        prefixFold: List<Pair<String, String>>? = null,
        schemaVersion: Int = 1,
        accentEditCost: Long = 1L,
        maxSuggestions: Long = 10L,
        maxEditsCap: Long = 4L,
    ): String {
        val prefixPart = if (prefixFold != null) {
            ",\"prefix_fold\":[${pairJson(prefixFold)}]"
        } else {
            ""
        }
        return "{\"schema_version\":$schemaVersion,\"word_chars\":\"$wordChars\"," +
            "\"fold\":[${pairJson(fold)}]$prefixPart,\"upper\":[${pairJson(upper)}]," +
            "\"accept_capitalized\":$acceptCapitalized,\"accept_uppercase\":$acceptUppercase," +
            "\"accent_edit_cost\":$accentEditCost,\"max_suggestions\":$maxSuggestions," +
            "\"max_edits_cap\":$maxEditsCap,\"plural_rules\":[${pairJson(pluralRules)}]}"
    }

    private fun latinFold(extra: List<Pair<String, String>> = emptyList()): List<Pair<String, String>> {
        val pairs = ArrayList<Pair<String, String>>()
        for (c in 'a'..'z') pairs.add(c.uppercaseChar().toString() to c.toString())
        pairs.addAll(extra)
        return pairs
    }

    private fun latinUpper(extra: List<Pair<String, String>> = emptyList()): List<Pair<String, String>> {
        val pairs = ArrayList<Pair<String, String>>()
        for (c in 'a'..'z') pairs.add(c.toString() to c.uppercaseChar().toString())
        pairs.addAll(extra)
        return pairs
    }

    private fun esRules(
        acceptCapitalized: Boolean = true,
        acceptUppercase: Boolean = true,
    ): String = rulesJson(
        wordChars = "abcdefghijklmnñopqrstuvwxyzáéíóúü",
        fold = latinFold(
            listOf(
                "á" to "a", "é" to "e", "í" to "i", "ó" to "o", "ú" to "u", "ü" to "u",
                "Á" to "a", "É" to "e", "Í" to "i", "Ó" to "o", "Ú" to "u", "Ü" to "u",
                "Ñ" to "ñ",
            ),
        ),
        upper = latinUpper(
            listOf(
                "ñ" to "Ñ", "á" to "Á", "é" to "É", "í" to "Í", "ó" to "Ó", "ú" to "Ú",
                "ü" to "Ü",
            ),
        ),
        acceptCapitalized = acceptCapitalized,
        acceptUppercase = acceptUppercase,
        pluralRules = listOf("ces" to "z", "es" to "", "s" to ""),
        prefixFold = listOf("ñ" to "n"),
    )

    private fun enRules(
        acceptCapitalized: Boolean = true,
        acceptUppercase: Boolean = true,
    ): String = rulesJson(
        wordChars = "abcdefghijklmnopqrstuvwxyz'",
        fold = latinFold(listOf("’" to "'")),
        upper = latinUpper(),
        acceptCapitalized = acceptCapitalized,
        acceptUppercase = acceptUppercase,
        pluralRules = listOf("ies" to "y", "es" to "", "s" to ""),
    )

    private fun ruRules(): String {
        val lower = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
        val upper = "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ"
        return rulesJson(
            wordChars = lower,
            fold = upper.zip(lower).map { (u, l) -> u.toString() to l.toString() },
            upper = lower.zip(upper).map { (l, u) -> l.toString() to u.toString() },
        )
    }

    private val esLexicon =
        "# comentario\n\nhola\t10\ncafé\t20\ncasa\t30\ncasas\t25\nluz\t40\nluces\t15\nperro\t50\nperros\t45\n"

    private val enLexicon = "deploy\t100\ndon't\t90\ni'm\t80\nparty\t70\ncafe\t50\n"

    private val ruLexicon = "привет\t10\nвсё\t20\n"

    private fun source(rules: String, lexicon: String) = PackSource(rules, lexicon)

    private fun esOnly(): InstalledKnownWords = InstalledKnownWords.fromPackSources(listOf(source(esRules(), esLexicon)))

    @Test
    fun esExactCapitalizedAndUppercaseAreKnown() {
        val index = esOnly()
        assertTrue(index.isKnown("hola"))
        assertTrue(index.isKnown("Hola"))
        assertTrue(index.isKnown("HOLA"))
        assertTrue(index.isKnown("café"))
        assertTrue(index.isKnown("Café"))
        assertTrue(index.isKnown("CAFÉ"))
        assertFalse(index.isKnown("cafe"))
        assertFalse(index.isKnown("hOLa"))
        assertFalse(index.isKnown("") )
        assertFalse(index.isKnown("hola "))
    }

    @Test
    fun esPluralRulesAcceptStemsButNotUnknownForms() {
        val index = esOnly()
        assertTrue(index.isKnown("casa"))
        assertTrue(index.isKnown("casas"))
        assertTrue(index.isKnown("luz"))
        assertTrue(index.isKnown("luces"))
        assertTrue(index.isKnown("perro"))
        assertTrue(index.isKnown("perros"))
        assertFalse(index.isKnown("perrros"))
        assertFalse(index.isKnown("lucez"))
        assertFalse(index.isKnown("zzqqx"))
    }

    @Test
    fun capitalizedAndUppercaseCanBeDisabledPerPack() {
        val noCapitalized = InstalledKnownWords.fromPackSources(
            listOf(source(esRules(acceptCapitalized = false), esLexicon)),
        )
        assertTrue(noCapitalized.isKnown("hola"))
        assertFalse(noCapitalized.isKnown("Hola"))
        assertTrue(noCapitalized.isKnown("HOLA"))

        val noUppercase = InstalledKnownWords.fromPackSources(
            listOf(source(esRules(acceptUppercase = false), esLexicon)),
        )
        assertTrue(noUppercase.isKnown("hola"))
        assertTrue(noUppercase.isKnown("Hola"))
        assertFalse(noUppercase.isKnown("HOLA"))
    }

    @Test
    fun englishHandlesApostrophesAndPluralYRule() {
        val index = InstalledKnownWords.fromPackSources(listOf(source(enRules(), enLexicon)))
        assertTrue(index.isKnown("deploy"))
        assertTrue(index.isKnown("Deploy"))
        assertTrue(index.isKnown("DEPLOY"))
        assertTrue(index.isKnown("don't"))
        assertTrue(index.isKnown("Don't"))
        assertTrue(index.isKnown("DON'T"))
        assertTrue(index.isKnown("I'm"))
        assertTrue(index.isKnown("i'm"))
        assertFalse(index.isKnown("don’t"))
        assertTrue(index.isKnown("party"))
        assertTrue(index.isKnown("parties"))
        assertFalse(index.isKnown("partyz"))
    }

    @Test
    fun russianPackFoldsCyrillicCaseWithoutPluralRules() {
        val index = InstalledKnownWords.fromPackSources(
            listOf(source(ruRules(), ruLexicon), source(esRules(), esLexicon)),
        )
        assertTrue(index.isKnown("привет"))
        assertTrue(index.isKnown("Привет"))
        assertTrue(index.isKnown("ПРИВЕТ"))
        assertTrue(index.isKnown("всё"))
        assertTrue(index.isKnown("Всё"))
        assertTrue(index.isKnown("ВСЁ"))
        assertFalse(index.isKnown("все"))
        assertFalse(index.isKnown("приветы"))
    }

    @Test
    fun hyphenIsAWordCharOnlyBetweenWordScalars() {
        val rules = enRules()
        val valid = InstalledKnownWords.fromPackSources(
            listOf(source(rules, "deep-research\t10\nwell-known\t5\n")),
        )
        assertTrue(valid.isKnown("deep-research"))
        assertTrue(valid.isKnown("DEEP-RESEARCH"))
        assertTrue(valid.isKnown("Deep-research"))
        assertTrue(valid.isKnown("well-known"))
        assertFalse(valid.isKnown("deep-"))
        assertFalse(valid.isKnown("-research"))

        val invalidTokens = listOf(
            "-deep",
            "deep-",
            "deep--research",
            "deep research",
            "deep_research",
            "deep\t10\textra",
        )
        for (token in invalidTokens) {
            val index = InstalledKnownWords.fromPackSources(
                listOf(source(rules, "hola\t10\n$token\n")),
            )
            assertFalse("token must reject the pack: $token", index.isKnown("hola"))
            assertFalse(index.isKnown("deep-research"))
        }
    }

    @Test
    fun commentsBlankLinesAndTrimmedFieldsAreAccepted() {
        val index = InstalledKnownWords.fromPackSources(
            listOf(source(esRules(), "  # ignorar\n\n  hola \t 10 \n\t\n")),
        )
        assertTrue(index.isKnown("hola"))
        assertTrue(index.isKnown("Hola"))
        assertFalse(index.isKnown("hola2"))
    }

    @Test
    fun duplicateFoldedSurfacesStayKnownInBothSpellings() {
        val index = InstalledKnownWords.fromPackSources(
            listOf(source(esRules(), "café\t10\ncafe\t20\n")),
        )
        assertTrue(index.isKnown("café"))
        assertTrue(index.isKnown("cafe"))
        assertTrue(index.isKnown("Café"))
        assertTrue(index.isKnown("Cafe"))
        assertTrue(index.isKnown("CAFÉ"))
        assertTrue(index.isKnown("CAFE"))
    }

    @Test
    fun eachInstalledPackIsConsultedIndependently() {
        val es = esOnly()
        assertFalse(es.isKnown("deploy"))
        assertFalse(es.isKnown("Deploy"))
        assertFalse(es.isKnown("DEPLOY"))

        val en = InstalledKnownWords.fromPackSources(listOf(source(enRules(), enLexicon)))
        assertFalse(en.isKnown("hola"))

        val all = InstalledKnownWords.fromPackSources(
            listOf(
                source(esRules(), esLexicon),
                source(enRules(), enLexicon),
                source(ruRules(), ruLexicon),
            ),
        )
        assertTrue(all.isKnown("hola"))
        assertTrue(all.isKnown("Café"))
        assertTrue(all.isKnown("deploy"))
        assertTrue(all.isKnown("Deploy"))
        assertTrue(all.isKnown("DEPLOY"))
        assertTrue(all.isKnown("I'm"))
        assertTrue(all.isKnown("cafe"))
        assertTrue(all.isKnown("привет"))
        assertTrue(all.isKnown("Всё"))
        assertFalse(all.isKnown("zzqqx"))
        assertFalse(all.isKnown("perrros"))
        assertFalse(all.isKnown("don’t"))
    }

    @Test
    fun corruptPackIsSkippedWithoutHidingValidPacks() {
        val cases = listOf(
            "no json",
            rulesJson("abc", latinFold(), latinUpper(), schemaVersion = 2),
            rulesJson("", latinFold(), latinUpper()),
            rulesJson("ab=c", latinFold(), latinUpper()),
            rulesJson("abc", emptyList(), latinUpper()),
            rulesJson("abc", listOf("AB" to "a"), latinUpper()),
            rulesJson("abc", listOf("A" to ""), latinUpper()),
            rulesJson("abc", latinFold(), emptyList()),
            rulesJson("abc", latinFold(), listOf("a" to "=")),
            rulesJson("abc", latinFold(), listOf("a" to "AB")),
            rulesJson("abc", latinFold(), latinUpper(), pluralRules = listOf("" to "")),
            rulesJson("abc", latinFold(), latinUpper(), accentEditCost = 0L),
            rulesJson("abc", latinFold(), latinUpper(), maxSuggestions = 0L),
            rulesJson("abc", latinFold(), latinUpper(), maxSuggestions = 65L),
            rulesJson("abc", latinFold(), latinUpper(), maxEditsCap = 0L),
            rulesJson("abc", latinFold(), latinUpper(), maxEditsCap = 9L),
            rulesJson("abc", latinFold(), latinUpper(), prefixFold = listOf("ab" to "a")),
        )
        for (badRules in cases) {
            val index = InstalledKnownWords.fromPackSources(
                listOf(source(badRules, "hola\t10\n"), source(esRules(), esLexicon)),
            )
            assertTrue(index.isKnown("hola"))
            assertTrue(index.isKnown("casa"))

            val alone = InstalledKnownWords.fromPackSources(listOf(source(badRules, "hola\t10\n")))
            assertFalse(alone.isKnown("hola"))
        }

        val badLexicons = listOf(
            "hola\n",
            "hola\t",
            "hola\tabc\n",
            "hola\t-1\n",
            "hola\t1000000000000001\n",
            "",
            "# solo comentario\n\n",
            "hola\t10\rmalformed\n",
        )
        for (badLexicon in badLexicons) {
            val index = InstalledKnownWords.fromPackSources(
                listOf(source(esRules(), badLexicon), source(enRules(), enLexicon)),
            )
            assertTrue(index.isKnown("deploy"))
            assertFalse(index.isKnown("hola"))

            val alone = InstalledKnownWords.fromPackSources(listOf(source(esRules(), badLexicon)))
            assertFalse(alone.isKnown("hola"))
        }
    }

    @Test
    fun emptySourcesReturnEmptyIndex() {
        assertFalse(InstalledKnownWords.EMPTY.isKnown("hola"))
        assertFalse(InstalledKnownWords.fromPackSources(emptyList()).isKnown("hola"))
        val skipped = InstalledKnownWords.fromPackSources(listOf(source("{}", "hola\t10\n")))
        assertFalse(skipped.isKnown("hola"))
    }

    @Test
    fun fromPackDirectoriesReadsValidPackAndSkipsIncompleteOne() {
        val root = Files.createTempDirectory("known-words-dirs").toFile()
        try {
            val valid = File(root, "es").apply { mkdirs() }
            File(valid, InstalledKnownWords.RULES_FILE).writeText(esRules())
            File(valid, InstalledKnownWords.LEXICON_FILE).writeText(esLexicon)

            val incomplete = File(root, "en").apply { mkdirs() }
            File(incomplete, InstalledKnownWords.RULES_FILE).writeText(enRules())

            val oversized = File(root, "ru").apply { mkdirs() }
            File(oversized, InstalledKnownWords.RULES_FILE).writeText("a".repeat((InstalledKnownWords.MAX_RULES_BYTES + 1).toInt()))
            File(oversized, InstalledKnownWords.LEXICON_FILE).writeText(ruLexicon)

            val index = InstalledKnownWords.fromPackDirectories(
                listOf(valid, incomplete, oversized, File(root, "missing")),
            )
            assertTrue(index.isKnown("hola"))
            assertTrue(index.isKnown("Café"))
            assertFalse(index.isKnown("luces2"))
            assertFalse(index.isKnown("deploy"))
            assertFalse(index.isKnown("привет"))

            val equivalence = InstalledKnownWords.fromPackDirectories(listOf(valid))
            assertTrue(equivalence.isKnown("hola"))
            assertFalse(equivalence.isKnown("deploy"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun installedDigestChangesWithAnySignatureComponent() {
        val es = InstalledPack(
            id = "es",
            version = "0.2.4",
            layout = "qwerty_es",
            dir = File("/packs/es"),
            signature = PackSignature("es", "0.2.4", 1000L, 2000L),
        )
        val en = InstalledPack(
            id = "en",
            version = "0.2.0",
            layout = "qwerty_en",
            dir = File("/packs/en"),
            signature = PackSignature("en", "0.2.0", 900L, 800L),
        )
        assertEquals("es:0.2.4:1000:2000\nen:0.2.0:900:800", installedPacksDigest(listOf(es, en)))
        assertEquals(installedPacksDigest(listOf(es, en)), installedPacksDigest(listOf(es, en)))
        assertNotEquals(
            installedPacksDigest(listOf(es, en)),
            installedPacksDigest(listOf(es.copy(signature = es.signature.copy(version = "0.2.5")), en)),
        )
        assertNotEquals(
            installedPacksDigest(listOf(es, en)),
            installedPacksDigest(listOf(es.copy(signature = es.signature.copy(manifestSize = 1001L)), en)),
        )
        assertNotEquals(
            installedPacksDigest(listOf(es, en)),
            installedPacksDigest(listOf(es, en.copy(signature = en.signature.copy(manifestModifiedMs = 801L)))),
        )
        assertNotEquals(
            installedPacksDigest(listOf(es, en)),
            installedPacksDigest(listOf(en, es)),
        )
        assertEquals("", installedPacksDigest(emptyList()))
    }
}
