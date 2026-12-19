package com.example.mycoursepractice.screens

import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import org.json.JSONArray
import org.json.JSONObject

class InboxFragment : Fragment(R.layout.fragment_inbox) {
    override fun onViewCreated(view: View, state: Bundle?) {
        bindAppSettings(view)
        view.findViewById<TextView>(R.id.courseLabel).text = Workspace.courseLabel
        view.findViewById<TextView>(R.id.unreadLabel).setOnClickListener { refresh() }
        refresh()
    }
    private fun refresh() {
        val pid = Workspace.current.id
        val label = requireView().findViewById<TextView>(R.id.unreadLabel)
        val list = requireView().findViewById<LinearLayout>(R.id.inboxRows)
        label.text = "正在更新…"
        remote(sync = true, failure = { label.text = "点此重试"; notice(it) }, call = {
            list("/notifications").filter { it.str("projectId") == pid } to list("/projects/$pid/proposals")
        }) { (events, proposals) ->
            val p = Workspace.current
            list.removeAllViews()
            label.text = "${events.count { it.isNull("readAt") }} 未读 · 刷新"
            val pending = proposals.count { it.str("status") == "pending" }
            list.button("计划、异议和修正 · $pending 项未决", pending > 0) { push(PlanFragment()) }
            for (task in p.pendingForViewer(Workspace.viewer)) {
                list.button("待我验收 · ${task.title}") { push(ItemDetailFragment.newInstance(task.id)) }
            }
            requireView().findViewById<View>(R.id.emptyBox).show(events.isEmpty())
            for (event in events) {
                val key = event.str("subjectId")
                val unread = event.isNull("readAt")
                val card = list.card(event.str("message"), timestamp(event.getLong("createdAt")) + if (unread) " · 未读" else " · 已读")
                val task = p.items.find { it.id == key || it.submissionId == key }
                when (event.str("kind")) {
                    "join", "member", "role" -> card.button("查看小组") { push(GroupOverviewFragment()) }
                    "proposal", "decision" -> card.button("查看提案") { push(PlanFragment()) }
                    "parse" -> card.button("查看材料") { push(EvidenceFragment.open(key)) }
                    else -> if (task != null) card.button("查看工作项") { push(ItemDetailFragment.newInstance(task.id)) }
                }
                if (unread) card.button("标为已读") { button ->
                    remote(button, call = { post("/notifications/${event.str("id")}/read") }) { refresh() }
                }
            }
        }
    }
}
