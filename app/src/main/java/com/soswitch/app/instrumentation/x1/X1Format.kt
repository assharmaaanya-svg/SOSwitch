package com.soswitch.app.instrumentation.x1

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

// layout of an x1 recording, version 1, all integers little endian
//
//   file header  magic "SOSWX1\0\0", u16 format version, u32 header length, header json
//   block        "BLK1", u32 block index, u32 record count, records, 32 byte sha-256
//   footer       "END1", u32 block count, u64 record count, u64 records refused,
//                u8 end reason, 32 byte sha-256
//   record       i64 sensor timestamp ns, i64 arrival elapsed ns, f32 x, f32 y, f32 z
//
// each hash covers the previous hash followed by the bytes before it, and the first block
// chains from the hash of the file header. so a changed byte, a missing or reordered block
// and a header swapped from another file all break the chain, and a file without a footer
// is known to have been cut off rather than mistaken for a complete one
object X1Format {
    const val FORMAT_VERSION: Int = 1
    const val RECORD_BYTES: Int = 28
    const val HASH_BYTES: Int = 32
    const val BLOCK_HEADER_BYTES: Int = 12
    const val FOOTER_BYTES: Int = 4 + 4 + 8 + 8 + 1 + HASH_BYTES

    val FILE_MAGIC: ByteArray = byteArrayOf(0x53, 0x4F, 0x53, 0x57, 0x58, 0x31, 0, 0)
    val BLOCK_MAGIC: ByteArray = "BLK1".toByteArray(Charsets.US_ASCII)
    val FOOTER_MAGIC: ByteArray = "END1".toByteArray(Charsets.US_ASCII)

    fun blockBytes(records: Int): Int = BLOCK_HEADER_BYTES + records * RECORD_BYTES + HASH_BYTES

    fun sha256(previous: ByteArray?, vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        if (previous != null) digest.update(previous)
        for (part in parts) digest.update(part)
        return digest.digest()
    }

    fun buffer(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    fun encodeFileHeader(headerJson: String): ByteArray {
        val json = headerJson.toByteArray(Charsets.UTF_8)
        return buffer(FILE_MAGIC.size + 2 + 4 + json.size)
            .put(FILE_MAGIC)
            .putShort(FORMAT_VERSION.toShort())
            .putInt(json.size)
            .put(json)
            .array()
    }
}

enum class X1EndReason(val code: Int) {
    STOPPED(0),
    SIZE_CAP_REACHED(1);

    companion object {
        fun of(code: Int): X1EndReason? = entries.firstOrNull { it.code == code }
    }
}

data class X1Record(
    val sensorTimestampNs: Long,
    val arrivalElapsedNs: Long,
    val x: Float,
    val y: Float,
    val z: Float
)
