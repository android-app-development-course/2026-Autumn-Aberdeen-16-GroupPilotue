package com.example.mycoursepractice.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.example.mycoursepractice.R
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

fun timestamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
fun JSONObject.ids(key: String): List<String> {
    val a = optJSONArray(key) ?: return emptyList()
    return List(a.length()) { a.getString(it) }
}

private fun Api.project(row: JSONObject): Project {
    val pid = row.getString("id")
    val base = "/projects/$pid"
    val people = list("$base/members").associateBy { it.getString("userId") }
    val tasks = list("$base/items")
    val settlement = get("$base/settlement")
    val lines = settlement.rows("items").associateBy { it.getString("itemId") }
    val scores = mutableMapOf<String, MutableMap<String, Double>>()
    val members = settlement.rows("members").map { m ->
        val id = m.getString("userId")
        val active = people[id]
        for (line in m.rows("breakdown")) {
            scores.getOrPut(line.getString("itemId")) { mutableMapOf() }[id] = line.getDouble("score")
        }
        Member(id, m.str("displayName"), active?.str("role") ?: "former", active?.str("account").orEmpty(),
            m.getDouble("score"), if (m.isNull("percent")) null else m.getDouble("percent"),
            active?.str("skills").orEmpty(), active?.str("availability").orEmpty())
    }
    val items = tasks.map { t ->
        val id = t.getString("id")
        val line = lines[id] ?: error("工作项已变更，请刷新")
        val submission = line.optJSONObject("submission")
        val shares = t.getJSONObject("shares")
        val stage = when (t.getString("stage")) {
            "todo" -> Stage.NOT_STARTED
            "doing" -> Stage.DOING
            "pending" -> Stage.PENDING
            "done" -> Stage.DONE
            else -> error("无法识别任务状态")
        }
        check((stage == Stage.PENDING) == (line.str("status") == "pending")) { "任务状态已变化，请刷新" }
        WorkItem(t.getInt("no"), id, t.str("title"), stage, t.str("ownerId"), t.getInt("points"),
            t.optInt("accepted", 0), shares.keys().asSequence().associateWith { shares.getDouble(it) / 100 },
            if (t.isNull("dueAt")) "" else timestamp(t.getLong("dueAt")), t.str("delivery"),
            t.str("location"), t.str("description"), t.str("criteria"),
            t.rows("checkpoints").map { TaskCriterion(it.str("id"), it.str("userId"), it.str("title"),
                it.getInt("target"), it.getInt("achieved"), it.str("unit"), it.getInt("version")) },
            t.getInt("version"), t.ids("dependencies"), t.ids("blockedBy"), submission?.str("id"),
            submission?.str("submitterId"), submission?.str("fileId")?.ifBlank { null },
            submission?.str("reviewerId")?.ifBlank { null },
            submission?.optLong("reviewedAt")?.takeIf { it > 0 }?.let(::timestamp),
            line.str("status"), line.getDouble("credited"), scores[id].orEmpty())
    }
    return Project(pid, row.str("courseId"), row.str("name"), row.str("groupName").ifBlank { "项目小组" },
        row.getInt("planVersion"), when (row.str("role")) {
            "owner" -> Role.CREATOR
            "admin" -> Role.ADMIN
            else -> Role.MEMBER
        }, members, items, row.getInt("totalPoints"), row.flag("archived"), row.flag("requireApproval"),
        settlement.getDouble("total"))
}

private fun Api.snapshot(): Snapshot {
    val m = get("/me")
    val avatar = m.str("avatar").takeIf { it.isNotBlank() }?.let {
        val file = File(context.cacheDir, "profile-${m.str("id")}.jpg")
        file.writeBytes(Base64.decode(it.substringAfter(','), Base64.DEFAULT))
        file.path
    }
    val account = Account(m.str("id"), m.str("account"), m.str("displayName"), m.str("phone"), m.str("email"),
        avatar, m.str("skills"), m.str("availability"), m.getInt("reminderHours"))
    val courses = list("/courses").map { Course(it.str("id"), it.str("code"), it.str("name"), it.str("term"), it.str("ownerId")) }
    val projects = list("/projects").map { project(it) }
    return Snapshot(account, courses, projects, list("/invitations"), list("/me/joins"), timestamp(System.currentTimeMillis()))
}

/** All HTTP and disk IO is serialized. UI receives immutable snapshots in response order. */
object UiRepository {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var context: Context
    var origin: String = ""
        private set
    private val settings get() = context.getSharedPreferences("gp_server", Context.MODE_PRIVATE)
    private var token: String? = null
    private var loaded = false
    var resetNavigation: (() -> Unit)? = null

    fun init(ctx: Context) {
        context = ctx.applicationContext
        origin = ctx.getString(R.string.api_base_url).ifEmpty { settings.getString("origin", "").orEmpty() }
        Session.migrate(context)
    }

    /** Only a build with no embedded URL may select a deployment, before authentication. */
    fun checkServer(address: String, callback: (Result<Unit>) -> Unit) {
        val target = address.trim().trimEnd('/')
        io.execute {
            val result = runCatching {
                val custom = context.getString(R.string.api_base_url).isBlank()
                if (custom) {
                    val uri = runCatching { java.net.URI(target) }.getOrNull()
                    require(uri != null && uri.scheme == "https" && !uri.host.isNullOrEmpty() &&
                        uri.userInfo == null && uri.query == null && uri.fragment == null &&
                        uri.path.isNullOrEmpty() && (uri.port == -1 || uri.port in 1..65535)
                    ) { "请填写 HTTPS 服务地址，例如 https://group.example.org" }
                } else check(target == origin)
                Api(context, target, null).checkHealth()
                if (custom && target != origin) {
                    settings.edit().putString("origin", target).apply()
                    origin = target
                    loaded = false
                    token = null
                }
            }
            main.post { callback(result) }
        }
    }

    private fun api() = Api(context, origin, token)

    private fun newSession(login: JSONObject) {
        val next = login.getString("token")
        Session.write(context, origin, next)
        token = next
        loaded = true
    }

    private fun reset() {
        Session.clear(context)
        token = null
        loaded = true
        main.post { Workspace.publish(null) }
    }

    fun restore(callback: (Result<Boolean>) -> Unit) {
        io.execute {
            val result = runCatching {
                if (!loaded) {
                    token = Session.read(context, origin)
                    loaded = true
                }
                if (token != null) refresh()
                token != null
            }.recoverCatching { e ->
                if (e is ApiError && e.status == 401) { reset(); false } else throw e
            }
            main.post { callback(result) }
        }
    }

    private fun refresh() {
        val snapshot = api().snapshot()
        main.post {
            Workspace.publish(snapshot)
            if (Workspace.selectionLost) resetNavigation?.invoke()
        }
    }

    fun login(account: String, password: String, register: Boolean, callback: (Result<Unit>) -> Unit) {
        io.execute {
            val result = runCatching {
                val action = if (register) "register" else "login"
                newSession(Api(context, origin, null).post("/auth/$action", obj("account" to account, "password" to password)))
                refresh()
            }
            main.post { callback(result) }
        }
    }

    fun logout(callback: (Boolean) -> Unit) {
        io.execute {
            val revoked = runCatching { api().post("/auth/logout") }.isSuccess
            reset()
            main.post { callback(revoked) }
        }
    }

    fun changePassword(old: String, new: String, callback: (Result<Unit>) -> Unit) {
        run(false, { newSession(post("/me/password", obj("oldPassword" to old, "newPassword" to new))) }, callback)
    }

    fun <T> run(sync: Boolean, operation: Api.() -> T, callback: (Result<T>) -> Unit) {
        val owner = Workspace.viewer
        io.execute {
            val result = runCatching {
                check(token != null) { "请重新登录" }
                val value = api().operation()
                if (sync) {
                    try { refresh() } catch (e: Exception) {
                        if (e is ApiError && e.status == 401) throw e
                        throw IllegalStateException("请求已完成，但刷新失败。请返回刷新，避免重复操作。", e)
                    }
                }
                value
            }
            val error = result.exceptionOrNull()
            if (error is ApiError && error.code == "UNAUTHENTICATED") {
                reset()
                main.post { resetNavigation?.invoke() }
            } else main.post {
                if (Workspace.ready && Workspace.viewer == owner) callback(result)
            }
        }
    }

    fun reload(callback: (Result<Unit>) -> Unit) = run(false, { refresh() }, callback)
}
