package dev.dsh.mobile

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class FileOutputTest {
    @Test fun binaryAndFinalClose() {
        var closed = false
        val sink = object : ByteArrayOutputStream() {
            override fun close() { closed = true }
        }
        val bytes = ByteArray(2_190_024) { it.toByte() }
        val out = FileOutput(sink, bytes.size.toLong())
        assertFalse(out.write(bytes.copyOfRange(0, 262144)))
        assertFalse(closed)
        assertTrue(out.write(bytes.copyOfRange(262144, bytes.size)))
        assertTrue(closed)
        assertArrayEquals(bytes, sink.toByteArray())
        assertThrows(IllegalStateException::class.java) { out.write(byteArrayOf(1)) }
    }

    @Test fun zeroOverflowAbortAndWriteFailure() {
        assertTrue(FileOutput(ByteArrayOutputStream(), 0).write(byteArrayOf()))
        val sink = ByteArrayOutputStream()
        val out = FileOutput(sink, 2)
        assertThrows(IllegalArgumentException::class.java) { out.write(byteArrayOf(1, 2, 3)) }
        assertEquals(0, sink.size())
        assertFalse(out.write(byteArrayOf(1)))
        out.close()
        assertThrows(IllegalStateException::class.java) { out.write(byteArrayOf(2)) }
        val broken = object : ByteArrayOutputStream() {
            override fun close() { throw IOException("write failed") }
        }
        assertThrows(IOException::class.java) { FileOutput(broken, 1).write(byteArrayOf(1)) }
    }

    @Test fun pageCannotChoosePath() {
        assertEquals("a.apk", suggestedName("../../a.apk"))
        assertEquals("文档.txt", suggestedName("C:\\dir\\文档\u0000.txt"))
        for (name in listOf("..", " ", "/", "/./.")) assertEquals("download", suggestedName(name))
    }
}
