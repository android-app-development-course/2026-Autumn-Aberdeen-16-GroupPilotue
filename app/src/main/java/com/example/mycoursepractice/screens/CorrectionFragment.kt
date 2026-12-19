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

class CorrectionFragment : LedgerPage("修正与异议") {
    companion object {
        fun newInstance(item: String) = CorrectionFragment().apply {
            arguments = Bundle().apply { putString("item", item) }
        }
    }

    override fun render() {
        val p = Workspace.current
        val task = Workspace.item(requireArguments().getString("item")!!)
        heading(task.title, "基础分 ${task.points} · 已验收 ${task.accepted}% · ${p.nameOf(task.ownerId)}")
        val ctx = requireContext()
        val type = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, listOf("修正申请", "异议（冻结计分）", "线下贡献"))
        }
        body.addView(type)
        body.addView(ctx.label("申请原因与依据"))
        val reason = body.input("请说明需要调整的内容")
        body.addView(ctx.label("验收比例（%）与标准"))
        val accepted = body.input("0–100", task.accepted.toString(), true)
        val standard = body.input("验收标准", task.standard)
        body.addView(ctx.label("实际分摊 · 合计 100%"))
        val shares = p.people.filter { it.role != "former" || task.shareOf(it.id) > 0 }.associate { member ->
            body.addView(ctx.label(member.name, 12f, R.color.muted))
            member.id to body.input("分摊百分比", decimal(kotlin.math.round(task.shareOf(member.id) * 10000) / 100))
        }
        val files = Spinner(ctx)
        var materials = emptyList<JSONObject>()
        body.addView(files)
        remote(call = { list("/projects/${p.id}/materials") }) { rows ->
            materials = rows
            files.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item,
                listOf("附加已有材料（可选）") + rows.map { it.str("name") + " v" + it.optInt("version") })
        }
        body.button("发起申请", true) { button ->
            val endpoint = listOf("corrections", "disputes", "contribution-claims")[type.selectedItemPosition]
            val actual = JSONObject()
            var changed = false
            for ((user, field) in shares) {
                val value = field.text.toString().toDoubleOrNull()
                if (value == null || value !in 0.0..100.0) return@button notice("分摊比例无效")
                if (value > 0) actual.put(user, value)
                if (kotlin.math.abs(task.shareOf(user) * 100 - value) > 0.000001) changed = true
            }
            val changes = obj()
            if (changed) changes.put("shares", actual)
            if (endpoint != "contribution-claims") {
                val n = accepted.text.toString().toIntOrNull() ?: return@button notice("请填写整数百分比")
                if (n != task.accepted) changes.put("accepted", n)
                if (standard.text.toString() != task.standard) changes.put("criteria", standard.text.toString())
            }
            if (changes.length() == 0) return@button notice("请填写需要修改的值，线下贡献需调整分摊")
            val payload = obj("itemId" to task.id, "reason" to reason.text.toString(), "changes" to changes)
            materials.getOrNull(files.selectedItemPosition - 1)?.let { payload.put("fileId", it.str("id")) }
            remote(button, true, call = { post("/projects/${p.id}/$endpoint", payload) }) {
                notice("已提交，请到收件箱参与确认")
                popBack()
            }
        }
    }
}
