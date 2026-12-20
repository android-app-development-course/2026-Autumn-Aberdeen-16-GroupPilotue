package com.example.mycoursepractice.screens

import android.os.Bundle
import android.widget.LinearLayout
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import org.json.JSONArray
import org.json.JSONObject

class AssessmentFragment : LedgerPage("AI 成果检查") {
    companion object {
        fun open(file: String, item: String? = null) = AssessmentFragment().apply {
            arguments = Bundle().apply { putString("file",file); putString("item",item) }
        }
    }

    private val file get() = requireArguments().getString("file")!!
    private var waiting = false
    private val poll = Runnable { if (isResumed) render() }

    override fun onPause() { view?.removeCallbacks(poll); super.onPause() }
    override fun onResume() { super.onResume(); if (waiting) requireView().postDelayed(poll,1800) }
    private fun LinearLayout.note(text: String) = addView(context.label(text,14f,R.color.muted))

    override fun render() {
        requireView().removeCallbacks(poll)
        val tasks = Workspace.items
        val item = tasks.find { it.id==requireArguments().getString("item") }
        if (item==null) {
            heading("选择对照任务","按验收标准检查材料，成员确认后才记录自己的进度。")
            if (tasks.isEmpty()) body.note("当前项目还没有工作项，请先创建任务。")
            for (t in tasks) body.button("#${t.no}  ${t.title} · ${t.stage.label}") {
                requireArguments().putString("item",t.id)
                heading(t.title,"读取检查记录…")
                render()
            }
            return
        }
        val endpoint = "/materials/$file/ai"
        if (body.childCount==0) heading(item.title,"读取检查记录…")
        remote(failure = {
            waiting=false
            heading("读取失败",it)
            body.button("刷新") { syncPage { render() } }
        },call = { get("$endpoint?itemId=${item.id}") }) { state ->
            val context = requireContext()
            val viewModel = state.getJSONObject("assessment")
            val last = viewModel.optJSONObject("latest")
            val job = state.optJSONObject("job")
            heading(item.title,"${state.str("fileName")} · v${state.getInt("version")}")
            body.card("验收标准",viewModel.str("criteria"))
            waiting=job?.str("status") in listOf("queued","running")
            if (waiting) {
                body.note("正在处理材料… 可退出此页，稍后查看结果。")
                requireView().removeCallbacks(poll)
                if (isResumed) requireView().postDelayed(poll,1800)
            } else {
                body.button("换一个工作项") { requireArguments().remove("item"); render() }
                body.button("刷新结果") { syncPage { render() } }
                if (job?.str("kind")=="assessment" && job.str("itemId")==item.id && job.str("status")=="failed")
                    body.note("检查失败 · "+job.str("error"))
                when {
                    !state.flag("latestVersion") -> body.note("这是旧版材料，请选择最新版本。")
                    state.flag("archived") -> body.note("已归档项目仅可查看。")
                    !state.flag("configured") -> body.note("后端未配置 DeepSeek，可手动记录进度。")
                    state.optInt("anchors")==0 -> {
                        body.note("请先完成解析、语音转写或手动补充原文。")
                        if (!state.isNull("audio")) body.button("前往语音转写") { push(AiFragment.open(file)) }
                    }
                    else -> body.button(if (last==null) "检查成果" else "重新检查成果",true) { button ->
                        confirm("发送至 DeepSeek","将发送本版材料原文与标注、任务标题、说明、验收标准及你的进度细则。请确认有权分享这些资料。本次会产生 API 费用。") {
                            val payload = obj("kind" to "assessment","consent" to true,"itemId" to item.id,"stamp" to viewModel.str("stamp"))
                            remote(button,call = { post(endpoint,payload) }) { render() }
                        }
                    }
                }
            }
            if (last==null) return@remote
            val result = last.getJSONObject("result")
            val confidence = when(result.str("confidence")) { "high" -> "较高"; "medium" -> "中等"; else -> "较低" }
            body.addView(context.label("建议进度 ${result.getInt("percent")}%",22f).serif())
            body.note("模型置信度$confidence · 仅供个人复核，不代表验收或积分。")
            for (row in result.rows("findings")) {
                val stateLabel = when(row.str("status")) { "met"->"已体现"; "partial"->"部分体现"; else->"未找到依据" }
                val card = body.card("$stateLabel · ${row.str("criterion")}",row.str("detail"))
                if (!row.isNull("anchorId")) cite(card,row)
            }
            body.card("建议下一步",result.str("next"))
            val downstream=viewModel.getJSONArray("downstream")
            if (downstream.length()>0) body.note("依赖本项的后续工作 · "+(0 until downstream.length()).joinToString("、") { downstream.getString(it) })
            val points=viewModel.rows("checkpoints")
            val suggestions=result.rows("updates").associateBy { it.str("checkpointId") }
            for (point in points) {
                val suggested = suggestions[point.str("id")]
                val target = point.getInt("target")
                val amount = suggested?.optInt("achieved")?.toString() ?: "待核对"
                val card=body.card(point.str("title"),"当前 ${point.getInt("achieved")}/$target ${point.str("unit")} · 建议 $amount")
                if (suggested!=null) cite(card,suggested)
            }
            when {
                !last.isNull("appliedAt") -> body.note("已确认 · "+timestamp(last.getLong("appliedAt")))
                last.flag("stale") -> body.note("材料、任务或进度已更新，请重新检查。")
                !viewModel.flag("writable") -> body.note("只有任务负责人或分摊成员可在提交前更新自己的进度。")
                !waiting -> {
                    if (points.isEmpty()) body.note("确认时会新增个人细则「成果自评」，满值为 100%。")
                    body.button("核对并记录进度",true) { button ->
                        val inputs=if (points.isEmpty()) listOf("个人自评 %" to result.str("percent"))
                        else points.map { point ->
                            val suggested=suggestions[point.str("id")]
                            "${point.str("title")}（最多 ${point.getInt("target")}）" to (suggested ?: point).str("achieved")
                        }
                        form("确认个人进度",inputs+("进度备注" to result.str("next").take(900))) { values ->
                            val payload=obj("note" to values.last())
                            if (values.last().isBlank()) return@form notice("请填写进度备注")
                            if (points.isEmpty()) {
                                val percent=values.first().toIntOrNull()
                                if (percent==null || percent !in 0..100) return@form notice("请填写 0 到 100 的整数")
                                payload.put("percent",percent)
                            } else {
                                val updates=JSONArray()
                                points.forEachIndexed { i,point ->
                                    val n=values[i].toIntOrNull()
                                    if (n==null || n !in 0..point.getInt("target")) return@form notice("进度数量超出范围")
                                    if (n!=point.getInt("achieved")) updates.put(obj("checkpointId" to point.str("id"),"achieved" to n))
                                }
                                payload.put("updates",updates)
                            }
                            remote(button,true,call = { post("/ai/${last.str("id")}/apply-progress",payload) }) { render() }
                        }
                    }
                }
            }
            body.button("查看任务细则与进度") { push(ProgressFragment.open(item.id)) }
        }
    }

    private fun cite(card: LinearLayout, entry: JSONObject) {
        card.note("“${entry.str("quote")}”")
        card.button("核对原文 · "+locationText(entry.getJSONObject("locator"))) {
            push(RequirementFragment.open(file,entry.str("anchorId"),0))
        }
    }
}
