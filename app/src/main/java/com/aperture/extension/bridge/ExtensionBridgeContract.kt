package com.aperture.extension.bridge

/**
 * Shared IPC protocol between Aperture (host app) and Aperture Extension (bridge app).
 * Keep constants strictly synchronized with the host app's ExtensionBridgeContract.
 */
object ExtensionBridgeContract {
    const val BRIDGE_PACKAGE = "com.aperture.extension"
    const val AUTHORITY = "com.aperture.extension.provider"
    const val PROTOCOL_VERSION = 2

    const val ACTION_OPEN_BRIDGE = "com.aperture.extension.ACTION_OPEN_BRIDGE"
    const val ACTION_SYNC_COMPLETED = "com.aperture.extension.ACTION_SYNC_COMPLETED"

    // Protocol v1 methods (preserved for full backward compatibility)
    const val METHOD_PING = "ping"
    const val METHOD_LIST_EXTENSIONS = "list_extensions"
    const val METHOD_LIST_REPOS = "list_repos"
    const val METHOD_ADD_REPO = "add_repo"
    const val METHOD_REMOVE_REPO = "remove_repo"
    const val METHOD_SYNC_INSTALLED = "sync_installed"
    const val METHOD_DISCOVER_EXTERNAL = "discover_external"

    // Protocol v2 methods: remote repo index fetching + unified source execution
    const val METHOD_FETCH_REPO = "fetch_repo"
    const val METHOD_LIST_REPO_ENTRIES = "list_repo_entries"
    const val METHOD_SOURCE_HOME = "source_home"
    const val METHOD_SOURCE_SEARCH = "source_search"
    const val METHOD_SOURCE_DETAIL = "source_detail"
    const val METHOD_SOURCE_CHAPTERS = "source_chapters"
    const val METHOD_SOURCE_PAGES = "source_pages"

    // Common bundle keys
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

    // Protocol v2 bundle keys
    const val KEY_EXTENSION_ID = "extension_id"
    const val KEY_QUERY = "query"
    const val KEY_LANG = "lang"
    const val KEY_TYPE = "type"
    const val KEY_PAGE = "page"
    const val KEY_MODE = "mode"
    const val KEY_ITEM_URL = "item_url"
    const val KEY_CHAPTER_URL = "chapter_url"

    val SUPPORTED_BACKENDS = arrayListOf(
        "js_plugin",
        "mangayomi",
        "lnreader",
        "legado",
        "external_apk",
        "stremio_http",
        "repo_index",
    )
}
