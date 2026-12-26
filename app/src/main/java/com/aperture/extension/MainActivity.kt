package com.aperture.extension

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.aperture.extension.bridge.ExtensionBridgeContract
import com.aperture.extension.data.ExtensionStore

class MainActivity : Activity() {

    private lateinit var store: ExtensionStore
    private lateinit var statusView: TextView
    private lateinit var listView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ExtensionStore(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090A0E"))
            setPadding(48, 56, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Aperture Extension"
            textSize = 26f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        }

        statusView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#B8BCC8"))
            setPadding(0, 12, 0, 24)
        }

        val rescanButton = Button(this).apply {
            text = "Rescan Extensions & Repos"
            isFocusable = true
            setOnClickListener { refreshUi() }
        }

        listView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(0, 28, 0, 0)
        }

        root.addView(title)
        root.addView(statusView)
        root.addView(rescanButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { gravity = Gravity.START })
        root.addView(listView)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#090A0E"))
            addView(root)
        })
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        val repos = store.listRepos()
        val extensions = store.listExtensions()
        statusView.text = buildString {
            append("Bridge Ready · Protocol v${ExtensionBridgeContract.PROTOCOL_VERSION}\n")
            append("Authority: ${ExtensionBridgeContract.AUTHORITY}\n")
            append("Repos synced: ${repos.size} · Extensions detected: ${extensions.size}")
        }
        listView.text = buildString {
            append("Synced Repositories\n")
            if (repos.isEmpty()) {
                append("  • None yet (add a repo from Aperture or sync)\n")
            } else {
                repos.forEach { append("  • ${it.name} (${it.type})\n    ${it.url}\n") }
            }
            append("\nDetected Extensions\n")
            if (extensions.isEmpty()) {
                append("  • No external extension APKs detected on this device\n")
            } else {
                extensions.forEach { ext ->
                    append("  • ${ext.name} [${ext.type}] v${ext.version} (${ext.lang})\n")
                }
            }
        }
    }
}
