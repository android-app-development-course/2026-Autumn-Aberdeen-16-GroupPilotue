package com.example.mycoursepractice.screens

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.Profile
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import android.util.Base64
import android.widget.LinearLayout
import com.example.mycoursepractice.ui.Avatar
import com.example.mycoursepractice.ui.Motion
import com.example.mycoursepractice.ui.PasswordSheet
import com.example.mycoursepractice.ui.bindBackBar
import com.example.mycoursepractice.ui.popBack
import com.example.mycoursepractice.ui.showIf
import java.io.File

/**
 * 个人信息：头像图片、实名、账号名、电话、邮箱、修改密码、退出登录。
 *
 * 与别处一样是一张单：字段左对齐、1dp 线分组、页脚一个主操作。
 */
class ProfileFragment : Fragment() {

    private lateinit var avatarImage: ImageView
    private lateinit var avatarText: TextView
    private lateinit var nameView: TextView
    private lateinit var realField: EditText
    private lateinit var accountField: EditText
    private lateinit var phoneField: EditText
    private lateinit var emailField: EditText
    private lateinit var warn: TextView
    private lateinit var cta: TextView

    private var avatarPath: String? = null
    private var editing = false
    private var saving = false

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && editing && view != null) savePicked(uri)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_profile, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        bindBackBar(view, "个人信息")
        view.findViewById<View>(R.id.appSettings).showIf(false)

        avatarImage = view.findViewById(R.id.avatarImage)
        avatarText = view.findViewById(R.id.avatarBig)
        nameView = view.findViewById(R.id.profileName)
        realField = view.findViewById(R.id.realField)
        accountField = view.findViewById(R.id.accountField)
        phoneField = view.findViewById(R.id.phoneField)
        emailField = view.findViewById(R.id.emailField)
        warn = view.findViewById(R.id.warn)
        cta = view.findViewById(R.id.cta)

        avatarPath = Profile.avatarPath
        accountField.setText(Profile.accountName)
        realField.setText(Profile.realName)
        phoneField.setText(Profile.phone)
        emailField.setText(Profile.email)
        accountField.isEnabled = false
        val box = emailField.parent as LinearLayout
        val opt = requireContext().column()
        box.addView(opt, box.indexOfChild(emailField) + 1)
        opt.button("技能与空闲时间") { button ->
            form("协作资料", listOf("擅长内容" to Profile.user.skills, "空闲时间" to Profile.user.availability)) {
                val body = obj("skills" to it[0], "availability" to it[1])
                remote(button, true, call = { patch("/me", body) }) { notice("协作资料已同步") }
            }
        }
        opt.button("提醒频率 · ${Profile.user.reminderHours} 小时") { button ->
            form("周期提醒", listOf("间隔小时数，0 关闭，最多 168" to Profile.user.reminderHours.toString())) { values ->
                val hours = values.first().toIntOrNull() ?: return@form notice("请填整数")
                remote(button, true, call = { patch("/me/reminders", obj("reminderHours" to hours)) }) {
                    (button as TextView).text = "提醒频率 · $hours 小时"
                }
            }
        }
        paint()

        view.findViewById<View>(R.id.avatarBox).setOnClickListener { if (editing) pickPhoto() }

        editing = false
        setEditing(false)
        cta.setOnClickListener { if (editing) save() else setEditing(true) }
        view.findViewById<View>(R.id.cancelEdit).setOnClickListener {
            accountField.setText(Profile.accountName)
            realField.setText(Profile.realName)
            phoneField.setText(Profile.phone)
            emailField.setText(Profile.email)
            avatarPath = Profile.avatarPath
            warn.showIf(false)
            setEditing(false)
            paint()
        }

        view.findViewById<View>(R.id.changePasswordBtn).setOnClickListener {
            PasswordSheet.show(this) {
                Toast.makeText(requireContext(), "密码已更新；下次登录要用新密码", Toast.LENGTH_SHORT).show()
            }
        }
        view.findViewById<View>(R.id.logoutLink).setOnClickListener {
            val host = requireActivity()
            it.isEnabled = false
            UiRepository.logout { revoked ->
                if (!revoked) Toast.makeText(host, "本机已退出，未能撤销远端会话", Toast.LENGTH_LONG).show()
                if (!host.isDestroyed) host.recreate()
            }
        }

        Motion.rise(view, delay = 0L)
    }

    private fun pickPhoto() {
        pickImage.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    /** 选完先缩到 512px 存进私有目录，再刷新界面。 */
    private fun savePicked(uri: Uri) {
        val ctx = requireContext()
        try {
            val bitmap = ctx.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input)
            } ?: return fail("这张图读不出来，换一张试试", null)

            val file = File(ctx.filesDir, "avatar/draft-${System.currentTimeMillis()}.jpg")
            avatarPath = Avatar.store(ctx, bitmap, file)
            paint()
        } catch (e: Exception) {
            fail("这张图读不出来，换一张试试", null)
        }
    }

    /** 头像、名字、副标题都从这里刷。 */
    private fun paint() {
        val real = realField?.text?.toString().orEmpty().trim()
        val account = accountField?.text?.toString().orEmpty().trim()

        nameView.text = real.ifBlank { account.ifBlank { "还没有名字" } }

        val initial = when {
            real.isNotEmpty() -> real.take(1)
            account.isNotEmpty() -> account.take(1)
            else -> Profile.initial()
        }
        Avatar.bind(requireContext(), avatarImage, avatarText, avatarPath, initial, 64f)
    }

    private fun save() {
        val ctx = requireContext()
        val account = accountField.text.toString().trim()
        val real = realField.text.toString().trim()
        val phone = phoneField.text.toString().trim()
        val email = emailField.text.toString().trim()

        when {
            account.isEmpty() -> return fail("账号名不能为空（登录时用它）", accountField)
            phone.isNotEmpty() && (phone.count { it.isDigit() } < 6) ->
                return fail("电话要填数字，至少 6 位；不填就留空", phoneField)
            email.isNotEmpty() && (!email.contains("@") || !email.contains(".")) ->
                return fail("邮箱里要有 @ 和域名，例如 wsq@abdn.ac.uk", emailField)
        }

        warn.showIf(false)
        if (saving) return
        saving = true
        val draft = avatarPath
        remote(cta, true, failure = { saving = false; fail(it, null) }, call = {
            val body = obj("displayName" to real.ifBlank { account }, "phone" to phone, "email" to email)
            if (draft != null) {
                val bytes = File(draft).readBytes()
                body.put("avatar", "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP))
            }
            patch("/me", body)
        }) {
            saving = false
            avatarPath = Profile.avatarPath
            setEditing(false)
            paint()
            notice("资料已同步")
        }
    }

    private fun setEditing(value: Boolean) {
        editing = value
        listOf(realField, phoneField, emailField).forEach {
            it.isFocusable = value
            it.isFocusableInTouchMode = value
            it.isCursorVisible = value
            it.isLongClickable = value
        }
        view?.findViewById<View>(R.id.avatarBox)?.isEnabled = value
        view?.findViewById<View>(R.id.cancelEdit)?.showIf(value)
        cta.text = if (value) "保存个人信息" else "编辑个人信息"
    }

    override fun onDestroyView() {
        saving = false
        super.onDestroyView()
    }

    private fun fail(message: String, focus: View?) {
        warn.text = message
        warn.showIf(true)
        focus?.requestFocus()
    }
}
