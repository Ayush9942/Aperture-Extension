package com.aperture.extension.data

import android.content.Context
import android.content.pm.PackageManager
import dalvik.system.PathClassLoader
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class BridgeMangaItem(
    val id: String,
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val sourceId: String = "",
    val status: String = "",
)

@Serializable
data class BridgeChapterItem(
    val id: String,
    val name: String,
    val url: String,
    val number: String = "",
    val scanlator: String = "",
    val date: String = "",
    val language: String = "",
)

@Serializable
data class BridgeMangaDetail(
    val id: String,
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val author: String = "",
    val artist: String = "",
    val description: String = "",
    val genres: List<String> = emptyList(),
    val status: String = "",
    val chapters: List<BridgeChapterItem> = emptyList(),
)

@Serializable
data class BridgePageItem(
    val index: Int,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Isolated reflective runner for installed companion extension APKs.
 *
 * Self-contained APKs declaring `aperture.extension.class` and returning JSON strings
 * from `getHomeJson`, `searchJson`, `getDetailJson`, `getChaptersJson`, and `getPagesJson`
 * execute directly inside the bridge process.
 *
 * External ecosystem APKs that depend on host-specific stubs are safely inspected and
 * reported with clear compatibility status instead of crashing with `NoClassDefFoundError`.
 */
class ExternalSourceRunner(
    private val context: Context,
    private val store: ExtensionStore,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun resolvePackage(extensionId: String): Pair<BridgeExtensionRecord?, String?> {
        val ext = store.listExtensions().firstOrNull {
            it.id == extensionId || it.packageName == extensionId
        } ?: return null to "Extension '$extensionId' is not installed or detected."
        return ext to null
    }

    private fun loadEntrypoint(ext: BridgeExtensionRecord): Result<Any> {
        val pm = context.packageManager
        val appInfo = runCatching {
            pm.getApplicationInfo(ext.packageName, PackageManager.GET_META_DATA)
        }.getOrElse {
            return Result.failure(IllegalStateException("Cannot inspect package ${ext.packageName}: ${it.message}"))
        }
        val meta = appInfo.metaData
        val apertureClass = meta?.getString("aperture.extension.class")?.trim().orEmpty()
        if (apertureClass.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    "${ext.name} (${ext.packageName}) is detected in Bridge, but uses an external host-API format " +
                        "that requires a JS extension or an Aperture-compatible extension entrypoint.",
                ),
            )
        }
        return runCatching {
            val loader = PathClassLoader(
                appInfo.sourceDir,
                appInfo.nativeLibraryDir,
                context.classLoader,
            )
            val fqcn = if (apertureClass.startsWith(".")) "${ext.packageName}$apertureClass" else apertureClass
            val cls = loader.loadClass(fqcn)
            cls.getDeclaredConstructor().newInstance()
        }.recoverCatching { err ->
            throw IllegalStateException("Failed to load ${ext.name} entrypoint '$apertureClass': ${err.message}")
        }
    }

    fun getHome(extensionId: String, page: Int, mode: String): Result<List<BridgeMangaItem>> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))
        val instance = loadEntrypoint(ext).getOrElse { return Result.failure(it) }
        return runCatching {
            val method = instance.javaClass.getMethod("getHomeJson", Int::class.javaPrimitiveType, String::class.java)
            val raw = method.invoke(instance, page.coerceAtLeast(1), mode.ifBlank { "popular" }) as? String
                ?: return Result.failure(IllegalStateException("Extension returned null home payload."))
            json.decodeFromString<List<BridgeMangaItem>>(raw)
        }
    }

    fun search(extensionId: String, query: String, page: Int): Result<List<BridgeMangaItem>> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))
        val instance = loadEntrypoint(ext).getOrElse { return Result.failure(it) }
        return runCatching {
            val method = instance.javaClass.getMethod("searchJson", String::class.java, Int::class.javaPrimitiveType)
            val raw = method.invoke(instance, query, page.coerceAtLeast(1)) as? String
                ?: return Result.failure(IllegalStateException("Extension returned null search payload."))
            json.decodeFromString<List<BridgeMangaItem>>(raw)
        }
    }

    fun getDetail(extensionId: String, itemUrl: String): Result<BridgeMangaDetail> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))
        val instance = loadEntrypoint(ext).getOrElse { return Result.failure(it) }
        return runCatching {
            val method = instance.javaClass.getMethod("getDetailJson", String::class.java)
            val raw = method.invoke(instance, itemUrl) as? String
                ?: return Result.failure(IllegalStateException("Extension returned null detail payload."))
            json.decodeFromString<BridgeMangaDetail>(raw)
        }
    }

    fun getChapters(extensionId: String, itemUrl: String): Result<List<BridgeChapterItem>> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))
        val instance = loadEntrypoint(ext).getOrElse { return Result.failure(it) }
        return runCatching {
            val method = instance.javaClass.getMethod("getChaptersJson", String::class.java)
            val raw = method.invoke(instance, itemUrl) as? String
                ?: return Result.failure(IllegalStateException("Extension returned null chapters payload."))
            json.decodeFromString<List<BridgeChapterItem>>(raw)
        }
    }

    fun getPages(extensionId: String, chapterUrl: String): Result<List<BridgePageItem>> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))
        val instance = loadEntrypoint(ext).getOrElse { return Result.failure(it) }
        return runCatching {
            val method = instance.javaClass.getMethod("getPagesJson", String::class.java)
            val raw = method.invoke(instance, chapterUrl) as? String
                ?: return Result.failure(IllegalStateException("Extension returned null pages payload."))
            json.decodeFromString<List<BridgePageItem>>(raw)
        }
    }

    fun encodeItems(items: List<BridgeMangaItem>): String = json.encodeToString(items)
    fun encodeDetail(detail: BridgeMangaDetail): String = json.encodeToString(detail)
    fun encodeChapters(chapters: List<BridgeChapterItem>): String = json.encodeToString(chapters)
    fun encodePages(pages: List<BridgePageItem>): String = json.encodeToString(pages)
}
