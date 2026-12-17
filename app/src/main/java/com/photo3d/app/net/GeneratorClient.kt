package com.photo3d.app.net

import android.util.Base64
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Calls the Photo3D generation server (see server/server.py) that wraps Hunyuan3D 2.1
 * or TRELLIS.2. The server returns a GLB file directly, or a JSON object with a
 * download link.
 */
object GeneratorClient {

    class Generated(val glb: ByteArray, val engine: String)

    /**
     * @param serverUrl base address, for example http://192.168.1.20:8000
     * @param engine "hunyuan3d" or "trellis2"
     * @param photos ordered list of (view name, JPEG bytes); the first photo is the front
     */
    fun generate(
        serverUrl: String,
        engine: String,
        photos: List<Pair<String, ByteArray>>,
        onProgress: (String) -> Unit = {},
    ): Generated {
        var base = serverUrl.trim()
        if (base.isEmpty()) throw IllegalStateException("Set the server address first (Home screen).")
        if (!base.startsWith("http://") && !base.startsWith("https://")) base = "http://$base"
        base = base.trimEnd('/')
        if (photos.isEmpty()) throw IllegalStateException("Add at least the front photo.")
        onProgress("Uploading photos…")

        val boundary = "----Photo3D" + UUID.randomUUID().toString().replace("-", "")
        val conn = (URL("$base/generate").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            doInput = true
            connectTimeout = 30_000
            readTimeout = 300_000
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "model/gltf-binary, application/json")
        }

        try {
            BufferedOutputStream(conn.outputStream).use { out ->
                fun field(name: String, value: String) {
                    out.write("--$boundary\r\n".toByteArray())
                    out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray())
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.write("\r\n".toByteArray())
                }
                fun file(name: String, fileName: String, bytes: ByteArray) {
                    out.write("--$boundary\r\n".toByteArray())
                    out.write("Content-Disposition: form-data; name=\"$name\"; filename=\"$fileName\"\r\n".toByteArray())
                    out.write("Content-Type: image/jpeg\r\n\r\n".toByteArray())
                    out.write(bytes)
                    out.write("\r\n".toByteArray())
                }
                field("engine", engine)
                field("views", photos.joinToString(",") { it.first })
                for ((view, bytes) in photos) file(view, "$view.jpg", bytes)
                out.write("--$boundary--\r\n".toByteArray())
                out.flush()
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.readBytes()?.let { String(it, Charsets.UTF_8) } ?: ""
                val msg = runCatching { JSONObject(err).optString("error") }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: err.take(300).ifBlank { "no message" }
                throw IllegalStateException("Server error $code: $msg")
            }
            val contentType = conn.contentType ?: ""
            val body = conn.inputStream.readBytes()
            val glb: ByteArray = if (contentType.contains("json")) {
                val json = JSONObject(String(body, Charsets.UTF_8))
                val error = json.optString("error")
                if (error.isNotBlank()) throw IllegalStateException("Server error: $error")
                when {
                    json.has("glb_url") -> {
                        onProgress("Downloading the model…")
                        download(json.getString("glb_url"))
                    }
                    json.has("glb_base64") -> Base64.decode(json.getString("glb_base64"), Base64.DEFAULT)
                    json.has("model_glb") -> {
                        val obj = json.opt("model_glb")
                        val url = when (obj) {
                            is String -> obj
                            is JSONObject -> obj.optString("url")
                            else -> ""
                        }
                        if (url.isBlank()) throw IllegalStateException("Server returned no model link.")
                        onProgress("Downloading the model…")
                        download(url)
                    }
                    else -> throw IllegalStateException("Server returned no model.")
                }
            } else {
                body
            }
            if (glb.size < 12 || glb[0] != 'g'.code.toByte() || glb[1] != 'l'.code.toByte()) {
                throw IllegalStateException(
                    "The server did not return a GLB model (${glb.size} bytes, $contentType).",
                )
            }
            return Generated(glb, engine)
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 180_000
            instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode !in 200..299) throw IOException("Download failed (${conn.responseCode}).")
            return conn.inputStream.readBytes()
        } finally {
            conn.disconnect()
        }
    }

    /** Quick reachability test for the Home screen. */
    fun ping(serverUrl: String): String {
        var base = serverUrl.trim()
        if (base.isEmpty()) throw IllegalStateException("Set the server address first.")
        if (!base.startsWith("http://") && !base.startsWith("https://")) base = "http://$base"
        val conn = (URL("${base.trimEnd('/')}/health").openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
        }
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readBytes()?.toString(Charsets.UTF_8) ?: ""
            if (code !in 200..299) throw IllegalStateException("Server error $code: ${body.take(200)}")
            val json = JSONObject(body)
            return "Server OK. Default engine: ${json.optString("engine_default", "?")}"
        } finally {
            conn.disconnect()
        }
    }
}
