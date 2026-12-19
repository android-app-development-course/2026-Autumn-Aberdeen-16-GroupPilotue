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

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import com.example.mycoursepractice.ui.widget.SegmentBar

class SubmitFragment : Fragment(R.layout.fragment_submit) {
    companion object {
        fun newInstance(id: String) = SubmitFragment().apply { arguments = Bundle().apply { putString("id", id) } }
    }
    private var picked: Uri? = null
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && view != null) select(uri)
    }

    private fun select(uri: Uri?) {
        picked = uri
        val root = requireView()
        root.findViewById<View>(R.id.dropZone).show(uri == null)
        root.findViewById<View>(R.id.filePicked).show(uri != null)
        if (uri != null) {
            val name = runCatching {
                requireContext().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull()
            root.findViewById<TextView>(R.id.pickedName).text = name ?: "已选择文件"
            root.findViewById<TextView>(R.id.pickedMeta).text = "确认提交后开始上传"
        }
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        val pid = Workspace.current.id
        val item = Workspace.item(requireArguments().getString("id")!!)
        bindBackBar(view, "提交成果")
        view.findViewById<TextView>(R.id.itemLabel).text = "工作项 ${item.no}"
        view.findViewById<TextView>(R.id.titleText).text = item.title
        view.findViewById<TextView>(R.id.metaText).text = item.standard
        val cta = view.findViewById<TextView>(R.id.cta)
        cta.text = "提交给其他成员验收"
        val warn = view.findViewById<TextView>(R.id.warnText)
        view.findViewById<TextView>(R.id.footerNote).text = "上传后可在材料页查看解析状态，验收后才计分"
        val panels = listOf(R.id.filePanel, R.id.linkPanel, R.id.textPanel)
        var mode = 0
        fun choose(index: Int) {
            mode = index
            panels.forEachIndexed { i, panel -> view.findViewById<View>(panel).show(i == mode) }
            warn.show(false)
        }
        choose(0)
        view.findViewById<SegmentBar>(R.id.mode).configure(listOf("文件", "链接", "文字"),
            listOf("上传附件", "粘贴地址", "直接写"), 0, ::choose)
        view.findViewById<View>(R.id.dropZone).setOnClickListener { picker.launch(arrayOf("*/*")) }
        view.findViewById<View>(R.id.pickedClear).setOnClickListener { select(null) }
        select(picked)
        fun fail(msg: String) {
            cta.text = "提交给其他成员验收"
            warn.text = msg
            warn.show(true)
        }
        cta.setOnClickListener {
            val file = picked.takeIf { mode == 0 }
            val payload = obj("version" to item.version, "note" to view.findViewById<EditText>(R.id.noteField).text.toString())
            when (mode) {
                0 -> if (file == null) return@setOnClickListener fail("请先选择文件")
                1 -> payload.put("link", view.findViewById<EditText>(R.id.linkField).text.toString().trim())
                else -> payload.put("text", view.findViewById<EditText>(R.id.textField).text.toString().trim())
            }
            cta.text = if (file != null) "上传并提交中…" else "提交中…"
            remote(cta, true, ::fail, call = {
                if (file != null) payload.put("fileId", upload(pid, file).getString("id"))
                post("/items/${item.id}/submissions", payload)
            }) {
                notice(if (it.isNull("accepted")) "成果已提交，等待验收" else "该成果已验收，请提交新版本")
                popBack()
            }
        }
    }
}
