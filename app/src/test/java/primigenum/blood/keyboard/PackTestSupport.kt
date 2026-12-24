package primigenum.blood.keyboard

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun repoRoot(): File {
    var current = File(System.getProperty("user.dir") ?: ".").absoluteFile
    while (true) {
        if (File(current, "teclado_blood_core/catalog.json").isFile &&
            File(current, "teclado_blood_app/app/src/main/assets/catalog.json").isFile
        ) {
            return current
        }
        current = current.parentFile ?: error("No se encontro la raiz del workspace desde user.dir")
    }
}

internal fun repoFile(relative: String): File = File(repoRoot(), relative)

internal fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val hex = "0123456789abcdef"
    val out = StringBuilder(digest.size * 2)
    for (byte in digest) {
        val value = byte.toInt() and 0xFF
        out.append(hex[value ushr 4]).append(hex[value and 0x0F])
    }
    return out.toString()
}

internal data class ZipItem(
    val name: String,
    val data: ByteArray,
    val method: Int = ZipOutputStream.DEFLATED,
    val versionMadeBy: Int = 20,
    val externalAttrs: Int = 0,
    val flags: Int = 0,
    val localExtra: ByteArray = ByteArray(0),
    val centralExtra: ByteArray = ByteArray(0),
    val writeLocal: Boolean = true,
    val localOffsetOverride: Int? = null,
    val writeDescriptor: Boolean = true,
    val descriptorSignature: Boolean = true,
)

internal fun zipBytes(items: List<ZipItem>): ByteArray {
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        for (item in items) {
            val entry = ZipEntry(item.name)
            entry.method = item.method
            if (item.method == ZipOutputStream.STORED) {
                entry.size = item.data.size.toLong()
                entry.compressedSize = item.data.size.toLong()
                entry.crc = CRC32().apply { update(item.data) }.value
            }
            zip.putNextEntry(entry)
            zip.write(item.data)
            zip.closeEntry()
        }
    }
    return output.toByteArray()
}

internal fun rawStoredLocalHeader(
    name: String,
    data: ByteArray,
    flags: Int = 0,
    extra: ByteArray = ByteArray(0),
): ByteArray {
    val output = ByteArrayOutputStream()
    val nameBytes = name.toByteArray(Charsets.UTF_8)
    val crc = CRC32().apply { update(data) }.value
    output.writeLe32(0x04034b50)
    output.writeLe16(20)
    output.writeLe16(flags)
    output.writeLe16(0)
    output.writeLe16(0)
    output.writeLe16(0x0021)
    output.writeLe32(crc.toInt())
    output.writeLe32(data.size)
    output.writeLe32(data.size)
    output.writeLe16(nameBytes.size)
    output.writeLe16(extra.size)
    output.write(nameBytes)
    output.write(extra)
    return output.toByteArray()
}

internal fun rawStoredZipBytes(items: List<ZipItem>): ByteArray {
    val output = ByteArrayOutputStream()
    data class Record(
        val name: ByteArray,
        val data: ByteArray,
        val crc: Long,
        val offset: Int,
        val versionMadeBy: Int,
        val externalAttrs: Int,
        val flags: Int,
        val centralExtra: ByteArray,
    )
    val records = ArrayList<Record>()
    for (item in items) {
        val name = item.name.toByteArray(Charsets.UTF_8)
        val crc = CRC32().apply { update(item.data) }.value
        val bit3 = (item.flags and 0x0008) != 0
        val offset = if (item.writeLocal) {
            val localOffset = output.size()
            output.writeLe32(0x04034b50)
            output.writeLe16(20)
            output.writeLe16(item.flags)
            output.writeLe16(0)
            output.writeLe16(0)
            output.writeLe16(0x0021)
            output.writeLe32(if (bit3) 0 else crc.toInt())
            output.writeLe32(if (bit3) 0 else item.data.size)
            output.writeLe32(if (bit3) 0 else item.data.size)
            output.writeLe16(name.size)
            output.writeLe16(item.localExtra.size)
            output.write(name)
            output.write(item.localExtra)
            output.write(item.data)
            if (bit3 && item.writeDescriptor) {
                if (item.descriptorSignature) output.writeLe32(0x08074b50)
                output.writeLe32(crc.toInt())
                output.writeLe32(item.data.size)
                output.writeLe32(item.data.size)
            }
            localOffset
        } else {
            item.localOffsetOverride
                ?: error("localOffsetOverride requerido cuando writeLocal=false")
        }
        records.add(
            Record(
                name = name,
                data = item.data,
                crc = crc,
                offset = offset,
                versionMadeBy = item.versionMadeBy,
                externalAttrs = item.externalAttrs,
                flags = item.flags,
                centralExtra = item.centralExtra,
            )
        )
    }
    val centralStart = output.size()
    for (record in records) {
        output.writeLe32(0x02014b50)
        output.writeLe16(record.versionMadeBy)
        output.writeLe16(20)
        output.writeLe16(record.flags)
        output.writeLe16(0)
        output.writeLe16(0)
        output.writeLe16(0x0021)
        output.writeLe32(record.crc.toInt())
        output.writeLe32(record.data.size)
        output.writeLe32(record.data.size)
        output.writeLe16(record.name.size)
        output.writeLe16(record.centralExtra.size)
        output.writeLe16(0)
        output.writeLe16(0)
        output.writeLe16(0)
        output.writeLe32(record.externalAttrs)
        output.writeLe32(record.offset)
        output.write(record.name)
        output.write(record.centralExtra)
    }
    val centralSize = output.size() - centralStart
    output.writeLe32(0x06054b50)
    output.writeLe16(0)
    output.writeLe16(0)
    output.writeLe16(records.size)
    output.writeLe16(records.size)
    output.writeLe32(centralSize)
    output.writeLe32(centralStart)
    output.writeLe16(0)
    return output.toByteArray()
}

private fun ByteArrayOutputStream.writeLe16(value: Int) {
    write(value and 0xFF)
    write((value ushr 8) and 0xFF)
}

private fun ByteArrayOutputStream.writeLe32(value: Int) {
    write(value and 0xFF)
    write((value ushr 8) and 0xFF)
    write((value ushr 16) and 0xFF)
    write((value ushr 24) and 0xFF)
}

internal fun readLe16(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 8)

internal fun readLe32(bytes: ByteArray, offset: Int): Long =
    (bytes[offset].toLong() and 0xFF) or
        ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
        ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
        ((bytes[offset + 3].toLong() and 0xFF) shl 24)

internal fun putLe16(bytes: ByteArray, offset: Int, value: Int) {
    bytes[offset] = (value and 0xFF).toByte()
    bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
}

internal fun putLe32(bytes: ByteArray, offset: Int, value: Int) {
    bytes[offset] = (value and 0xFF).toByte()
    bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    bytes[offset + 2] = ((value ushr 16) and 0xFF).toByte()
    bytes[offset + 3] = ((value ushr 24) and 0xFF).toByte()
}

internal fun eocdOffset(bytes: ByteArray): Int {
    for (pos in bytes.size - 22 downTo 0) {
        if (readLe32(bytes, pos) == 0x06054b50L) {
            val commentLength = readLe16(bytes, pos + 20)
            if (pos + 22 + commentLength == bytes.size) return pos
        }
    }
    error("EOCD no encontrado")
}

internal fun manifestJson(
    id: String = "es",
    version: String = "0.1.0",
    layout: String = "qwerty_es",
    files: Map<String, ByteArray> = linkedMapOf(
        "rules.json" to "{}\n".toByteArray(),
        "lexicon.txt" to "hola\t10\n".toByteArray(),
        "ngrams.txt" to "son\thola\tmuy\t1\n".toByteArray(),
    ),
    schemaVersion: Int = 1,
): String {
    val entries = files.entries.joinToString(",") { (path, bytes) ->
        """{"path":"$path","size":${bytes.size},"sha256":"${sha256Hex(bytes)}"}"""
    }
    return """{"schema_version":$schemaVersion,"id":"$id","version":"$version","layout":"$layout","license":"CC0-1.0","source":"creacion propia","attribution":"BloodBoard test","files":[$entries]}"""
}

internal fun catalogJson(
    id: String = "es",
    name: String = "Español",
    version: String = "0.2.1",
    layout: String = "qwerty_es",
    url: String = "https://github.com/primigenum/bloodboard/releases/download/v0.2.1/es-0.2.1.zip",
    page: String = "https://github.com/primigenum/bloodboard",
    size: Long = 252922L,
    sha256: String = "2af24ba4ce62ae0274edc86e7dfb4589617a7202f399bf0597a23591c907c849",
    license: String = "CC-BY-2.0-FR",
    source: String = "Tatoeba spa_sentences.tsv (CC BY 2.0 FR) + BloodBoard curated lexicon and n-grams",
    attribution: String = "Tatoeba contributors, CC BY 2.0 FR, https://tatoeba.org; BloodBoard project",
    schemaVersion: Int = 1,
): String {
    @Suppress("UNUSED_VARIABLE")
    val pack = """{"id":"$id","name":"$name","version":"$version","layout":"$layout","url":"$url","page":"$page","size":$size,"sha256":"$sha256","license":"$license","source":"$source","attribution":"$attribution"}"""
    return """{"schema_version":$schemaVersion,"packs":[$pack]}"""
}
