package io.mo.xatype.ui

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeUploadTest {
    private val image = byteArrayOf(0, 1, -1)

    @Test fun multipartPreservesFilesAndFields() {
        for ((bytes, extension) in listOf("{}".toByteArray() to "json", byteArrayOf(80, 75, 3, 4) to "zip")) {
            val upload = ThemeUpload("雾樱", "测试", "浅色，简约", bytes, listOf(image, image))
            val out = ByteArrayOutputStream()
            upload.write(out)
            val body = out.toByteArray().toString(Charsets.ISO_8859_1)
            val boundary = upload.contentType.substringAfter("boundary=")
            assertTrue(body.endsWith("--$boundary--\r\n"))
            assertTrue(body.contains("theme.$extension"))
            assertTrue(body.contains("雾樱".toByteArray().toString(Charsets.ISO_8859_1)))
            assertEquals(2, body.split("name=\"previews\"").size - 1)
            assertEquals(2, body.split(image.toString(Charsets.ISO_8859_1)).size - 1)
        }
    }

    @Test fun invalidUploadIsRejectedBeforeSending() {
        for (pictures in listOf(emptyList(), List(5) { image }, listOf(ByteArray(0)), listOf(ByteArray(5242881)))) {
            assertThrows(IllegalArgumentException::class.java) { ThemeUpload("", "", "", image, pictures) }
        }
        assertThrows(IllegalArgumentException::class.java) { ThemeUpload("", "", "", ByteArray(3145729), listOf(image)) }
        assertThrows(IllegalArgumentException::class.java) { ThemeUpload("", "", "a ".repeat(9), image, listOf(image)) }
    }
}
