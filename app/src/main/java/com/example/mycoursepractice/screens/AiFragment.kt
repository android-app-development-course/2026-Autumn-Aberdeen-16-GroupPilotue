package com.example.mycoursepractice.screens

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

class AiFragment : LedgerPage("AI 解读与分工") {
    companion object {
        fun open(file: String) = AiFragment().apply { arguments = Bundle().apply { putString("file",file) } }
    }

    private val file get() = requireArguments().getString("file")!!
    private val poll = Runnable { if (isResumed) render() }
    private var waiting = false
    private var draftId = ""
    private var tasks = emptyList<JSONObject>()
    private var analysisId = ""
    private val checked = mutableSetOf<Int>()
    private val selectedTasks = linkedSetOf<String>()
    private var selectionStamp = ""
    private var language = 0

    override fun onPause() { view?.removeCallbacks(poll); super.onPause() }
    override fun onResume() { super.onResume(); if (waiting) requireView().postDelayed(poll,1600) }

    override fun render() {
        requireView().removeCallbacks(poll)
        if (body.childCount == 0) heading("读取分析…","")
        val path = "/materials/$file/ai"
        remote(failure = {
            waiting = false
            heading("无法读取分析",it)
            body.button("重新加载") { render() }
        },call = { get(path) }) { state -> showState(state) }
    }

    private fun LinearLayout.note(text: String) = addView(context.label(text,14f,R.color.muted))
    private fun confidence(entry: JSONObject) = when (entry.str("confidence")) {
        "high" -> "较高"
        "medium" -> "中等"
        else -> "较低，需核实"
    }

    private fun showState(state: JSONObject) {
        val job = state.optJSONObject("job")
        val analysis = state.optJSONObject("analysis")
        val plan = state.optJSONObject("plan")
        val latest = state.flag("latestVersion")
        val manager = state.flag("manager")
        val mayAnalyze = if (state.has("canAnalyze")) state.flag("canAnalyze") else manager
        val configured = state.flag("configured")
        val budget = state.optInt("budget")
        val adjust = budget == 0
        val adjustable = state.rows("adjustable")
        val mayPlan = if (state.has("canPlan")) state.flag("canPlan") else manager && !adjust
        if (selectionStamp != state.str("planStamp")) {
            selectedTasks.clear()
            selectionStamp = state.str("planStamp")
        }
        val kind = when (job?.str("kind")) {
            "plan" -> "智能分工"
            "assessment" -> "成果检查"
            "transcribe" -> "语音转写"
            else -> "作业要求分析"
        }
        val root = requireView()
        root.removeCallbacks(poll)
        waiting = job?.str("status") in listOf("queued","running")
        val mode = if (adjust) "已分配全部基础分 · ${adjustable.size} 项可调整" else "剩余 $budget 分"
        heading(state.str("fileName"),"v${state.optInt("version")} · ${state.optInt("anchors")} 条证据 · $mode")
        if (waiting) {
            val step = if ((job?.optInt("segments",0) ?: 0) > 0) " · ${job?.optInt("step")} / ${job?.optInt("segments")} 段" else ""
            body.note("$kind 进行中$step… 可以离开此页，返回后查看结果。")
            if (isResumed) root.postDelayed(poll,1600)
        } else {
            if (job?.str("status") == "failed") body.card("$kind 未完成",job.str("error")).note("已有结果仍保留。重试会重新调用模型。")
            body.button("刷新结果") { syncPage { render() } }
        }
        val audio = state.optJSONObject("audio")
        if (audio != null) showAudio(state,audio,mayAnalyze && !waiting && latest)
        val disabled = when {
            !latest -> "这是历史版本，请打开最新材料再分析。"
            state.flag("archived") -> "项目已归档，解档后才可发起分析。"
            !mayAnalyze -> "当前服务端未开放分析，请刷新或检查服务版本。"
            !configured -> "后端尚未配置 DeepSeek，仍可手动创建任务。"
            state.optInt("anchors") == 0 -> if (audio==null) "请先完成文件解析，或返回补充原文。" else "转写或手动标注后可解读要求、检查成果。"
            else -> ""
        }
        val canRun = !waiting && disabled.isEmpty()
        if (disabled.isNotEmpty()) body.note(disabled)
        if (state.optInt("anchors")>0) body.button("对照任务检查成果") { push(AssessmentFragment.open(file)) }
        if (canRun) {
            val box = body.card("作业要求分析","DeepSeek 将读取本版本的解析文字及人工标注。请先核对隐私信息，确保可以分享这些内容。")
            box.button(if (analysis == null) "分析作业要求" else "重新分析要求",analysis == null) {
                confirmSend(it,state,false)
            }
        }
        if (mayAnalyze && latest) {
            when {
                adjust && adjustable.isEmpty() -> body.note("所有任务都已有提交记录，暂时没有可以重新分工的任务。")
                adjust -> body.note("可直接勾选未提交任务重新分工。若不勾选作业要求，系统只发送任务和成员分工信息，不发送材料内容。")
                !manager -> body.note("你可以生成分工草稿。新增任务的提案由组长或管理员核对后提交。")
            }
        }
        val valid = latest && analysis!=null && !analysis.flag("stale")
        if (!valid || analysisId!=analysis?.str("id")) checked.clear()
        val hasEntries = analysis?.optJSONObject("result")?.rows("requirements")?.isNotEmpty()==true
        val canPlan = latest && mayPlan && configured && !waiting && (adjust || (valid && hasEntries))
        if (analysis!=null) {
            analysisId=analysis.str("id")
            showRequirements(analysis,state,valid,canPlan && valid)
        }
        if (canPlan) {
            val scope = if (adjust) "另发送选中任务的标题、分值、负责人代号和当前分摊。" else "仅新增任务，另发送剩余分数。"
            val box = body.card(if (adjust) "选择要重新分工的任务" else "智能分工",
                "发送勾选的要求及引文、成员代号、技能、空闲时间和项目工作量。$scope 请确认成员同意分享。")
            if (adjust) {
                box.note("每次可选 1 至 10 项，已有成果提交的任务已排除。")
                for (task in adjustable) box.addView(CheckBox(requireContext()).apply {
                    val key = task.str("id")
                    text = "${task.str("title")} · ${task.optInt("points")} 分 · ${Workspace.current.nameOf(task.str("ownerId"))}"
                    setTextColor(colorOf(R.color.ink))
                    isChecked = key in selectedTasks
                    setOnCheckedChangeListener { _, selected ->
                        if (selected) selectedTasks.add(key) else selectedTasks.remove(key)
                    }
                })
            }
            val label = if (adjust) "生成重新分工草稿" else if (plan==null) "生成分工草稿" else "重新生成草稿"
            box.button(label,plan==null) {
                when {
                    !adjust && checked.isEmpty() -> notice("请先勾选已核对的要求")
                    adjust && selectedTasks.size !in 1..10 -> notice("请选择 1 至 10 项要调整的任务")
                    else -> confirmSend(it,state,true)
                }
            }
        }
        if (plan!=null) showDraft(state,plan,mayPlan && (manager || adjust) && latest && !waiting)
    }

    private fun showRequirements(analysis: JSONObject, state: JSONObject, valid: Boolean, canPlan: Boolean) {
        val result = analysis.getJSONObject("result")
        val entries = result.rows("requirements")
        body.addView(requireContext().label("作业要求 · ${entries.size} 条",18f).serif())
        body.note("${analysis.str("model")} · ${timestamp(analysis.getLong("createdAt"))}\n请逐条核对原文，模型的置信度仅供参考。")
        if (!valid) body.note("证据或文件版本已变化，以下为历史解读。")
        if (entries.isEmpty()) body.note("未识别到明确要求，请检查或补充原文。")
        val missing = result.getJSONArray("missing")
        if (missing.length()>0) body.note("未明确 · "+(0 until missing.length()).joinToString("、") { missing.getString(it) })
        if (entries.isNotEmpty()) body.choices(listOf("中文","English","双语"),language) { language=it; showState(state) }
        entries.forEachIndexed { index, entry ->
            val text = when (language) {
                0 -> entry.str("zh")
                1 -> entry.str("en")
                else -> entry.str("zh")+"\n"+entry.str("en")
            }
            val box = body.card("${index+1}  $text","模型置信度 · "+confidence(entry))
            box.note("“${entry.str("quote")}”")
            if (valid) box.button("核对原文 · "+locationText(entry.getJSONObject("locator"))) {
                push(RequirementFragment.open(file,entry.str("anchorId"),0))
            }
            if (canPlan) box.addView(CheckBox(requireContext()).apply {
                this.text = "已核对，纳入分工"
                setTextColor(colorOf(R.color.ink))
                isChecked = index+1 in checked
                setOnCheckedChangeListener { _, enabled -> if (enabled) checked.add(index+1) else checked.remove(index+1) }
            })
        }
    }

    private fun showAudio(state: JSONObject, audio: JSONObject, writable: Boolean) {
        val parts = audio.rows("parts")
        val count = audio.getInt("segments")
        val box = body.card("语音转写 · ${audio.getInt("durationMs")/1000.0} 秒","支持中英文录音，时间为片段范围。")
        if (writable && audio.flag("available")) {
            box.button(if (parts.isEmpty()) "转写录音" else "重新转写",parts.isEmpty()) { button ->
                val endpoint = "/materials/$file/ai"
                confirm("发送录音至 DeepSeek","请确认已获录音相关人员授权。将发送完整录音，共 $count 段，最多 $count 次付费调用。") {
                    remote(button,call = { post(endpoint,obj("kind" to "transcribe","consent" to true,"stamp" to state.str("stamp"))) }) { render() }
                }
            }
        }
        for (part in parts) {
            box.note(part.str("text"))
            box.button("核对片段 · "+locationText(part.getJSONObject("locator"))) {
                push(RequirementFragment.open(file,part.str("anchorId"),0))
            }
        }
    }

    private fun confirmSend(button: View, state: JSONObject, plan: Boolean) {
        val path = "/materials/$file/ai"
        val payload = obj("kind" to if(plan) "plan" else "requirements", "consent" to true,
            "stamp" to state.str(if(plan) "planStamp" else "stamp"))
        if (plan) {
            if (checked.isEmpty()) payload.put("taskOnly",true)
            else payload.put("analysisId",analysisId).put("selected",JSONArray(checked.sorted()))
        }
        val taskInfo = if (plan && state.optInt("budget")==0) {
            payload.put("taskIds",JSONArray(selectedTasks.toList()))
            "及 ${selectedTasks.size} 项任务的标题、分值和当前分工"
        } else ""
        val data = if (plan && checked.isEmpty()) "成员分工信息$taskInfo，不包含材料原文" else if (plan) "已选的 ${checked.size} 条要求、引文和成员分工信息$taskInfo" else "本版材料的解析文字和手动标注"
        confirm("发送至 DeepSeek","将发送$data，可能产生 API 费用。生成新结果会替换当前显示的草稿。确认已获授权并继续？") {
            remote(button,call = { post(path,payload) }) { render() }
        }
    }

    private fun shareText(shares: JSONObject) = shares.keys().asSequence().joinToString("、") {
        Workspace.current.nameOf(it)+" "+decimal(shares.getDouble(it))+"%"
    }

    private fun unchanged(t: JSONObject): Boolean {
        val before = t.getJSONObject("beforeShares")
        val now = t.getJSONObject("shares")
        return t.str("beforeOwnerId")==t.str("ownerId") && before.length()==now.length() &&
            before.keys().asSequence().all { now.optDouble(it)==before.getDouble(it) }
    }

    private fun showDraft(state: JSONObject, plan: JSONObject, editable: Boolean) {
        val result = plan.getJSONObject("result")
        val adjust = result.str("mode")=="reassign"
        if (draftId != plan.str("id")) {
            draftId = plan.str("id")
            tasks = result.rows("tasks").map { JSONObject(it.toString()) }
        }
        val p = Workspace.current
        val codes = result.getJSONObject("codes")
        val canEdit = editable && !plan.flag("stale") && plan.isNull("proposalId")
        val title = if (adjust) "重新分工 · ${tasks.size} 项任务" else "分工草稿 · ${tasks.sumOf { it.getInt("points") }} 分"
        body.addView(requireContext().label(title,18f).serif())
        body.note("基于计划 v${plan.getInt("baseVersion")} · ${plan.str("model")}\n"+
            codes.keys().asSequence().joinToString("  ") { it+" "+p.nameOf(codes.str(it)) })
        if (plan.flag("stale")) body.note("材料、成员或计划已变化，此草稿仅供参考。")
        if (canEdit) body.note("编辑保留在当前页面。发起提案后，相关成员全部同意才会生效。")
        tasks.forEachIndexed { i,t ->
            val shares = t.getJSONObject("shares")
            val box = body.card("#${i+1}  ${t.str("title")} · ${t.getInt("points")} 分")
            val owner = p.nameOf(t.str("ownerId"))
            if (adjust) {
                box.note("原分工 · 负责人 ${p.nameOf(t.str("beforeOwnerId"))}\n"+shareText(t.getJSONObject("beforeShares")))
                val label = if (unchanged(t)) "维持原分工" else "建议分工"
                box.addView(requireContext().label("$label · 负责人 $owner\n"+shareText(shares),14f,R.color.accent))
            } else {
                val due = if (t.isNull("dueAt")) "待定" else timestamp(t.getLong("dueAt"))
                box.note("负责人 $owner · 截止 $due\n"+shareText(shares))
                val after = t.getJSONArray("after")
                if (after.length()>0) box.note("前置任务 · "+(0 until after.length()).joinToString("、") { "#"+after.getInt(it) })
                box.addView(requireContext().label(t.str("description")+"\n验收 · "+t.str("criteria")))
            }
            box.note("原建议依据 · ${t.str("reason")}（置信度${confidence(t)}）")
            val source = result.rows("requirements").getOrNull(t.getInt("requirement")-1)
            if (source!=null) box.note("“${source.str("quote")}”")
            else box.note("仅根据所选任务和成员信息生成")
            if (canEdit) box.button("编辑任务 #${i+1}") { edit(t,i,p) { showState(state) } }
        }
        if (!plan.isNull("proposalId")) body.button("查看提案与回执",true) { push(PlanFragment()) }
        if (canEdit) body.button("发起分工提案",true) { button ->
            if (!adjust && tasks.sumOf { it.getInt("points") } > state.getInt("budget")) return@button notice("超过项目剩余基础分")
            val count = if (adjust) tasks.count { !unchanged(it) } else tasks.size
            if (count==0) return@button notice("当前分工没有变化，可先编辑负责人和分摊")
            val action = if (adjust) "调整" else "新增"
            confirm("交给成员确认","将${action} $count 项任务的建议发送至计划与审批。发起人也需要投票。") {
                val data = JSONArray()
                for (t in tasks) {
                    if (adjust) data.put(obj("itemId" to t.str("itemId"),"ownerId" to t.str("ownerId"),"shares" to t.getJSONObject("shares")))
                    else data.put(JSONObject(t.toString()).apply {
                        remove("confidence"); remove("reason"); remove("requirement")
                    })
                }
                val endpoint = "/ai/$draftId/propose"
                remote(button,true,call = { post(endpoint,obj("tasks" to data)) }) { push(PlanFragment()) }
            }
        }
    }

    private fun edit(t: JSONObject, index: Int, project: Project, done: () -> Unit) {
        val ctx = requireContext()
        val box = ctx.column(18)
        val saveDetails = if (t.has("itemId")) {
            box.note(t.str("title")+" · 只调整负责人和分摊，保留分值、期限和依赖。")
            null
        } else taskFields(t,index,box)
        val people = project.members
        box.note("负责人")
        val owner = android.widget.Spinner(ctx).apply {
            adapter = android.widget.ArrayAdapter(ctx,android.R.layout.simple_spinner_dropdown_item,people.map { it.name })
            setSelection(people.indexOfFirst { it.id==t.str("ownerId") }.coerceAtLeast(0))
        }
        box.addView(owner)
        val shares = people.associate {
            val label = it.name+" 分摊 %"
            box.note(label)
            it.id to box.input(label,t.getJSONObject("shares").str(it.id))
        }
        val dialog = AlertDialog.Builder(ctx).setTitle("编辑任务 #${index+1}")
            .setView(ScrollView(ctx).apply { addView(box) }).setNegativeButton("取消",null).setPositiveButton("保存",null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val percentages = obj()
            var sum = 0
            for ((id,input) in shares) {
                val value = input.text.toString().trim().ifBlank { "0" }
                if (!value.matches(Regex("""\d{1,3}(\.\d{1,2})?""")) || value.toDouble()>100)
                    return@setOnClickListener notice("分摊百分比最多两位小数")
                if (value.toDouble()>0) percentages.put(id,value.toDouble())
                sum += Math.round(value.toDouble()*100).toInt()
            }
            val key = people[owner.selectedItemPosition].id
            if (sum!=10000 || !percentages.has(key)) return@setOnClickListener notice("分摊合计须为 100%，且包含负责人")
            if (saveDetails != null && !saveDetails()) return@setOnClickListener
            t.put("ownerId",key).put("shares",percentages)
            dialog.dismiss()
            done()
        }
    }

    private fun taskFields(t: JSONObject, index: Int, box: LinearLayout): () -> Boolean {
        fun field(title: String,value: String) = box.run {
            note(title)
            input(title,value)
        }
        val title = field("工作项",t.str("title"))
        val description = field("步骤与工时",t.str("description"))
        val criteria = field("验收标准",t.str("criteria"))
        val points = field("基础分",t.str("points"))
        val due = field("截止时间 yyyy-MM-dd HH:mm，可留空",if(t.isNull("dueAt")) "" else timestamp(t.getLong("dueAt")))
        val after = t.getJSONArray("after")
        val deps = if (index==0) null else field("前置任务编号，用逗号分隔",(0 until after.length()).joinToString(",") { after.getInt(it).toString() })
        fun save(): Boolean {
            fun invalid(message: String): Boolean { notice(message); return false }
            val score = points.text.toString().toIntOrNull()
            if (title.text.isBlank() || criteria.text.isBlank() || score==null || score !in 1..1000000)
                return invalid("请填写标题、验收标准与正整数基础分")
            val date = due.text.toString().trim()
            val parser = SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).apply { isLenient=false }
            val time = if (date.isBlank()) null else runCatching { parser.parse(date)?.takeIf { parser.format(it)==date }?.time }.getOrNull()
                ?: return invalid("请核对截止时间格式")
            val previous = deps?.text?.toString().orEmpty().split(',', '，').filter { it.isNotBlank() }.map { it.trim().toIntOrNull() ?: 0 }
            if (previous.any { it !in 1..index } || previous.size!=previous.distinct().size)
                return invalid("前置编号只能引用排在本项之前的任务，且不能重复")
            t.put("title",title.text.toString().trim()).put("description",description.text.toString().trim())
                .put("criteria",criteria.text.toString().trim()).put("points",score).put("dueAt",time ?: JSONObject.NULL)
                .put("after",JSONArray(previous))
            return true
        }
        return ::save
    }
}
