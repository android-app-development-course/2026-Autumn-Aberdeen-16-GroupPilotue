package com.example.mycoursepractice.screens

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import com.example.mycoursepractice.data.Stage
import com.example.mycoursepractice.data.WorkItem
import com.example.mycoursepractice.ui.taskInsights
import com.example.mycoursepractice.ui.Fonts
import com.example.mycoursepractice.ui.bindAppSettings
import com.example.mycoursepractice.ui.Motion
import com.example.mycoursepractice.ui.colorOf
import com.example.mycoursepractice.ui.dp
import com.example.mycoursepractice.ui.n1
import com.example.mycoursepractice.ui.pct1
import com.example.mycoursepractice.ui.popBack
import com.example.mycoursepractice.ui.push
import com.example.mycoursepractice.ui.showIf
import kotlin.math.roundToInt

class ItemDetailFragment : Fragment() {

    companion object {
        private const val ARG_ID = "id"
        fun newInstance(id: String) = ItemDetailFragment().apply {
            arguments = Bundle().apply { putString(ARG_ID, id); putString("projectId", Workspace.current.id) }
        }
    }

    private lateinit var rootView: View
    private var lastVersion = -1

    private val id: String get() = requireArguments().getString(ARG_ID)!!
    private val item: WorkItem get() = Workspace.item(id)

    private val indexText: TextView get() = rootView.findViewById(R.id.indexText)
    private val titleText: TextView get() = rootView.findViewById(R.id.titleText)
    private val metaText: TextView get() = rootView.findViewById(R.id.metaText)
    private val stateStamp: TextView get() = rootView.findViewById(R.id.stateStamp)
    private val shareBar: LinearLayout get() = rootView.findViewById(R.id.shareBar)
    private val shareLegend: LinearLayout get() = rootView.findViewById(R.id.shareLegend)
    private val reqRows: LinearLayout get() = rootView.findViewById(R.id.reqRows)
    private val reqSource: TextView get() = rootView.findViewById(R.id.reqSource)
    private val evidenceBox: LinearLayout get() = rootView.findViewById(R.id.evidenceBox)
    private val scoreLabel: TextView get() = rootView.findViewById(R.id.scoreLabel)
    private val scoreText: TextView get() = rootView.findViewById(R.id.scoreText)
    private val formulaText: TextView get() = rootView.findViewById(R.id.formulaText)
    private val cta: TextView get() = rootView.findViewById(R.id.cta)
    private val correctionLink: TextView get() = rootView.findViewById(R.id.correctionLink)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        rootView = inflater.inflate(R.layout.fragment_detail, container, false)
        return rootView
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        arguments?.getString("projectId")?.let { Workspace.openProject(it) }
        rootView.findViewById<View>(R.id.backBar).setOnClickListener { popBack() }
        bindAppSettings(rootView)
        if (Workspace.items.none { it.id == id }) { popBack(); return }
        indexText.transitionName = "item_${item.id}"
        bind()
        Motion.rise(indexText, 0L, 6f, 260L)
        Motion.rise(titleText, 40L, 6f, 260L)
        Motion.rise(metaText, 80L, 6f, 260L)
    }

    override fun onResume() {
        super.onResume()
        if (Workspace.items.none { it.id == id }) return
        if (lastVersion != -1 && lastVersion != Workspace.version) bind()
        lastVersion = Workspace.version
    }

    // ── Bind ────────────────────────────────────────────────────────────

    private fun bind() {
        val item = item
        indexText.text = String.format("%02d", item.no)
        titleText.text = item.title
        metaText.text = buildString {
            append(Workspace.nameOf(item.ownerId))
            append(" · ")
            append(item.points)
            append(" 分 · ")
            append(Workspace.shareSummary(item))
        }

        bindStamp(item)
        bindShares(item)
        bindReqs(item)
        bindEvidence(item)
        bindScore(item)
        bindActions(item)
        bindEditLink(item)

        val insights = rootView.findViewById<LinearLayout>(R.id.insightsPanel)
        val content = insights.parent as LinearLayout
        content.removeView(insights)
        content.addView(insights, content.indexOfChild(metaText) + 1)
        insights.removeAllViews()
        insights.taskInsights(Workspace.current, item)

        val project = Workspace.current
        if (item.dependencies.isNotEmpty()) {
            insights.addView(requireContext().label("前置任务", 14f))
            for (key in item.dependencies) {
                val source = project.items.find { it.id == key } ?: continue
                insights.button((if (key in item.blockedBy) "等待 · " else "已验收 · ") + source.title) {
                    push(newInstance(key))
                }
            }
        }
        insights.button("任务细则与进度记录") { push(ProgressFragment.open(item.id)) }
        insights.button("刷新任务") {
            syncPage { if (Workspace.items.any { it.id == id }) bind() else popBack() }
        }
        val history = rootView.findViewById<TextView>(R.id.historyLink)
        history.show(true)
        history.text = "查看项目操作记录 ›"
        history.setOnClickListener { push(AuditFragment()) }
    }

    /** 「编辑」只在发起人 / 负责人、且这一项还没被确认时出现。 */
    private fun bindEditLink(item: WorkItem) {
        val link = rootView.findViewById<TextView>(R.id.editLink)
        val canEdit = Workspace.canEdit(item) && !Workspace.locked(item)
        link.showIf(canEdit)
        if (!canEdit) return
        link.setOnClickListener { push(ItemEditFragment.edit(item.id)) }
    }

    private fun bindStamp(item: WorkItem) {
        // Only a verified state earns a stamp; in-flight work gets plain type.
        if (item.stage != Stage.DONE && item.stage != Stage.PENDING) {
            stateStamp.text = item.stage.label
            stateStamp.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            stateStamp.setTextColor(colorOf(R.color.muted))
            stateStamp.setPadding(0, 0, 0, 0)
            return
        }
        val pending = item.stage == Stage.PENDING
        stateStamp.text = if (pending) "待确认" else "已确认"
        stateStamp.setTextColor(colorOf(if (pending) R.color.ochre else R.color.accent))
        stateStamp.setBackgroundResource(if (pending) R.drawable.bg_stamp_ochre else R.drawable.bg_stamp)
        if (item.stage == Stage.DONE && item.confirmedAt != null) {
            metaText.text = metaText.text.toString() + " · " +
                Workspace.nameOf(item.confirmerId) + " 确认于 " + item.confirmedAt
        }
    }

    private fun bindShares(item: WorkItem) {
        shareBar.removeAllViews()
        shareLegend.removeAllViews()

        val entries = item.shares.entries.sortedByDescending { it.value }
        entries.forEachIndexed { index, (memberId, share) ->
            val viewer = memberId == Workspace.viewer
            shareBar.addView(View(requireContext()).apply {
                setBackgroundColor(colorOf(if (viewer) R.color.accent else R.color.ink_40))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, share.toFloat())
                    .apply { marginEnd = if (index == entries.lastIndex) 0 else dp(2f) }
            })

            val legend = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            legend.addView(View(requireContext()).apply {
                setBackgroundColor(colorOf(if (viewer) R.color.accent else R.color.ink_40))
                layoutParams = LinearLayout.LayoutParams(dp(6f), dp(6f))
            })
            legend.addView(TextView(requireContext()).apply {
                text = Workspace.nameOf(memberId)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(colorOf(R.color.ink))
                typeface = Fonts.sans
                includeFontPadding = false
                setPadding(dp(6f), 0, 0, 0)
            })
            legend.addView(TextView(requireContext()).apply {
                text = pct1(share * 100.0)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(colorOf(R.color.muted))
                typeface = Fonts.sans
                fontFeatureSettings = "tnum"
                includeFontPadding = false
                setPadding(dp(5f), 0, 0, 0)
            })
            shareLegend.addView(legend)
        }
    }

    private fun bindReqs(item: WorkItem) {
        reqRows.removeAllViews()
        item.reqs.forEach { req ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7f), 0, dp(7f))
            }
            row.addView(TextView(requireContext()).apply {
                text = req.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                letterSpacing = 0.12f
                setTextColor(colorOf(R.color.muted))
                typeface = Fonts.sans
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(dp(56f), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            row.addView(TextView(requireContext()).apply {
                text = req.value
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(colorOf(if (req.warn) R.color.ochre else R.color.ink))
                typeface = Fonts.sans
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (req.warn) {
                row.addView(TextView(requireContext()).apply {
                    text = "与要求不符"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(colorOf(R.color.ochre))
                    typeface = Fonts.sans
                    includeFontPadding = false
                })
            }
            reqRows.addView(row)
        }
        reqSource.showIf(false)
    }

    private fun bindEvidence(item: WorkItem) {
        evidenceBox.removeAllViews()
        if (item.submissionId == null) {
            evidenceBox.addView(requireContext().label("尚未提交成果", 14f, R.color.muted))
            return
        }
        evidenceBox.addView(requireContext().label("提交人 · " + Workspace.nameOf(item.submitterId)))
        evidenceBox.button("查看成果、版本与验收记录") { push(SubmissionHistoryFragment.open(item.id)) }
        val file = item.fileId
        if (file != null) evidenceBox.button("查看原文件与证据定位") { push(EvidenceFragment.open(file)) }
    }

    private fun bindScore(item: WorkItem) {
        val user = if (item.shareOf(Workspace.viewer) > 0.0) Workspace.viewer else item.ownerId
        scoreLabel.text = if (user == Workspace.viewer) "计入你的" else "计入${Workspace.nameOf(user)}的"
        scoreText.text = decimal(item.scoreOf(user))
        formulaText.text = Workspace.formula(item, user)
    }

    private fun bindActions(item: WorkItem) {
        cta.isEnabled = false
        cta.setOnClickListener(null)
        fun action(label: String, next: () -> Unit): String {
            cta.isEnabled = true
            cta.setOnClickListener { next() }
            return label
        }
        cta.text = when {
            Workspace.current.archived -> "项目已归档"
            item.status == "disputed" -> action("处理异议") { push(PlanFragment()) }
            item.stage == Stage.DONE -> action("查看结算单") { push(ReportFragment()) }
            item.blockedBy.isNotEmpty() -> "等待前置任务验收"
            item.stage == Stage.PENDING && item.submitterId == Workspace.viewer -> "已提交 · 等待其他成员验收"
            item.stage == Stage.PENDING -> action("查看并验收成果") { push(ConfirmFragment.newInstance(item.id)) }
            !item.assigned -> "等待任务成员提交"
            else -> action("提交成果") { push(SubmitFragment.newInstance(item.id)) }
        }
        cta.alpha = if (cta.isEnabled) 1f else 0.55f
        correctionLink.showIf(item.status == "confirmed" && !Workspace.current.archived)
        correctionLink.text = "申请修正 · 提出异议 · 补充线下贡献"
        correctionLink.setOnClickListener { push(CorrectionFragment.newInstance(item.id)) }
    }
}
