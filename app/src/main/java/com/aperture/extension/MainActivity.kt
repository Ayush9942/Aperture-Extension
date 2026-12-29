package com.aperture.extension

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import com.aperture.extension.data.BridgeRepoCatalogEntry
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

        val openApertureButton = Button(this).apply {
            text = "Open Aperture"
            isFocusable = true
            setOnClickListener { openHostApp() }
        }

        btnRow.addView(addFetchButton)
        btnRow.addView(
            rescanButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { leftMargin = 16 },
        )
        btnRow.addView(
            openApertureButton,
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
        root.addView(
            repoInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.addView(
            btnRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { gravity = Gravity.START },
        )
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
        val runnableCount = installed.count { it.backend == "manga_runtime" || it.backend == "aperture_apk" }

        statusView.text = buildString {
            append("Bridge Ready · Protocol v${ExtensionBridgeContract.PROTOCOL_VERSION}\n")
            append("Repos: ${repos.size} · Catalog items: ${catalog.size} · Runnable APKs: $runnableCount / ${installed.size}\n")
            append("Tip: JS extensions can be pasted directly into Aperture → Settings → Addons. ")
            append("APK extensions installed on device automatically connect to Aperture.")
        }
        listView.text = buildString {
            append("Synced Repositories\n")
            if (repos.isEmpty()) {
                append("  • None yet — paste an index URL above\n")
            } else {
                repos.forEach { append("  • ${it.name} (${it.type})\n    ${it.url}\n") }
            }
            append("\nDetected Installed Extensions (auto-connected to Aperture)\n")
            if (installed.isEmpty()) {
                append("  • No compatible extension APKs installed on this device\n")
            } else {
                installed.forEach { ext ->
                    val statusTag = when (ext.backend) {
                        "manga_runtime" -> "ready"
                        "aperture_apk" -> "ready"
                        else -> "detected"
                    }
                    append("  • ${ext.name} [${ext.type}/$statusTag] v${ext.version} (${ext.lang})\n")
                }
            }
            append("\nCached Repository Catalog (tap an item for options)")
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
                setOnClickListener { showEntryActionsDialog(entry) }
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

    private fun showEntryActionsDialog(entry: BridgeRepoCatalogEntry) {
        val isJs = entry.format.equals("js", ignoreCase = true)
        val isApk = entry.format.equals("apk", ignoreCase = true)
        val message = buildString {
            append("Type: ${entry.type} · Format: ${entry.format}\n")
            append("Version: ${entry.version} · Lang: ${entry.lang}\n")
            if (isJs) {
                append("\nThis is a JS extension. Copy its URL or repo URL and paste it inside Aperture → Settings → Addons → Add.")
            } else if (isApk) {
                append("\nThis is an Android APK extension. Download & install it on your device — Aperture Extension will automatically expose it to Aperture.")
            }
            if (entry.downloadUrl.isNotBlank()) {
                append("\n\nURL:\n${entry.downloadUrl}")
            }
        }

        val builder = AlertDialog.Builder(this)
            .setTitle(entry.name)
            .setMessage(message)

        if (isApk && entry.downloadUrl.isNotBlank()) {
            builder.setPositiveButton("Download APK") { _, _ -> openUrl(entry.downloadUrl) }
        } else {
            builder.setPositiveButton("Copy URL") { _, _ ->
                copyToClipboard(entry.name, entry.downloadUrl.ifBlank { entry.repoUrl })
            }
        }
        builder.setNeutralButton("Open Aperture") { _, _ -> openHostApp() }
        builder.setNegativeButton(if (isJs) "Copy Repo URL" else "Close") { _, _ ->
            if (isJs) copyToClipboard("${entry.name} Repo", entry.repoUrl)
        }
        builder.show()
    }

    private fun copyToClipboard(label: String, text: String) {
        if (text.isBlank()) {
            Toast.makeText(this, "No URL available", Toast.LENGTH_SHORT).show()
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "Copied URL — paste into Aperture → Settings → Addons", Toast.LENGTH_LONG).show()
    }

    private fun openUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(this, "Cannot open URL", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openHostApp() {
        val candidates = listOf(
            "com.aperture.app",
            "com.aperture.app.safe",
            "com.aperture.app.tv",
            "com.aperture.app.tv.safe",
        )
        for (pkg in candidates) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return
            }
        }
        Toast.makeText(this, "Aperture app not found on this device", Toast.LENGTH_SHORT).show()
    }
}
