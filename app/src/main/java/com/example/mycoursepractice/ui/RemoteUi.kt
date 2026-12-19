package com.example.mycoursepractice.ui

import android.app.AlertDialog
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.mycoursepractice.R
import com.example.mycoursepractice.data.*
import java.io.IOException

fun Throwable.userMessage(): String = when (this) {
    is ApiError -> message ?: "请求未完成"
    is IOException -> "连接失败，请检查网络及 GroupPilot 后端，刷新后再试"
    else -> message ?: "操作失败，请重试"
}

fun Fragment.notice(message: String) {
    context?.let { Toast.makeText(it, message, Toast.LENGTH_LONG).show() }
}

/** Deliver a finished request after returning to the screen, unless its view was replaced. */
fun Fragment.deliver(page: View, action: () -> Unit) {
    if (view !== page || !isAdded) return
    val life = viewLifecycleOwner.lifecycle
    if (life.currentState == Lifecycle.State.RESUMED) return action()
    life.addObserver(object : LifecycleEventObserver {
        override fun onStateChanged(source: androidx.lifecycle.LifecycleOwner, event: Lifecycle.Event) {
            if (event == Lifecycle.Event.ON_RESUME) {
                life.removeObserver(this)
                if (view === page) action()
            }
        }
    })
}

fun <T> Fragment.remote(button: View? = null, sync: Boolean = false,
                        failure: (String) -> Unit = { notice(it) },
                        call: Api.() -> T, done: (T) -> Unit) {
    val page = view ?: return
    val project = Workspace.currentId
    if (button?.isEnabled == false) return
    button?.isEnabled = false
    UiRepository.run(sync, call) { result ->
        deliver(page) {
            if (project != Workspace.currentId || Workspace.selectionLost) return@deliver
            button?.isEnabled = true
            result.onSuccess(done).onFailure { failure(it.userMessage()) }
        }
    }
}

fun Fragment.syncPage(done: () -> Unit) {
    val page = view ?: return
    val project = Workspace.currentId
    UiRepository.reload { result ->
        deliver(page) {
            if (project == Workspace.currentId && !Workspace.selectionLost) {
                result.onFailure { notice(it.userMessage()) }.onSuccess { done() }
            }
        }
    }
}

fun LinearLayout.input(hintText: String, value: String = "", number: Boolean = false): EditText {
    return EditText(context).apply {
        hint = hintText
        contentDescription = hintText
        setText(value)
        setTextColor(colorOf(R.color.ink))
        setHintTextColor(colorOf(R.color.muted))
        textSize = 15f
        minHeight = dp(48f)
        if (number) inputType = InputType.TYPE_CLASS_NUMBER
        this@input.addView(this)
    }
}

fun LinearLayout.button(title: String, primary: Boolean = false, perform: (View) -> Unit) {
    val button = context.action(title, primary) {}
    button.setOnClickListener { perform(it) }
    addView(button)
}

fun Fragment.confirm(title: String, text: String, perform: () -> Unit) {
    AlertDialog.Builder(requireContext()).setTitle(title).setMessage(text)
        .setPositiveButton("确认") { _, _ -> perform() }.setNegativeButton("取消", null).show()
}

fun Fragment.form(title: String, fields: List<Pair<String,String>>, onSave: (List<String>) -> Unit) {
    val ctx = requireContext()
    val box = ctx.column(18)
    val inputs = fields.map { (hint, value) ->
        box.addView(ctx.label(hint, 12f, R.color.muted))
        box.input(hint, value)
    }
    AlertDialog.Builder(ctx).setTitle(title).setView(ScrollView(ctx).apply { addView(box) })
        .setNegativeButton("取消", null).setPositiveButton("提交") { _, _ ->
            onSave(inputs.map { it.text.toString().trim() })
        }.show()
}
