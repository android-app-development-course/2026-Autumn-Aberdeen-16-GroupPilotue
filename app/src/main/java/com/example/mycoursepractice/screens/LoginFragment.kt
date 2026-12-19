package com.example.mycoursepractice.screens

import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.MainActivity
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.UiRepository
import com.example.mycoursepractice.ui.*

class LoginFragment : Fragment(R.layout.fragment_login) {
    override fun onViewCreated(view: View, state: Bundle?) {
        val user = view.findViewById<EditText>(R.id.userField)
        val pass = view.findViewById<EditText>(R.id.passField)
        val warn = view.findViewById<TextView>(R.id.warnText)
        val login = view.findViewById<TextView>(R.id.cta)
        val register = view.findViewById<TextView>(R.id.registerBtn)
        val footer = view.findViewById<TextView>(R.id.footerNote)
        val address = view.findViewById<EditText>(R.id.serverAddress)
        val custom = getString(R.string.api_base_url).isEmpty()
        address.show(custom)
        address.setText(UiRepository.origin)
        fun busy(label: String?) {
            address.isEnabled = label == null
            footer.isEnabled = label == null
            listOf(login, register, user, pass).forEach { it.isEnabled = label == null }
            login.text = label ?: "登录"
            warn.show(false)
        }
        fun errorMessage(message: String) {
            busy(null)
            warn.text = message
            warn.show(true)
        }
        fun finish() {
            deliver(view) { (activity as? MainActivity)?.onLoggedIn() }
        }
        fun submit(create: Boolean) {
            if (!login.isEnabled) return
            val account = user.text.toString().trim()
            val password = pass.text.toString()
            if (account.length !in 2..64) return errorMessage("请填写 2 到 64 个字符的账号")
            if (password.length !in 8..128) return errorMessage("密码长度为 8 到 128 位")
            busy(if (create) "正在注册…" else "正在登录…")
            UiRepository.login(account, password, create) { result ->
                if (this.view !== view) return@login
                result.onSuccess { pass.text.clear(); finish() }.onFailure { errorMessage(it.userMessage()) }
            }
        }
        login.setOnClickListener { submit(false) }
        register.setOnClickListener { submit(true) }
        pass.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { submit(false); true } else false
        }
        fun probe() {
            val target = address.text.toString()
            if (custom) busy("正在检查服务…")
            footer.isEnabled = false
            footer.text = "正在检查服务…"
            UiRepository.checkServer(target) { result ->
                if (this.view !== view) return@checkServer
                if (address.text.toString() != target) return@checkServer
                footer.isEnabled = true
                result.onSuccess {
                    if (custom) busy(null)
                    footer.text = "服务已连接 · 重新检查"
                }.onFailure {
                    if (custom) {
                        errorMessage(it.userMessage())
                        login.isEnabled = false
                        register.isEnabled = false
                    }
                    footer.text = "服务未连接 · 点此重试"
                }
            }
        }
        footer.setOnClickListener { probe() }
        if (custom) address.doAfterTextChanged {
            login.isEnabled = false
            register.isEnabled = false
            footer.isEnabled = true
            footer.text = "连接此服务器"
            warn.show(false)
        }
        fun restore() {
            busy("正在检查会话…")
            UiRepository.restore response@{ result ->
                if (this.view !== view) return@response
                if (result.getOrNull() == true) return@response finish()
                result.onSuccess {
                    busy(null)
                    footer.setOnClickListener { probe() }
                    if (UiRepository.origin.isBlank()) {
                        login.isEnabled = false
                        register.isEnabled = false
                        footer.text = "填写地址后点此连接"
                    } else probe()
                }.onFailure {
                    errorMessage(it.userMessage())
                    footer.text = "重试恢复登录"
                    footer.setOnClickListener { if (custom && address.text.toString() != UiRepository.origin) probe() else restore() }
                }
            }
        }
        restore()
    }
}
