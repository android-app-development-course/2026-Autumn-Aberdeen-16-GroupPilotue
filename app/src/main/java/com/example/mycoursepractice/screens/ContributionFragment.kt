package com.example.mycoursepractice.screens

import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import org.json.JSONArray
import org.json.JSONObject

/** AI 贡献解读（只发送代号和核算数字）与不可变报告快照列表。 */
class ContributionFragment : LedgerPage("AI 贡献分析与报告") {
    private val poll = Runnable { if (isResumed) render() }
    private var waiting = false

    override fun onPause() {
        view?.removeCallbacks(poll)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (waiting) requireView().postDelayed(poll, 1500)
    }

    override fun render() {
        val root = requireView()
        root.removeCallbacks(poll)
        if (body.childCount == 0) heading("读取贡献核算…", "")
        val pid = Workspace.current.id
        remote(failure = {
            waiting = false
            heading("贡献分析读取失败", it)
            body.button("重新加载") { render() }
        }, call = { get("/projects/$pid/contribution") to list("/projects/$pid/reports") }) { (state, reports) ->
            show(pid, state, reports)
        }
    }

    private fun show(pid: String, state: JSONObject, reports: List<JSONObject>) {
        view?.removeCallbacks(poll)
        val report = state.getJSONObject("report")
        val members = report.rows("members")
        val configured = state.flag("configured")
        val archived = state.flag("archived")
        val explainable = state.flag("explainable")
        val explanation = state.optJSONObject("explanation")
        val job = state.optJSONObject("explanationJob")
        val stamp = state.str("stamp")
        waiting = jobActive(job)

        heading("贡献分析与报告",
            "计划 v${report.optInt("planVersion")} · 全组已确认 ${decimal(report.optDouble("total", 0.0))} 分 · ${members.size} 名成员")
        body.button("刷新核算与报告") { syncPage { render() } }

        val verification = report.optJSONObject("verification")
        if (verification != null && !verification.flag("ok")) {
            body.note("复算发现需核对的问题：\n" + verification.optJSONArray("issues").strings().joinToString("\n") { "· $it" })
        } else {
            body.note("服务端已逐项复算并核对验收记录、验收快照与已批准修正。待验收或争议记录暂不计入已确认积分。")
        }

        body.addView(requireContext().label("成员贡献占比", 18f).serif())
        if (members.isEmpty()) body.note("项目还没有成员。")
        for (member in members) {
            val percent = if (member.isNull("percent")) null else member.getDouble("percent")
            val card = body.card(
                "${member.str("displayName")} · ${decimal(member.optDouble("score", 0.0))} 分",
                (if (percent == null) "全组已确认积分为 0，暂不计算占比" else "贡献占比 ${pct1(percent)}") +
                    if (!member.isNull("leftAt")) " · 已离组" else ""
            )
            for (part in member.rows("breakdown")) {
                val title = Workspace.current.items.find { it.id == part.str("itemId") }?.title
                    ?: part.str("title").ifBlank { "工作项" }
                card.note("· $title · ${part.str("formula")}")
            }
        }

        body.addView(requireContext().label("AI 贡献解读", 18f).serif())
        if (jobActive(job)) {
            body.note(insightWaitingText("贡献解读", job))
            schedulePoll()
        } else if (jobFailed(job)) {
            body.note("上次贡献解读未完成 · ${job?.str("error")}")
        }
        if (explanation != null) {
            if (explanation.flag("stale")) body.note("贡献记录已变化，以下为历史解读，请重新生成。")
            val result = explanation.optJSONObject("result")
            if (result != null) {
                body.note(result.str("summary"))
                body.note("${explanation.str("model")} · ${timestamp(explanation.optLong("createdAt"))} · 仅使用成员与任务代号，不修改正式积分")
                for (row in result.rows("members")) {
                    val card = body.card("${row.str("member")} · ${Workspace.nameOf(row.str("memberId"))}",
                        "模型置信度 · ${confidenceText(row.str("confidence"))}")
                    card.note("主要来源 · ${row.str("summary")}")
                    card.note("核对依据 · ${row.str("evidence")}")
                    card.note("下一步 · ${row.str("next")}")
                }
                for (row in result.rows("tasks")) {
                    val item = Workspace.current.items.find { it.id == row.str("itemId") }
                    body.note("${row.str("task")} · ${item?.title ?: row.str("itemId")} · ${row.str("comment")}")
                }
                val caveats = result.optJSONArray("caveats").strings()
                if (caveats.isNotEmpty()) body.note("注意事项 ·\n" + caveats.joinToString("\n") { "· $it" })
            }
        }
        when {
            !configured -> body.note("后端尚未配置 DeepSeek。仍可生成不含 AI 解读的手工核算报告快照并导出。")
            !explainable -> body.note("成员或工作项数量过多，跳过 AI 解读，直接生成完整核算报告快照。")
            archived -> body.note("项目已归档，不能重新发起贡献解读。")
            !jobActive(job) -> body.button(if (explanation == null) "生成 AI 贡献解读" else "重新生成 AI 贡献解读",
                explanation == null || explanation.flag("stale")) { button ->
                confirm("发送核算数据至 DeepSeek",
                    "只发送成员代号、任务代号、积分、验收比例、分摊比例、争议与修正状态，不发送姓名或任务标题原文。可能产生 API 费用。确认继续？") {
                    remote(button, call = {
                        post("/projects/$pid/contribution/explain", obj("consent" to true, "stamp" to stamp))
                    }) { render() }
                }
            }
        }

        body.addView(requireContext().label("报告快照与导出", 18f).serif())
        body.note("快照保存生成时的完整核算、证据索引和复算结果；生成后不再随项目变化，并带指纹用于完整性校验。")
        if (!archived) {
            body.button("生成报告快照（不含 AI 解读）") { button ->
                createReport(button, pid, false)
            }
            if (explanation != null && !explanation.flag("stale")) {
                body.button("生成报告快照（含当前 AI 解读）", true) { button ->
                    createReport(button, pid, true)
                }
            }
        }
        if (reports.isEmpty()) body.note("尚未生成报告快照。")
        for (row in reports) {
            val card = body.card(
                "报告快照 · 计划 v${row.optInt("planVersion")} · ${timestamp(row.optLong("createdAt"))}",
                "请求人 ${row.str("requesterName")} · 指纹 ${row.str("digest").take(16)}…"
            )
            card.button("查看与导出 JSON") { push(ReportDetailFragment.open(row.str("id"))) }
        }
    }

    private fun createReport(button: android.view.View, pid: String, withExplanation: Boolean) {
        remote(button, call = {
            post("/projects/$pid/reports", obj("includeExplanation" to withExplanation))
        }) { created ->
            notice("报告快照已生成")
            push(ReportDetailFragment.open(created.str("id")))
        }
    }

    private fun schedulePoll() {
        val root = view ?: return
        root.removeCallbacks(poll)
        if (isResumed) root.postDelayed(poll, 1500)
    }

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return List(length()) { optString(it) }
    }
}
