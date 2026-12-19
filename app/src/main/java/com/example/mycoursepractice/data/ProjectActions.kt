package com.example.mycoursepractice.data

import org.json.JSONArray
import org.json.JSONObject

data class ProjectDraft(val course: Course, val name: String, val points: Int,
                        val approval: Boolean, val template: Int, val owner: String)

fun Api.createProject(draft: ProjectDraft): String {
    val course = draft.course
    val cid = course.id.ifEmpty {
        list("/courses").find { it.str("ownerId") == draft.owner && it.str("code") == course.code &&
            it.str("term") == course.term && it.str("name") == course.name }?.str("id")
            ?: post("/courses", obj("code" to course.code, "name" to course.name, "term" to course.term)).getString("id")
    }
    val pid = post("/projects", obj("name" to draft.name, "courseId" to cid, "totalPoints" to draft.points,
        "requireApproval" to draft.approval)).getString("id")
    if (draft.template != 0) {
        val weeks = draft.template == 1
        val names = listOf("需求整理", "方案设计", "成果制作", "整合与审核")
        val weights = if (weeks) listOf(25, 25, 25, 25) else listOf(20, 30, 30, 20)
        var left = draft.points
        try {
            for (i in names.indices) {
                val title = if (weeks) "第 ${i+1} 周" else names[i]
                val points = if (i == 3) left else (draft.points * weights[i] / 100).coerceIn(1, left - 3 + i)
                left -= points
                post("/projects/$pid/items", obj("title" to title, "points" to points, "ownerId" to draft.owner,
                    "criteria" to "提交$title 的成果及自查记录", "shares" to obj(draft.owner to 100)))
            }
        } catch (e: Exception) {
            throw IllegalStateException("项目已创建，模板添加中断，请返回项目库刷新并补齐工作项。", e)
        }
    }
    return pid
}

fun Api.propose(project: Project, item: WorkItem, change: JSONObject, reason: String): JSONObject {
    change.put("itemId", item.id)
    return post("/projects/${project.id}/plan-proposals", obj("baseVersion" to project.number,
        "reason" to reason, "changes" to JSONArray().put(change)))
}
