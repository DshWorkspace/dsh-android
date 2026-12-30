package dev.dsh.mobile

import java.io.Closeable
import java.io.OutputStream

/** 每个文件在同一后台线程串行写入。短写、溢出或关闭失败均不能报告完成。 */
internal class FileOutput(private val stream: OutputStream, size: Long) : Closeable {
    private var remaining = size
    private var closed = false

    fun write(bytes: ByteArray): Boolean {
        check(!closed)
        require(bytes.size <= remaining && (bytes.isNotEmpty() || remaining == 0L))
        stream.write(bytes)
        remaining -= bytes.size
        if (remaining == 0L) close()
        return closed
    }

    override fun close() {
        if (closed) return
        closed = true
        stream.close()
    }
}

/** 网页只能建议文件名，不能指定路径。 */
internal fun suggestedName(value: String): String =
    value.substringAfterLast('/').substringAfterLast('\\')
        .filterNot { it.isISOControl() }.trim().takeUnless { it.isEmpty() || it == "." || it == ".." } ?: "download"
