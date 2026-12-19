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

class ProjectSettingsFragment : LedgerPage("项目设置") {
    override fun render() {
        val p = Workspace.current
        val path = "/projects/${p.id}"
        heading(p.name, "${Workspace.courseLabel} · ${p.groupLabel} · ${p.totalPoints} 分")
        body.button("成员 · 邀请与入组审批", true) { push(GroupOverviewFragment()) }
        body.button("计划版本与变更提案") { push(PlanFragment()) }
        body.button("项目操作记录") { push(AuditFragment()) }
        if (p.manager && !p.archived) {
            body.button("修改项目名与组名") { button ->
                form("项目资料", listOf("项目名称" to p.name, "组名" to p.groupLabel)) { names ->
                    remote(button, true, call = { patch(path, obj("name" to names[0], "groupName" to names[1])) }) { render() }
                }
            }
            body.button("加入需审批 · " + if (p.requireApproval) "开" else "关") { button ->
                remote(button, true, call = { patch(path, obj("requireApproval" to !p.requireApproval)) }) { render() }
            }
        }
        if (p.role == Role.CREATOR) {
            val label = if (p.archived) "取消归档" else "归档项目"
            body.button(label) { button ->
                confirm(label, "归档期间项目仅供查看。") {
                    remote(button, true, call = { patch(path, obj("archived" to !p.archived)) }) { render() }
                }
            }
        } else if (!p.archived) body.button("退出项目") { button ->
            confirm("退出项目", "历史贡献会保留。") {
                remote(button, true, call = { post("$path/leave") }) {} // Refresh clears the selection and returns to the library.
            }
        }
        body.button("切换项目") { tabHost()?.openLibrary() }
    }
}

class AuditFragment : LedgerPage("操作记录") {
    override fun render() {
        val p = Workspace.current
        heading("项目操作记录", p.name)
        remote(call = {
            val events = mutableListOf<JSONObject>()
            do {
                val after = events.lastOrNull()?.optLong("sequence") ?: 0L
                val page = list("/projects/${p.id}/audit?after=$after")
                events.addAll(page)
            } while (page.size == 500)
            events
        }) { events ->
            events.asReversed().forEach { row ->
                val card = body.card("${p.nameOf(row.str("actorId"))} · ${row.str("action")}",
                    timestamp(row.getLong("createdAt")) + " · " + row.str("subjectId"))
                val info = row.optJSONObject("details")
                if (info != null && info.length() > 0) card.addView(requireContext().label(info.toString(2), 12f))
            }
        }
    }
}
