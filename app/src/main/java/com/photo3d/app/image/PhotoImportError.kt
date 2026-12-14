package com.photo3d.app.image

import android.content.Context
import android.net.Uri
import android.os.Build

/**
 * Turns a failed import into a text the user can read and send back.
 *
 * The text names the real reason, for example "FileNotFoundException: Permission denied",
 * plus the phone model and Android version, so the cause is never hidden.
 */
object PhotoImportError {

    fun describe(context: Context, uri: Uri?, error: Throwable): String = buildString {
        appendLine(error.message ?: "The import stopped without a message.")
        appendLine()

        val reasons = chain(error)
        if (reasons.isNotEmpty()) {
            appendLine("Reasons:")
            reasons.forEach { appendLine("• $it") }
            appendLine()
        }

        appendLine("Link: ${uri ?: "none"}")
        appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("App: ${appVersion(context)}")
    }.trim()

    /** The error and its causes, outermost first, without repeats. */
    fun chain(error: Throwable): List<String> {
        val lines = mutableListOf<String>()
        var current: Throwable? = error
        var guard = 0
        while (current != null && guard < 6) {
            val name = current.javaClass.simpleName.ifBlank { current.javaClass.name }
            val text = "${current.message ?: "no message"} [$name]"
            if (lines.none { it == text }) lines += text
            val next = current.cause
            if (next === current) break
            current = next
            guard++
        }
        return lines
    }

    private fun appVersion(context: Context): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        "${info.versionName} ($code)"
    } catch (t: Throwable) {
        "unknown"
    }
}
