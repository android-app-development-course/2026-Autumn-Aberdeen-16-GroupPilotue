package com.example.mycoursepractice.screens

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import com.example.mycoursepractice.data.Stage
import com.example.mycoursepractice.ui.Motion
import com.example.mycoursepractice.ui.bindBackBar
import com.example.mycoursepractice.ui.colorOf
import com.example.mycoursepractice.ui.dp
import com.example.mycoursepractice.ui.n1
import com.example.mycoursepractice.ui.popBack
import com.example.mycoursepractice.ui.roll
import com.example.mycoursepractice.ui.sans
import com.example.mycoursepractice.ui.sp
import com.example.mycoursepractice.ui.tnum
import com.example.mycoursepractice.ui.widget.SegmentBar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.round

class ConfirmFragment : Fragment() {

    companion object {
        private const val ARG_ID = "id"
        private val STEPS = intArrayOf(0, 50, 100)

        fun newInstance(id: String) = ConfirmFragment().apply {
            arguments = Bundle().apply { putString(ARG_ID, id) }
        }
    }

    private lateinit var rootView: View
    private var chosen = 100
    private var shown = 0.0

    private val item get() = Workspace.item(requireArguments().getString(ARG_ID)!!)

    private val segment: SegmentBar get() = rootView.findViewById(R.id.segment)
    private val scoreText: TextView get() = rootView.findViewById(R.id.scoreText)
    private val formulaText: TextView get() = rootView.findViewById(R.id.formulaText)
    private val cta: TextView get() = rootView.findViewById(R.id.cta)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        rootView = inflater.inflate(R.layout.fragment_confirm, container, false)
        return rootView
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        bindBackBar(rootView, "完成确认")
        val item = item

        rootView.findViewById<TextView>(R.id.itemLabel).text =
            "工作项 " + String.format("%02d", item.no)
        rootView.findViewById<TextView>(R.id.titleText).text = item.title

        val evidenceNote = if (item.fileId != null) " · 已附文件" else ""
        rootView.findViewById<TextView>(R.id.metaText).text = buildString {
            append(Workspace.nameOf(item.submitterId))
            append(" 提交 · ")
            append(item.points)
            append(" 分 · ")
            append(Workspace.shareSummary(item))
            append(evidenceNote)
        }

        chosen = 100

        segment.configure(
            main = listOf("0%", "50%", "100%"),
            sub = listOf("未达标", "部分达标", "达标"),
            initial = STEPS.indexOf(chosen)
        ) { index ->
            chosen = STEPS[index]
            updateScore(animate = true)
        }

        updateScore(animate = false)

        val submission = item.submissionId ?: return
        cta.setOnClickListener {
            val reason = rootView.findViewById<EditText>(R.id.reasonField).text.toString().trim()
            val body = obj("accepted" to chosen, "reason" to reason)
            remote(cta, true, call = { post("/submissions/$submission/confirm", body) }) {
                notice("验收已记录，结算已更新")
                popBack()
            }
        }
        Motion.rise(scoreText, 60L, 8f, 260L)
    }

    private fun updateScore(animate: Boolean) {
        val item = item
        val total = item.points * chosen / 100.0

        if (animate) {
            scoreText.roll(shown, total)
        } else {
            scoreText.text = n1(total)
        }
        shown = total

        scoreText.setTextColor(colorOf(if (chosen == 0) R.color.line else R.color.ink))
        formulaText.text = String.format(Locale.US, "%.1f × %d%% = %.1f", item.points.toDouble(), chosen, total)

        val shares = item.shares.entries
            .sortedByDescending { it.value }
            .joinToString("  ") { "${Workspace.nameOf(it.key)} ${decimal(round(it.value * 10000) / 100)}%" }
        rootView.findViewById<TextView>(R.id.shareText).text = "按分摊计入 · $shares"

        cta.text = "确认 · $chosen%"
        bindImpact(item)
    }

    private fun bindImpact(item: com.example.mycoursepractice.data.WorkItem) {
        val rows = rootView.findViewById<LinearLayout>(R.id.impactRows)
        val totalNow = Workspace.total()
        val pendingNow = Workspace.pendingForViewer().size
        val lines = item.shares.map { (id, share) ->
            val now = Workspace.scoreOf(id)
            val award = item.points.toDouble() * chosen * round(share * 10000) / 1_000_000
            val next = round((now - item.scoreOf(id) + award) * 1_000_000) / 1_000_000
            Triple("${Workspace.nameOf(id)} 的积分", decimal(now), decimal(next))
        } + listOf(
            Triple("小组总分", decimal(totalNow), decimal(round((totalNow - item.confirmedPoints + item.points * chosen / 100.0) * 100) / 100)),
            Triple("待确认", "$pendingNow 项", "${(pendingNow - 1).coerceAtLeast(0)} 项")
        )

        if (rows.childCount == 0) {
            lines.forEach { rows.addView(impactRow()) }
        }
        lines.forEachIndexed { index, (label, from, to) ->
            val row = rows.getChildAt(index) as LinearLayout
            (row.getChildAt(0) as TextView).text = label
            val value = row.getChildAt(1) as TextView
            value.text = if (from == to) "$from · 不变" else "$from → $to"
            value.setTextColor(colorOf(if (from == to) R.color.muted else R.color.ink))
        }
    }

    private fun impactRow(): LinearLayout = LinearLayout(requireContext()).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(6f), 0, dp(6f))
        addView(TextView(requireContext()).apply {
            sans(); sp(13f)
            setTextColor(colorOf(R.color.muted))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        addView(TextView(requireContext()).apply {
            sans(); tnum(); sp(13f)
            setTextColor(colorOf(R.color.ink))
        })
    }
}
