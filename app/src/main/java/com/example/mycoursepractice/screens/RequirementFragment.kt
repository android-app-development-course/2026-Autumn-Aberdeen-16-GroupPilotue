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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File

class RequirementFragment : LedgerPage("原文定位") {
    companion object {
        fun open(file: String, anchor: String, index: Int) = RequirementFragment().apply {
            arguments = Bundle().apply {
                putString("file", file)
                putString("anchor", anchor)
                putInt("index", index)
            }
        }
    }
    override fun render() {
        val args = requireArguments()
        val path = "/materials/" + args.getString("file")
        heading("加载证据…", "")
        remote(call = { get("$path/evidence") }) { data ->
            val file = data.getJSONObject("file")
            val anchors = data.rows("anchors")
            val row = anchors.find { it.str("id") == args.getString("anchor") }
                ?: return@remote heading("证据已更新", "返回材料页重新选择")
            val index = anchors.indexOf(row)
            val where = row.getJSONObject("locator")
            heading(locationText(where), file.str("name") + " · v" + file.getInt("version"))
            val mime = file.str("mime")
            if (mime == "application/pdf" || mime.startsWith("image/")) {
                val image = ImageView(requireContext()).apply { adjustViewBounds = true }
                body.addView(image)
                remote(failure = { notice("无法预览，请下载原文件查看") }, call = {
                    val temp = File.createTempFile("gp-preview-", ".bin", context.cacheDir)
                    try {
                        save("$path/download", Uri.fromFile(temp))
                        if (mime == "application/pdf") {
                            val descriptor = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
                            PdfRenderer(descriptor).use { pdf ->
                                pdf.openPage(where.getInt("page") - 1).use { page ->
                                    val scale = minOf(1280f / page.width, 2000f / page.height)
                                    Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888).apply {
                                        eraseColor(android.graphics.Color.WHITE)
                                        page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    }
                                }
                            }
                        } else BitmapFactory.decodeFile(temp.path, BitmapFactory.Options().apply { inSampleSize = 2 })
                    } finally { temp.delete() }
                }) { image.setImageBitmap(it) }
            }
            body.addView(requireContext().label(row.str("text"), 16f).apply { setTextIsSelectable(true) })
            val project = Workspace.current
            for (task in project.items) {
                body.card(task.title, task.standard).button("对照工作项") { push(ItemDetailFragment.newInstance(task.id)) }
            }
            for (next in listOf(index - 1, index + 1).filter { it in anchors.indices }) {
                body.button(if (next < index) "上一条" else "下一条") {
                    args.putString("anchor", anchors[next].str("id"))
                    render()
                    (body.parent as ScrollView).scrollTo(0, 0)
                }
            }
        }
    }
}
