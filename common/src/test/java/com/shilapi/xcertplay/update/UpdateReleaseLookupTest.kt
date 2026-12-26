package com.shilapi.xcertplay.update

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class UpdateReleaseLookupTest {
    @Test fun defaultChannelUsesCnGiteeReleaseAndKeepsItsApk() {
        val calls = mutableListOf<String>()
        val release = UpdateReleaseLookup.latest("0.2.17-cn.2", "DiPlay/test") { url ->
            calls.add(url.toString())
            FakeConnection(url, gitee("v0.2.17-cn.3"))
        }

        assertEquals(listOf(UpdateClient.GITEE_RELEASES_URL), calls)
        assertEquals("v0.2.17-cn.3", release?.tagName)
        assertEquals("https://gitee.com/oneeyear/DiPlay-CN/releases/download/DiPlay-cn-v0.2.17-cn.3.apk", release?.apkUrl)
    }

    @Test fun fallsBackToCnGithubWhenGiteeIsBehind() {
        val calls = mutableListOf<String>()
        val release = UpdateReleaseLookup.latest("0.2.17-cn.2", "DiPlay/test") { url ->
            calls.add(url.toString())
            FakeConnection(url, if (url.host == "gitee.com") gitee("v0.2.17-cn.2")
                else "[${gitee("v0.2.17-cn.3")}]" )
        }

        assertEquals(listOf(UpdateClient.GITEE_RELEASES_URL, UpdateClient.GITHUB_RELEASES_URL), calls)
        assertTrue(release!!.apkUrl.contains("v0.2.17-cn.3"))
    }

    @Test fun allFourChannelsHandleSuccessTimeoutAndMissingAssets() {
        for (channel in 0..3) {
            val sources = UpdateChannels.sources(channel)
            val json = gitee("v0.2.23-cn.1").replace("gitee.com/oneeyear", "github.com/serein-morii")
            val first = UpdateReleaseLookup.latest("0.2.22-cn.2", "test", channel) { url ->
                assertEquals(sources.first().releasesUrl, url.toString())
                FakeConnection(url, json)
            }!!
            assertTrue(first.apkUrl.startsWith(sources.first().assetPrefix + "https://github.com/"))
            assertTrue(first.checksumsUrl.startsWith(sources.first().assetPrefix + "https://github.com/"))
            val calls = mutableListOf<String>()
            val last = UpdateReleaseLookup.latest("0.2.22-cn.2", "test", channel) { url ->
                calls.add(url.toString())
                if (calls.size == 1) throw java.net.SocketTimeoutException()
                FakeConnection(url, if (calls.size == sources.size) json else "[]")
            }
            assertEquals(sources.map { it.releasesUrl }, calls)
            assertEquals("v0.2.23-cn.1", last?.tagName)
            assertTrue(last!!.apkUrl.startsWith("https://github.com/"))
            val failure = runCatching {
                UpdateReleaseLookup.latest("0.2.22-cn.2", "test", channel) { throw java.net.SocketTimeoutException() }
            }
            assertTrue(failure.exceptionOrNull() is java.net.SocketTimeoutException)
        }
    }

    private fun gitee(tag: String): String = """{
        "tag_name":"$tag",
        "assets":[
          {"name":"DiPlay-cn-$tag.apk","browser_download_url":"https://gitee.com/oneeyear/DiPlay-CN/releases/download/DiPlay-cn-$tag.apk"},
          {"name":"DiPlay-cn-$tag.apk.sha256","browser_download_url":"https://gitee.com/oneeyear/DiPlay-CN/releases/download/DiPlay-cn-$tag.apk.sha256"}
        ]
    }"""

    private class FakeConnection(url: URL, private val body: String) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getInputStream(): InputStream = ByteArrayInputStream(body.toByteArray())
    }
}
