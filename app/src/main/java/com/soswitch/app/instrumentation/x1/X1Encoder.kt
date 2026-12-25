package com.soswitch.app.instrumentation.x1

// turns accelerometer events into the x1 byte stream and hands each finished piece to sink in
// order. it does no file io itself, so the service can pass the bytes to its single writer
// thread and the tests can collect them in memory
//
// the size cap is checked one whole block ahead, with room kept for the footer, so a capped
// recording still ends with a valid footer instead of a half written block. every event
// after the cap is counted as refused, which keeps the stop visible in the file itself
//
// not thread safe. the service calls it from the main looper only
class X1Encoder(
    headerJson: String,
    private val blockRecords: Int = DEFAULT_BLOCK_RECORDS,
    private val maxBytes: Long,
    private val sink: (ByteArray) -> Unit
) {
    init {
        require(blockRecords > 0) { "blockRecords must be positive" }
    }

    private val fileHeader = X1Format.encodeFileHeader(headerJson)
    private var chain: ByteArray = X1Format.sha256(null, fileHeader)
    private val pending = X1Format.buffer(blockRecords * X1Format.RECORD_BYTES)
    private var pendingCount = 0
    private var started = false

    var finished = false
        private set
    var capped = false
        private set
    var bytesEmitted = 0L
        private set
    var recordsWritten = 0L
        private set
    var recordsRefused = 0L
        private set
    var blocksWritten = 0
        private set

    init {
        require(
            maxBytes >= fileHeader.size + X1Format.blockBytes(blockRecords) + X1Format.FOOTER_BYTES
        ) { "maxBytes is too small for one block" }
    }

    fun begin() {
        check(!started) { "begin was already called" }
        started = true
        emit(fileHeader)
    }

    // returns false once the recording is capped or finished, and the event is then counted as
    // refused rather than silently lost
    fun add(sensorTimestampNs: Long, arrivalElapsedNs: Long, x: Float, y: Float, z: Float): Boolean {
        check(started) { "begin must be called first" }
        if (finished || capped) {
            recordsRefused++
            return false
        }
        if (pendingCount == 0 && !roomForAnotherBlock()) {
            capped = true
            recordsRefused++
            return false
        }
        pending.putLong(sensorTimestampNs)
            .putLong(arrivalElapsedNs)
            .putFloat(x)
            .putFloat(y)
            .putFloat(z)
        pendingCount++
        recordsWritten++
        if (pendingCount == blockRecords) flushBlock()
        return true
    }

    // writes out a partial block. calling it often makes shorter blocks, which costs 44 bytes
    // each but limits how much a killed process loses
    fun flushBlock() {
        if (pendingCount == 0) return
        val header = X1Format.buffer(X1Format.BLOCK_HEADER_BYTES)
            .put(X1Format.BLOCK_MAGIC)
            .putInt(blocksWritten)
            .putInt(pendingCount)
            .array()
        val records = pending.array().copyOf(pendingCount * X1Format.RECORD_BYTES)
        chain = X1Format.sha256(chain, header, records)
        emit(header + records + chain)
        blocksWritten++
        pendingCount = 0
        pending.clear()
    }

    fun finish(reason: X1EndReason = if (capped) X1EndReason.SIZE_CAP_REACHED else X1EndReason.STOPPED) {
        check(started) { "begin must be called first" }
        if (finished) return
        flushBlock()
        val body = X1Format.buffer(X1Format.FOOTER_BYTES - X1Format.HASH_BYTES)
            .put(X1Format.FOOTER_MAGIC)
            .putInt(blocksWritten)
            .putLong(recordsWritten)
            .putLong(recordsRefused)
            .put(reason.code.toByte())
            .array()
        chain = X1Format.sha256(chain, body)
        emit(body + chain)
        finished = true
    }

    private fun roomForAnotherBlock(): Boolean =
        bytesEmitted + X1Format.blockBytes(blockRecords) + X1Format.FOOTER_BYTES <= maxBytes

    private fun emit(bytes: ByteArray) {
        bytesEmitted += bytes.size
        sink(bytes)
    }

    companion object {
        // about 15 s at the 67 Hz measured in 011 and 013, so a killed process loses at most
        // that much plus whatever the writer thread had not yet written
        const val DEFAULT_BLOCK_RECORDS: Int = 1024
    }
}
