package com.soswitch.app.instrumentation.x1

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class X1Integrity {
    // a footer was found and every hash in the chain matched
    COMPLETE,

    // the chain matched as far as it goes but the file ends without a footer, which is what a
    // killed process or a pull taken during recording leaves behind
    TRUNCATED,

    // a hash, magic number or count did not match, so nothing after that point can be trusted
    CORRUPT
}

data class X1File(
    val formatVersion: Int,
    val headerJson: String,
    val records: List<X1Record>,
    val blocks: Int,
    val integrity: X1Integrity,
    val endReason: X1EndReason?,
    val recordsRefused: Long?,
    val problem: String?
)

// reads an x1 recording and checks the hash chain. records from blocks that verified are
// kept even when a later block fails, and integrity says how far the file can be trusted
object X1Reader {

    fun read(bytes: ByteArray): X1File {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(X1Format.FILE_MAGIC.size)
        try {
            buf.get(magic)
        } catch (e: BufferUnderflowException) {
            return corrupt(0, "", emptyList(), 0, "file shorter than the magic number")
        }
        if (!magic.contentEquals(X1Format.FILE_MAGIC)) {
            return corrupt(0, "", emptyList(), 0, "not an x1 file")
        }
        val version: Int
        val json: String
        try {
            version = buf.short.toInt() and 0xFFFF
            val length = buf.int
            if (length < 0 || length > buf.remaining()) {
                return corrupt(0, "", emptyList(), 0, "header length out of range")
            }
            val jsonBytes = ByteArray(length)
            buf.get(jsonBytes)
            json = String(jsonBytes, Charsets.UTF_8)
        } catch (e: BufferUnderflowException) {
            return corrupt(0, "", emptyList(), 0, "file header cut off")
        }
        if (version != X1Format.FORMAT_VERSION) {
            return corrupt(version, json, emptyList(), 0, "unsupported format version $version")
        }

        var chain = X1Format.sha256(null, bytes.copyOfRange(0, buf.position()))
        val records = ArrayList<X1Record>()
        var blocks = 0

        while (true) {
            if (buf.remaining() == 0) {
                return X1File(version, json, records, blocks, X1Integrity.TRUNCATED, null, null,
                    "no footer")
            }
            if (buf.remaining() < 4) {
                return X1File(version, json, records, blocks, X1Integrity.TRUNCATED, null, null,
                    "file ends inside a block")
            }
            val start = buf.position()
            val tag = ByteArray(4).also { buf.get(it) }

            if (tag.contentEquals(X1Format.FOOTER_MAGIC)) {
                if (buf.remaining() < X1Format.FOOTER_BYTES - 4) {
                    return X1File(version, json, records, blocks, X1Integrity.TRUNCATED, null,
                        null, "file ends inside the footer")
                }
                val footerBlocks = buf.int
                val footerRecords = buf.long
                val refused = buf.long
                val reasonCode = buf.get().toInt() and 0xFF
                val body = bytes.copyOfRange(start, buf.position())
                val hash = ByteArray(X1Format.HASH_BYTES).also { buf.get(it) }
                chain = X1Format.sha256(chain, body)
                if (!hash.contentEquals(chain)) {
                    return corrupt(version, json, records, blocks, "footer hash mismatch")
                }
                if (footerBlocks != blocks || footerRecords != records.size.toLong()) {
                    return corrupt(version, json, records, blocks, "footer counts disagree")
                }
                if (buf.remaining() != 0) {
                    return corrupt(version, json, records, blocks, "bytes after the footer")
                }
                return X1File(version, json, records, blocks, X1Integrity.COMPLETE,
                    X1EndReason.of(reasonCode), refused,
                    if (X1EndReason.of(reasonCode) == null) "unknown end reason $reasonCode" else null)
            }

            if (!tag.contentEquals(X1Format.BLOCK_MAGIC)) {
                return corrupt(version, json, records, blocks, "bad block magic at byte $start")
            }
            if (buf.remaining() < 8) {
                return X1File(version, json, records, blocks, X1Integrity.TRUNCATED, null, null,
                    "file ends inside a block header")
            }
            val index = buf.int
            val count = buf.int
            if (index != blocks) {
                return corrupt(version, json, records, blocks, "block $index found where $blocks was expected")
            }
            if (count <= 0) {
                return corrupt(version, json, records, blocks, "block $index has $count records")
            }
            val payload = count.toLong() * X1Format.RECORD_BYTES
            if (payload + X1Format.HASH_BYTES > buf.remaining()) {
                return X1File(version, json, records, blocks, X1Integrity.TRUNCATED, null, null,
                    "file ends inside block $index")
            }
            val headerAndRecords = bytes.copyOfRange(start, buf.position() + payload.toInt())
            val blockRecords = ArrayList<X1Record>(count)
            repeat(count) {
                blockRecords.add(X1Record(buf.long, buf.long, buf.float, buf.float, buf.float))
            }
            val hash = ByteArray(X1Format.HASH_BYTES).also { buf.get(it) }
            chain = X1Format.sha256(chain, headerAndRecords)
            if (!hash.contentEquals(chain)) {
                return corrupt(version, json, records, blocks, "hash mismatch in block $index")
            }
            records.addAll(blockRecords)
            blocks++
        }
    }

    private fun corrupt(version: Int, json: String, records: List<X1Record>, blocks: Int, why: String) =
        X1File(version, json, records, blocks, X1Integrity.CORRUPT, null, null, why)
}
