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

import android.content.ClipData
import android.content.ClipboardManager

class GroupOverviewFragment : LedgerPage("小组总览") {
    override fun render() {
        val p = Workspace.current
        val path = "/projects/${p.id}"
        val ctx = requireContext()
        heading(p.groupLabel, "${p.name} · ${p.members.size} 人 · ${p.planVersion}")
        body.metric("项目细则实现", TaskInsights.weightedProgress(p.items.map { TaskEntry(p, it) }))
        body.button("刷新成员与申请") { syncPage { render() } }
        val controls = ctx.column()
        body.addView(controls)
        if (p.manager && !p.archived) {
            controls.button("邀请成员", true) { button ->
                form("定向邀请", listOf("对方登录账号" to "")) { values ->
                    remote(button, call = { post("$path/invitations", obj("account" to values.first())) }) {
                        notice("已发送站内邀请")
                        render()
                    }
                }
            }
            controls.button("生成通用邀请码") { button ->
                remote(button, call = { post("$path/invitations", obj("maxUses" to 10)) }) {
                    notice("邀请码 72 小时内有效，最多使用 10 次")
                    render()
                }
            }
            remote(call = { list("$path/joins") to list("$path/invitations") }) { (joins, invites) ->
                if (controls.parent == null) return@remote
                joins.filter { it.str("status") == "pending" }.forEach { row ->
                    val card = controls.card("入组申请 · ${row.str("displayName")}", row.str("account"))
                    for (approve in listOf(true, false)) card.button(if (approve) "批准" else "拒绝") { button ->
                        remote(button, true, call = { post("/joins/${row.str("id")}/decision", obj("approve" to approve)) }) { render() }
                    }
                }
                invites.filter { !it.flag("revoked") && it.optInt("uses") < it.optInt("maxUses") &&
                    it.optLong("expiresAt") > System.currentTimeMillis() }.forEach { row ->
                    val code = row.str("code")
                    val card = controls.card(if (row.isNull("targetId")) "通用邀请码" else "定向邀请 · ${row.str("account")}",
                        "$code · 到期 ${timestamp(row.getLong("expiresAt"))}")
                    card.button("复制邀请码") {
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("邀请码", code))
                        notice("已复制")
                    }
                    card.button("撤回邀请") { button ->
                        remote(button, call = { delete("/invitations/${row.str("id")}") }) { render() }
                    }
                }
            }
        }
        p.members.forEach { member ->
            val card = body.card("${member.name} · ${member.roleName}",
                listOf(member.account, member.skills, member.availability).filter { it.isNotBlank() }.joinToString(" · "))
            if (p.archived || member.id == Workspace.viewer || !p.manager || member.role == "owner") return@forEach
            val endpoint = "$path/members/${member.id}"
            if (p.role == Role.CREATOR) {
                val promote = member.role == "member"
                card.button(if (promote) "设为管理员" else "改为普通成员") { button ->
                    val change = obj("role" to if (promote) "admin" else "member")
                    confirm("更改权限", member.name) {
                        remote(button, true, call = { patch(endpoint, change) }) { render() }
                    }
                }
            }
            if (p.role == Role.CREATOR || member.role == "member") {
                card.button("请离小组") { button ->
                    confirm("请离 ${member.name}？", "已确认贡献会保留，未完成的工作需先交接。") {
                        remote(button, true, call = { delete(endpoint) }) { render() }
                    }
                }
            }
        }
    }
}
