package dev.margbug.mydouyin.tv.core

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.RandomAccessFile

/**
 * Captures Go runtime stderr into [STDERR_LOG] so native crashes before or during startCore
 * leave diagnostic output on disk.
 */
object NativeCrash {
    const val STDERR_LOG = "core-stderr.log"
    const val STDERR_PREV = "core-stderr.prev.log"
    private const val TAIL_BYTES = 16 * 1024

    fun redirectStderr(dataDir: File) {
        runCatching {
            rotate(dataDir)
            val fd = Os.open(
                dataDir.resolve(STDERR_LOG).absolutePath,
                OsConstants.O_WRONLY or OsConstants.O_CREAT or OsConstants.O_TRUNC or OsConstants.O_APPEND,
                0x180,
            )
            try {
                Os.dup2(fd, OsConstants.STDERR_FILENO)
            } finally {
                Os.close(fd)
            }
        }
    }

    fun rotate(dataDir: File) {
        val log = dataDir.resolve(STDERR_LOG)
        if (log.length() > 0) log.renameTo(dataDir.resolve(STDERR_PREV))
    }

    fun tail(file: File, lines: Int): List<String> = runCatching {
        RandomAccessFile(file, "r").use { f ->
            val start = maxOf(0L, f.length() - TAIL_BYTES)
            val bytes = ByteArray((f.length() - start).toInt())
            f.seek(start)
            f.readFully(bytes)
            val text = String(bytes, Charsets.UTF_8).lines()
            (if (start > 0) text.drop(1) else text)
                .filter { it.isNotBlank() }
                .takeLast(lines)
        }
    }.getOrDefault(emptyList())
}
