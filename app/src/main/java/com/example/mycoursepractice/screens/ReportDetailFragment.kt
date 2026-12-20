package com.example.mycoursepractice.screens

import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import org.json.JSONArray
import org.json.JSONObject

/** 不可变贡献报告快照：展示同时可导出包含完整性校验字段的 JSON。 */
class ReportDetailFragment : LedgerPage("贡献报告快照") {
    companion object {
        fun open(id: String) = ReportDetailFragment().apply { arguments = Bundle().apply { putString("id", id) } }
    }

    private val reportId get() = requireArguments().getString("id")!!
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null || view == null) return@registerForActivityResult
        val id = reportId
        remote(call = { save("/reports/$id", uri) }) { notice("报告快照 JSON 已导出") }
    }

    override fun render() {
        if (body.childCount == 0) heading("读取报告快照…", "")
        remote(failure = {
            heading("报告快照读取失败", it)
            body.button("重新加载") { render() }
        }, call = { get("/reports/$reportId") }) { envelope -> show(envelope) }
    }

    private fun show(envelope: JSONObject) {
        val data = envelope.getJSONObject("data")
        val members = data.rows("members")
        val items = data.rows("items")
        val verification = data.optJSONObject("verification")
        val integrity = envelope.flag("integrity")
        val ai = data.optJSONObject("aiExplanation")
        heading("贡献报告快照",
            "计划 v${envelope.optInt("planVersion")} · ${timestamp(envelope.optLong("createdAt"))} · " +
                "全组已确认 ${decimal(data.optDouble("total", 0.0))} 分")
        body.note("快照编号 ${envelope.str("id")}\n数据指纹 ${envelope.str("digest")}")
        body.addView(requireContext().label(
            if (integrity) "完整性校验通过 · 快照内容与指纹一致" else "完整性校验失败 · 内容与指纹不一致，请谨慎使用",
            14f, if (integrity) R.color.accent else R.color.ochre
        ))
        if (verification != null && !verification.flag("ok")) {
            body.note("生成时复算问题：\n" + verification.optJSONArray("issues").strings().joinToString("\n") { "· $it" })
        }
        body.note("规则 · ${data.str("rule")}\n核算时间 · ${timestamp(data.optLong("generatedAt"))} · 快照不会随项目后续变化而改写")
        body.button("导出完整 JSON 快照", true) { export.launch("GroupPilot-report-${reportId.take(8)}.json") }

        body.addView(requireContext().label("成员占比与公式", 18f).serif())
        for (member in members) {
            val percent = if (member.isNull("percent")) null else member.getDouble("percent")
            val card = body.card(
                "${member.str("displayName")} · ${decimal(member.optDouble("score", 0.0))} 分",
                if (percent == null) "全组已确认积分为 0，不计算占比" else "贡献占比 ${pct1(percent)} · 已确认"
            )
            for (part in member.rows("breakdown")) card.note("· ${part.str("formula")}")
        }

        body.addView(requireContext().label("任务明细 · ${items.size} 项", 18f).serif())
        val visible = items.take(60)
        body.note(visible.joinToString("\n\n") { line ->
            val status = when (line.str("status")) {
                "confirmed" -> "已确认"
                "disputed" -> "争议未计分"
                else -> "待验收未计分"
            }
            "· ${line.str("title")} · 基础 ${line.optInt("basePoints")} 分 · $status\n  ${line.str("formula")}"
        })
        if (items.size > visible.size) body.note("其余 ${items.size - visible.size} 项请导出完整 JSON 查看。")

        body.addView(requireContext().label("AI 贡献解读", 18f).serif())
        if (ai == null) {
            body.note("此快照不包含 AI 贡献解读，仅包含可核对的手工核算数据。")
        } else {
            body.note("${ai.str("model")} · ${timestamp(ai.optLong("createdAt"))} · 快照冻结内容")
            body.note(ai.str("summary"))
            for (row in ai.rows("members")) {
                val card = body.card("${row.str("member")} · ${Workspace.nameOf(row.str("memberId"))}",
                    "模型置信度 · ${confidenceText(row.str("confidence"))}")
                card.note("主要来源 · ${row.str("summary")}")
                card.note("核对依据 · ${row.str("evidence")}")
                card.note("下一步 · ${row.str("next")}")
            }
            for (row in ai.rows("tasks")) {
                val item = items.find { it.str("itemId") == row.str("itemId") }
                body.note("${row.str("task")} · ${item?.str("title") ?: row.str("itemId")} · ${row.str("comment")}")
            }
            val caveats = ai.optJSONArray("caveats").strings()
            if (caveats.isNotEmpty()) body.note("注意事项 ·\n" + caveats.joinToString("\n") { "· $it" })
        }
    }

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return List(length()) { optString(it) }
    }
}
