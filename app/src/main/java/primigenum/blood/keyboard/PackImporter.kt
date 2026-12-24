package primigenum.blood.keyboard

// Pure-JVM pack import: bounded upload copy, catalog matching, strict zip and
// manifest validation, atomic install with rollback, and safe removal.

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

class PackImportException(message: String) : Exception(message)

class PackImporter(
    private val filesDir: File,
    private val catalog: Catalog,
    private val tempSuffix: () -> String = { System.nanoTime().toString() },
    private val rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
) {
    private data class StagedUpload(val size: Long, val sha256: String)

    private data class ExtractedFile(val size: Long, val sha256: String)

    private data class CentralEntry(
        val name: String,
        val nameBytes: ByteArray,
        val flags: Int,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val externalAttrs: Int,
        val localOffset: Long,
    )

    private data class EntryRange(val name: String, val start: Long, val end: Long)

    fun importFromStream(input: InputStream): CatalogPack {
        val suffix = tempSuffix()
        val root = File(filesDir, PackStore.ROOT_DIR)
        if (!root.isDirectory && !root.mkdirs()) {
            throw PackImportException("error de E/S: no se pudo preparar el directorio de trabajo")
        }
        val upload = File(root, ".upload-$suffix.zip")
        try {
            val staged = stageUpload(input, upload)
            val entry = catalog.packs.firstOrNull {
                it.size == staged.size && it.sha256 == staged.sha256
            } ?: throw PackImportException(
                "hash desconocido: el zip no coincide con ninguna entrada del catalogo"
            )
            install(upload, entry, suffix)
            return entry
        } finally {
            if (upload.exists()) upload.delete()
        }
    }

    fun importFromFile(file: File): CatalogPack {
        return try {
            file.inputStream().use { importFromStream(it) }
        } catch (e: IOException) {
            throw PackImportException("error de E/S: no se pudo leer el fichero (${e.message ?: "fallo"})")
        }
    }

    fun installedState(entry: CatalogPack): PackInstallState = PackStore.state(filesDir, entry)

    /** Deletes only `lang/<id>` for an id present in this importer's catalog. */
    fun deleteInstalled(entry: CatalogPack): Boolean {
        if (!PackCatalog.ID_PATTERN.matches(entry.id)) return false
        if (catalog.packs.none { it.id == entry.id }) return false
        val langDir = PackStore.langDir(filesDir)
        val target = File(langDir, entry.id)
        val parent = target.parentFile ?: return false
        if (parent.canonicalFile != langDir.canonicalFile) return false
        if (!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) return false
        return PackStore.deleteTree(target)
    }

    private fun stageUpload(input: InputStream, upload: File): StagedUpload {
        val digest = sha256()
        var total = 0L
        try {
            FileOutputStream(upload).use { output ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    if (total > MAX_ZIP_BYTES) {
                        throw PackImportException(
                            "tamano excesivo: el zip supera ${MAX_ZIP_BYTES} B"
                        )
                    }
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
                output.flush()
                output.fd.sync()
            }
        } catch (e: PackImportException) {
            upload.delete()
            throw e
        } catch (e: IOException) {
            upload.delete()
            throw PackImportException("error de E/S: no se pudo copiar el zip (${e.message ?: "fallo"})")
        }
        return StagedUpload(total, hex(digest.digest()))
    }

    private fun install(zipFile: File, entry: CatalogPack, suffix: String) {
        val langDir = PackStore.langDir(filesDir)
        if (!langDir.isDirectory && !langDir.mkdirs()) {
            throw PackImportException("error de E/S: no se pudo crear el directorio de packs")
        }
        val staging = File(langDir, ".tmp-${entry.id}-$suffix")
        val backup = File(langDir, ".bak-${entry.id}-$suffix")
        val target = File(langDir, entry.id)
        var backupActive = false
        try {
            if (staging.exists() && !PackStore.deleteTree(staging)) {
                throw PackImportException("error de E/S: no se pudo limpiar un temporal previo")
            }
            extractAndValidate(zipFile, entry, staging)
            if (backup.exists() && !PackStore.deleteTree(backup)) {
                throw PackImportException("error de E/S: no se pudo limpiar un backup previo")
            }
            if (target.exists()) {
                if (!rename(target, backup)) {
                    throw PackImportException("error de E/S: no se pudo respaldar el pack instalado")
                }
                backupActive = true
            }
            if (!rename(staging, target)) {
                if (backupActive) {
                    if (rename(backup, target)) {
                        backupActive = false
                    } else {
                        throw PackImportException(
                            "error de E/S: no se pudo instalar el pack ni restaurar el anterior"
                        )
                    }
                }
                throw PackImportException("error de E/S: no se pudo instalar el pack")
            }
            // Staging became the target; the old backup is disposable.
            backupActive = false
        } finally {
            if (staging.exists()) PackStore.deleteTree(staging)
            if (!backupActive && backup.exists()) PackStore.deleteTree(backup)
        }
    }

    private fun extractAndValidate(zipFile: File, entry: CatalogPack, staging: File) {
        val extracted = LinkedHashMap<String, ExtractedFile>()
        try {
            val central = readCentralDirectory(zipFile)
            ZipFile(zipFile).use { zip ->
                val entries = ArrayList<ZipEntry>()
                val iterator = zip.entries()
                while (iterator.hasMoreElements()) entries.add(iterator.nextElement())
                val centralNames = central.map { it.name }
                val zipNames = entries.map { it.name }
                if (zipNames.size != centralNames.size || zipNames.toSet() != centralNames.toSet()) {
                    throw PackImportException("zip invalido: el directorio central no coincide con el zip")
                }
                val byName = LinkedHashMap<String, ZipEntry>()
                for (zipEntry in entries) {
                    val name = zipEntry.name
                    if (zipEntry.isDirectory) {
                        throw PackImportException("zip invalido: directorio no permitido '$name'")
                    }
                    if (name !in PackManifestParser.REQUIRED_ZIP_ENTRIES) {
                        if (hasUnsafePath(name)) {
                            throw PackImportException("zip invalido: ruta no permitida '$name'")
                        }
                        throw PackImportException("zip invalido: entrada no permitida '$name'")
                    }
                    if (byName.containsKey(name)) {
                        throw PackImportException("zip invalido: entrada duplicada '$name'")
                    }
                    byName[name] = zipEntry
                }
                if (byName.keys != PackManifestParser.REQUIRED_ZIP_ENTRIES.toSet()) {
                    throw PackImportException("zip corrupto o truncado: faltan entradas requeridas")
                }
                var declaredTotal = 0L
                for (name in PackManifestParser.REQUIRED_ZIP_ENTRIES) {
                    val zipEntry = byName.getValue(name)
                    val declared = zipEntry.size
                    if (declared < 0L) {
                        throw PackImportException("zip corrupto o truncado: tamano desconocido en '$name'")
                    }
                    val limit = limitFor(name)
                    if (declared > limit) {
                        throw PackImportException(
                            "tamano excesivo: '$name' declara $declared B (maximo $limit B)"
                        )
                    }
                    declaredTotal += declared
                    if (declaredTotal > MAX_TOTAL_BYTES) {
                        throw PackImportException(
                            "tamano excesivo: el contenido del zip supera ${MAX_TOTAL_BYTES} B"
                        )
                    }
                }
                if (!staging.mkdirs() && !staging.isDirectory) {
                    throw PackImportException("error de E/S: no se pudo crear el staging")
                }
                var actualTotal = 0L
                for (name in PackManifestParser.REQUIRED_ZIP_ENTRIES) {
                    val zipEntry = byName.getValue(name)
                    val limit = limitFor(name)
                    val outFile = File(staging, name)
                    val digest = sha256()
                    val crc = CRC32()
                    var actual = 0L
                    zip.getInputStream(zipEntry).use { input ->
                        FileOutputStream(outFile).use { output ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue
                                actual += read
                                if (actual > limit) {
                                    throw PackImportException(
                                        "tamano excesivo: '$name' supera $limit B"
                                    )
                                }
                                if (actual > zipEntry.size) {
                                    throw PackImportException(
                                        "zip corrupto o truncado: '$name' excede el tamano declarado"
                                    )
                                }
                                actualTotal += read
                                if (actualTotal > MAX_TOTAL_BYTES) {
                                    throw PackImportException(
                                        "tamano excesivo: el contenido real supera ${MAX_TOTAL_BYTES} B"
                                    )
                                }
                                digest.update(buffer, 0, read)
                                crc.update(buffer, 0, read)
                                output.write(buffer, 0, read)
                            }
                            output.flush()
                            output.fd.sync()
                        }
                    }
                    if (actual != zipEntry.size) {
                        throw PackImportException(
                            "zip corrupto o truncado: tamano real de '$name' no coincide con el declarado"
                        )
                    }
                    if (zipEntry.crc < 0L || crc.value != zipEntry.crc) {
                        throw PackImportException(
                            "zip corrupto o truncado: CRC de '$name' no coincide"
                        )
                    }
                    extracted[name] = ExtractedFile(actual, hex(digest.digest()))
                }
            }
        } catch (e: PackImportException) {
            throw e
        } catch (e: ZipException) {
            throw PackImportException("zip corrupto o truncado: ${e.message ?: "archivo invalido"}")
        } catch (e: IOException) {
            throw PackImportException("error de E/S: ${e.message ?: "fallo de lectura"}")
        }

        val manifestFile = File(staging, PackManifestParser.MANIFEST_FILE)
        val manifest = try {
            PackManifestParser.parse(manifestFile.readText(Charsets.UTF_8))
        } catch (e: PackManifestException) {
            throw PackImportException("manifiesto invalido: ${e.message}")
        } catch (e: IOException) {
            throw PackImportException("error de E/S: no se pudo leer el manifiesto")
        }
        if (manifest.id != entry.id || manifest.version != entry.version ||
            manifest.layout != entry.layout
        ) {
            throw PackImportException(
                "manifiesto invalido: id/version/layout no coinciden con la entrada del catalogo"
            )
        }
        val manifestFiles = manifest.files.associateBy { it.path }
        for (name in PackManifestParser.REQUIRED_PAYLOAD_FILES) {
            val expected = manifestFiles[name]
                ?: throw PackImportException("manifiesto invalido: falta '$name' en files")
            val actual = extracted[name]
                ?: throw PackImportException("zip corrupto o truncado: falta '$name'")
            if (actual.size != expected.size) {
                throw PackImportException("manifiesto invalido: tamano de '$name' no coincide")
            }
            if (actual.sha256 != expected.sha256) {
                throw PackImportException("manifiesto invalido: sha256 de '$name' no coincide")
            }
        }
    }

    private fun readCentralDirectory(zipFile: File): List<CentralEntry> {
        val fileLength = zipFile.length()
        if (fileLength < EOCD_MIN_BYTES) {
            throw PackImportException("zip corrupto o truncado: falta EOCD")
        }
        val maxTail = (EOCD_MIN_BYTES + MAX_EOCD_COMMENT).toLong()
        val tailLength = minOf(fileLength, maxTail).toInt()
        val tailStart = fileLength - tailLength
        val tail = ByteArray(tailLength)
        return RandomAccessFile(zipFile, "r").use { raf ->
            raf.seek(tailStart)
            raf.readFully(tail)
            var eocd = -1
            for (pos in tailLength - EOCD_MIN_BYTES downTo 0) {
                if (readLe32(tail, pos) == EOCD_SIGNATURE) {
                    val commentLength = readLe16(tail, pos + 20)
                    if (pos + EOCD_MIN_BYTES + commentLength == tailLength) {
                        eocd = pos
                        break
                    }
                }
            }
            if (eocd < 0) throw PackImportException("zip corrupto o truncado: falta EOCD")
            val eocdOffset = tailStart + eocd
            var hasZip64Locator = false
            if (eocdOffset >= 20L) {
                val locator = ByteArray(4)
                raf.seek(eocdOffset - 20L)
                raf.readFully(locator)
                hasZip64Locator = readLe32(locator, 0) == ZIP64_LOCATOR_SIGNATURE
            }
            val diskNumber = readLe16(tail, eocd + 4)
            val centralDisk = readLe16(tail, eocd + 6)
            val entriesOnDisk = readLe16(tail, eocd + 8)
            val totalEntries = readLe16(tail, eocd + 10)
            val centralSize = readLe32(tail, eocd + 12)
            val centralOffset = readLe32(tail, eocd + 16)
            if (hasZip64Locator || totalEntries == 0xFFFF || entriesOnDisk == 0xFFFF ||
                centralSize == 0xFFFFFFFFL || centralOffset == 0xFFFFFFFFL
            ) {
                throw PackImportException("zip invalido: ZIP64 no soportado")
            }
            if (diskNumber != 0 || centralDisk != 0 || entriesOnDisk != totalEntries) {
                throw PackImportException("zip invalido: archivo multi-disco no permitido")
            }
            if (centralOffset > eocdOffset || centralSize > eocdOffset ||
                centralOffset + centralSize != eocdOffset ||
                centralSize > Int.MAX_VALUE.toLong()
            ) {
                throw PackImportException("zip invalido: directorio central corrupto")
            }
            val centralBytes = ByteArray(centralSize.toInt())
            raf.seek(centralOffset)
            raf.readFully(centralBytes)
            val entries = parseCentralEntries(centralBytes, totalEntries)
            val seenOffsets = HashSet<Long>()
            for (entry in entries) {
                if (!seenOffsets.add(entry.localOffset)) {
                    throw PackImportException("zip invalido: entradas solapadas (posible zip bomb)")
                }
            }
            val ranges = ArrayList<EntryRange>(entries.size)
            for (entry in entries) {
                ranges.add(validateLocalHeader(raf, entry, centralOffset))
            }
            validateEntryRanges(ranges, centralOffset)
            entries
        }
    }

    private fun parseCentralEntries(central: ByteArray, totalEntries: Int): List<CentralEntry> {
        val entries = ArrayList<CentralEntry>(totalEntries)
        val seen = HashSet<String>()
        var pos = 0
        for (index in 0 until totalEntries) {
            if (pos + CENTRAL_HEADER_MIN_BYTES > central.size ||
                readLe32(central, pos) != CENTRAL_HEADER_SIGNATURE
            ) {
                throw PackImportException("zip invalido: directorio central corrupto")
            }
            val flags = readLe16(central, pos + 8)
            val method = readLe16(central, pos + 10)
            val crc = readLe32(central, pos + 16)
            val compressedSize = readLe32(central, pos + 20)
            val uncompressedSize = readLe32(central, pos + 24)
            val nameLength = readLe16(central, pos + 28)
            val extraLength = readLe16(central, pos + 30)
            val commentLength = readLe16(central, pos + 32)
            val diskStart = readLe16(central, pos + 34)
            val externalAttrs = readLe32(central, pos + 38).toInt()
            val localOffset = readLe32(central, pos + 42)
            val headerSize = CENTRAL_HEADER_MIN_BYTES + nameLength + extraLength + commentLength
            if (nameLength == 0 || headerSize > central.size - pos) {
                throw PackImportException("zip invalido: directorio central corrupto")
            }
            if (diskStart == 0xFFFF || compressedSize == 0xFFFFFFFFL ||
                uncompressedSize == 0xFFFFFFFFL || localOffset == 0xFFFFFFFFL
            ) {
                throw PackImportException("zip invalido: ZIP64 no soportado")
            }
            val nameBytes = central.copyOfRange(pos + 46, pos + 46 + nameLength)
            val name = nameBytes.toString(Charsets.UTF_8)
            val extraStart = pos + 46 + nameLength
            val centralExtra = central.copyOfRange(extraStart, extraStart + extraLength)
            validateExtraField(centralExtra, name)
            val entry = CentralEntry(
                name = name,
                nameBytes = nameBytes,
                flags = flags,
                method = method,
                crc = crc,
                compressedSize = compressedSize,
                uncompressedSize = uncompressedSize,
                externalAttrs = externalAttrs,
                localOffset = localOffset,
            )
            validateCentralEntry(entry, seen)
            entries.add(entry)
            pos += headerSize
        }
        if (pos != central.size) {
            throw PackImportException("zip invalido: directorio central corrupto")
        }
        if (entries.size != PackManifestParser.REQUIRED_ZIP_ENTRIES.size ||
            entries.map { it.name }.toSet() != PackManifestParser.REQUIRED_ZIP_ENTRIES.toSet()
        ) {
            throw PackImportException("zip corrupto o truncado: faltan entradas requeridas")
        }
        return entries
    }

    private fun validateCentralEntry(entry: CentralEntry, seen: MutableSet<String>) {
        val name = entry.name
        if ((entry.flags and 0x0001) != 0) {
            throw PackImportException("zip invalido: entrada cifrada no permitida '$name'")
        }
        val mode = (entry.externalAttrs ushr 16) and 0xF000
        if (mode != 0 && mode != 0x8000) {
            val type = when (mode) {
                0xA000 -> "symlink"
                0x4000 -> "directorio"
                0x1000 -> "fifo"
                0xC000 -> "socket"
                0x2000 -> "char"
                0x6000 -> "block"
                else -> "tipo 0x${mode.toString(16)}"
            }
            throw PackImportException("zip invalido: entrada $type no permitida '$name'")
        }
        if ((entry.externalAttrs and 0x10) != 0) {
            throw PackImportException("zip invalido: entrada directorio no permitida '$name'")
        }
        if (name.endsWith("/")) {
            throw PackImportException("zip invalido: directorio no permitido '$name'")
        }
        if (name !in PackManifestParser.REQUIRED_ZIP_ENTRIES) {
            if (hasUnsafePath(name)) {
                throw PackImportException("zip invalido: ruta no permitida '$name'")
            }
            throw PackImportException("zip invalido: entrada no permitida '$name'")
        }
        if (!seen.add(name)) {
            throw PackImportException("zip invalido: entrada duplicada '$name'")
        }
    }

    private fun validateLocalHeader(
        raf: RandomAccessFile,
        entry: CentralEntry,
        centralOffset: Long,
    ): EntryRange {
        val localOffset = entry.localOffset
        if (centralOffset < LOCAL_HEADER_MIN_BYTES.toLong() ||
            localOffset > centralOffset - LOCAL_HEADER_MIN_BYTES
        ) {
            throw localHeaderError(entry, "fuera de rango")
        }
        val header = ByteArray(LOCAL_HEADER_MIN_BYTES)
        raf.seek(localOffset)
        raf.readFully(header)
        if (readLe32(header, 0) != LOCAL_HEADER_SIGNATURE) {
            throw localHeaderError(entry, "firma invalida")
        }
        val localFlags = readLe16(header, 6)
        val localMethod = readLe16(header, 8)
        val localCrc = readLe32(header, 14)
        val localCompressed = readLe32(header, 18)
        val localUncompressed = readLe32(header, 22)
        val localNameLength = readLe16(header, 26)
        val localExtraLength = readLe16(header, 28)
        val localHeaderSize =
            LOCAL_HEADER_MIN_BYTES.toLong() + localNameLength + localExtraLength
        if (localHeaderSize > centralOffset - localOffset) {
            throw localHeaderError(entry, "fuera de rango")
        }
        if (localFlags != entry.flags) {
            throw localHeaderError(entry, "flags locales no coinciden con el central")
        }
        if (localMethod != entry.method) {
            throw localHeaderError(entry, "metodo local no coincide con el central")
        }
        val localName = ByteArray(localNameLength)
        if (localNameLength > 0) {
            raf.seek(localOffset + LOCAL_HEADER_MIN_BYTES.toLong())
            raf.readFully(localName)
        }
        if (!localName.contentEquals(entry.nameBytes)) {
            throw localHeaderError(entry, "nombre local no coincide con el central")
        }
        val localExtra = ByteArray(localExtraLength)
        if (localExtraLength > 0) {
            raf.seek(localOffset + LOCAL_HEADER_MIN_BYTES.toLong() + localNameLength)
            raf.readFully(localExtra)
        }
        validateExtraField(localExtra, entry.name)
        if ((entry.flags and 0x0008) == 0) {
            if (localCrc != entry.crc ||
                localCompressed != entry.compressedSize ||
                localUncompressed != entry.uncompressedSize
            ) {
                throw localHeaderError(entry, "CRC o tamano local no coincide con el central")
            }
        } else {
            val crcAllowed = localCrc == 0L || localCrc == entry.crc
            val compressedAllowed = localCompressed == 0L || localCompressed == entry.compressedSize
            val uncompressedAllowed =
                localUncompressed == 0L || localUncompressed == entry.uncompressedSize
            if (!crcAllowed || !compressedAllowed || !uncompressedAllowed) {
                throw localHeaderError(entry, "CRC o tamano local no coincide con el central")
            }
        }
        val dataStart = localOffset + localHeaderSize
        if (dataStart > centralOffset || entry.compressedSize > centralOffset - dataStart) {
            throw localHeaderError(entry, "datos fuera de rango")
        }
        val dataEnd = dataStart + entry.compressedSize
        val totalEnd = if ((entry.flags and 0x0008) != 0) {
            validateDataDescriptor(raf, entry, dataEnd, centralOffset)
        } else {
            dataEnd
        }
        return EntryRange(entry.name, localOffset, totalEnd)
    }

    private fun validateDataDescriptor(
        raf: RandomAccessFile,
        entry: CentralEntry,
        dataEnd: Long,
        centralOffset: Long,
    ): Long {
        val remaining = centralOffset - dataEnd
        if (remaining < DATA_DESCRIPTOR_MIN_BYTES) {
            throw dataDescriptorError(entry)
        }
        raf.seek(dataEnd)
        val prefix = ByteArray(4)
        raf.readFully(prefix)
        val hasSignature = readLe32(prefix, 0) == DATA_DESCRIPTOR_SIGNATURE
        val descriptorSize = if (hasSignature) {
            DATA_DESCRIPTOR_WITH_SIGNATURE_BYTES
        } else {
            DATA_DESCRIPTOR_MIN_BYTES
        }
        if (descriptorSize > remaining) {
            throw dataDescriptorError(entry)
        }
        val crc: Long
        val compressed: Long
        val uncompressed: Long
        if (hasSignature) {
            val rest = ByteArray(12)
            raf.readFully(rest)
            crc = readLe32(rest, 0)
            compressed = readLe32(rest, 4)
            uncompressed = readLe32(rest, 8)
        } else {
            val rest = ByteArray(8)
            raf.readFully(rest)
            crc = readLe32(prefix, 0)
            compressed = readLe32(rest, 0)
            uncompressed = readLe32(rest, 4)
        }
        if (crc != entry.crc ||
            compressed != entry.compressedSize ||
            uncompressed != entry.uncompressedSize
        ) {
            throw dataDescriptorError(entry)
        }
        return dataEnd + descriptorSize
    }

    private fun validateEntryRanges(ranges: List<EntryRange>, centralOffset: Long) {
        val sorted = ranges.sortedBy { it.start }
        for (index in sorted.indices) {
            val range = sorted[index]
            if (range.start < 0L || range.end < range.start || range.end > centralOffset) {
                throw PackImportException(
                    "zip invalido: cabecera local corrupta '${range.name}': fuera de rango"
                )
            }
            if (index > 0 && range.start < sorted[index - 1].end) {
                throw PackImportException("zip invalido: entradas solapadas (posible zip bomb)")
            }
        }
    }

    private fun validateExtraField(extra: ByteArray, name: String) {
        var pos = 0
        while (pos < extra.size) {
            if (extra.size - pos < 4) {
                throw PackImportException("zip invalido: campo extra truncado '$name'")
            }
            val headerId = readLe16(extra, pos)
            val dataLength = readLe16(extra, pos + 2)
            val next = pos + 4 + dataLength
            if (next > extra.size) {
                throw PackImportException("zip invalido: campo extra truncado '$name'")
            }
            if (headerId == ZIP64_EXTRA_ID) {
                throw PackImportException("zip invalido: ZIP64 no soportado")
            }
            pos = next
        }
    }

    private fun localHeaderError(entry: CentralEntry, detail: String): PackImportException =
        PackImportException("zip invalido: cabecera local corrupta '${entry.name}': $detail")

    private fun dataDescriptorError(entry: CentralEntry): PackImportException =
        PackImportException("zip invalido: data descriptor corrupto '${entry.name}'")

    private fun hasUnsafePath(name: String): Boolean =
        name.isEmpty() || name.startsWith("/") || name.contains('/') || name.contains('\\') ||
            name.contains("..") || name.contains('\u0000')

    private fun limitFor(name: String): Long =
        if (name == PackManifestParser.MANIFEST_FILE) MAX_MANIFEST_BYTES else MAX_FILE_BYTES

    private fun sha256(): MessageDigest = MessageDigest.getInstance("SHA-256")

    companion object {
        const val MAX_ZIP_BYTES = 16L * 1024 * 1024
        const val MAX_FILE_BYTES = 2L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 4L * 1024 * 1024
        const val MAX_MANIFEST_BYTES = 64L * 1024
        private const val BUFFER_SIZE = 8192
        private const val EOCD_MIN_BYTES = 22
        private const val MAX_EOCD_COMMENT = 0xFFFF
        private const val EOCD_SIGNATURE = 0x06054b50L
        private const val ZIP64_LOCATOR_SIGNATURE = 0x07064b50L
        private const val CENTRAL_HEADER_SIGNATURE = 0x02014b50L
        private const val CENTRAL_HEADER_MIN_BYTES = 46
        private const val LOCAL_HEADER_SIGNATURE = 0x04034b50L
        private const val LOCAL_HEADER_MIN_BYTES = 30
        private const val DATA_DESCRIPTOR_SIGNATURE = 0x08074b50L
        private const val DATA_DESCRIPTOR_MIN_BYTES = 12L
        private const val DATA_DESCRIPTOR_WITH_SIGNATURE_BYTES = 16L
        private const val ZIP64_EXTRA_ID = 0x0001
        private val HEX = "0123456789abcdef".toCharArray()

        private fun readLe16(data: ByteArray, offset: Int): Int =
            (data[offset].toInt() and 0xFF) or
                ((data[offset + 1].toInt() and 0xFF) shl 8)

        private fun readLe32(data: ByteArray, offset: Int): Long =
            (data[offset].toLong() and 0xFF) or
                ((data[offset + 1].toLong() and 0xFF) shl 8) or
                ((data[offset + 2].toLong() and 0xFF) shl 16) or
                ((data[offset + 3].toLong() and 0xFF) shl 24)

        private fun hex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val value = bytes[i].toInt() and 0xFF
                out[i * 2] = HEX[value ushr 4]
                out[i * 2 + 1] = HEX[value and 0x0F]
            }
            return String(out)
        }

        internal fun sha256Hex(bytes: ByteArray): String =
            hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }
}
