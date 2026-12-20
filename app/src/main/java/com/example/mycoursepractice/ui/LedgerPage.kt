package com.example.mycoursepractice.ui

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import com.example.mycoursepractice.R

abstract class LedgerPage(private val title: String) : Fragment(R.layout.fragment_ledger) {
    protected val body get() = requireView().findViewById<LinearLayout>(R.id.ledgerBody)
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        bindBackBar(view, title)
        render()
    }
    abstract fun render()

    protected fun heading(name: String, subtitle: String) {
        body.removeAllViews()
        val ctx = requireContext()
        body.addView(ctx.label(name, 26f).sans(true))
        body.addView(ctx.label(subtitle, 13f, R.color.muted))
        body.hairline()
    }
}

fun LinearLayout.card(title: String, subtitle: String = ""): LinearLayout {
    val box = context.column(14).apply {
        rounded(R.color.sheet)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) }
        addView(context.label(title, 16f).sans(true))
        if (subtitle.isNotBlank()) addView(context.label(subtitle, 13f, R.color.muted))
    }
    addView(box)
    return box
}
