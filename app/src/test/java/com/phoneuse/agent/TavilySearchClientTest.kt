package com.phoneuse.agent

import com.phoneuse.model.ToolResult
import com.phoneuse.screen.CompressedScreen
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TavilySearchClientTest {
    @Test fun sharedClientInterceptorSeesSearchRequest() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setBody("""{"results":[{"title":"Example","url":"https://example.test/","content":"A result"}]}"""),
            )
            val intercepted = AtomicBoolean(false)
            val shared = OkHttpClient.Builder().addInterceptor { chain ->
                intercepted.set(true)
                chain.proceed(chain.request().newBuilder().url(server.url("/search")).build())
            }.build()
            val context = object : ToolContext {
                override val screen: CompressedScreen? = null
                override suspend fun settled(head: String, afterTool: String?, launched: String?) = ToolResult(head, null, null, null)
            }
            val args = Json.parseToJsonElement("""{"query":"test query"}""").jsonObject
            val result = TavilySearchModule(shared).run("web_search", args, context)
            assertTrue("Expected the result returned through the injected client", result.output.contains("Example"))
            assertTrue("Expected the injected shared-client interceptor to see the request", intercepted.get())
            assertEquals("/search", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }
}
