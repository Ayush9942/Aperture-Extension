package com.aperture.extension.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.aperture.extension.data.ExternalSourceRunner
import com.aperture.extension.data.ExtensionStore
import com.aperture.extension.data.RepoIndexFetcher
import com.aperture.extension.runtime.BridgeRuntimeHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Exported IPC ContentProvider allowing Aperture and Aperture TV to:
 *  - Ping bridge availability & protocol version (v1 + v2)
 *  - Sync and manage extension repository URLs & cached remote catalogs
 *  - Discover and invoke installed companion extension APKs
 */
class ApertureExtensionProvider : ContentProvider() {

    private lateinit var store: ExtensionStore
    private lateinit var repoFetcher: RepoIndexFetcher
    private lateinit var sourceRunner: ExternalSourceRunner
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        val appCtx = ctx.applicationContext
        BridgeRuntimeHost.ensureInitialized(appCtx)
        store = ExtensionStore(appCtx)
        repoFetcher = RepoIndexFetcher(File(appCtx.filesDir, "repo_cache"))
        sourceRunner = ExternalSourceRunner(appCtx, store)
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return errorBundle("Provider context unavailable")
        val pkgInfo = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        }.getOrNull()

        return when (method) {
            ExtensionBridgeContract.METHOD_PING -> Bundle().apply {
                putBoolean(ExtensionBridgeContract.KEY_OK, true)
                putInt(ExtensionBridgeContract.KEY_PROTOCOL_VERSION, ExtensionBridgeContract.PROTOCOL_VERSION)
                putString(ExtensionBridgeContract.KEY_BRIDGE_VERSION_NAME, pkgInfo?.versionName ?: "1.0.0")
                putLong(ExtensionBridgeContract.KEY_BRIDGE_VERSION_CODE, pkgInfo?.longVersionCode ?: 1L)
                putStringArrayList(
                    ExtensionBridgeContract.KEY_SUPPORTED_BACKENDS,
                    ExtensionBridgeContract.SUPPORTED_BACKENDS,
                )
                putInt(ExtensionBridgeContract.KEY_EXTENSION_COUNT, store.listExtensions().size)
            }

            ExtensionBridgeContract.METHOD_LIST_EXTENSIONS -> {
                val list = store.listExtensions()
                Bundle().apply {
                    putBoolean(ExtensionBridgeContract.KEY_OK, true)
                    putInt(ExtensionBridgeContract.KEY_PROTOCOL_VERSION, ExtensionBridgeContract.PROTOCOL_VERSION)
                    putInt(ExtensionBridgeContract.KEY_EXTENSION_COUNT, list.size)
                    putString(ExtensionBridgeContract.KEY_JSON_PAYLOAD, store.encodeExtensions(list))
                }
            }

            ExtensionBridgeContract.METHOD_DISCOVER_EXTERNAL -> {
                val list = store.discoverExternalExtensionApks()
                Bundle().apply {
                    putBoolean(ExtensionBridgeContract.KEY_OK, true)
                    putInt(ExtensionBridgeContract.KEY_EXTENSION_COUNT, list.size)
                    putString(ExtensionBridgeContract.KEY_JSON_PAYLOAD, store.encodeExtensions(list))
                }
            }

            ExtensionBridgeContract.METHOD_LIST_REPOS -> {
                val repos = store.listRepos()
                Bundle().apply {
                    putBoolean(ExtensionBridgeContract.KEY_OK, true)
                    putString(ExtensionBridgeContract.KEY_JSON_PAYLOAD, store.encodeRepos(repos))
                }
            }

            ExtensionBridgeContract.METHOD_ADD_REPO -> {
                val url = extras?.getString(ExtensionBridgeContract.KEY_REPO_URL) ?: arg.orEmpty()
                if (url.isBlank()) return errorBundle("Missing repo_url")
                val name = extras?.getString(ExtensionBridgeContract.KEY_REPO_NAME).orEmpty()
                val type = extras?.getString(ExtensionBridgeContract.KEY_REPO_TYPE).orEmpty()
                val repos = store.addRepo(url = url, name = name, type = type)
                notifySyncCompleted()
                Bundle().apply {
                    putBoolean(ExtensionBridgeContract.KEY_OK, true)
                    putString(ExtensionBridgeContract.KEY_JSON_PAYLOAD, store.encodeRepos(repos))
                }
            }

            ExtensionBridgeContract.METHOD_REMOVE_REPO -> {
                val url = extras?.getString(ExtensionBridgeContract.KEY_REPO_URL) ?: arg.orEmpty()
                if (url.isBlank()) return errorBundle("Missing repo_url")
                val repos = store.removeRepo(url)
                repoFetcher.deleteCache(url)
                notifySyncCompleted()
                Bundle().apply {
                    putBoolean(ExtensionBridgeContract.KEY_OK, true)
                    putString(ExtensionBridgeContract.KEY_JSON_PAYLOAD, store.encodeRepos(repos))
                }
            }

            ExtensionBridgeContract.METHOD_SYNC_INSTALLED -> {
                val list = store.listExtensions()
                store.saveExtensions(list)
                notifySyncCompleted()
                Bundle().apply {
                    putBoolean(ExtensionBridgeContract.KEY_OK, true)
                    putInt(ExtensionBridgeContract.KEY_EXTENSION_COUNT, list.size)
                    putString(ExtensionBridgeContract.KEY_JSON_PAYLOAD, store.encodeExtensions(list))
                }
            }

            ExtensionBridgeContract.METHOD_FETCH_REPO -> {
                val url = extras?.getString(ExtensionBridgeContract.KEY_REPO_URL) ?: arg.orEmpty()
                if (url.isBlank()) return errorBundle("Missing repo_url")
                val res = runBounded { repoFetcher.fetchAndCache(url) }
                res.fold(
                    onSuccess = { entries ->
                        store.addRepo(url = url, name = extras?.getString(ExtensionBridgeContract.KEY_REPO_NAME).orEmpty(), type = extras?.getString(ExtensionBridgeContract.KEY_REPO_TYPE).orEmpty())
                        notifySyncCompleted()
                        Bundle().apply {
                            putBoolean(ExtensionBridgeContract.KEY_OK, true)
                            putInt(ExtensionBridgeContract.KEY_EXTENSION_COUNT, entries.size)
                            putString(ExtensionBridgeContract.KEY_JSON_PAYLOAD, json.encodeToString(entries))
                        }
                    },
                    onFailure = { err -> errorBundle(err.message ?: "Failed to fetch repository index.") },
                )
            }

            ExtensionBridgeContract.METHOD_LIST_REPO_ENTRIES -> {
                val repoUrl = extras?.getString(ExtensionBridgeContract.KEY_REPO_URL).orEmpty()
                val query = extras?.getString(ExtensionBridgeContract.KEY_QUERY).orEmpty()
                val lang = extras?.getString(ExtensionBridgeContract.KEY_LANG).orEmpty()
                val type = extras?.getString(ExtensionBridgeContract.KEY_TYPE).orEmpty()
                val entries = repoFetcher.listCachedEntries(repoUrl = repoUrl, query = query, lang = lang, type = type)
                Bundle().apply {
                    putBoolean(ExtensionBridgeContract.KEY_OK, true)
                    putInt(ExtensionBridgeContract.KEY_EXTENSION_COUNT, entries.size)
                    putString(ExtensionBridgeContract.KEY_JSON_PAYLOAD, json.encodeToString(entries))
                }
            }

            ExtensionBridgeContract.METHOD_SOURCE_HOME -> {
                val extId = extras?.getString(ExtensionBridgeContract.KEY_EXTENSION_ID).orEmpty()
                val page = extras?.getInt(ExtensionBridgeContract.KEY_PAGE, 1) ?: 1
                val mode = extras?.getString(ExtensionBridgeContract.KEY_MODE).orEmpty().ifBlank { "popular" }
                if (extId.isBlank()) return errorBundle("Missing extension_id")
                val res = runBounded { sourceRunner.getHome(extId, page, mode) }
                res.fold(
                    onSuccess = { items -> okJsonBundle(sourceRunner.encodeItems(items)) },
                    onFailure = { err -> errorBundle(err.message ?: "Failed to load source home.") },
                )
            }

            ExtensionBridgeContract.METHOD_SOURCE_SEARCH -> {
                val extId = extras?.getString(ExtensionBridgeContract.KEY_EXTENSION_ID).orEmpty()
                val query = extras?.getString(ExtensionBridgeContract.KEY_QUERY).orEmpty()
                val page = extras?.getInt(ExtensionBridgeContract.KEY_PAGE, 1) ?: 1
                if (extId.isBlank()) return errorBundle("Missing extension_id")
                val res = runBounded { sourceRunner.search(extId, query, page) }
                res.fold(
                    onSuccess = { items -> okJsonBundle(sourceRunner.encodeItems(items)) },
                    onFailure = { err -> errorBundle(err.message ?: "Failed to search source.") },
                )
            }

            ExtensionBridgeContract.METHOD_SOURCE_DETAIL -> {
                val extId = extras?.getString(ExtensionBridgeContract.KEY_EXTENSION_ID).orEmpty()
                val itemUrl = extras?.getString(ExtensionBridgeContract.KEY_ITEM_URL).orEmpty()
                if (extId.isBlank() || itemUrl.isBlank()) return errorBundle("Missing extension_id or item_url")
                val res = runBounded { sourceRunner.getDetail(extId, itemUrl) }
                res.fold(
                    onSuccess = { det -> okJsonBundle(sourceRunner.encodeDetail(det)) },
                    onFailure = { err -> errorBundle(err.message ?: "Failed to load detail.") },
                )
            }

            ExtensionBridgeContract.METHOD_SOURCE_CHAPTERS -> {
                val extId = extras?.getString(ExtensionBridgeContract.KEY_EXTENSION_ID).orEmpty()
                val itemUrl = extras?.getString(ExtensionBridgeContract.KEY_ITEM_URL).orEmpty()
                if (extId.isBlank() || itemUrl.isBlank()) return errorBundle("Missing extension_id or item_url")
                val res = runBounded { sourceRunner.getChapters(extId, itemUrl) }
                res.fold(
                    onSuccess = { list -> okJsonBundle(sourceRunner.encodeChapters(list)) },
                    onFailure = { err -> errorBundle(err.message ?: "Failed to load chapters.") },
                )
            }

            ExtensionBridgeContract.METHOD_SOURCE_PAGES -> {
                val extId = extras?.getString(ExtensionBridgeContract.KEY_EXTENSION_ID).orEmpty()
                val chapterUrl = extras?.getString(ExtensionBridgeContract.KEY_CHAPTER_URL).orEmpty()
                if (extId.isBlank() || chapterUrl.isBlank()) return errorBundle("Missing extension_id or chapter_url")
                val res = runBounded { sourceRunner.getPages(extId, chapterUrl) }
                res.fold(
                    onSuccess = { list -> okJsonBundle(sourceRunner.encodePages(list)) },
                    onFailure = { err -> errorBundle(err.message ?: "Failed to load pages.") },
                )
            }

            else -> errorBundle("Unsupported bridge method: $method")
        }
    }

    private fun <T> runBounded(block: () -> Result<T>): Result<T> = runCatching {
        runBlocking(Dispatchers.IO) {
            withTimeout(22_000L) {
                block().getOrThrow()
            }
        }
    }

    private fun okJsonBundle(payload: String): Bundle = Bundle().apply {
        putBoolean(ExtensionBridgeContract.KEY_OK, true)
        putInt(ExtensionBridgeContract.KEY_PROTOCOL_VERSION, ExtensionBridgeContract.PROTOCOL_VERSION)
        putString(ExtensionBridgeContract.KEY_JSON_PAYLOAD, payload)
    }

    private fun notifySyncCompleted() {
        context?.sendBroadcast(
            Intent(ExtensionBridgeContract.ACTION_SYNC_COMPLETED).apply {
                putExtra(ExtensionBridgeContract.KEY_PROTOCOL_VERSION, ExtensionBridgeContract.PROTOCOL_VERSION)
            },
        )
    }

    private fun errorBundle(message: String): Bundle = Bundle().apply {
        putBoolean(ExtensionBridgeContract.KEY_OK, false)
        putString(ExtensionBridgeContract.KEY_ERROR, message)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
