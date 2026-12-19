package com.example.mycoursepractice.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class TaskCriterion(
    val id: String,
    val ownerId: String,
    val title: String,
    val target: Int,
    val achieved: Int,
    val unit: String,
    val version: Int
) {
    val met: Boolean get() = achieved >= target
}

data class TaskEntry(val project: Project, val item: WorkItem)

object TaskInsights {
    fun dueDate(value: String, year: Int = Calendar.getInstance().get(Calendar.YEAR)): Calendar? {
        val token = Regex("(?:\\d{4}-)?\\d{1,2}-\\d{1,2}").find(value)?.value ?: return null
        val input = if (token.count { it == '-' } == 1) "$year-$token" else token
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val date = try { parser.parse(input) } catch (_: Exception) { null } ?: return null
        return Calendar.getInstance().apply { time = date }
    }

    fun key(date: Calendar, pattern: String = "yyyy-MM-dd"): String =
        SimpleDateFormat(pattern, Locale.US).format(date.time)

    fun criteria(item: WorkItem): List<TaskCriterion> = item.criteria

    fun progress(item: WorkItem, member: String? = null): Double? {
        val rows = criteria(item).filter { member == null || it.ownerId == member }
        if (rows.isEmpty()) return if (member == null || item.shareOf(member) > 0) item.accepted.toDouble() else null
        return rows.sumOf { (it.achieved.toDouble() / it.target.coerceAtLeast(1)).coerceIn(0.0, 1.0) } / rows.size * 100
    }

    /** Workload = points × assigned share. Analysis never changes accepted contribution. */
    fun weightedProgress(entries: List<TaskEntry>, member: String? = null): Double? {
        val total = entries.sumOf { weight(it.item, member) }
        if (total <= 0) return null
        return entries.sumOf { weight(it.item, member) * (progress(it.item, member) ?: 0.0) } / total
    }

    fun weight(item: WorkItem, member: String? = null): Double =
        item.points.toDouble().coerceAtLeast(0.0) * (if (member == null) 1.0 else item.shareOf(member))

    fun expected(entries: List<TaskEntry>, member: String): Double? {
        val total = entries.sumOf { weight(it.item, member) }
        return if (total <= 0) null else entries.sumOf { weight(it.item, member) * it.item.expectedPercent } / total
    }
}
