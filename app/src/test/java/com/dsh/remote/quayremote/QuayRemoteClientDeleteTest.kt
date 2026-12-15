package com.dsh.remote.quayremote

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuayRemoteClientDeleteTest {

    @Test
    fun deleteHost_usesQueryEndpointWithCookieAndEncodedHostId() {
        var method = ""
        var url = ""
        var cookie = ""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            method = request.method
            url = request.url.toString()
            cookie = request.header("Cookie").orEmpty()
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """
                    {"ok":true,"hostId":"del-a/remote2","deleted":true,"hosts":[
                      {"hostId":"del-a/remote1","label":"A 主机","online":true}
                    ]}
                    """.trimIndent().toResponseBody("application/json".toMediaType()),
                )
                .build()
        }.build()

        val result = runBlocking {
            QuayRemoteClient("https://quaybot.cc.cd", http)
                .deleteHost("dsh_hub_user=token", "del-a/remote2")
        }

        assertEquals("DELETE", method)
        assertEquals("https://quaybot.cc.cd/api/account/hosts?hostId=del-a%2Fremote2", url)
        assertEquals("dsh_hub_user=token", cookie)
        assertTrue(result.ok)
        assertEquals(listOf("del-a/remote1"), result.hosts.map { it.hostId })
    }

    @Test
    fun deleteHost_fallsBackToLegacyRevokeWhenServerRejectsDelete() {
        val calls = mutableListOf<String>()
        var revokeBody = ""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            calls += "${request.method} ${request.url.encodedPath}"
            val (code, body) = when {
                request.method == "DELETE" -> 405 to """{"ok":false,"error":"method_not_allowed"}"""
                request.url.encodedPath == "/api/account/hosts/revoke" -> {
                    revokeBody = request.body?.let { okio.Buffer().apply { it.writeTo(this) }.readUtf8() }.orEmpty()
                    200 to """{"ok":true,"status":200,"hostId":"del-a/remote2"}"""
                }
                else -> 200 to """{"ok":true,"hosts":[{"hostId":"del-a/remote1","online":true}]}"""
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()

        val result = runBlocking {
            QuayRemoteClient("https://quaybot.cc.cd", http)
                .deleteHost("dsh_hub_user=token", "del-a/remote2")
        }

        assertTrue(result.ok)
        assertEquals(listOf("del-a/remote1"), result.hosts.map { it.hostId })
        assertEquals(
            listOf(
                "DELETE /api/account/hosts",
                "POST /api/account/hosts/revoke",
                "GET /api/account/hosts",
            ),
            calls,
        )
        assertTrue(revokeBody.contains("del-a/remote2"))
    }

    @Test
    fun deleteHost_mapsServerErrorWithoutThrowing() {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(404)
                .message("Not Found")
                .body(
                    """{"ok":false,"status":404,"error":"host_not_found","message":"设备不存在"}"""
                        .toResponseBody("application/json".toMediaType()),
                )
                .build()
        }.build()

        val result = runBlocking {
            QuayRemoteClient("https://quaybot.cc.cd", http)
                .deleteHost("dsh_hub_user=token", "del-a/remote2")
        }

        assertFalse(result.ok)
        assertEquals("设备不存在或不属于当前账号", result.error)
    }
}
