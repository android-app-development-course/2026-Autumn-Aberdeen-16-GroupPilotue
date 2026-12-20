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

class ProgressFragment : LedgerPage("任务细则与进度") {
    companion object {
        fun open(id: String) = ProgressFragment().apply { arguments = Bundle().apply { putString("item", id) } }
    }

    override fun render() {
        val key = requireArguments().getString("item")!!
        val item = Workspace.items.find { it.id == key } ?: return popBack()
        val path = "/items/$key"
        val canUpdate = !Workspace.locked(item) && !Workspace.current.archived
        heading(item.title, item.standard)
        val pid = Workspace.current.id
        body.button("AI 成果检查") { button ->
            remote(button,call = { list("/projects/$pid/materials") }) { files ->
                val recent = files.groupBy { it.str("seriesId") }.values.map { group -> group.maxBy { it.optInt("version") } }
                if (recent.isEmpty()) return@remote notice("请先在材料页上传成果文件")
                android.app.AlertDialog.Builder(requireContext()).setTitle("选择成果材料")
                    .setItems(recent.map { it.str("name")+" · v"+it.optInt("version") }.toTypedArray()) { _,index ->
                        push(AssessmentFragment.open(recent[index].str("id"),key))
                    }.setNegativeButton("取消",null).show()
            }
        }
        if (canUpdate && item.assigned) {
            if (item.submissionId == null) {
                val start = item.stage == Stage.NOT_STARTED
                body.button(if (start) "开始工作" else "改为待开始") { button ->
                    val payload = obj("version" to item.version, "stage" to if (start) "doing" else "todo")
                    remote(button, true, call = { patch(path, payload) }) { render() }
                }
            }
            body.button("新建个人细则", true) { button ->
                form("量化细则", listOf("标题" to "", "目标数量" to "", "单位" to "项")) { v ->
                    val target = v[1].toIntOrNull() ?: return@form notice("请填写目标整数")
                    val payload = obj("title" to v[0], "target" to target, "unit" to v[2])
                    remote(button, true, call = { post("$path/checkpoints", payload) }) { render() }
                }
            }
            body.button("记录工作进展") { button ->
                form("进度记录", listOf("完成了什么" to "")) { v ->
                    remote(button, true, call = { post("$path/progress", obj("note" to v.first())) }) { render() }
                }
            }
        }
        for (row in item.criteria) {
            val card = body.card(row.title, "${Workspace.nameOf(row.ownerId)} · ${row.achieved} / ${row.target} ${row.unit}")
            if (canUpdate && row.ownerId == Workspace.viewer) card.button("更新数量") { button ->
                form("填报进度", listOf("已完成数量" to row.achieved.toString(), "备注" to "")) { v ->
                    val n = v[0].toIntOrNull() ?: return@form notice("请填写已完成数量")
                    val payload = obj("checkpointId" to row.id, "achieved" to n, "version" to row.version, "note" to v[1])
                    remote(button, true, call = { post("$path/progress", payload) }) { render() }
                }
            }
        }
        remote(call = { list("$path/progress") }) { rows ->
            for (row in rows) {
                val cp = item.criteria.find { it.id == row.str("checkpointId") }
                val info = if (cp == null) "" else "${cp.title} · ${row.optInt("achieved")} ${cp.unit}  "
                val card = body.card("${Workspace.nameOf(row.str("authorId"))} · ${timestamp(row.getLong("createdAt"))}", info + row.str("note"))
                if (!row.isNull("fileId")) card.button("查看附件") { push(EvidenceFragment.open(row.str("fileId"))) }
            }
        }
    }
}

class SubmissionHistoryFragment : LedgerPage("成果与验收记录") {
    companion object {
        fun open(id: String) = SubmissionHistoryFragment().apply { arguments = Bundle().apply { putString("item", id) } }
    }
    override fun render() {
        val id = requireArguments().getString("item")!!
        heading(Workspace.item(id).title, "按提交时间倒序排列 · 原始验收记录")
        remote(call = { list("/items/$id/submissions") }) { rows ->
            for (s in rows) {
                val card = body.card(Workspace.nameOf(s.str("submitterId")) + " · " + timestamp(s.getLong("createdAt")), s.str("note"))
                if (!s.isNull("fileId")) card.button("查看文件与证据") { push(EvidenceFragment.open(s.str("fileId"))) }
                val content = s.str("text").ifBlank { s.str("link") }
                if (content.isNotBlank()) card.addView(requireContext().label(content).apply { setTextIsSelectable(true) })
                if (!s.isNull("link")) card.button("在浏览器打开链接") {
                    val url = android.net.Uri.parse(s.str("link"))
                    if (url.scheme in listOf("https", "http")) runCatching {
                        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url))
                    }.onFailure { notice("没有可用的浏览器") }
                }
                val status = if (s.isNull("accepted")) "待验收" else
                    "${Workspace.nameOf(s.str("reviewerId"))} 验收 ${s.getInt("accepted")}% · ${s.str("reason")}"
                card.addView(requireContext().label(status, 13f, R.color.accent))
            }
        }
    }
}
