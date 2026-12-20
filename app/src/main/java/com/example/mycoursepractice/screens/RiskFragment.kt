package com.example.mycoursepractice.screens

import android.view.View
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import org.json.JSONArray
import org.json.JSONObject

/** 延期预测、规则风险预警与 AI 动态分工草稿。预测数字始终来自服务端规则。 */
class RiskFragment : LedgerPage("延期预测与风险预警") {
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
        if (body.childCount == 0) heading("计算延期预测…", "")
        val pid = Workspace.current.id
        remote(failure = {
            waiting = false
            heading("风险预警读取失败", it)
            body.button("重新加载") { render() }
        }, call = { get("/projects/$pid/risks") }) { state -> show(state) }
    }

    private fun show(state: JSONObject) {
        view?.removeCallbacks(poll)
        val risks = state.rows("risks")
        val explanation = state.optJSONObject("explanation")
        val adjustment = state.optJSONObject("adjustment")
        val explainJob = state.optJSONObject("explanationJob")
        val adjustJob = state.optJSONObject("adjustmentJob")
        val configured = state.flag("configured")
        val archived = state.flag("archived")
        waiting = jobActive(explainJob) || jobActive(adjustJob)
        val stamp = state.str("stamp")

        heading("延期预警",
            "计划 v${state.optInt("planVersion")} · ${timestamp(state.optLong("generatedAt"))} · ${risks.size} 项预警")

        body.button("重新计算并刷新预警") { syncPage { render() } }
        if (archived) body.note("项目已归档，风险只做展示；解档后可重新计算并生成调整提案。")

        val explained = if (explanation != null && !explanation.flag("stale")) {
            explanation.optJSONObject("result")?.rows("items")?.associateBy { it.str("itemId") }.orEmpty()
        } else emptyMap()
        if (risks.isEmpty()) {
            body.note("当前没有发现延期风险。预测会随进度、截止时间和前置依赖变化自动重算；有上游风险的任务也会被预警。")
        }
        for (risk in risks) {
            val level = when (risk.str("severity")) {
                "high" -> "高风险"
                "medium" -> "中风险"
                else -> "低风险"
            }
            val due = if (risk.isNull("dueAt")) "未设置截止" else "截止 ${timestamp(risk.getLong("dueAt"))}"
            val finish = "预计完成 ${timestamp(risk.optLong("predictedFinishAt"))}"
            val slack = if (risk.isNull("slackHours")) "剩余工作量为粗估"
                else if (risk.getDouble("slackHours") < 0) "超出截止 ${n1(-risk.getDouble("slackHours"))} 小时"
                else "缓冲 ${n1(risk.getDouble("slackHours"))} 小时"
            val card = body.card("$level · ${risk.str("title")}",
                "${Workspace.nameOf(risk.str("ownerId"))} · $slack\n$due\n$finish")
            if (risk.str("severity") == "high")
                (card.getChildAt(0) as? android.widget.TextView)?.setTextColor(requireContext().colorOf(R.color.ochre))
            for (basis in risk.optJSONArray("basis").strings()) card.note("· $basis")
            if (risk.str("pathText").isNotBlank() && risk.str("pathText") != risk.str("title")) card.note("关键路径 · ${risk.str("pathText")}")
            explained[risk.str("itemId")]?.let { entry ->
                card.addView(requireContext().label("AI 解释", 12f, R.color.accent).sans(true))
                card.note(entry.str("explanation"))
                card.note("建议 · ${entry.str("suggestion")}\n模型置信度 · ${confidenceText(entry.str("confidence"))}")
            }
            card.button("打开工作项") { push(ItemDetailFragment.newInstance(risk.str("itemId"))) }
        }

        val ready = state.rows("ready")
        if (ready.isNotEmpty()) {
            body.addView(requireContext().label("当前可推进 · 无延期风险且无阻塞", 18f).serif())
            body.note(ready.joinToString("\n") { row ->
                "· ${row.str("title")} · ${Workspace.nameOf(row.str("ownerId"))} · " +
                    (if (row.isNull("dueAt")) "未设置截止" else timestamp(row.getLong("dueAt")))
            })
        }

        if (archived || risks.isEmpty()) return

        body.addView(requireContext().label("AI 风险解读", 18f).serif())
        if (jobActive(explainJob)) {
            body.note(insightWaitingText("风险解读", explainJob))
            schedulePoll()
        } else if (jobFailed(explainJob)) {
            body.note("上次风险解读未完成 · ${explainJob?.str("error")}")
        }
        if (explanation != null) {
            if (explanation.flag("stale")) body.note("风险资料已变化，以下为历史解读，请重新生成。")
            body.note(explanation.optJSONObject("result")?.str("overall").orEmpty())
            body.note("${explanation.str("model")} · ${timestamp(explanation.optLong("createdAt"))} · 仅解释规则预测，不修改日期或分工")
        }
        if (!configured) {
            body.note("后端尚未配置 DeepSeek，规则预警仍可正常使用，也可在任务或 AI 页面手动调整分工。")
        } else if (!jobActive(explainJob)) {
            val label = if (explanation == null || explanation.flag("stale")) "生成 AI 风险解读" else "重新生成 AI 风险解读"
            body.button(label, explanation == null || explanation.flag("stale")) { button ->
                confirm("发送风险摘要至 DeepSeek", "将发送规则计算的风险等级、原因、前置路径和少量任务标题，可能产生 API 费用。确认已获授权并继续？") {
                    remote(button, call = {
                        post("/projects/${Workspace.current.id}/risks/explain",
                            obj("consent" to true, "stamp" to stamp))
                    }) { render() }
                }
            }
        }

        body.addView(requireContext().label("AI 动态分工调整", 18f).serif())
        body.note("AI 只提出草稿：只能修改未提交任务的负责人、分摊与截止日期。正式调整须由受影响成员确认。")
        if (jobActive(adjustJob)) {
            body.note(insightWaitingText("调整草稿", adjustJob))
            schedulePoll()
        } else if (jobFailed(adjustJob)) {
            body.note("上次调整草稿未完成 · ${adjustJob?.str("error")}")
        }
        if (adjustment != null) showAdjustment(state, adjustment)
        if (!configured) {
            body.note("后端尚未配置 DeepSeek，仍可在 AI 解读与分工页手动调整或创建提案。")
            return
        }
        if (!jobActive(adjustJob)) {
            body.button(
                if (adjustment == null || adjustment.flag("stale")) "生成 AI 动态分工草稿" else "重新生成调整草稿",
                adjustment == null || adjustment.flag("stale")
            ) { button ->
                confirm("发送分工信息至 DeepSeek",
                    "将发送延期风险、未提交任务的标题、分值与当前分工，以及成员代号、技能和空闲时间。请求可能产生 API 费用。继续？") {
                    remote(button, call = {
                        post("/projects/${Workspace.current.id}/adjustment-drafts",
                            obj("consent" to true, "stamp" to stamp))
                    }) { render() }
                }
            }
        }
    }

    private fun showAdjustment(state: JSONObject, adjustment: JSONObject) {
        val result = adjustment.optJSONObject("result") ?: return
        if (adjustment.flag("stale")) body.note("风险或计划已变化，这份草稿仅供查看，请重新生成。")
        body.note(result.str("overall"))
        for (task in result.rows("tasks")) {
            val before = task.optJSONObject("before")
            val after = task.optJSONObject("after")
            val card = body.card("${task.str("task")} · ${task.str("title")}",
                "基于计划 v${adjustment.optInt("baseVersion")} · 模型置信度 ${confidenceText(task.str("confidence"))}")
            if (before != null && after != null) {
                card.note("原分工 · 负责人 ${Workspace.nameOf(before.str("ownerId"))} · ${sharesText(before.optJSONObject("shares"))}\n" +
                    "原截止 · ${dueText(before)}")
                card.addView(requireContext().label(
                    "建议分工 · 负责人 ${Workspace.nameOf(after.str("ownerId"))} · ${sharesText(after.optJSONObject("shares"))}\n" +
                        "建议截止 · ${dueText(after)}", 14f, R.color.accent))
            }
            card.note("理由 · ${task.str("reason")}")
            if (!adjustment.flag("stale") && adjustment.isNull("proposalId")) {
                card.button("仅提交本项调整") { button ->
                    submit(button, state, adjustment, task.str("itemId"))
                }
            }
        }
        if (!adjustment.isNull("proposalId")) {
            body.note("这份草稿已经发起分工提案。")
            body.button("查看提案与回执", true) { push(PlanFragment()) }
        } else if (!adjustment.flag("stale")) {
            body.button("提交全部调整为分工提案", true) { button ->
                submit(button, state, adjustment, null)
            }
        }
    }

    private fun submit(button: View, state: JSONObject, adjustment: JSONObject, itemId: String?) {
        val result = adjustment.optJSONObject("result") ?: return
        val selected = result.optJSONArray("changes").objects().filter {
            itemId == null || it.str("itemId") == itemId
        }
        if (selected.isEmpty()) return notice("没有可提交的调整")
        val array = JSONArray().apply { selected.forEach { put(it) } }
        val count = if (itemId == null) selected.size else 1
        confirm("提交分工调整提案",
            "将把 $count 项调整发送至计划与审批。受影响成员（含发起人）全部同意后才生效；AI 建议本身不会直接改任务。") {
            remote(button, call = {
                post("/adjustment-drafts/${adjustment.str("id")}/propose",
                    obj("reason" to result.str("overall"), "changes" to array))
            }) {
                notice("已创建分工提案")
                push(PlanFragment())
            }
        }
    }

    private fun schedulePoll() {
        val root = view ?: return
        root.removeCallbacks(poll)
        if (isResumed) root.postDelayed(poll, 1500)
    }

    private fun sharesText(shares: JSONObject?) = shares?.keys()?.asSequence()?.joinToString("、") {
        Workspace.nameOf(it) + " " + decimal(shares.getDouble(it)) + "%"
    }.orEmpty().ifBlank { "未分配" }

    private fun dueText(change: JSONObject) =
        if (change.isNull("dueAt")) "未设置" else timestamp(change.getLong("dueAt"))

    private fun JSONArray?.strings(): List<String> {
        if (this == null) return emptyList()
        return List(length()) { optString(it) }
    }

    private fun JSONArray?.objects(): List<JSONObject> {
        if (this == null) return emptyList()
        return List(length()) { optJSONObject(it) }
    }
}
