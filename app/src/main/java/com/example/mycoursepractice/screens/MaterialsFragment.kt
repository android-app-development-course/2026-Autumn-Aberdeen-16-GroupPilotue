package com.example.mycoursepractice.screens

import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import com.example.mycoursepractice.ui.*
import org.json.JSONArray
import org.json.JSONObject

import androidx.activity.result.contract.ActivityResultContracts

internal fun JSONObject.jobLabel() = when (str("status")) {
    "completed" -> if (optJSONObject("metadata")?.flag("manualTranscript") == true) "音频已校验 · 可标注时间段" else "解析完成"
    "failed" -> "解析失败 · " + str("error")
    "running" -> "解析中 · ${optInt("progress")}%"
    else -> "排队中"
}

class MaterialsFragment : Fragment(R.layout.fragment_materials) {
    private val poll = Runnable { if (isResumed) load() }
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || view == null) return@registerForActivityResult
        val pid = Workspace.current.id
        val add = requireView().findViewById<TextView>(R.id.addMaterial)
        add.text = "正在上传…"
        remote(add, failure = { add.text = "+ 添加材料"; notice(it) }, call = { upload(pid, uri) }) {
            add.text = "+ 添加材料"
            if (it.flag("duplicate")) notice("相同文件已存在")
            load()
        }
    }
    override fun onViewCreated(view: View, state: Bundle?) {
        bindAppSettings(view)
        view.findViewById<TextView>(R.id.courseLabel).text = Workspace.courseLabel
        view.findViewById<View>(R.id.addMaterial).apply {
            show(!Workspace.current.archived)
            setOnClickListener { picker.launch(arrayOf("*/*")) }
        }
    }
    override fun onResume() { super.onResume(); load() }
    override fun onPause() { view?.removeCallbacks(poll); super.onPause() }

    private fun load() {
        val root = requireView()
        root.removeCallbacks(poll)
        val rows = root.findViewById<LinearLayout>(R.id.materialRows)
        val count = root.findViewById<TextView>(R.id.countLabel)
        val pid = Workspace.current.id
        count.setOnClickListener { load() }
        remote(failure = { count.text = "点此重试"; notice(it) }, call = { list("/projects/$pid/materials") }) { files ->
            rows.removeAllViews()
            val latest = files.distinctBy { it.str("seriesId") }
            count.text = "${latest.size} 份 · 刷新"
            if (files.isEmpty()) rows.addView(requireContext().label("暂无材料，可上传文档、截图、文字或 5 分钟内的音频。"))
            for (file in latest) {
                val job = file.getJSONObject("job")
                val card = rows.card(file.str("name"), "v${file.optInt("version")} · ${Workspace.nameOf(file.str("userId"))} · ${job.jobLabel()}")
                if (job.str("status") == "running") card.addView(ProgressBar(requireContext(), null, android.R.attr.progressBarStyleHorizontal).apply {
                    progress = job.optInt("progress")
                })
                card.button("查看证据与版本 ›") { push(EvidenceFragment.open(file.str("id"))) }
            }
            if (isResumed && files.any { it.getJSONObject("job").str("status") in listOf("queued", "running") }) {
                root.removeCallbacks(poll)
                root.postDelayed(poll, 1800)
            }
        }
    }
}
