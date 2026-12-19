package com.example.mycoursepractice.data

import org.json.JSONObject
import java.math.BigDecimal

data class Course(val id: String, val code: String, val name: String, val term: String, val ownerId: String) {
    val label get() = "$code · $name"
}
enum class Role { CREATOR, ADMIN, MEMBER }
fun decimal(n: Double): String = BigDecimal.valueOf(n).stripTrailingZeros().toPlainString()

class Project(
    val id: String, val courseId: String, val name: String, val groupLabel: String,
    val number: Int, val role: Role, val people: List<Member>, val items: List<WorkItem>,
    val totalPoints: Int, val archived: Boolean, val requireApproval: Boolean, val total: Double
) {
    val members get() = people.filter { it.role != "former" }
    val planVersion get() = "v$number"
    val manager get() = role != Role.MEMBER
    fun member(id: String) = people.first { it.id == id }
    fun nameOf(id: String?) = people.find { it.id == id }?.name ?: "—"
    fun pendingForViewer(viewer: String) = items.filter { it.stage == Stage.PENDING && it.submitterId != viewer }
}

data class Snapshot(val account: Account, val courses: List<Course>, val projects: List<Project>,
                    val invitations: List<JSONObject>, val joins: List<JSONObject>, val fetched: String)

/** Replace the complete server snapshot on the main thread. Selection is UI state only. */
object Workspace {
    private var data: Snapshot? = null
    val ready get() = data != null
    val snapshot get() = checkNotNull(data)
    var currentId: String? = null
        private set
    var version = 0
        private set
    var selectionLost = false
        private set
    fun publish(value: Snapshot?) {
        if (value?.account?.id != data?.account?.id) currentId = null
        if (currentId != null && value?.projects?.none { it.id == currentId } == true) {
            currentId = null
            selectionLost = true
        }
        data = value
        version++
    }
    val viewer get() = snapshot.account.id
    val projects get() = snapshot.projects
    val courses get() = snapshot.courses
    val current get() = projects.first { it.id == currentId }
    val courseLabel get() = courses.firstOrNull { it.id == current.courseId }?.label.orEmpty()
    val groupLabel get() = current.groupLabel
    val projectName get() = current.name
    val planLabel get() = "计划 ${current.planVersion}"
    val members get() = current.members
    val items get() = current.items
    fun openProject(id: String) { currentId = id }
    fun closeProject() { currentId = null; selectionLost = false }
    fun item(id: String) = items.first { it.id == id }
    fun member(id: String) = current.member(id)
    fun nameOf(id: String?) = current.nameOf(id)
    fun allocatedPoints() = items.sumOf { it.points }
    fun canEdit(item: WorkItem) = !current.archived && (current.manager || item.assigned)
    fun locked(item: WorkItem) = item.stage == Stage.DONE || item.stage == Stage.PENDING || item.status == "disputed"
    fun itemsOf(stage: Stage) = items.filter { it.stage == stage }
    fun pendingForViewer() = current.pendingForViewer(viewer)
    fun confirmedCount() = items.count { it.status == "confirmed" }
    fun pendingCount() = items.count { it.stage == Stage.PENDING }
    fun shareItemsOf(user: String) = items.filter { it.shareOf(user) > 0 }
    fun shareSummary(item: WorkItem) = if (item.shares.size == 1) "独担" else
        "分摊 " + item.shares.values.sortedDescending().joinToString("/") { decimal(kotlin.math.round(it * 10000) / 100) }
    fun formula(item: WorkItem, user: String): String {
        val share = decimal(kotlin.math.round(item.shareOf(user) * 10000) / 100)
        return when (item.status) {
            "disputed" -> "争议中 · 暂不计分"
            "confirmed" -> "${item.points} × ${item.accepted}% × $share% = ${decimal(item.scoreOf(user))}"
            else -> "尚未验收 · 暂不计分"
        }
    }
    fun total() = current.total
    fun scoreOf(id: String) = member(id).score
    fun ratioOf(id: String) = member(id).percent ?: 0.0
    fun shareOfTotal() = allocatedPoints()
    fun confirmedShareOfTotal() = if (allocatedPoints() == 0) 0.0 else total() * 100 / allocatedPoints()
    val SNAPSHOT get() = snapshot.fetched
    const val RULE = "基础分 × 已验收比例 × 实际分摊比例"
}
