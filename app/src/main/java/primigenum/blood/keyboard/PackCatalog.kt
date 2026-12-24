package primigenum.blood.keyboard

// Pure-JVM catalog and pack manifest parsing/validation. No Android or org.json imports.

class PackCatalogException(message: String) : Exception(message)
class PackManifestException(message: String) : Exception(message)

data class CatalogPack(
    val id: String,
    val name: String,
    val version: String,
    val layout: String,
    val url: String,
    val page: String,
    val size: Long,
    val sha256: String,
    val license: String,
    val source: String,
    val attribution: String,
)

data class Catalog(
    val schemaVersion: Int,
    val packs: List<CatalogPack>,
)

data class PackManifestFile(
    val path: String,
    val size: Long,
    val sha256: String,
)

data class PackManifest(
    val schemaVersion: Int,
    val id: String,
    val version: String,
    val layout: String,
    val license: String,
    val source: String,
    val attribution: String,
    val files: List<PackManifestFile>,
)

object PackCatalog {
    const val SCHEMA_VERSION = 1
    val ID_PATTERN = Regex("^[a-z]{2,8}$")
    val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")

    fun parse(json: String): Catalog {
        try {
            return parseChecked(json)
        } catch (e: PackDataException) {
            throw PackCatalogException("catalogo invalido: ${e.message}")
        }
    }

    private fun parseChecked(json: String): Catalog {
        val root = try {
            MiniJson.parse(json)
        } catch (e: JsonParseException) {
            throw PackCatalogException("catalogo invalido: ${e.message}")
        }
        val obj = root.asObject("catalogo")
        val schemaVersion = obj.requireLongValue("schema_version", "catalogo")
        if (schemaVersion != SCHEMA_VERSION.toLong()) {
            throw PackCatalogException("catalogo invalido: schema_version debe ser $SCHEMA_VERSION")
        }
        val packsValue = obj["packs"] as? List<*>
            ?: throw PackCatalogException("catalogo invalido: falta la lista packs")
        if (packsValue.isEmpty()) throw PackCatalogException("catalogo invalido: packs no puede estar vacio")
        val packs = ArrayList<CatalogPack>(packsValue.size)
        val seenIds = HashSet<String>()
        packsValue.forEachIndexed { index, raw ->
            val entry = raw.asObject("packs[$index]")
            val ctx = "packs[$index]"
            val id = entry.requireNonEmptyString("id", ctx)
            if (!ID_PATTERN.matches(id)) {
                throw PackCatalogException("catalogo invalido: id '$id' no coincide con [a-z]{2,8}")
            }
            if (!seenIds.add(id)) throw PackCatalogException("catalogo invalido: id duplicado '$id'")
            val sha = entry.requireNonEmptyString("sha256", ctx)
            if (!SHA256_PATTERN.matches(sha)) {
                throw PackCatalogException("catalogo invalido: sha256 de '$id' debe ser 64 hex minusculas")
            }
            val size = entry.requireLongValue("size", ctx)
            if (size <= 0L) throw PackCatalogException("catalogo invalido: size de '$id' debe ser > 0")
            val url = entry.requireNonEmptyString("url", ctx)
            if (!url.startsWith("https://") || url.length <= "https://".length) {
                throw PackCatalogException("catalogo invalido: url de '$id' debe ser https")
            }
            val page = entry.requireNonEmptyString("page", ctx)
            if (!page.startsWith("https://") || page.length <= "https://".length) {
                throw PackCatalogException("catalogo invalido: page de '$id' debe ser https")
            }
            packs.add(
                CatalogPack(
                    id = id,
                    name = entry.requireNonEmptyString("name", ctx),
                    version = entry.requireNonEmptyString("version", ctx),
                    layout = entry.requireNonEmptyString("layout", ctx),
                    url = url,
                    page = page,
                    size = size,
                    sha256 = sha,
                    license = entry.requireNonEmptyString("license", ctx),
                    source = entry.requireNonEmptyString("source", ctx),
                    attribution = entry.requireNonEmptyString("attribution", ctx),
                )
            )
        }
        return Catalog(schemaVersion = schemaVersion.toInt(), packs = packs)
    }
}

object PackManifestParser {
    const val SCHEMA_VERSION = 1
    const val MANIFEST_FILE = "manifest.json"
    val REQUIRED_PAYLOAD_FILES: List<String> = listOf("rules.json", "lexicon.txt", "ngrams.txt")
    val REQUIRED_ZIP_ENTRIES: List<String> = listOf(MANIFEST_FILE) + REQUIRED_PAYLOAD_FILES

    fun isSafeFileName(path: String): Boolean {
        if (path.isEmpty() || path == "." || path == ".." || path == MANIFEST_FILE) return false
        if (path.startsWith("/") || path.startsWith("\\")) return false
        if (path.contains("..")) return false
        return path.none { it == '/' || it == '\\' || it == '\u0000' }
    }

    fun parse(json: String): PackManifest {
        try {
            return parseChecked(json)
        } catch (e: PackDataException) {
            throw PackManifestException("manifiesto invalido: ${e.message}")
        }
    }

    private fun parseChecked(json: String): PackManifest {
        val root = try {
            MiniJson.parse(json)
        } catch (e: JsonParseException) {
            throw PackManifestException("manifiesto invalido: ${e.message}")
        }
        val obj = root.asObject("manifiesto")
        val schemaVersion = obj.requireLongValue("schema_version", "manifiesto")
        if (schemaVersion != SCHEMA_VERSION.toLong()) {
            throw PackManifestException("manifiesto invalido: schema_version debe ser $SCHEMA_VERSION")
        }
        val ctx = "manifiesto"
        val id = obj.requireNonEmptyString("id", ctx)
        val version = obj.requireNonEmptyString("version", ctx)
        val layout = obj.requireNonEmptyString("layout", ctx)
        val license = obj.requireNonEmptyString("license", ctx)
        val source = obj.requireNonEmptyString("source", ctx)
        val attribution = obj.requireNonEmptyString("attribution", ctx)
        val filesValue = obj["files"] as? List<*>
            ?: throw PackManifestException("manifiesto invalido: falta la lista files")
        if (filesValue.isEmpty()) throw PackManifestException("manifiesto invalido: files no puede estar vacio")
        val files = ArrayList<PackManifestFile>(filesValue.size)
        val seenPaths = HashSet<String>()
        filesValue.forEachIndexed { index, raw ->
            val file = raw.asObject("files[$index]")
            val fileCtx = "files[$index]"
            val path = file.requireNonEmptyString("path", fileCtx)
            if (!isSafeFileName(path)) {
                throw PackManifestException("manifiesto invalido: path no permitido '$path'")
            }
            if (!seenPaths.add(path)) {
                throw PackManifestException("manifiesto invalido: path duplicado '$path'")
            }
            val sha = file.requireNonEmptyString("sha256", fileCtx)
            if (!PackCatalog.SHA256_PATTERN.matches(sha)) {
                throw PackManifestException("manifiesto invalido: sha256 invalido para '$path'")
            }
            val size = file.requireLongValue("size", fileCtx)
            if (size <= 0L) {
                throw PackManifestException("manifiesto invalido: size de '$path' debe ser > 0")
            }
            files.add(PackManifestFile(path = path, size = size, sha256 = sha))
        }
        if (seenPaths != REQUIRED_PAYLOAD_FILES.toSet() || files.size != REQUIRED_PAYLOAD_FILES.size) {
            throw PackManifestException(
                "manifiesto invalido: files debe listar exactamente ${REQUIRED_PAYLOAD_FILES.joinToString(", ")}"
            )
        }
        return PackManifest(
            schemaVersion = schemaVersion.toInt(),
            id = id,
            version = version,
            layout = layout,
            license = license,
            source = source,
            attribution = attribution,
            files = files,
        )
    }
}

private fun Any?.asObject(context: String): Map<String, Any?> {
    val map = this as? Map<*, *> ?: throw PackDataException("$context debe ser un objeto")
    @Suppress("UNCHECKED_CAST")
    return map as Map<String, Any?>
}

private class PackDataException(message: String) : RuntimeException(message)

private fun Map<String, Any?>.requireStringValue(key: String, context: String): String {
    val value = this[key] as? String ?: throw PackDataException("$context: falta cadena '$key'")
    return value
}

private fun Map<String, Any?>.requireNonEmptyString(key: String, context: String): String {
    val value = requireStringValue(key, context)
    if (value.isBlank()) throw PackDataException("$context: '$key' no puede estar vacio")
    return value
}

private fun Map<String, Any?>.requireLongValue(key: String, context: String): Long {
    val value = this[key] as? Long ?: throw PackDataException("$context: falta entero '$key'")
    return value
}
