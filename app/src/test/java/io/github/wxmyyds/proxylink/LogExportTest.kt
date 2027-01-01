package io.github.wxmyyds.proxylink

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogExportTest {
    private val resolver get() = RuntimeEnvironment.getApplication().contentResolver
    private val document = Uri.parse("content://example.invalid/documents/sample")

    @Test fun writesOnlyTheSelectedSnapshotAsUtf8AndClosesTheDocument() {
        val output = object : ByteArrayOutputStream() {
            var closed = false
            override fun close() { closed = true; super.close() }
        }
        shadowOf(resolver).registerOutputStream(document, output)
        val snapshot = "11:22:33 [WARNING] 合成文本\n11:22:31 [INFO] 第二行"
        writeLogDocument(resolver, document, snapshot)
        assertArrayEquals(snapshot.toByteArray(Charsets.UTF_8), output.toByteArray())
        assertTrue(output.closed)
    }

    @Test fun neverWritesToAFilePathOrReportsFailedWritesAsSuccess() {
        val file = Uri.parse("file:///example.txt")
        val output = ByteArrayOutputStream()
        shadowOf(resolver).registerOutputStream(file, output)
        assertThrows(IOException::class.java) { writeLogDocument(resolver, file, "test") }
        assertEquals(0, output.size())
        shadowOf(resolver).registerOutputStream(document, object : OutputStream() {
            override fun write(b: Int) { throw IOException() }
        })
        assertThrows(IOException::class.java) { writeLogDocument(resolver, document, "test") }
    }
}
