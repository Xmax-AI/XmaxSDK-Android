//
//  XmaxLoggerTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import ai.xmax.sdk.service.network.ApiHttpResponse
import ai.xmax.sdk.service.network.ApiLogger
import ai.xmax.sdk.service.network.ApiMethod
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

public class XmaxLoggerTest {
    private val entries = mutableListOf<LogEntry>()

    @Before
    public fun setUp() {
        entries.clear()
        XmaxLogger.configure(XmaxLoggerOption.none)
        XmaxLogger.setSinkForTesting { level, tag, message ->
            entries += LogEntry(level, tag, message)
        }
    }

    @After
    public fun tearDown() {
        XmaxLogger.configure(XmaxLoggerOption.none)
        XmaxLogger.setSinkForTesting(null)
    }

    @Test
    public fun `formats every line with prefixes and ends the log entry with a blank line`() {
        assertEquals(
            "[Xmax][API] Request\n[Xmax][API] └─ Status: 200\n\n",
            XmaxLogger.api.formattedMessage("Request\n└─ Status: 200"),
        )
        assertEquals(
            "[Xmax][Realtime] Ready\n\n",
            XmaxLogger.realtime.formattedMessage("Ready"),
        )
    }

    @Test
    public fun `trailing line breaks do not accumulate extra blank lines`() {
        for (suffix in listOf("", "\n", "\n\n", "\r\n", "\r\n\r\n")) {
            assertEquals("[Xmax][RTC] Stats\n\n", XmaxLogger.rtc.formattedMessage("Stats$suffix"))
        }
    }

    @Test
    public fun `every log level writes the same blank line separator`() {
        XmaxLogger.configure(XmaxLoggerOption.all)
        XmaxLogger.realtime.debug(message = { "debug" })
        XmaxLogger.realtime.info(message = { "info\n" })
        XmaxLogger.realtime.warn(message = { "warn\r\n" })
        XmaxLogger.realtime.error(message = { "error" })

        assertEquals(4, entries.size)
        assertTrue(entries.all { it.message.endsWith("\n\n") && !it.message.endsWith("\n\n\n") })
    }

    @Test
    public fun `only enabled logger options write to sink`() {
        var disabledMessageEvaluated = false
        XmaxLogger.configure(XmaxLoggerOption.business)

        XmaxLogger.rtc.debug(
            message = {
                disabledMessageEvaluated = true
                "performance"
            },
            option = XmaxLoggerOption.performance,
        )
        XmaxLogger.api.info(message = { "business" })

        assertFalse(disabledMessageEvaluated)
        assertEquals(1, entries.size)
        assertEquals(XmaxLogLevel.INFO, entries.single().level)
        assertEquals("XmaxSDK", entries.single().tag)
        assertEquals("[Xmax][API] business\n\n", entries.single().message)

        XmaxLogger.configure(XmaxLoggerOption.all)
        XmaxLogger.rtc.debug(
            message = { "performance" },
            option = XmaxLoggerOption.performance,
        )
        assertTrue(entries.last().message.contains("[Xmax][RTC] performance"))
    }

    @Test
    public fun `client applies logger options from configuration`() {
        XmaxClient(
            XmaxConfiguration(
                apiKey = "key",
                loggerOptions = XmaxLoggerOption.business,
            ),
        )

        XmaxLogger.realtime.info(message = { "connected" })

        assertEquals("[Xmax][Realtime] connected\n\n", entries.single().message)
    }

    @Test
    public fun `client selects log detail language from environment`() {
        assertEquals("原因：", XmaxLogger.localized("原因：", "Reason: "))

        XmaxClient(
            XmaxConfiguration(
                apiKey = "key",
                environment = XmaxEnvironment.GLOBAL,
            ),
        )
        assertEquals("Reason: ", XmaxLogger.localized("原因：", "Reason: "))
        val response = ApiHttpResponse(200, """{"success":true}""".toByteArray())
        val globalMessage = ApiLogger.responseMessage(ApiMethod.GET, "/health", null, response, 12)
        assertTrue(globalMessage.contains("Request: no body"))
        assertTrue(globalMessage.contains("Status: 200"))
        assertTrue(globalMessage.contains("Duration: 12 ms"))
        assertTrue(globalMessage.contains("Response: "))
        assertFalse(globalMessage.contains("状态："))

        XmaxClient(XmaxConfiguration(apiKey = "key"))
        assertEquals("原因：", XmaxLogger.localized("原因：", "Reason: "))
        val chinaMessage = ApiLogger.responseMessage(ApiMethod.GET, "/health", null, response, 12)
        assertTrue(chinaMessage.contains("状态：200"))
    }

    private data class LogEntry(
        val level: XmaxLogLevel,
        val tag: String,
        val message: String,
    )
}
