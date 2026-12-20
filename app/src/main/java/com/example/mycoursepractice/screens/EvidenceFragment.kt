package com.example.mycoursepractice.screens

import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import org.json.JSONArray
import org.json.JSONObject

import androidx.activity.result.contract.ActivityResultContracts

class EvidenceFragment : LedgerPage("材料与证据") {
    companion object {
        fun open(id: String) = EvidenceFragment().apply { arguments = Bundle().apply { putString("file", id) } }
    }
    private val key get() = requireArguments().getString("file")!!
    private val path get() = "/materials/$key"
    private val poll = Runnable { if (isResumed) render() }
    private val download = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri == null || view == null) return@registerForActivityResult
        val source = "$path/download"
        remote(call = { save(source, uri) }) { notice("原文件已保存") }
    }
    private val replace = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || view == null) return@registerForActivityResult
        val pid = Workspace.current.id
        val previous = key
        heading("上传中…", "正在创建文件版本")
        remote(failure = { notice(it); render() }, call = { upload(pid, uri, previous) }) {
            if (it.flag("duplicate")) notice("该文件与已有版本相同")
            if (it.str("id") == previous) render() else push(open(it.str("id")))
        }
    }

    override fun onPause() { view?.removeCallbacks(poll); super.onPause() }
    override fun onResume() { super.onResume(); if (body.childCount > 2) render() }

    override fun render() {
        val root = requireView()
        root.removeCallbacks(poll)
        val endpoint = path
        if (body.childCount == 0) heading("读取材料…", "")
        remote(failure = { msg -> heading("材料读取失败", msg); body.button("重试") { render() } },
            call = { get("$endpoint/evidence") to list("$endpoint/versions") }) { (data, versions) ->
            val file = data.getJSONObject("file")
            val job = data.getJSONObject("job")
            val anchors = data.rows("anchors")
            val name = file.str("name")
            val version = file.getInt("version")
            heading(name, "v$version · ${file.getLong("size")} 字节 · ${timestamp(file.getLong("createdAt"))}")
            body.addView(requireContext().label(job.jobLabel(), 14f, R.color.accent))
            val processing = job.str("status") in listOf("queued","running")
            if (processing && isResumed) root.postDelayed(poll, 1600)
            body.button(if (file.str("mime").startsWith("audio/")) "语音转写与解读" else "AI 解读与分工", true) { push(AiFragment.open(key)) }
            if (anchors.isNotEmpty()) body.button("AI 成果检查") { push(AssessmentFragment.open(key)) }
            if (versions.size > 1) body.button("版本成果对比") { push(CompareFragment.open(key)) }
            val more = requireContext().column().apply { visibility = View.GONE }
            body.button("文件与版本管理  ▾") { trigger ->
                val expanding = more.visibility != View.VISIBLE
                more.visibility = if (expanding) View.VISIBLE else View.GONE
                (trigger as TextView).text = if (expanding) "文件与版本管理  ▴" else "文件与版本管理  ▾"
            }
            body.addView(more)
            more.button("下载原文件") { download.launch(name) }
            if (!Workspace.current.archived && !processing) {
                more.button("重新解析") { button ->
                    remote(button, call = { post("$endpoint/reparse") }) { render() }
                }
                more.button("手动补充证据") { button -> annotate(file.str("mime"), button) }
                if (versions.firstOrNull()?.str("id") == key &&
                    (Workspace.current.manager || file.str("userId") == Workspace.viewer)) {
                    more.button("上传新版本") { replace.launch(arrayOf("*/*")) }
                }
            }
            for (old in versions.filterNot { it.str("id") == key }) {
                more.button("查看 v${old.optInt("version")} · ${old.str("name")}") { push(open(old.str("id"))) }
            }
            body.addView(requireContext().label("证据 · ${anchors.size} 条", 18f).serif())
            var offset = 0
            fun next() {
                for (entry in anchors.drop(offset).take(20)) {
                    val where = entry.getJSONObject("locator")
                    val index = offset++
                    val title = locationText(where) + if (entry.isNull("authorId")) "" else " · 人工标注"
                    body.button(title + "\n" + entry.str("text").take(90)) { push(RequirementFragment.open(key, entry.str("id"), index)) }
                }
                if (offset < anchors.size) body.button("继续加载") { button -> body.removeView(button); next() }
            }
            next()
        }
    }

    private fun annotate(mime: String, button: View) {
        val fields = when {
            mime.startsWith("audio/") -> listOf("startMs" to "起始毫秒", "endMs" to "结束毫秒")
            mime.contains("presentationml") -> listOf("slide" to "幻灯片序号")
            mime.contains("wordprocessingml") || mime == "text/plain" -> listOf("paragraph" to "段落序号")
            else -> listOf("page" to "页码")
        }
        val endpoint = path
        form("添加证据", fields.map { it.second to if (mime.startsWith("image/")) "1" else "" } + ("原文或记录" to "")) { values ->
            val payload = obj("text" to values.last())
            fields.forEachIndexed { i, pair ->
                payload.put(pair.first, values[i].toIntOrNull() ?: return@form notice("定位字段必须为整数"))
            }
            remote(button, call = { post("$endpoint/evidence", payload) }) { render() }
        }
    }
}

internal fun locationText(where: JSONObject): String = when {
    where.has("startMs") -> "${where.getLong("startMs") / 1000.0} – ${where.getLong("endMs") / 1000.0} 秒"
    where.has("slide") -> "幻灯片 ${where.optInt("slide")}"
    where.has("paragraph") -> "段落 ${where.optInt("paragraph")}"
    where.has("confidence") -> "截图 · OCR 置信度 ${where.optInt("confidence")}%"
    else -> "第 ${where.optInt("page")} 页"
}
