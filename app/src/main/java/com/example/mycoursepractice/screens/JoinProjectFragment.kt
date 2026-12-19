package com.example.mycoursepractice.screens

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*

class JoinProjectFragment : Fragment(R.layout.fragment_join) {
    companion object {
        fun newInstance(code: String? = null) = JoinProjectFragment().apply {
            arguments = Bundle().apply { putString("code", code) }
        }
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        bindBackBar(view, "加入项目")
        val field = view.findViewById<EditText>(R.id.codeField)
        val box = view.findViewById<View>(R.id.previewBox)
        val warn = view.findViewById<TextView>(R.id.warnText)
        val cta = view.findViewById<TextView>(R.id.cta)
        val invite = view.findViewById<TextView>(R.id.inviteFill)
        var pid: String? = null
        fun fail(text: String) { warn.text = text; warn.show(true) }
        field.doAfterTextChanged {
            pid = null
            warn.show(false)
            box.show(false)
            cta.text = "查找项目"
        }
        cta.setOnClickListener {
            val code = field.text.toString().trim()
            if (code.isEmpty()) return@setOnClickListener fail("请填写邀请码")
            val body = obj("code" to code)
            val target = pid
            if (target == null) {
                remote(cta, failure = ::fail, call = { post("/invitations/resolve", body) }) { row ->
                    if (field.text.toString().trim() != code) return@remote
                    pid = row.getString("projectId")
                    box.show(true)
                    view.findViewById<TextView>(R.id.previewName).text = row.str("name")
                    view.findViewById<TextView>(R.id.previewCourse).text = row.str("groupName").ifBlank { "项目小组" }
                    view.findViewById<TextView>(R.id.previewFacts).text = "有效期至 " + timestamp(row.getLong("expiresAt"))
                    cta.text = if (row.flag("requireApproval")) "申请加入" else "确认加入"
                }
            } else remote(cta, true, ::fail, call = { post("/projects/$target/join", body) }) {
                if (it.str("status") == "approved") tabHost()?.openProject(target)
                else { notice("申请已提交，等待管理员审批"); popBack() }
            }
        }
        val code = arguments?.getString("code")
        val received = Workspace.snapshot.invitations.find { it.str("code") == code }
        invite.show(received != null)
        if (received != null) {
            val key = received.str("id")
            invite.text = "拒绝邀请"
            invite.setOnClickListener {
                confirm("拒绝邀请", received.str("name")) {
                    remote(invite, true, call = { delete("/invitations/$key") }) { popBack() }
                }
            }
        }
        if (!code.isNullOrBlank() && state == null) { field.setText(code); cta.performClick() }
    }
}
