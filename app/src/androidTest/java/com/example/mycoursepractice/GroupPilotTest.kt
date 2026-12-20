package com.example.mycoursepractice

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.provider.MediaStore
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.TextView
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.screens.*
import com.example.mycoursepractice.ui.popBack
import java.io.File
import java.util.UUID

/** Runs only against a disposable backend and a separate app ID, without test-library downloads. */
class GroupPilotTest : Instrumentation() {
    private lateinit var host: MainActivity
    private var phase = "collaboration"
    private var step = "startup"
    private val origin = "http://10.0.2.2:18080"

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        phase = arguments?.getString("phase") ?: "collaboration"
        start()
    }

    override fun onStart() {
        try {
            check(targetContext.packageName.endsWith(".integration") && targetContext.getString(R.string.api_base_url) == origin)
            if (phase != "restore") Session.clear(targetContext)
            host = startActivitySync(Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            when (phase) {
                "registration" -> registration()
                "collaboration" -> collaboration()
                "restore" -> verifyRestore()
                "reassignment" -> reassignment()
                else -> error("Unknown test phase")
            }
            finish(Activity.RESULT_OK, Bundle().apply { putString("result", "GROUPPILOT_PASS") })
        } catch (ex: Throwable) {
            finish(Activity.RESULT_CANCELED, Bundle().apply {
                putString("result", "FAILED at $step: " + ex.stackTraceToString().take(2400))
            })
        }
    }

    private fun ui(block: () -> Unit) {
        var failure: Throwable? = null
        runOnMainSync { try { block() } catch (e: Throwable) { failure = e } }
        failure?.let { throw it }
    }

    override fun callActivityOnResume(activity: Activity) {
        super.callActivityOnResume(activity)
        if (activity is MainActivity) host = activity
    }

    private val page get() = host.supportFragmentManager.findFragmentById(R.id.container)
    private fun waitFor(description: String, checkReady: () -> Boolean) {
        step = description
        repeat(200) {
            var ready = false
            ui { ready = checkReady() }
            if (ready) { waitForIdleSync(); return }
            SystemClock.sleep(75)
        }
        var screen = ""
        ui {
            screen = page?.javaClass?.simpleName.orEmpty() + " " +
                listOf(R.id.warnText, R.id.footerNote).mapNotNull { host.findViewById<TextView>(it)?.text }
        }
        error("Timeout at $description on $screen")
    }

    private fun field(id: Int, value: String) = host.findViewById<EditText>(id).setText(value)
    private fun click(id: Int) = check(host.findViewById<View>(id).performClick())
    private fun View.allViews(): List<View> = if (this is ViewGroup)
        listOf(this) + (0 until childCount).flatMap { getChildAt(it).allViews() } else listOf(this)

    private fun label(text: String) = page?.view?.allViews()?.filterIsInstance<TextView>()
        ?.firstOrNull { it.text.toString() == text }

    private fun registration() {
        val name = "组A"
        val password = UUID.randomUUID().toString().take(8)
        val other = UUID.randomUUID().toString()
        fun submit(account: String, pass: String, action: Int = R.id.registerBtn) = ui {
            field(R.id.userField, account)
            field(R.id.passField, pass)
            click(action)
        }
        fun rejected(account: String, pass: String, message: String, action: Int = R.id.registerBtn) {
            submit(account, pass, action)
            waitFor("rejection: $message") {
                page is LoginFragment && !Workspace.ready &&
                    host.findViewById<TextView>(R.id.warnText).let { it.isShown && it.text.toString() == message } &&
                    host.findViewById<View>(R.id.registerBtn).isEnabled
            }
            check(Session.read(targetContext, origin) == null)
        }
        waitFor("registration form") {
            page is LoginFragment && host.findViewById<View>(R.id.registerBtn).isEnabled &&
                host.findViewById<TextView>(R.id.footerNote).text.startsWith("服务已连接")
        }
        for (invalid in listOf("", "a", "a".repeat(65))) {
            rejected(invalid, password, "请填写 2 到 64 个字符的账号")
        }
        for (invalid in listOf("", password.take(7), "a".repeat(129))) {
            rejected(name, invalid, "密码长度为 8 到 128 位")
        }
        rejected("组 员", password, "账号格式无效")
        submit(" $name ", password)
        waitFor("registration and automatic sign-in") {
            page is LibraryFragment && Workspace.ready && Profile.accountName == name.lowercase() &&
                Workspace.projects.isEmpty() && host.findViewById<View>(R.id.emptyBox).isShown
        }
        val id = Workspace.viewer
        val token = checkNotNull(Session.read(targetContext, origin))
        check(Api(targetContext, origin, token).get("/me").getString("id") == id)
        logoutFromLibrary()
        rejected(name.lowercase(), other, "账号已存在")
        rejected(name, other, "账号或密码不正确", R.id.cta)
        submit(name, password, R.id.cta)
        waitFor("original account preserved") { page is LibraryFragment && Workspace.ready && Workspace.viewer == id }
        logoutFromLibrary()
        val maxAccount = "U".repeat(64)
        submit(maxAccount, UUID.randomUUID().toString().repeat(4).take(128))
        waitFor("maximum lengths") {
            page is LibraryFragment && Workspace.ready && Profile.accountName == maxAccount.lowercase() &&
                Workspace.viewer != id && Workspace.projects.isEmpty()
        }
        logoutFromLibrary()
    }

    private fun logoutFromLibrary() {
        ui { click(R.id.profileChip) }
        waitFor("account before logout") { page is ProfileFragment }
        ui { click(R.id.logoutLink) }
        waitFor("logout") { page is LoginFragment && !Workspace.ready && host.findViewById<View>(R.id.cta).isEnabled }
        check(Session.read(targetContext, origin) == null)
    }

    private fun switchAccount(account: String, password: String) {
        ui { if (page !is LibraryFragment) host.openLibrary() }
        waitFor("library before logout") { page is LibraryFragment }
        logoutFromLibrary()
        ui { field(R.id.userField, account); field(R.id.passField, password); click(R.id.cta) }
        waitFor("login after switching") { page is LibraryFragment && Workspace.ready && Profile.accountName == account }
    }

    // Exercise the real content resolver and upload UI. Only the system chooser result is supplied.
    @android.annotation.TargetApi(29)
    private fun submitFile(key: String, contents: ByteArray): String {
        val resolver = targetContext.contentResolver
        val name = "GroupPilot-交付-$key.txt"
        val input = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
        }))
        try {
            checkNotNull(resolver.openOutputStream(input)).use { it.write(contents) }
            val filter = IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                addDataType("*/*")
            }
            val monitor = addMonitor(filter, ActivityResult(Activity.RESULT_OK, Intent().setData(input)), true)
            try {
                ui { click(R.id.dropZone) }
                waitFor("content URI selected") { label(name) != null }
            } finally { removeMonitor(monitor) }
            ui { click(R.id.cta) }
            waitFor("submitter waiting") {
                page is ItemDetailFragment && Workspace.items.single().stage == Stage.PENDING &&
                    !host.findViewById<View>(R.id.cta).isEnabled
            }
            val task = Workspace.items.single()
            check(task.submitterId == Workspace.viewer && Workspace.pendingForViewer().isEmpty())
            return checkNotNull(task.fileId)
        } finally {
            resolver.delete(input, null, null)
        }
    }

    private fun collaboration() {
        waitFor("login form") { page is LoginFragment && host.findViewById<View>(R.id.cta).isEnabled }
        val key = UUID.randomUUID().toString().take(8)
        val password = UUID.randomUUID().toString()
        ui {
            field(R.id.userField, "owner$key")
            field(R.id.passField, password)
            click(R.id.registerBtn)
        }
        waitFor("new account") { page is LibraryFragment && Workspace.ready }
        val owner = Workspace.viewer
        val session = Session.read(targetContext, origin) ?: error("Missing session")
        var a = Api(targetContext, origin, session)
        val memberPassword = UUID.randomUUID().toString()
        val second = Api(targetContext, origin, null).post("/auth/register",
            obj("account" to "member$key", "password" to memberPassword))
        val b = Api(targetContext, origin, second.getString("token"))
        val other = second.getJSONObject("user").getString("id")
        step = "profile"
        ui { click(R.id.profileChip) }
        waitFor("profile") { page is ProfileFragment }
        ui { click(R.id.cta); field(R.id.realField, "测试组长"); click(R.id.cta) }
        waitFor("profile saved") { Profile.realName == "测试组长" }
        ui { page!!.popBack() }
        waitFor("library") { page is LibraryFragment }
        ui { click(R.id.createBtn) }
        waitFor("create") { page is CreateProjectFragment }
        ui {
            field(R.id.courseCode, "UX101")
            field(R.id.courseName, "交互设计")
            field(R.id.nameField, "跨端协作")
            click(R.id.approvalRow)
            click(R.id.cta)
        }
        waitFor("board") { page is BoardFragment && Workspace.currentId != null }
        val pid = Workspace.current.id
        val path = "/projects/$pid"
        val code = a.post("$path/invitations", obj("account" to "member$key")).getString("code")
        switchAccount("member$key", memberPassword)
        ui { click(R.id.joinBtn) }
        waitFor("invitation form") { page is JoinProjectFragment }
        ui { field(R.id.codeField, code); click(R.id.cta) }
        waitFor("invitation preview with expiry") {
            page is JoinProjectFragment && host.findViewById<TextView>(R.id.previewName).text == "跨端协作" &&
                host.findViewById<TextView>(R.id.previewFacts).text.startsWith("有效期至 ") &&
                host.findViewById<TextView>(R.id.cta).text == "申请加入"
        }
        ui { click(R.id.cta) }
        waitFor("application pending") {
            page is LibraryFragment && Workspace.projects.isEmpty() &&
                Workspace.snapshot.joins.singleOrNull()?.str("status") == "pending"
        }
        check(b.list("/me/joins").single().str("name") == "跨端协作")
        switchAccount("owner$key", password)
        ui { host.openProject(pid) }
        waitFor("owner before approval") { page is BoardFragment && Workspace.current.manager }
        ui { click(R.id.groupLabel) }
        waitFor("join request") { page is GroupOverviewFragment && label("批准") != null }
        ui { check(label("批准")!!.performClick()) }
        waitFor("second member") { Workspace.members.size == 2 }
        ui { page!!.popBack() }
        waitFor("board after approval") { page is BoardFragment }
        ui { click(R.id.addItem) }
        waitFor("task form") { page is ItemEditFragment }
        ui {
            field(R.id.titleField, "交付报告")
            field(R.id.pointsField, "10")
            val fields = host.findViewById<View>(R.id.shareRows).allViews().filterIsInstance<EditText>()
            for ((i, person) in Workspace.members.withIndex()) fields[i].setText(if (person.id == other) "25" else "75")
            page!!.requireView().allViews().filterIsInstance<EditText>().first { it.hint == "写清楚怎样验收" }.setText("含两行原文")
            click(R.id.cta)
        }
        waitFor("task created") { page is BoardFragment && Workspace.items.size == 1 }
        val item = Workspace.items.single()
        step = "file submission"
        val contents = "Submit a prototype and a report.\n验收原文".toByteArray()
        switchAccount("member$key", memberPassword)
        ui { host.openProject(pid) }
        waitFor("member board") { page is BoardFragment && Workspace.current.role == Role.MEMBER }
        ui {
            check(host.findViewById<View>(R.id.addItem).visibility != View.VISIBLE)
            click(R.id.rowRoot)
        }
        waitFor("member task") { page is ItemDetailFragment }
        ui { click(R.id.cta) }
        waitFor("submission form") { page is SubmitFragment }
        val fid = submitFile(key, contents)
        switchAccount("owner$key", password)
        a = Api(targetContext, origin, Session.read(targetContext, origin))
        ui { host.openProject(pid) }
        waitFor("pending review") { page is BoardFragment && Workspace.pendingForViewer().any { it.id == item.id } }
        ui { click(R.id.pendingStrip) }
        waitFor("detail") { page is ItemDetailFragment }
        ui { click(R.id.cta) }
        waitFor("non-submitter confirmation") { page is ConfirmFragment }
        ui {
            check(label("0 → 7.5") != null && label("0 → 2.5") != null)
            click(R.id.cta)
        }
        waitFor("server settlement") { page is ItemDetailFragment && Workspace.total() == 10.0 }
        check(b.get("$path/settlement/$owner").getDouble("score") == 7.5)
        check(a.get("$path/settlement/$other").getDouble("score") == 2.5)
        ui { check(label("查看原文件与证据定位")!!.performClick()) }
        waitFor("evidence") {
            page is EvidenceFragment && page!!.requireView().allViews().filterIsInstance<TextView>().any { it.text.contains("验收原文") }
        }
        val output = File(targetContext.cacheDir, "output.txt")
        a.save("/materials/$fid/download", Uri.fromFile(output))
        check(contents.contentEquals(output.readBytes()))
        verifyAi()
        ui { page!!.popBack() }
        waitFor("detail after evidence") { page is ItemDetailFragment }
        ui { page!!.popBack() }
        waitFor("return to board") { page is BoardFragment }
        ui { host.openTab(2) }
        waitFor("report") { page is ReportFragment && host.findViewById<TextView>(R.id.totalText).text.toString().startsWith("10") }
        a.save("$path/report", Uri.fromFile(output))
        check(org.json.JSONObject(output.readText()).getDouble("total") == 10.0)
        ui { host.openTab(1) }
        waitFor("inbox") { page is InboxFragment && host.findViewById<TextView>(R.id.unreadLabel).text.contains("未读") }
        ui { host.openTab(3) }
        waitFor("materials") { page is MaterialsFragment && host.findViewById<TextView>(R.id.countLabel).text.contains("1 份") }
    }

    private fun dialogButton(name: String) {
        waitFor("dialog $name") {
            uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(name)?.any {
                it.text?.toString()==name && it.isClickable && it.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } == true
        }
    }

    private fun press(text: String) {
        waitFor(text) { label(text)?.isEnabled==true }
        ui { check(label(text)!!.performClick()) }
    }

    private fun verifyAi() {
        press("AI 解读与分工")
        press("分析作业要求")
        dialogButton("确认")
        press("English")
        waitFor("English interpretation") { page!!.requireView().allViews().filterIsInstance<TextView>().any { it.text.contains("Submit a prototype") } }
        ui { page!!.requireView().allViews().filterIsInstance<TextView>().first { it.text.startsWith("核对原文") }.performClick() }
        waitFor("AI evidence") { page is RequirementFragment && label("Submit a prototype and a report.")!=null }
        ui { page!!.popBack() }
        waitFor("editable selection") { label("已核对，纳入分工") is android.widget.CheckBox }
        ui {
            val include = label("已核对，纳入分工") as android.widget.CheckBox
            include.performClick()
            check(include.isChecked)
        }
        press("生成分工草稿")
        dialogButton("确认")
        press("编辑任务 #1")
        dialogButton("保存")
        press("发起分工提案")
        dialogButton("确认")
        waitFor("AI proposal with dependencies") {
            page is PlanFragment && label("同意")!=null && page!!.requireView().allViews().filterIsInstance<TextView>().any { it.text.contains("新增 #2 · 前置 #1") }
        }
        check(Workspace.items.size==1)
        press("撤回")
        dialogButton("确认")
        waitFor("no task after withdrawal") { label("计划调整 · 已撤回")!=null && Workspace.items.size==1 }
        ui { page!!.popBack() }
        waitFor("saved draft") { page is AiFragment && label("查看提案与回执")!=null }
        ui { page!!.popBack() }
        waitFor("back to evidence") { page is EvidenceFragment }
    }

    private fun reassignment() {
        waitFor("member login") { page is LoginFragment && host.findViewById<View>(R.id.cta).isEnabled }
        val key = UUID.randomUUID().toString().take(8)
        val created = Api(targetContext,origin,null).post("/auth/register",
            obj("account" to "lead$key", "password" to UUID.randomUUID().toString()))
        val owner = Api(targetContext,origin,created.str("token"))
        val lead = created.getJSONObject("user").str("id")
        val course = owner.post("/courses",obj("code" to "AI$key","name" to "模拟","term" to "2026"))
        val p = owner.post("/projects",obj("courseId" to course.str("id"),"name" to "满分项目","requireApproval" to false))
        val path = "/projects/"+p.str("id")
        owner.post("$path/items",obj("title" to "写作任务","points" to 100,"criteria" to "提交报告",
            "ownerId" to lead,"shares" to obj(lead to 100)))
        val tmp = File(targetContext.cacheDir,"requirements.txt").apply { writeText("No assignment requirements") }
        val file = owner.upload(p.str("id"),Uri.fromFile(tmp))
        val invite = owner.post("$path/invitations")
        ui { field(R.id.userField,"regular$key"); field(R.id.passField,UUID.randomUUID().toString()); click(R.id.registerBtn) }
        waitFor("regular account") { page is LibraryFragment && Workspace.ready }
        val regular = Api(targetContext,origin,Session.read(targetContext,origin))
        regular.post("$path/join",obj("code" to invite.str("code")))
        ui { page!!.requireView().allViews().filterIsInstance<TextView>().first { it.text.startsWith("刷新项目与邀请") }.performClick() }
        waitFor("joined project") { Workspace.projects.any { it.id==p.str("id") } }
        ui { host.openProject(p.str("id")) }
        waitFor("ordinary member") { page is BoardFragment && !Workspace.current.manager }
        ui { host.supportFragmentManager.beginTransaction().replace(R.id.container,EvidenceFragment.open(file.str("id"))).addToBackStack(null).commit() }
        press("AI 解读与分工")
        press("分析作业要求")
        dialogButton("确认")
        waitFor("empty analysis still allows task-only reassignment") {
            label("作业要求 · 0 条")!=null && page!!.requireView().allViews().filterIsInstance<android.widget.CheckBox>().size==1
        }
        ui { page!!.requireView().allViews().filterIsInstance<android.widget.CheckBox>().forEach { it.performClick() } }
        press("生成重新分工草稿")
        dialogButton("确认")
        press("编辑任务 #1")
        dialogButton("保存")
        press("发起分工提案")
        dialogButton("确认")
        waitFor("reassignment proposal") { page is PlanFragment && label("同意")!=null }
        val prop = owner.list("$path/proposals").single()
        check(prop.rows("changes").single().has("patch"))
        press("同意")
        dialogButton("确认")
        waitFor("waiting for lead") { page is PlanFragment && label("撤回")!=null && label("同意")==null }
        check(owner.list("$path/items").single().str("ownerId")==lead)
        owner.post("/plan-proposals/"+prop.str("id")+"/confirm",obj("approve" to true))
        val result = owner.list("$path/items").single()
        check(result.str("ownerId")==Workspace.viewer && result.getInt("points")==100)
        val voice = File(targetContext.cacheDir,"example.wav")
        val pcm = java.nio.ByteBuffer.allocate(16044).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        pcm.put("RIFF".toByteArray()).putInt(16036).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(16000)
        voice.writeBytes(pcm.array())
        val recording=regular.upload(p.str("id"),Uri.fromFile(voice))
        waitForIdleSync()
        for (attempt in 0..60) {
            if (regular.get("/jobs/"+recording.str("jobId")).str("status")=="completed") break
            SystemClock.sleep(100)
        }
        ui { host.supportFragmentManager.beginTransaction().replace(R.id.container,EvidenceFragment.open(recording.str("id"))).addToBackStack(null).commit() }
        press("语音转写与时间段")
        press("转写录音")
        dialogButton("确认")
        press("对照任务检查成果")
        waitFor("choose task for analysis") {
            page is AssessmentFragment && page!!.requireView().allViews().filterIsInstance<TextView>().any { it.text.contains("写作任务") }
        }
        ui { check(page!!.requireView().allViews().filterIsInstance<TextView>().first { it.text.contains("写作任务") }.performClick()) }
        press("检查成果")
        dialogButton("确认")
        press("核对并记录进度")
        check(regular.get("/items/"+result.str("id")).rows("checkpoints").isEmpty())
        dialogButton("提交")
        waitFor("progress recorded") { page is AssessmentFragment && page!!.requireView().allViews().filterIsInstance<TextView>().any { it.text.startsWith("已确认 ·") } }
        val recorded=regular.get("/items/"+result.str("id"))
        check(recorded.rows("checkpoints").single().getInt("achieved")==67)
        check(recorded.isNull("accepted") && regular.get("$path/settlement").getDouble("total")==0.0)
    }

    private fun verifyRestore() {
        waitFor("restore after process restart") { page is LibraryFragment && Workspace.ready }
        check(Workspace.projects.single().total == 10.0)
        check(Workspace.projects.single().items.single().stage == Stage.DONE)
        check(Profile.realName == "测试组长")
        ui { check(label("个人全任务总览")!!.performClick()) }
        waitFor("all tasks") { page is TaskOverviewFragment }
        ui { page!!.popBack() }
        waitFor("restored library") { page is LibraryFragment }
        ui { host.openProject(Workspace.projects.single().id) }
        waitFor("restored board") { page is BoardFragment }
        ui { click(R.id.settingsLink) }
        waitFor("settings") { page is ProjectSettingsFragment }
        ui { check(label("计划版本与变更提案")!!.performClick()) }
        waitFor("plan history") { page is PlanFragment && label("展开 / 收起版本") != null }
        ui { host.openLibrary() }
        waitFor("switch project") { page is LibraryFragment }
        logoutFromLibrary()

        val password = UUID.randomUUID().toString()
        val name = "fresh" + UUID.randomUUID().toString().take(8)
        Api(targetContext, origin, null).post("/auth/register", obj("account" to name, "password" to password))
        ui { field(R.id.userField, name); field(R.id.passField, password); click(R.id.cta) }
        waitFor("second login") { page is LibraryFragment && Workspace.snapshot.account.account == name }
        check(Workspace.projects.isEmpty())
        val token = Session.read(targetContext, origin) ?: error("Missing new session")
        Api(targetContext, origin, token).post("/auth/logout")
        ui { check(page!!.requireView().allViews().filterIsInstance<TextView>()
            .first { it.text.startsWith("刷新项目与邀请") }.performClick()) }
        waitFor("revoked session") { page is LoginFragment && !Workspace.ready && host.findViewById<View>(R.id.cta).isEnabled }
    }
}
