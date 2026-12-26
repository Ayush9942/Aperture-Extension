package com.aperture.extension.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.aperture.extension.data.ExtensionStore

/**
 * Exported IPC ContentProvider allowing Aperture and Aperture TV to:
 *  - Ping bridge availability & protocol version
 *  - Sync and manage extension repository URLs
 *  - Discover installed external manga/anime extension APKs
 */
class ApertureExtensionProvider : ContentProvider() {

    private lateinit var store: ExtensionStore

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        store = ExtensionStore(ctx.applicationContext)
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

            else -> errorBundle("Unsupported bridge method: $method")
        }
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
