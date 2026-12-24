package io.mo.xatype.ui

import io.mo.xatype.config.AppearancePresetStore.ForkSource
import org.json.JSONObject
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
            for (field in listOf("sourceId", "sourceVersion", "reuseConfirmed"))
                assertTrue(field !in body)
            assertTrue(body.endsWith("--$boundary--\r\n"))
            assertTrue(body.contains("theme.$extension"))
            assertTrue(body.contains("雾樱".toByteArray().toString(Charsets.ISO_8859_1)))
            assertEquals(2, body.split("name=\"previews\"").size - 1)
            assertEquals(2, body.split(image.toString(Charsets.ISO_8859_1)).size - 1)
        }
    }

    @Test fun branchRequiresExplicitPermissionAndUsesRecordedVersion() {
        val origin = ForkSource("original", "原作", 4)
        fun upload(confirmed: Boolean) = ThemeUpload("", "", "", image, listOf(image), origin, confirmed)
        assertThrows(IllegalArgumentException::class.java) { upload(false) }
        val body = ByteArrayOutputStream().also { upload(true).write(it) }.toString("UTF-8")
        for ((name, value) in mapOf("sourceId" to "original", "sourceVersion" to "4", "reuseConfirmed" to "true"))
            assertTrue(body.contains("name=\"$name\"\r\n\r\n$value\r\n"))
    }

    @Test fun listAndDetailAllowHiddenSourcesAndUnversionedChildren() {
        val data = JSONObject().put("id", "a").put("title", "主题").put("author", JSONObject())
            .put("isFork", true).put("source", JSONObject.NULL)
        val list = ThemeStoreClient.Parser.parseTheme(data)
        assertTrue(list.isFork && list.source == null && list.forks.isEmpty())
        val child = JSONObject().put("id", "b").put("title", "副本").put("nickname", "作者")
        data.put("forks", org.json.JSONArray().put(child)).put("version", 9)
            .put("source", JSONObject(child.toString()).put("id", "c").put("version", 3))
        val detail = ThemeStoreClient.Parser.parseTheme(data)
        assertEquals(9, detail.version)
        assertEquals(3, detail.source?.version)
        assertEquals("b", detail.forks.single().id)
    }

    @Test fun forkErrorsGiveRecoveryInstructions() {
        fun message(code: String) = storeErrorMessage(JSONObject().put("code", code).put("message", "其他"))
        assertTrue(message("SOURCE_CHANGED").contains("重新下载"))
        assertTrue(message("SOURCE_UNAVAILABLE").contains("下架"))
        assertTrue(message("UNCHANGED_PACKAGE").contains("修改"))
        assertEquals("其他", message("OTHER"))
    }

    @Test fun invalidUploadIsRejectedBeforeSending() {
        for (pictures in listOf(emptyList(), List(5) { image }, listOf(ByteArray(0)), listOf(ByteArray(5242881)))) {
            assertThrows(IllegalArgumentException::class.java) { ThemeUpload("", "", "", image, pictures) }
        }
        assertThrows(IllegalArgumentException::class.java) { ThemeUpload("", "", "", ByteArray(3145729), listOf(image)) }
        assertThrows(IllegalArgumentException::class.java) { ThemeUpload("", "", "a ".repeat(9), image, listOf(image)) }
    }
}
