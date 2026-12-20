package com.example.mycoursepractice.screens

import android.widget.LinearLayout
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.str
import com.example.mycoursepractice.ui.label
import org.json.JSONObject

internal fun LinearLayout.note(text: String) = addView(context.label(text, 14f, R.color.muted))

internal fun confidenceText(value: String) = when (value) {
    "high" -> "较高"
    "medium" -> "中等"
    "low" -> "较低，需核实"
    else -> "未说明"
}

internal fun jobActive(job: JSONObject?): Boolean =
    job?.optString("status") in listOf("queued", "running")

internal fun jobFailed(job: JSONObject?) = job?.optString("status") == "failed"

internal fun insightWaitingText(what: String, job: JSONObject?, segments: Boolean = false): String {
    val step = if (segments) job?.optInt("step")?.let { " · $it / ${job.optInt("segments")} 段" }.orEmpty() else ""
    return "$what 进行中$step… 可以离开此页，返回后查看结果。"
}
