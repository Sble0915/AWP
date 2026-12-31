package com.awp.mobile.core

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

data class PkgEntry(
    val name: String,
    val offset: Long,
    val length: Int,
)

class PkgArchive(
    val file: File,
    val magic: String,
    val dataOffset: Long,
    val entries: List<PkgEntry>,
) {
    fun findEntry(name: String): PkgEntry? {
        val norm = name.replace('\\', '/')
        return entries.firstOrNull { it.name.replace('\\', '/') == norm }
    }

    fun readEntry(entry: PkgEntry): ByteArray {
        val buf = ByteArray(entry.length)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(dataOffset + entry.offset)
            raf.readFully(buf)
        }
        return buf
    }

    fun readAll(): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>(entries.size)
        RandomAccessFile(file, "r").use { raf ->
            for (entry in entries) {
                val buf = ByteArray(entry.length)
                raf.seek(dataOffset + entry.offset)
                raf.readFully(buf)
                result[entry.name.replace('\\', '/')] = buf
            }
        }
        return result
    }
}

sealed class PkgEntrySource(val name: String, val length: Long) {
    class BytesSource(name: String, val data: ByteArray) : PkgEntrySource(name, data.size.toLong())
    class FileSource(name: String, val file: File) : PkgEntrySource(name, file.length())
}

object PkgFormat {
    private val PC_MAGIC_RE = Regex("""^PKGV(\d{4})$""")

    fun deriveMobileMagic(pcMagic: String, default: String = "PKGM0020"): String {
        if (pcMagic.startsWith("PKGM") && pcMagic.length == 8) return pcMagic
        val m = PC_MAGIC_RE.matchEntire(pcMagic) ?: return default
        val pcVer = m.groupValues[1].toInt()
        val mbVer = maxOf(14, pcVer - 4)
        return "PKGM" + mbVer.toString().padStart(4, '0')
    }

    private fun readUInt32LE(raf: RandomAccessFile): Int {
        val b = ByteArray(4)
        raf.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
    }

    fun readPkg(file: File): PkgArchive {
        val fileSize = file.length()
        RandomAccessFile(file, "r").use { raf ->
            if (fileSize < 12) throw IllegalArgumentException("${file.name}: file too small")
            val magicLen = readUInt32LE(raf)
            if (magicLen <= 0 || magicLen > 64) {
                throw IllegalArgumentException("${file.name}: unexpected magic length $magicLen")
            }
            val magicBytes = ByteArray(magicLen)
            raf.readFully(magicBytes)
            val magic = String(magicBytes, StandardCharsets.US_ASCII)
            if (!magic.startsWith("PKGV") && !magic.startsWith("PKGM")) {
                throw IllegalArgumentException("${file.name}: unsupported magic '$magic'")
            }

            val entryCount = readUInt32LE(raf)
            if (entryCount < 0 || entryCount > 200_000) {
                throw IllegalArgumentException("${file.name}: suspicious entry count $entryCount")
            }

            val entries = ArrayList<PkgEntry>(entryCount)
            for (i in 0 until entryCount) {
                val nameLen = readUInt32LE(raf)
                if (nameLen < 0 || nameLen > 4096) {
                    throw IllegalArgumentException("${file.name}: suspicious entry name length $nameLen")
                }
                val nameBytes = ByteArray(nameLen)
                raf.readFully(nameBytes)
                val name = String(nameBytes, StandardCharsets.UTF_8)
                val offset = readUInt32LE(raf).toLong() and 0xFFFFFFFFL
                val length = readUInt32LE(raf)
                if (length < 0) {
                    throw IllegalArgumentException("${file.name}: negative entry length for '$name'")
                }
                entries.add(PkgEntry(name, offset, length))
            }

            val dataOffset = raf.filePointer
            for (entry in entries) {
                val end = dataOffset + entry.offset + entry.length
                if (end > fileSize) {
                    throw IllegalArgumentException(
                        "${file.name}: entry '${entry.name}' extends past EOF ($end > $fileSize)"
                    )
                }
            }
            return PkgArchive(file, magic, dataOffset, entries)
        }
    }

    private fun writeUInt32LE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    fun writePkgStreaming(
        outputFile: File,
        sources: List<PkgEntrySource>,
        magic: String = "PKGM0020",
        sortEntries: Boolean = true,
    ): File {
        outputFile.parentFile?.mkdirs()
        val dedup = LinkedHashMap<String, PkgEntrySource>(sources.size)
        for (src in sources) {
            val normName = src.name.replace('\\', '/')
            dedup[normName] = src
        }
        val orderedNames = if (sortEntries) dedup.keys.sorted() else dedup.keys.toList()

        val header = ByteArrayOutputStream()
        val magicBytes = magic.toByteArray(StandardCharsets.US_ASCII)
        writeUInt32LE(header, magicBytes.size)
        header.write(magicBytes)
        writeUInt32LE(header, orderedNames.size)

        var offset = 0L
        for (name in orderedNames) {
            val src = dedup.getValue(name)
            if (src.length < 0L || src.length > Int.MAX_VALUE.toLong()) {
                throw IllegalArgumentException("Entry '$name' exceeds PKGM single-entry limit (${src.length} bytes)")
            }
            if (offset > 0xFFFFFFFFL) {
                throw IllegalArgumentException("PKGM archive exceeds 4GB offset limit at '$name'")
            }
            val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
            writeUInt32LE(header, nameBytes.size)
            header.write(nameBytes)
            writeUInt32LE(header, offset.toInt())
            writeUInt32LE(header, src.length.toInt())
            offset += src.length
        }

        val copyBuf = ByteArray(64 * 1024)
        BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024).use { bos ->
            bos.write(header.toByteArray())
            for (name in orderedNames) {
                when (val src = dedup.getValue(name)) {
                    is PkgEntrySource.BytesSource -> bos.write(src.data)
                    is PkgEntrySource.FileSource -> {
                        FileInputStream(src.file).use { fis ->
                            var read = fis.read(copyBuf)
                            while (read != -1) {
                                bos.write(copyBuf, 0, read)
                                read = fis.read(copyBuf)
                            }
                        }
                    }
                }
            }
        }
        return outputFile
    }

    fun writePkg(
        outputFile: File,
        files: Map<String, ByteArray>,
        magic: String = "PKGM0020",
        sortEntries: Boolean = true,
    ): File {
        val sources = files.map { (name, data) -> PkgEntrySource.BytesSource(name, data) }
        return writePkgStreaming(outputFile, sources, magic = magic, sortEntries = sortEntries)
    }
}
