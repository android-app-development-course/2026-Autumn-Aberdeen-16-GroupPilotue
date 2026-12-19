package com.example.mycoursepractice.data

enum class Stage(val label: String) {
    NOT_STARTED("待开始"), DOING("进行中"), PENDING("待确认"), DONE("已完成")
}

data class Member(val id: String, val name: String, val role: String, val account: String,
                  val score: Double, val percent: Double?, val skills: String, val availability: String) {
    val initial get() = name.take(1)
    val roleName get() = when (role) {
        "owner" -> "组长"
        "admin" -> "管理员"
        "former" -> "已离组"
        else -> "成员"
    }
}

data class Req(val label: String, val value: String, val warn: Boolean = false)
data class WorkItem(
    val no: Int, val id: String, val title: String, val stage: Stage, val ownerId: String,
    val points: Int, val accepted: Int, val shares: Map<String, Double>, val due: String,
    val form: String, val location: String, val note: String, val standard: String,
    val criteria: List<TaskCriterion>, val version: Int, val dependencies: List<String>,
    val blockedBy: List<String>, val submissionId: String?, val submitterId: String?,
    val fileId: String?, val confirmerId: String?, val confirmedAt: String?,
    val status: String, val confirmedPoints: Double, val scores: Map<String, Double>
) {
    val expectedPercent get() = 100
    val affected get() = blockedBy.isNotEmpty() || status == "disputed"
    val reqs get() = listOf(Req("验收标准", standard), Req("交付形式", form), Req("交付位置", location),
        Req("截止", due), Req("说明", note)).filter { it.value.isNotBlank() }
    val assigned get() = ownerId == Workspace.viewer || shareOf(Workspace.viewer) > 0
    fun shareOf(memberId: String) = shares[memberId] ?: 0.0
    fun scoreOf(memberId: String) = scores[memberId] ?: 0.0
    fun acceptedLabel() = if (status == "disputed") "争议中" else "$accepted%"
}
