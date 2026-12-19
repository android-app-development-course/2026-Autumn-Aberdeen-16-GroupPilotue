package com.example.mycoursepractice.screens

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.getSystemService
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import com.example.mycoursepractice.data.Stage
import com.example.mycoursepractice.data.WorkItem
import com.example.mycoursepractice.ui.Motion
import com.example.mycoursepractice.ui.bindBackBar
import com.example.mycoursepractice.ui.colorOf
import com.example.mycoursepractice.ui.dp
import com.example.mycoursepractice.ui.popBack
import com.example.mycoursepractice.ui.sans
import com.example.mycoursepractice.ui.show
import com.example.mycoursepractice.ui.sp
import com.example.mycoursepractice.ui.tnum
import com.example.mycoursepractice.ui.track
import com.example.mycoursepractice.ui.widget.SegmentBar
import kotlin.math.roundToInt

/**
 * 新建 / 编辑一个工作项。两种模式共用一页：
 * 新建时它只是「账本上再添一行」，编辑时它改的是同一行。
 */
class ItemEditFragment : Fragment() {

    companion object {
        fun create() = ItemEditFragment()
        fun edit(itemId: String) = ItemEditFragment().apply {
            arguments = Bundle().apply { putString("itemId", itemId) }
        }
    }

    private val percentFields = LinkedHashMap<String, EditText>()
    private var ownerId: String = ""
    private var editing: WorkItem? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_item_edit, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        percentFields.clear()
        val project = Workspace.current
        val argId = arguments?.getString("itemId")
        val item = argId?.let { Workspace.item(it) }
        editing = item
        ownerId = item?.ownerId ?: Workspace.viewer

        bindBackBar(view, if (item == null) "新建工作项" else "编辑 " + "%02d".format(item.no))

        val titleField = view.findViewById<EditText>(R.id.titleField)
        val pointsField = view.findViewById<EditText>(R.id.pointsField)
        val pointsHint = view.findViewById<TextView>(R.id.pointsHint)
        val placeField = view.findViewById<EditText>(R.id.placeField)
        val dueField = view.findViewById<EditText>(R.id.dueField)
        val noteField = view.findViewById<EditText>(R.id.noteField)
        val cta = view.findViewById<TextView>(R.id.cta)
        val warn = view.findViewById<TextView>(R.id.warnText)
        val deleteLink = view.findViewById<TextView>(R.id.deleteLink)
        val footerNote = view.findViewById<TextView>(R.id.footerNote)

        view.findViewById<TextView>(R.id.kicker).text =
            if (item == null) "在账本上添一行" else "改这一行 · 编号 " + "%02d".format(item.no)
        view.findViewById<TextView>(R.id.titleText).text =
            if (item == null) "新建工作项" else item.title
        view.findViewById<TextView>(R.id.metaText).text =
            if (item == null) "编号由服务器分配，验收标准与分摊将同步给小组"
            else "${Workspace.nameOf(item.ownerId)} · ${item.points} 分 · ${Workspace.shareSummary(item)}"

        // ── 负责人 ────────────────────────────────────────────────────────
        val chips = view.findViewById<LinearLayout>(R.id.ownerChips)
        val chipViews = LinkedHashMap<String, TextView>()
        Workspace.members.forEach { m ->
            val chip = TextView(requireContext()).apply {
                text = m.name
                sans(); sp(12f)
                setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
                setOnClickListener {
                    val old = ownerId
                    ownerId = m.id
                    if (item == null && percentFields[old]?.text.toString() == "100") {
                        percentFields[old]?.setText("0")
                        percentFields[m.id]?.setText("100")
                    }
                    chipViews.forEach { (id, v) -> paintChip(v, id == ownerId) }
                    chips.post { chips.requestLayout() }
                }
            }
            paintChip(chip, m.id == ownerId)
            chipViews[m.id] = chip
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.marginEnd = dp(8f)
            chips.addView(chip, lp)
        }

        // ── 分值 ──────────────────────────────────────────────────────────
        fun paintHint() {
            val points = pointsField.text.toString().toIntOrNull() ?: 0
            val allocated = Workspace.allocatedPoints() - (item?.points ?: 0) + points
            val plan = Workspace.current.totalPoints.toInt()
            pointsHint.text = if (allocated <= plan) {
                "已分配 $allocated / $plan · 还剩 ${plan - allocated}"
            } else {
                "计划 $plan 分 · 含这一项共 $allocated 分，结算单按实际总量算"
            }
            pointsHint.setTextColor(colorOf(R.color.muted))
        }
        pointsField.setText((item?.points ?: 5).toString())
        paintHint()
        pointsField.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) = paintHint()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        // ── 阶段 ──────────────────────────────────────────────────────────
        val stageBar = view.findViewById<SegmentBar>(R.id.stageBar)
        val stages = mutableListOf(Stage.NOT_STARTED, Stage.DOING)
        item?.stage?.let { if (it !in stages) stages.add(it) }
        var stage = item?.stage ?: Stage.NOT_STARTED
        stageBar.configure(stages.map { it.label }, null, stages.indexOf(stage)) { stage = stages[it] }

        // ── 交付形式 ──────────────────────────────────────────────────────
        val formBar = view.findViewById<SegmentBar>(R.id.formBar)
        val forms = listOf("文件", "链接", "文字")
        var form = item?.form?.takeIf { it.isNotBlank() } ?: forms[0]
        formBar.configure(forms, null, forms.indexOf(form).coerceAtLeast(0)) { form = forms[it] }

        // ── 分摊 ──────────────────────────────────────────────────────────
        val rows = view.findViewById<LinearLayout>(R.id.shareRows)
        Workspace.members.forEach { m ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(2f), 0, dp(2f))
            }
            row.addView(TextView(requireContext()).apply {
                text = m.name
                sans(); sp(13f)
                setTextColor(colorOf(if (m.id == Workspace.viewer) R.color.accent else R.color.ink))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val field = EditText(requireContext()).apply {
                val initial = item?.shareOf(m.id) ?: if (m.id == ownerId) 1.0 else 0.0
                setText(decimal(kotlin.math.round(initial * 10000) / 100))
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                filters = arrayOf(android.text.InputFilter.LengthFilter(6))
                gravity = android.view.Gravity.END
                sans(); tnum(); sp(14f)
                setTextColor(colorOf(R.color.ink))
                background = resources.getDrawable(R.drawable.bg_field_line, null)
                setPadding(0, dp(6f), 0, dp(8f))
                layoutParams = LinearLayout.LayoutParams(dp(64f), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            percentFields[m.id] = field
            row.addView(field)
            row.addView(TextView(requireContext()).apply {
                text = "%"
                sans(); sp(12f)
                setTextColor(colorOf(R.color.muted))
                setPadding(dp(6f), 0, 0, 0)
            })
            rows.addView(row)
        }

        // ── 其余字段 ──────────────────────────────────────────────────────
        titleField.setText(item?.title ?: "")
        placeField.setText(item?.location ?: "")
        dueField.setText(item?.due ?: "")
        noteField.setText(item?.note ?: "")

        val extras = requireContext().column()
        val parent = noteField.parent as LinearLayout
        parent.addView(extras, parent.indexOfChild(noteField) + 1)
        extras.addView(requireContext().label("验收标准（必填）"))
        val standard = extras.input("写清楚怎样验收", item?.standard.orEmpty())
        val dependencies = item?.dependencies.orEmpty().toMutableSet()
        val candidates = project.items.filter { it.id != item?.id }
        if (candidates.isNotEmpty()) extras.addView(requireContext().label("前置任务 · 可多选"))
        for (task in candidates) {
            extras.addView(android.widget.CheckBox(requireContext()).apply {
                text = task.title
                isChecked = task.id in dependencies
                setOnCheckedChangeListener { _, selected ->
                    if (selected) dependencies.add(task.id) else dependencies.remove(task.id)
                }
            })
        }
        val partial = item?.status == "confirmed"
        if (item != null) {
            stageBar.visibility = View.GONE
            val stageParent = stageBar.parent as LinearLayout
            stageParent.getChildAt(stageParent.indexOfChild(stageBar) - 1)?.visibility = View.GONE
            if (partial) {
                listOf<View>(titleField, pointsField, noteField, standard).forEach { it.isEnabled = false }
                if (item.accepted > 0) percentFields.values.forEach { it.isEnabled = false }
                for (i in 0 until extras.childCount) extras.getChildAt(i).isEnabled = false
            }
        }
        val reason = if (item == null) null else extras.input("变更原因（必填）")
        cta.text = if (item == null) "添加到板" else "发起变更提案"
        footerNote.text = if (item == null) "所有成员均可查看" else "到收件箱确认，相关成员全部同意后生效"
        deleteLink.show(item != null && !partial)
        if (item != null && !partial) {
            deleteLink.text = "提议删除"
            deleteLink.setOnClickListener {
                confirm("提议删除工作项", item.title) {
                    remote(deleteLink, call = { propose(project, item, obj("remove" to true), "删除 ${item.title}") }) {
                        notice("删除提案已发出，请到收件箱确认")
                        popBack()
                    }
                }
            }
            if (item.points >= 2) extras.button("提议拆成两个工作项") { button ->
                form("拆分，保持总分 ${item.points}", listOf("第一项名称" to "", "第一项分值" to "",
                    "第二项名称" to "", "拆分原因" to "")) { values ->
                    val first = values[1].toIntOrNull() ?: return@form notice("请填写整数分值")
                    val children = org.json.JSONArray()
                    for (index in 0..1) {
                        children.put(obj("title" to values[index * 2], "ownerId" to item.ownerId,
                            "points" to if (index == 0) first else item.points - first, "criteria" to item.standard,
                            "shares" to org.json.JSONObject(item.shares.mapValues { kotlin.math.round(it.value * 10000) / 100 }),
                            "delivery" to item.form, "location" to item.location, "description" to item.note,
                            "dueAt" to parseDue(item.due)))
                    }
                    remote(button, call = { propose(project, item, obj("split" to children), values[3]) }) {
                        notice("已发出拆分提案，请到收件箱确认")
                        popBack()
                    }
                }
            }
        }
        cta.setOnClickListener {
            val title = titleField.text.toString().trim()
            if (title.isEmpty()) return@setOnClickListener fail(warn, titleField, "标题不能为空")
            val points = pointsField.text.toString().toIntOrNull()
                ?: return@setOnClickListener fail(warn, pointsField, "分值要填数字")
            val shares = org.json.JSONObject()
            var sum = 0
            for ((user, field) in percentFields) {
                val percent = field.text.toString().ifBlank { "0" }.toDoubleOrNull()
                if (percent == null || percent !in 0.0..100.0 || kotlin.math.abs(percent * 100 - (percent * 100).roundToInt()) > 1e-7)
                    return@setOnClickListener fail(warn, field, "分摊请填写 0–100，最多两位小数")
                if (percent > 0) shares.put(user, percent)
                sum += (percent * 100).roundToInt()
            }
            if (sum != 10000) return@setOnClickListener fail(warn, null, "分摊合计应为 100%")
            if (standard.text.isBlank()) return@setOnClickListener fail(warn, standard, "请填写验收标准")
            val why = reason?.text?.toString()?.trim().orEmpty()
            if (item != null && why.isEmpty()) return@setOnClickListener fail(warn, reason, "请填写变更原因")

            requireContext().getSystemService<InputMethodManager>()
                ?.hideSoftInputFromWindow(cta.windowToken, 0)

            val due = dueField.text.toString().trim()
            val place = placeField.text.toString().trim()
            val note = noteField.text.toString().trim()
            val time = parseDue(due)
            if (time == null && due.isNotBlank()) return@setOnClickListener fail(warn, dueField, "请填 yyyy-MM-dd HH:mm 或 yyyy-MM-dd")
            val body = obj("ownerId" to ownerId, "delivery" to form, "location" to place, "dueAt" to time)
            if (item == null || item.accepted == 0) body.put("shares", shares)
            if (!partial) body.put("title", title).put("points", points).put("description", note)
                .put("criteria", standard.text.toString().trim()).put("dependencies", org.json.JSONArray(dependencies.toList()))
            val initial = stage
            remote(cta, sync = item == null, failure = { fail(warn, null, it) }, call = {
                if (item == null) {
                    val created = post("/projects/${project.id}/items", body)
                    if (initial == Stage.DOING) patch("/items/${created.str("id")}",
                        obj("stage" to "doing", "version" to created.getInt("version")))
                } else propose(project, item, obj("patch" to body), why)
            }) {
                if (item != null) notice("提案已发出，请到收件箱确认")
                popBack()
            }
        }
    }

    private fun parseDue(value: String): Long? {
        if (value.isBlank()) return null
        val text = if (value.length == 10) "$value 23:59" else value
        val parser = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).apply { isLenient = false }
        return runCatching { parser.parse(text)?.takeIf { parser.format(it) == text }?.time }.getOrNull()
    }

    private fun fail(warn: TextView, field: EditText?, text: String) {
        warn.text = text
        warn.show(true)
        field?.requestFocus()
    }

    private fun paintChip(chip: TextView, selected: Boolean) {
        chip.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
        chip.setTextColor(colorOf(if (selected) R.color.sheet else R.color.ink))
    }
}
