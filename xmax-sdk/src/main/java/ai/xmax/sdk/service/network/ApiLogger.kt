//
//  ApiLogger.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.service.network

import ai.xmax.sdk.ErrorMessageFormatter
import ai.xmax.sdk.LogPayloadFormatter
import ai.xmax.sdk.XmaxLogger

/**
 * Formats API requests and responses for diagnostics, with credential values redacted.
 */
internal object ApiLogger {
    /**
     * Logs the request and its HTTP response at the level matching the operation outcome.
     *
     * @param method The HTTP method.
     * @param path The request path relative to the API base URL.
     * @param requestBody The serialized request body, or null if absent.
     * @param response The received HTTP response.
     * @param durationMs The request duration, in milliseconds.
     * @param successful Whether the operation succeeded.
     */
    fun logResponse(
        method: ApiMethod,
        path: String,
        requestBody: String?,
        response: ApiHttpResponse,
        durationMs: Long,
        successful: Boolean,
    ) {
        val message = { responseMessage(method, path, requestBody, response, durationMs) }
        if (successful) {
            XmaxLogger.api.debug(message = message)
        } else {
            XmaxLogger.api.error(message = message)
        }
    }

    /**
     * Logs a request that failed before receiving an HTTP response.
     *
     * @param method The HTTP method.
     * @param path The request path relative to the API base URL.
     * @param requestBody The serialized request body, or null if absent.
     * @param error The operation failure or SDK error.
     * @param durationMs The request duration, in milliseconds.
     */
    fun logFailure(
        method: ApiMethod,
        path: String,
        requestBody: String?,
        error: Throwable,
        durationMs: Long,
    ) {
        XmaxLogger.api.error(
            message = {
                "${method.wireValue} ${LogPayloadFormatter.redactQueryParameters(path)}\n" +
                    "├─ ${XmaxLogger.localized("耗时：", "Duration: ")}$durationMs ms\n" +
                    requestBodyMessage(requestBody) +
                    "├─ ${XmaxLogger.localized("响应：未收到", "Response: none received")}\n" +
                    "└─ ${XmaxLogger.localized("原因：", "Reason: ")}" +
                    LogPayloadFormatter.redactQueryParameters(ErrorMessageFormatter.format(error))
            },
        )
    }

    /**
     * Formats the HTTP status, duration, request body, and response body in log order.
     *
     * @param method The HTTP method.
     * @param path The request path relative to the API base URL.
     * @param requestBody The serialized request body, or null if absent.
     * @param response The received HTTP response.
     * @param durationMs The request duration, in milliseconds.
     * @return The formatted API exchange.
     */
    fun responseMessage(
        method: ApiMethod,
        path: String,
        requestBody: String?,
        response: ApiHttpResponse,
        durationMs: Long,
    ): String = buildString {
        appendLine("${method.wireValue} ${LogPayloadFormatter.redactQueryParameters(path)}")
        appendLine("├─ ${XmaxLogger.localized("状态：", "Status: ")}${response.statusCode}")
        appendLine("├─ ${XmaxLogger.localized("耗时：", "Duration: ")}$durationMs ms")
        append(requestBodyMessage(requestBody))
        val responseSummary = "${XmaxLogger.localized("响应：", "Response: ")}${response.body.size} bytes"
        if (response.body.isEmpty()) {
            append("└─ $responseSummary")
        } else {
            append(
                XmaxLogger.formatBodySection(
                    heading = responseSummary,
                    body = LogPayloadFormatter.formatBody(response.body.toString(Charsets.UTF_8)),
                ),
            )
        }
    }

    /**
     * Formats the request body in the log tree.
     *
     * @param requestBody The serialized request body, or null if absent.
     * @return The formatted request section.
     */
    private fun requestBodyMessage(
        requestBody: String?,
    ): String = buildString {
        val heading = XmaxLogger.localized("请求：", "Request: ")
        if (requestBody == null) {
            appendLine("├─ $heading${XmaxLogger.localized("无请求体", "no body")}")
        } else {
            appendLine(
                XmaxLogger.formatBodySection(
                    heading = heading,
                    body = LogPayloadFormatter.formatBody(requestBody),
                    isLastSection = false,
                ),
            )
        }
    }
}
