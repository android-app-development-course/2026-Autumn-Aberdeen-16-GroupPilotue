package com.example.mycoursepractice.screens

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import com.example.mycoursepractice.data.Member
import com.example.mycoursepractice.ui.Fonts
import com.example.mycoursepractice.ui.bindAppSettings
import com.example.mycoursepractice.ui.Motion
import com.example.mycoursepractice.ui.colorOf
import com.example.mycoursepractice.ui.dp
import com.example.mycoursepractice.ui.n1
import com.example.mycoursepractice.ui.pct1
import com.example.mycoursepractice.ui.push
import com.example.mycoursepractice.ui.roll
import com.example.mycoursepractice.ui.show
import com.example.mycoursepractice.ui.tnum

/** 结算单 — the settlement sheet of the tab bar. */
class ReportFragment : Fragment() {

    private val export = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val path = "/projects/${Workspace.current.id}/report"
            remote(call = { save(path, uri) }) { notice("已导出贡献报告") }
        }
    }
    private lateinit var rootView: View
    private var lastVersion = -1
    private var shownTotal = 0.0

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        rootView = inflater.inflate(R.layout.fragment_report, container, false)
        return rootView
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        bindAppSettings(view)
        view.findViewById<View>(R.id.zeroAction).setOnClickListener {
            if (parentFragmentManager.backStackEntryCount > 0) popBack() else tabHost()?.openTab(0)
        }
        bind(first = true)
    }

    override fun onResume() {
        super.onResume()
        if (lastVersion != Workspace.version) bind(first = false)
        lastVersion = Workspace.version
        syncPage { bind(false) }
    }

    private fun bind(first: Boolean) {
        rootView.findViewById<TextView>(R.id.courseLabel).text = Workspace.courseLabel
        rootView.findViewById<TextView>(R.id.groupLabel).text = Workspace.groupLabel
        rootView.findViewById<TextView>(R.id.snapshotLabel).text = "快照 " + Workspace.SNAPSHOT

        val total = Workspace.total()
        val totalView = rootView.findViewById<TextView>(R.id.totalText)
        if (first || shownTotal == 0.0) {
            totalView.text = decimal(total)
        } else {
            totalView.roll(shownTotal, total) { if (it == total.toFloat().toDouble()) decimal(total) else n1(it) }
        }
        shownTotal = total

        rootView.findViewById<TextView>(R.id.confirmedLabel).text =
            "已确认 ${Workspace.confirmedCount()} / ${Workspace.items.size}"

        rootView.findViewById<TextView>(R.id.metaText).text = buildString {
            append(Workspace.items.size)
            append(" 个工作项 · 已分配 ")
            append(Workspace.shareOfTotal().toInt())
            append(" 分 · 已计入 ")
            append(n1(Workspace.confirmedShareOfTotal()))
            append("%")
        }

        buildComposition()
        buildMembers()

        val pending = Workspace.pendingCount()
        rootView.findViewById<View>(R.id.pendingBox).show(pending > 0)
        if (pending > 0) {
            val mine = Workspace.pendingForViewer().size
            rootView.findViewById<View>(R.id.pendingAction).show(mine > 0)
            rootView.findViewById<TextView>(R.id.pendingTitle).text =
                "$pending 项待确认" + if (mine > 0) " · $mine 项等你" else ""
            rootView.findViewById<View>(R.id.pendingAction).setOnClickListener {
                Workspace.pendingForViewer().firstOrNull()?.let {
                    push(ItemDetailFragment.newInstance(it.id))
                }
            }
        }

        val zero = total <= 0.0
        rootView.findViewById<View>(R.id.zeroBox).show(zero)
        rootView.findViewById<TextView>(R.id.footerNote).text =
            "${Workspace.RULE} · 占比不等同于课程成绩 · 快照 ${Workspace.SNAPSHOT}"
    }

    private fun buildComposition() {
        val bar = rootView.findViewById<LinearLayout>(R.id.composition)
        bar.removeAllViews()
        val total = Workspace.total()
        if (total <= 0.0) return

        val alphas = floatArrayOf(0.95f, 0.66f, 0.46f, 0.28f)
        Workspace.current.people.forEachIndexed { index, member ->
            val ratio = Workspace.ratioOf(member.id)
            if (ratio <= 0.0) return@forEachIndexed
            val cell = View(requireContext())
            cell.setBackgroundColor(colorOf(R.color.accent))
            cell.alpha = alphas[index % alphas.size]
            bar.addView(
                cell,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, ratio.toFloat())
            )
        }
    }

    private fun buildMembers() {
        val list = rootView.findViewById<LinearLayout>(R.id.memberRows)
        list.removeAllViews()

        val rows = mutableListOf<View>()
        Workspace.current.people.forEach { member ->
            val row = layoutInflater.inflate(R.layout.row_member_settle, list, false)
            bindMemberRow(row, member)
            list.addView(row)
            rows.add(row)
            row.setOnClickListener {
                push(ScoreDetailFragment.newInstance(member.id))
            }
        }

        list.button("导出贡献报告 · JSON") { export.launch("GroupPilot-${Workspace.current.name}.json") }
        Workspace.items.filter { it.status == "disputed" }.forEach { item ->
            list.button("争议中 · ${item.title} · 暂不计分") { push(ItemDetailFragment.newInstance(item.id)) }
        }
        if (rows.isNotEmpty()) {
            Motion.stagger(rows.take(4), Motion.STAGGER_MS, 6f, 240L)
        }
    }

    private fun bindMemberRow(row: View, member: Member) {
        val score = Workspace.scoreOf(member.id)
        val ratio = Workspace.ratioOf(member.id)
        val items = Workspace.shareItemsOf(member.id)
        val confirmed = items.count { it.status == "confirmed" }

        val name = if (member.id == Workspace.viewer) "${member.name} · 你" else if (member.role == "former") member.name + " · 已离组" else member.name
        row.findViewById<TextView>(R.id.memberName).text = name
        row.findViewById<TextView>(R.id.memberScore).text = decimal(score)
        row.findViewById<TextView>(R.id.memberPct).text = member.percent?.let(::pct1) ?: "—"
        row.findViewById<TextView>(R.id.memberMeta).text =
            "${confirmed} / ${items.size} 项已确认"

        row.findViewById<TextView>(R.id.memberScore).tnum()
        if (member.id == Workspace.viewer) {
            row.findViewById<TextView>(R.id.memberName).setTextColor(colorOf(R.color.accent))
        }

        val track = row.findViewById<FrameLayout>(R.id.memberTrack)
        val fill = row.findViewById<View>(R.id.memberFill)
        track.post {
            val width = (track.width * (ratio / 100.0)).toInt()
            fill.layoutParams = (fill.layoutParams as FrameLayout.LayoutParams).also {
                it.width = width.coerceAtLeast(if (ratio > 0) dp(2f) else 0)
            }
            fill.requestLayout()
        }
    }
}
