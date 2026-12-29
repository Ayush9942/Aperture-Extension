package com.aperture.extension

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.aperture.extension.bridge.ExtensionBridgeContract
import com.aperture.extension.data.ExtensionStore
import com.aperture.extension.data.RepoIndexFetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var store: ExtensionStore
    private lateinit var repoFetcher: RepoIndexFetcher
    private lateinit var statusView: TextView
    private lateinit var repoInput: EditText
    private lateinit var listView: TextView
    private lateinit var catalogContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ExtensionStore(applicationContext)
        repoFetcher = RepoIndexFetcher(File(applicationContext.filesDir, "repo_cache"))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090A0E"))
            setPadding(40, 48, 40, 48)
        }

        val title = TextView(this).apply {
            text = "Aperture Extension"
            textSize = 26f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        }

        statusView = TextView(this).apply {
            textSize = 13.5f
            setTextColor(Color.parseColor("#B8BCC8"))
            setPadding(0, 10, 0, 20)
        }

        repoInput = EditText(this).apply {
            hint = "Paste repo URL (index.json / index.min.json)"
            setHintTextColor(Color.parseColor("#6E7382"))
            setTextColor(Color.WHITE)
            setSingleLine(true)
            setBackgroundColor(Color.parseColor("#161820"))
            setPadding(24, 20, 24, 20)
            isFocusable = true
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 12)
        }

        val addFetchButton = Button(this).apply {
            text = "Add & Fetch"
            isFocusable = true
            setOnClickListener {
                val url = repoInput.text?.toString()?.trim().orEmpty()
                if (url.isBlank()) {
                    Toast.makeText(this@MainActivity, "Enter a valid http/https repo URL", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                fetchRepo(url, clearInput = true)
            }
        }

        val rescanButton = Button(this).apply {
            text = "Refresh All"
            isFocusable = true
            setOnClickListener { refreshAllReposAndUi() }
        }

        btnRow.addView(addFetchButton)
        btnRow.addView(
            rescanButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { leftMargin = 16 },
        )

        listView = TextView(this).apply {
            textSize = 13.5f
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(0, 18, 0, 12)
        }

        catalogContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 12, 0, 0)
        }

        root.addView(title)
        root.addView(statusView)
        root.addView(repoInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        root.addView(btnRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { gravity = Gravity.START })
        root.addView(listView)
        root.addView(catalogContainer)

        setContentView(
            ScrollView(this).apply {
                setBackgroundColor(Color.parseColor("#090A0E"))
                addView(root)
            },
        )
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun fetchRepo(url: String, clearInput: Boolean) {
        statusView.text = "Fetching repository index…"
        scope.launch {
            val res = withContext(Dispatchers.IO) { repoFetcher.fetchAndCache(url) }
            res.fold(
                onSuccess = { entries ->
                    store.addRepo(url = url)
                    if (clearInput) repoInput.setText("")
                    Toast.makeText(
                        this@MainActivity,
                        "Fetched ${entries.size} extensions",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onFailure = { err ->
                    Toast.makeText(
                        this@MainActivity,
                        err.message ?: "Failed to fetch repo",
                        Toast.LENGTH_LONG,
                    ).show()
                },
            )
            refreshUi()
        }
    }

    private fun refreshAllReposAndUi() {
        val repos = store.listRepos()
        if (repos.isEmpty()) {
            refreshUi()
            return
        }
        statusView.text = "Refreshing ${repos.size} repositories…"
        scope.launch {
            var okCount = 0
            withContext(Dispatchers.IO) {
                repos.forEach { repo ->
                    if (repoFetcher.fetchAndCache(repo.url).isSuccess) okCount++
                }
            }
            Toast.makeText(
                this@MainActivity,
                "Refreshed $okCount / ${repos.size} repositories",
                Toast.LENGTH_SHORT,
            ).show()
            refreshUi()
        }
    }

    private fun refreshUi() {
        val repos = store.listRepos()
        val installed = store.listExtensions()
        val catalog = repoFetcher.listCachedEntries()
        statusView.text = buildString {
            append("Bridge Ready · Protocol v${ExtensionBridgeContract.PROTOCOL_VERSION}\n")
            append("Authority: ${ExtensionBridgeContract.AUTHORITY}\n")
            append("Repos: ${repos.size} · Catalog items: ${catalog.size} · Installed APKs: ${installed.size}")
        }
        listView.text = buildString {
            append("Synced Repositories\n")
            if (repos.isEmpty()) {
                append("  • None yet — paste an index URL above or add from Aperture\n")
            } else {
                repos.forEach { append("  • ${it.name} (${it.type})\n    ${it.url}\n") }
            }
            append("\nDetected Installed Extensions\n")
            if (installed.isEmpty()) {
                append("  • No compatible extension APKs installed on this device\n")
            } else {
                installed.forEach { ext ->
                    append("  • ${ext.name} [${ext.type}] v${ext.version} (${ext.lang})\n")
                }
            }
            append("\nCached Repository Catalog (first 40)")
        }

        catalogContainer.removeAllViews()
        if (catalog.isEmpty()) {
            catalogContainer.addView(
                TextView(this).apply {
                    text = "  • Fetch a repository index above to browse extensions"
                    textSize = 13f
                    setTextColor(Color.parseColor("#8F94A3"))
                },
            )
            return
        }
        catalog.take(40).forEach { entry ->
            val row = Button(this).apply {
                text = "${entry.name} [${entry.type}/${entry.format}] v${entry.version} (${entry.lang})"
                isAllCaps = false
                isFocusable = true
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#161820"))
                setOnClickListener {
                    if (entry.downloadUrl.isNotBlank()) {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(entry.downloadUrl)))
                        }.onFailure {
                            Toast.makeText(this@MainActivity, "Cannot open URL", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        Toast.makeText(this@MainActivity, "No download URL in index", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            catalogContainer.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = 8 },
            )
        }
    }
}
