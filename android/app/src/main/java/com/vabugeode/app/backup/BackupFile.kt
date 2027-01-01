package com.vabugeode.app.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Uncompressed, bounded stream. No paths or serialized JVM objects are accepted. */
internal object BackupFile {
    private const val MAGIC = "POLYMER-HIKES-1"
    private const val DIGEST_SIZE = 32
    const val MAX_SIZE = 512L * 1024 * 1024

    suspend fun write(file: File, body: suspend DataOutputStream.() -> Unit) {
        val hash = MessageDigest.getInstance("SHA-256")
        file.outputStream().use { raw ->
            val sink = object : OutputStream() {
                private var remaining = MAX_SIZE - DIGEST_SIZE
                override fun write(b: Int) {
                    require(remaining-- > 0)
                    raw.write(b)
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    require(len <= remaining)
                    remaining -= len
                    raw.write(b, off, len)
                }
            }
            val out = DataOutputStream(DigestOutputStream(sink, hash).buffered())
            out.writeUTF(MAGIC)
            out.body()
            out.flush()
            raw.write(hash.digest())
            raw.fd.sync()
        }
    }

    /** Check the entire private snapshot before any changes to Room or media. */
    fun verify(file: File) {
        require(file.length() in (DIGEST_SIZE + 1L)..MAX_SIZE)
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val input = DigestInputStream(stream, hash)
            val buffer = ByteArray(64 * 1024)
            var remaining = file.length() - DIGEST_SIZE
            while (remaining > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                require(n > 0)
                remaining -= n
            }
            val expected = ByteArray(DIGEST_SIZE)
            DataInputStream(stream).readFully(expected)
            require(MessageDigest.isEqual(hash.digest(), expected) && stream.read() == -1)
        }
    }

    /** Repeated syncs without changes must not evict the last distinct snapshot. */
    fun sameContents(current: File, previous: File): Boolean {
        if (current.length() != previous.length()) return false
        return runCatching {
            current.inputStream().buffered().use { left ->
                previous.inputStream().buffered().use { right ->
                    val a = ByteArray(64 * 1024)
                    val b = ByteArray(a.size)
                    var equal = true
                    while (equal) {
                        val n = left.read(a)
                        if (n == -1) break
                        equal = right.read(b) == n && a.contentEquals(b)
                    }
                    equal
                }
            }
        }.getOrDefault(false)
    }

    // A gap can be discovered only at the last mark. Revisit this one entry on the
    // same private file descriptor without retaining up to 250,000 packets in memory.
    private class Buffer(val source: java.io.FileInputStream) : java.io.BufferedInputStream(source) {
        fun offset(): Long = source.channel.position() - (count - pos)
        fun seek(offset: Long) {
            source.channel.position(offset)
            count = 0
            pos = 0
            markpos = -1
        }
    }

    class Reader private constructor(private val data: Buffer) : DataInputStream(data) {
        constructor(file: File) : this(Buffer(file.inputStream()))
        fun offset(): Long = data.offset()
        fun seek(offset: Long) = data.seek(offset)
    }

    suspend fun <T> readVerified(file: File, body: suspend Reader.() -> T): T {
        return Reader(file).use { input ->
            require(input.readUTF() == MAGIC)
            input.body().also {
                input.readFully(ByteArray(DIGEST_SIZE))
                require(input.read() == -1)
            }
        }
    }

    fun copy(input: InputStream, output: OutputStream, limit: Long = MAX_SIZE): Long {
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
            val n = input.read(buffer)
            if (n == -1) return copied
            require(n > 0 && copied + n <= limit)
            output.write(buffer, 0, n)
            copied += n
        }
    }
}
