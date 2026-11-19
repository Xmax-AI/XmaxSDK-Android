//
//  LogPayloadFormatter.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Formats logged payloads with credentials and URL signatures redacted.
 */
internal object LogPayloadFormatter {
    private const val REDACTED = "***"

    private val credentialFields = setOf(
        "apikey",
        "authorization",
        "token",
        "roomtoken",
        "rtctoken",
        "accesstoken",
        "refreshtoken",
        "accesskeyid",
        "secretaccesskey",
        "sessiontoken",
        "securitytoken",
        "tmpsecretid",
        "tmpsecretkey",
        "usersig",
        "privatemapkey",
        "privatemapkeywithstringroomid",
    )

    private val credentialQueryParameters = Regex(
        """([?&](?:q-ak|q-signature|x-cos-security-token|x-amz-credential|x-amz-signature|x-amz-security-token|signature|token)=)[^&#\s"']*""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Formats a serialized body using a redacted copy of its JSON.
     *
     * @param body The serialized body.
     * @return The formatted body for logging.
     */
    fun formatBody(body: String): String {
        return try {
            when (body.firstOrNull { !it.isWhitespace() }) {
                '{' -> formatObject(JSONObject(body))
                '[' -> expandSingleEntry(JSONArray(body).apply(::redactArray).toString(2))
                else -> redactQueryParameters(body)
            }
        } catch (
            error: JSONException,
        ) {
            XmaxLogger.localized("无法解析 JSON", "Invalid JSON")
        }
    }

    /**
     * Redacts and formats an object created exclusively for logging.
     *
     * @param value The log-only snapshot whose credential fields may be overwritten.
     * @return The formatted object for logging.
     */
    fun formatObject(value: JSONObject): String =
        expandSingleEntry(value.apply(::redactObject).toString(2))

    /**
     * Expands a nonempty JSON container that the serializer left on one line.
     *
     * @param json The already serialized JSON container.
     * @return Its multiline representation.
     */
    private fun expandSingleEntry(json: String): String {
        if (json.length <= 2 || '\n' in json) {
            return json
        }
        return "${json.first()}\n  ${json.substring(1, json.lastIndex).trim()}\n${json.last()}"
    }

    /**
     * Redacts credential fields in a JSON object created for logging.
     *
     * @param value The object to redact.
     */
    private fun redactObject(value: JSONObject) {
        for (key in value.keys()) {
            val entry = value.get(key)
            val field = key.filter(Char::isLetterOrDigit).lowercase()
            val replacement = when {
                field in credentialFields -> REDACTED
                key == "modelExtra" && entry is String -> redactModelExtra(entry)
                else -> redactValue(entry)
            }
            value.put(key, replacement)
        }
    }

    /**
     * Redacts credential values in the elements of a JSON array created for logging.
     *
     * @param value The array to redact.
     */
    private fun redactArray(value: JSONArray) {
        for (index in 0 until value.length()) {
            value.put(index, redactValue(value.get(index)))
        }
    }

    /**
     * Redacts structured JSON values and credential query parameters in strings.
     *
     * @param value The value to redact.
     * @return The value for logging.
     */
    private fun redactValue(value: Any): Any = when (value) {
        is JSONObject -> value.apply(::redactObject)
        is JSONArray -> value.apply(::redactArray)
        is String -> redactQueryParameters(value)
        else -> value
    }

    /**
     * Redacts a session response extension encoded as a JSON string.
     *
     * @param value The encoded model extension.
     * @return The encoded extension with its credential values redacted.
     */
    private fun redactModelExtra(value: String): String = try {
        JSONObject(value).apply(::redactObject).toString()
    } catch (
        error: JSONException,
    ) {
        REDACTED
    }

    /**
     * Redacts credential values in signed URLs and other query strings.
     *
     * @param value The text to redact.
     * @return The text with credential values redacted.
     */
    fun redactQueryParameters(value: String): String =
        credentialQueryParameters.replace(value) { "${it.groupValues[1]}$REDACTED" }
}
