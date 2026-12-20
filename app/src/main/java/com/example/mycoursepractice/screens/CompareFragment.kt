package com.example.mycoursepractice.screens

import android.os.Bundle
import android.widget.LinearLayout
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import org.json.JSONObject

/** 同一份材料的版本对比：结构化差异 + 两版逐字引文，点击可回到证据定位。 */
class CompareFragment : LedgerPage("版本成果对比") {
    companion object {
        fun open(file: String) = CompareFragment().apply { arguments = Bundle().apply { putString("file", file) } }
    }

    private val file get() = requireArguments().getString("file")!!
    private val poll = Runnable { if (isResumed) render() }
    private var waiting = false
    private var selected = ""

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
        if (body.childCount == 0) heading("读取可对比版本…", "")
        val endpoint = "/materials/$file/compare" + if (selected.isBlank()) "" else "?previousId=$selected"
        remote(failure = {
            waiting = false
            heading("版本对比读取失败", it)
            body.button("重新加载") { render() }
        }, call = { get(endpoint) }) { state -> show(state) }
    }

    private fun show(state: JSONObject) {
        view?.removeCallbacks(poll)
        val current = state.getJSONObject("current")
        val previous = state.optJSONObject("previous")
        val job = state.optJSONObject("job")
        val configured = state.flag("configured")
        val archived = state.flag("archived")
        val canCompare = state.flag("canCompare")
        val stamp = state.str("stamp")
        if (selected.isBlank() && previous != null) selected = previous.str("id")
        waiting = jobActive(job)
        val older = state.rows("versions").filter { it.optInt("version") < current.optInt("version") }

        heading("版本成果对比",
            "${current.str("name")} · 当前 v${current.optInt("version")} · 计划 v${state.optInt("planVersion")}")
        body.note("上传者 ${current.str("uploaderName")} · ${timestamp(current.optLong("createdAt"))} · " +
            "${current.optInt("anchors")} 条可引用原文")
        if (older.isEmpty()) {
            body.note("还没有更早的历史版本。上传新版本后，可在这里选择两版并生成差异。")
            return
        }
        body.note("选择要对比的较早版本：")
        val index = older.indexOfFirst { it.str("id") == selected }.coerceAtLeast(0)
        body.choices(older.map {
            "v${it.optInt("version")} · ${timestamp(it.optLong("createdAt"))} · ${it.optInt("anchors")} 条原文"
        }, index) { choice ->
            selected = older[choice].str("id")
            render()
        }
        if (previous == null) return

        val selectedLabel = "v${previous.optInt("version")} → v${current.optInt("version")}"
        if (!state.flag("canCompare") && !state.str("reason").isBlank()) body.note("暂不可对比 · ${state.str("reason")}")
        if (jobActive(job)) {
            body.note(insightWaitingText("版本对比", job))
            schedulePoll()
        } else if (jobFailed(job)) {
            body.note("上次版本对比未完成 · ${job?.str("error")}")
        }
        if (!configured) body.note("后端尚未配置 DeepSeek。仍可在这里切换版本并查看原文证据。")

        val result = state.optJSONObject("result")
        val resultBody = result?.optJSONObject("result")
        if (result != null && resultBody != null) {
            body.addView(requireContext().label("对比结论 · $selectedLabel", 18f).serif())
            if (result.flag("stale")) body.note("所选版本、原文或任务资料已变化，以下为历史对比结论，请重新生成。")
            body.note(resultBody.str("summary"))
            val counts = resultBody.optJSONObject("counts")
            body.note("新增 ${counts?.optInt("added") ?: 0} 项 · 已解决 ${counts?.optInt("resolved") ?: 0} 项 · " +
                "仍缺失 ${counts?.optInt("still_missing") ?: 0} 项")
            body.note("${result.str("model")} · ${timestamp(result.optLong("createdAt"))} · 引文可逐条回到原文位置")
            for (change in resultBody.rows("changes")) {
                val status = when (change.str("status")) {
                    "added" -> "新增"
                    "resolved" -> "已解决"
                    else -> "仍缺失"
                }
                val card = body.card("$status · ${change.str("title")}",
                    "模型置信度 · ${confidenceText(change.str("confidence"))}")
                card.note(change.str("detail"))
                card.citation("上一版引文", change.optJSONObject("before"))
                card.citation("当前版引文", change.optJSONObject("after"))
            }
        }

        if (configured && !archived && canCompare && !jobActive(job)) {
            val previousRows = previous.optInt("anchors")
            val currentRows = current.optInt("anchors")
            body.button(if (result == null) "开始 AI 版本对比" else "重新对比这两版", result == null) { button ->
                confirm("发送两版原文至 DeepSeek",
                    "将发送上一版 v${previous.optInt("version")}（$previousRows 条原文）与当前版 v${current.optInt("version")}" +
                        "（$currentRows 条原文）的解析文字至 DeepSeek，可能产生 API 费用；不会发送原始文件。确认已获授权并继续？") {
                    remote(button, call = {
                        post("/materials/$file/compare",
                            obj("previousId" to previous.str("id"), "consent" to true, "stamp" to stamp))
                    }) { render() }
                }
            }
        }
    }

    private fun LinearLayout.citation(title: String, cite: JSONObject?) {
        if (cite == null) return
        val locator = cite.optJSONObject("locator") ?: JSONObject()
        addView(context.label("$title · v${cite.optInt("version")} · ${locationText(locator)}", 12f, R.color.accent).sans(true))
        note("“${cite.str("quote")}”")
        button("核对原文定位") {
            push(RequirementFragment.open(cite.str("fileId"), cite.str("anchorId"), 0))
        }
    }

    private fun schedulePoll() {
        val root = view ?: return
        root.removeCallbacks(poll)
        if (isResumed) root.postDelayed(poll, 1500)
    }
}
