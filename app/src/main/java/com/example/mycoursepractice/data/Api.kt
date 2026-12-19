package com.example.mycoursepractice.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply {
    pairs.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
}
fun JSONArray.rows() = List(length()) { getJSONObject(it) }
fun JSONObject.str(name: String) = if (isNull(name)) "" else getString(name)
fun JSONObject.rows(key: String) = optJSONArray(key)?.rows().orEmpty()
fun JSONObject.flag(name: String) = optBoolean(name) || optInt(name) == 1

class ApiError(val status: Int, val code: String, message: String) : IOException(message)

class Api(val context: Context, val origin: String, val token: String?) {
    private fun request(path: String, method: String, type: String? = null,
                        send: ((OutputStream) -> Unit)? = null, target: Uri? = null): String {
        check(origin.isNotBlank()) { "请配置 HTTPS 服务地址 groupPilotApiUrl" }
        val endpoint = if (path == "/health") path else "/api$path"
        val conn = URL(origin + endpoint).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 6000
            conn.readTimeout = if (target != null || type?.startsWith("multipart") == true) 60000 else 15000
            conn.requestMethod = method
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (send != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", type)
                conn.setChunkedStreamingMode(32 * 1024)
                conn.outputStream.buffered().use(send)
            }
            val status = conn.responseCode
            if (status !in 200..299) {
                val body = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val error = runCatching { JSONObject(body) }.getOrNull()
                throw ApiError(status, error?.str("code").orEmpty(), error?.str("message") ?: "请求失败 ($status)")
            }
            return conn.inputStream.use { input ->
                if (target == null) input.bufferedReader().readText()
                else {
                    val out = context.contentResolver.openOutputStream(target, "wt") ?: error("无法写入文件")
                    out.use { input.copyTo(it) }
                    ""
                }
            }
        } finally { conn.disconnect() }
    }

    fun checkHealth() {
        val health = get("/health")
        check(health.str("status") == "ok" && health.flag("database")) { "服务或数据库未就绪" }
    }

    fun get(path: String) = JSONObject(request(path, "GET"))
    fun list(path: String) = JSONArray(request(path, "GET")).rows()
    fun post(path: String, body: JSONObject = obj()) = write(path, "POST", body)
    fun patch(path: String, body: JSONObject) = write(path, "PATCH", body)
    fun delete(path: String) = JSONObject(request(path, "DELETE"))
    private fun write(path: String, verb: String, data: JSONObject) =
        JSONObject(request(path, verb, "application/json; charset=utf-8", { it.write(data.toString().toByteArray()) }))

    fun save(path: String, uri: Uri) { request(path, "GET", target = uri) }

    fun upload(pid: String, uri: Uri, previousId: String? = null): JSONObject {
        val resolver = context.contentResolver
        val name = if (uri.scheme == "file") uri.lastPathSegment ?: error("文件名为空") else resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: error("无法读取文件名")
        val safe = name.replace(Regex("[\\r\\n\"/\\\\]"), "_")
        val boundary = "GP-" + UUID.randomUUID()
        return JSONObject(request("/projects/$pid/materials", "POST", "multipart/form-data; boundary=$boundary", { out ->
            fun line(s: String) = out.write((s + "\r\n").toByteArray())
            if (previousId != null) {
                line("--$boundary")
                line("Content-Disposition: form-data; name=\"previousId\"")
                line("")
                line(previousId)
            }
            line("--$boundary")
            line("Content-Disposition: form-data; name=\"file\"; filename=\"$safe\"")
            line("Content-Type: application/octet-stream")
            line("")
            val input = resolver.openInputStream(uri) ?: error("无法读取文件")
            input.use {
                val buffer = ByteArray(32768)
                var size = 0
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    size += n
                    check(size <= 20 * 1024 * 1024) { "单个文件不能超过 20 MB" }
                    out.write(buffer, 0, n)
                }
            }
            line("")
            line("--$boundary--")
        }))
    }
}
