package io.mo.xatype.dict

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class OnlineDictClientTest {
    @Test fun `failed lookups use the correct release asset for each source`() {
        val ice = OnlineDictClient.forDownload(OnlineDictSource.RIME_ICE) { throw IOException("HTTP 403") }
        val wanxiang = OnlineDictClient.forDownload(OnlineDictSource.WANXIANG) { throw SocketTimeoutException() }
        assertEquals("https://github.com/iDvel/rime-ice/releases/latest/download/cn_dicts.zip", ice.url)
        assertEquals("https://github.com/amzxyz/rime-wanxiang-data/releases/download/dict-nightly/dicts.zip", wanxiang.url)
        assertEquals("", ice.version)
    }

    @Test fun `successful lookup preserves metadata and digest`() {
        val release = OnlineDictClient.Release("v1", "daily", "https://example.org", 42, "abc")
        assertEquals(release, OnlineDictClient.forDownload(OnlineDictSource.RIME_ICE) { release })
    }

    @Test fun `socket errors become short Chinese messages without addresses`() {
        assertEquals("无法连接 GitHub，请检查网络后重试",
            OnlineDictClient.describe(ConnectException("failed to connect to api.github.com/198.18.0.22 (port 443)")))
        assertEquals("连接 GitHub 超时，请检查网络后重试", OnlineDictClient.describe(SocketTimeoutException("timeout")))
        assertEquals("无法解析 GitHub 地址，请检查网络", OnlineDictClient.describe(UnknownHostException("api.github.com")))
    }

    @Test fun `own Chinese messages are kept and unknown English ones are hidden`() {
        assertEquals("下载不完整，请重试", OnlineDictClient.describe(IOException("下载不完整，请重试")))
        assertEquals("网络异常，请稍后重试", OnlineDictClient.describe(IOException("unexpected end of stream")))
    }
}
