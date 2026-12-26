package com.aperture.extension.bridge

/**
 * Shared IPC protocol between Aperture (host app) and Aperture Extension (bridge app).
 * Keep constants strictly synchronized with the host app's ExtensionBridgeContract.
 */
object ExtensionBridgeContract {
    const val BRIDGE_PACKAGE = "com.aperture.extension"
    const val AUTHORITY = "com.aperture.extension.provider"
    const val PROTOCOL_VERSION = 1

    const val ACTION_OPEN_BRIDGE = "com.aperture.extension.ACTION_OPEN_BRIDGE"
    const val ACTION_SYNC_COMPLETED = "com.aperture.extension.ACTION_SYNC_COMPLETED"

    const val METHOD_PING = "ping"
    const val METHOD_LIST_EXTENSIONS = "list_extensions"
    const val METHOD_LIST_REPOS = "list_repos"
    const val METHOD_ADD_REPO = "add_repo"
    const val METHOD_REMOVE_REPO = "remove_repo"
    const val METHOD_SYNC_INSTALLED = "sync_installed"
    const val METHOD_DISCOVER_EXTERNAL = "discover_external"

    const val KEY_OK = "ok"
    const val KEY_ERROR = "error"
    const val KEY_PROTOCOL_VERSION = "protocol_version"
    const val KEY_BRIDGE_VERSION_NAME = "bridge_version_name"
    const val KEY_BRIDGE_VERSION_CODE = "bridge_version_code"
    const val KEY_SUPPORTED_BACKENDS = "supported_backends"
    const val KEY_JSON_PAYLOAD = "json_payload"
    const val KEY_REPO_URL = "repo_url"
    const val KEY_REPO_NAME = "repo_name"
    const val KEY_REPO_TYPE = "repo_type"
    const val KEY_EXTENSION_COUNT = "extension_count"

    val SUPPORTED_BACKENDS = arrayListOf(
        "js_plugin",
        "mangayomi",
        "lnreader",
        "legado",
        "external_apk",
        "stremio_http",
    )
}
