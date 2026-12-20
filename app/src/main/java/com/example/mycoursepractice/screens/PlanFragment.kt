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

class PlanFragment : LedgerPage("计划与审批") {
    override fun render() {
        val p = Workspace.current
        val path = "/projects/${p.id}"
        heading("计划与审批", "${p.name} · ${p.planVersion} · 相关成员全部确认后生效")
        body.button("刷新记录") { syncPage { render() } }
        remote(call = { list("$path/proposals") to list("$path/plans") }) { (rows, versions) ->
            if (rows.isEmpty()) body.addView(requireContext().label("暂无提案"))
            for (row in rows.sortedBy { it.str("status") != "pending" }) proposal(p, row)
            body.addView(requireContext().label("计划版本", 18f).serif())
            for (plan in versions) {
                val tasks = plan.rows("snapshot")
                val card = body.card("v${plan.getInt("version")} · ${tasks.size} 项 · ${tasks.sumOf { it.optInt("points") }} 分",
                    timestamp(plan.getLong("createdAt")) + " · " + p.nameOf(plan.str("actorId")))
                val full = requireContext().label(tasks.joinToString("\n") { row ->
                    row.str("title") + " · " + p.nameOf(row.str("ownerId")) + " · " +
                        row.optInt("points") + " 分\n" + display(p, "shares", row.optJSONObject("shares"))
                }, 13f).apply { show(false) }
                card.button("展开 / 收起版本") { full.show(full.visibility != View.VISIBLE) }
                card.addView(full)
            }
        }
    }

    private fun display(p: Project, key: String, value: Any?): String {
        if (value == null || value == JSONObject.NULL || value == "") return "未设置"
        return when {
            key == "ownerId" -> p.nameOf(value.toString())
            key == "dueAt" && value is Number -> timestamp(value.toLong())
            key == "shares" && value is JSONObject -> value.keys().asSequence().joinToString("、") {
                p.nameOf(it) + " " + value.getDouble(it) + "%"
            }
            key == "dependencies" && value is JSONArray -> (0 until value.length()).joinToString("、") { i ->
                p.items.find { it.id == value.optString(i) }?.title ?: "历史工作项"
            }.ifEmpty { "无" }
            else -> value.toString()
        }
    }

    private fun delta(p: Project, old: JSONObject, patch: JSONObject): String {
        val fields = mapOf("title" to "标题", "ownerId" to "负责人", "points" to "基础分", "criteria" to "验收标准",
            "shares" to "分摊", "dueAt" to "截止", "delivery" to "交付形式", "location" to "位置",
            "description" to "说明", "dependencies" to "依赖", "accepted" to "验收比例（%）")
        val changes = patch.keys().asSequence().mapNotNull { key ->
            val a = display(p, key, old.opt(key))
            val b = display(p, key, patch.opt(key))
            if (a == b) null else "${fields[key] ?: key} · $a → $b"
        }.joinToString("\n")
        return old.str("title") + "\n" + changes
    }

    private fun proposal(p: Project, row: JSONObject) {
        val kind = row.str("kind")
        val (api, title) = when (kind) {
            "plan" -> "plan-proposals" to "计划调整"
            "offline" -> "contribution-claims" to "线下贡献"
            "dispute" -> "disputes" to "异议"
            else -> "corrections" to "修正"
        }
        val state = mapOf("approved" to "已同意", "rejected" to "已拒绝", "cancelled" to "已撤回", "pending" to "未决")
        val status = row.str("status")
        val card = body.card("$title · ${state[status]}", "${p.nameOf(row.str("authorId"))} · ${row.str("reason")}")
        val diff = if (kind == "plan") {
            val old = row.rows("before")
            row.rows("changes").mapIndexed { i, change ->
                if (change.has("add")) {
                    val after = change.getJSONArray("after")
                    val dependencies = (0 until after.length()).joinToString("、") { "#${after.getInt(it)}" }.ifEmpty { "无" }
                    return@mapIndexed "新增 #${i+1} · 前置 $dependencies\n" +
                        delta(p, JSONObject(), change.getJSONObject("add")).trim()
                }
                val original = old.first { it.str("id") == change.str("itemId") }
                when {
                    change.has("patch") -> delta(p, original, change.getJSONObject("patch"))
                    change.has("split") -> "拆分 " + original.str("title") + " 为\n" + change.rows("split").joinToString("\n") {
                        delta(p, JSONObject(), it)
                    }
                    else -> "删除 " + original.str("title")
                }
            }.joinToString("\n")
        } else delta(p, row.getJSONObject("before"), row.getJSONObject("changes"))
        card.addView(requireContext().label(diff, 14f))
        if (!row.isNull("fileId")) card.button("查看佐证") { push(EvidenceFragment.open(row.str("fileId"))) }
        val votes = row.rows("votes")
        card.addView(requireContext().label(votes.joinToString("  ") {
            p.nameOf(it.str("userId")) + " · " + (state[it.str("decision")] ?: "未投票")
        }, 12f, R.color.muted))
        if (p.archived || status != "pending") return
        fun vote(label: String, payload: JSONObject) {
            card.button(label, label == "同意") { button ->
                confirm(label + title, diff) {
                    remote(button, true, call = { post("/$api/${row.str("id")}/confirm", payload) }) { render() }
                }
            }
        }
        if (votes.any { it.str("userId") == Workspace.viewer && it.isNull("decision") }) {
            vote("同意", obj("approve" to true))
            vote("拒绝", obj("approve" to false))
        }
        if (row.str("authorId") == Workspace.viewer) vote("撤回", obj("cancel" to true))
    }
}
