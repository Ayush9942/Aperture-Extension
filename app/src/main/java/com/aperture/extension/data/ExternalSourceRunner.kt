package com.aperture.extension.data

import android.content.Context
import android.content.pm.PackageManager
import com.aperture.extension.runtime.BridgeRuntimeHost
import dalvik.system.PathClassLoader
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
 * Isolated runner executing both:
 *  1. Self-contained Aperture extension APKs (`aperture.extension.class`)
 *  2. Standard Android manga extension APKs (`tachiyomi.extension.class`) via
 *     [BridgeRuntimeHost] inside the companion bridge process.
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
        val cleanPkg = extensionId.substringBefore('#')
        val ext = store.listExtensions().firstOrNull {
            it.id == extensionId || it.packageName == cleanPkg || it.id == cleanPkg
        } ?: return null to "Extension '$extensionId' is not installed or detected."
        return ext to null
    }

    private fun loadApertureEntrypoint(ext: BridgeExtensionRecord): Result<Any>? {
        val pm = context.packageManager
        val appInfo = runCatching {
            pm.getApplicationInfo(ext.packageName, PackageManager.GET_META_DATA)
        }.getOrElse {
            return Result.failure(IllegalStateException("Cannot inspect package ${ext.packageName}: ${it.message}"))
        }
        val apertureClass = appInfo.metaData?.getString("aperture.extension.class")?.trim().orEmpty()
        if (apertureClass.isEmpty()) return null
        return runCatching {
            val loader = PathClassLoader(
                appInfo.sourceDir,
                appInfo.nativeLibraryDir,
                context.classLoader,
            )
            val fqcn = if (apertureClass.startsWith(".")) "${ext.packageName}$apertureClass" else apertureClass
            loader.loadClass(fqcn).getDeclaredConstructor().newInstance()
        }.recoverCatching { err ->
            throw IllegalStateException("Failed to load ${ext.name} entrypoint '$apertureClass': ${err.message}")
        }
    }

    private fun resolveMangaRuntimeSource(
        ext: BridgeExtensionRecord,
        extensionId: String,
    ): Result<CatalogueSource> = BridgeRuntimeHost.resolveSource(
        context = context,
        extensionId = extensionId,
        packageName = ext.packageName,
    )

    fun getHome(extensionId: String, page: Int, mode: String): Result<List<BridgeMangaItem>> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))

        loadApertureEntrypoint(ext)?.let { instanceRes ->
            val instance = instanceRes.getOrElse { return Result.failure(it) }
            return runCatching {
                val method = instance.javaClass.getMethod("getHomeJson", Int::class.javaPrimitiveType, String::class.java)
                val raw = method.invoke(instance, page.coerceAtLeast(1), mode.ifBlank { "popular" }) as? String
                    ?: return Result.failure(IllegalStateException("Extension returned null home payload."))
                json.decodeFromString<List<BridgeMangaItem>>(raw)
            }
        }

        val source = resolveMangaRuntimeSource(ext, extensionId).getOrElse { return Result.failure(it) }
        return runCatching {
            val resultPage = runBlocking {
                val safePage = page.coerceAtLeast(1)
                if (mode.equals("latest", ignoreCase = true) && source.supportsLatest) {
                    source.getLatestUpdates(safePage)
                } else {
                    source.getPopularManga(safePage)
                }
            }
            val baseUrl = (source as? HttpSource)?.baseUrl.orEmpty()
            resultPage.mangas.map { it.toBridgeItem(source.id.toString(), baseUrl) }
        }
    }

    fun search(extensionId: String, query: String, page: Int): Result<List<BridgeMangaItem>> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))

        loadApertureEntrypoint(ext)?.let { instanceRes ->
            val instance = instanceRes.getOrElse { return Result.failure(it) }
            return runCatching {
                val method = instance.javaClass.getMethod("searchJson", String::class.java, Int::class.javaPrimitiveType)
                val raw = method.invoke(instance, query, page.coerceAtLeast(1)) as? String
                    ?: return Result.failure(IllegalStateException("Extension returned null search payload."))
                json.decodeFromString<List<BridgeMangaItem>>(raw)
            }
        }

        val source = resolveMangaRuntimeSource(ext, extensionId).getOrElse { return Result.failure(it) }
        return runCatching {
            val resultPage = runBlocking {
                source.getSearchManga(page.coerceAtLeast(1), query.trim(), source.getFilterList())
            }
            val baseUrl = (source as? HttpSource)?.baseUrl.orEmpty()
            resultPage.mangas.map { it.toBridgeItem(source.id.toString(), baseUrl) }
        }
    }

    fun getDetail(extensionId: String, itemUrl: String): Result<BridgeMangaDetail> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))

        loadApertureEntrypoint(ext)?.let { instanceRes ->
            val instance = instanceRes.getOrElse { return Result.failure(it) }
            return runCatching {
                val method = instance.javaClass.getMethod("getDetailJson", String::class.java)
                val raw = method.invoke(instance, itemUrl) as? String
                    ?: return Result.failure(IllegalStateException("Extension returned null detail payload."))
                json.decodeFromString<BridgeMangaDetail>(raw)
            }
        }

        val source = resolveMangaRuntimeSource(ext, extensionId).getOrElse { return Result.failure(it) }
        return runCatching {
            val baseUrl = (source as? HttpSource)?.baseUrl.orEmpty()
            val reqManga = SManga.create().apply {
                url = stripBaseUrl(itemUrl, baseUrl)
                title = ""
            }
            val detail = runBlocking { source.getMangaDetails(reqManga) }
            val chapters = runCatching {
                runBlocking { source.getChapterList(reqManga) }
            }.getOrDefault(emptyList())
            BridgeMangaDetail(
                id = detail.url.ifBlank { itemUrl },
                title = detail.title,
                url = resolveFullUrl(detail.url.ifBlank { itemUrl }, baseUrl),
                coverUrl = detail.thumbnail_url.orEmpty(),
                author = detail.author.orEmpty(),
                artist = detail.artist.orEmpty(),
                description = detail.description.orEmpty(),
                genres = detail.getGenres().orEmpty(),
                status = statusLabel(detail.status),
                chapters = chapters.map { it.toBridgeChapter(source.lang, baseUrl) },
            )
        }
    }

    fun getChapters(extensionId: String, itemUrl: String): Result<List<BridgeChapterItem>> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))

        loadApertureEntrypoint(ext)?.let { instanceRes ->
            val instance = instanceRes.getOrElse { return Result.failure(it) }
            return runCatching {
                val method = instance.javaClass.getMethod("getChaptersJson", String::class.java)
                val raw = method.invoke(instance, itemUrl) as? String
                    ?: return Result.failure(IllegalStateException("Extension returned null chapters payload."))
                json.decodeFromString<List<BridgeChapterItem>>(raw)
            }
        }

        val source = resolveMangaRuntimeSource(ext, extensionId).getOrElse { return Result.failure(it) }
        return runCatching {
            val baseUrl = (source as? HttpSource)?.baseUrl.orEmpty()
            val reqManga = SManga.create().apply {
                url = stripBaseUrl(itemUrl, baseUrl)
                title = ""
            }
            val chapters = runBlocking { source.getChapterList(reqManga) }
            chapters.map { it.toBridgeChapter(source.lang, baseUrl) }
        }
    }

    fun getPages(extensionId: String, chapterUrl: String): Result<List<BridgePageItem>> {
        val (ext, err) = resolvePackage(extensionId)
        if (ext == null) return Result.failure(IllegalStateException(err ?: "Unknown extension."))

        loadApertureEntrypoint(ext)?.let { instanceRes ->
            val instance = instanceRes.getOrElse { return Result.failure(it) }
            return runCatching {
                val method = instance.javaClass.getMethod("getPagesJson", String::class.java)
                val raw = method.invoke(instance, chapterUrl) as? String
                    ?: return Result.failure(IllegalStateException("Extension returned null pages payload."))
                json.decodeFromString<List<BridgePageItem>>(raw)
            }
        }

        val source = resolveMangaRuntimeSource(ext, extensionId).getOrElse { return Result.failure(it) }
        return runCatching {
            val httpSource = source as? HttpSource
            val baseUrl = httpSource?.baseUrl.orEmpty()
            val headers = httpSource?.resolveHeadersMap().orEmpty()
            val reqChapter = SChapter.create().apply {
                url = stripBaseUrl(chapterUrl, baseUrl)
                name = ""
            }
            val pages = runBlocking { source.getPageList(reqChapter) }
            pages.mapIndexed { idx, page ->
                val resolvedImage = page.imageUrl?.takeIf { it.isNotBlank() }
                    ?: if (httpSource != null && page.url.isNotBlank()) {
                        runCatching { httpSource.fetchImageUrl(page).toBlocking().single() }.getOrNull().orEmpty()
                    } else {
                        page.url
                    }
                BridgePageItem(
                    index = idx,
                    url = resolveFullUrl(resolvedImage, baseUrl),
                    headers = headers,
                )
            }.filter { it.url.isNotBlank() }
        }
    }

    fun encodeItems(items: List<BridgeMangaItem>): String = json.encodeToString(items)
    fun encodeDetail(detail: BridgeMangaDetail): String = json.encodeToString(detail)
    fun encodeChapters(chapters: List<BridgeChapterItem>): String = json.encodeToString(chapters)
    fun encodePages(pages: List<BridgePageItem>): String = json.encodeToString(pages)

    private fun SManga.toBridgeItem(sourceId: String, baseUrl: String): BridgeMangaItem = BridgeMangaItem(
        id = url,
        title = title,
        url = resolveFullUrl(url, baseUrl),
        coverUrl = thumbnail_url.orEmpty(),
        sourceId = sourceId,
        status = statusLabel(status),
    )

    private fun SChapter.toBridgeChapter(lang: String, baseUrl: String): BridgeChapterItem {
        val dateText = if (date_upload > 0L) {
            runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(date_upload)) }.getOrDefault("")
        } else {
            ""
        }
        val numText = if (chapter_number >= 0f) {
            if (chapter_number % 1f == 0f) chapter_number.toInt().toString() else chapter_number.toString()
        } else {
            ""
        }
        return BridgeChapterItem(
            id = url,
            name = name,
            url = resolveFullUrl(url, baseUrl),
            number = numText,
            scanlator = scanlator.orEmpty(),
            date = dateText,
            language = lang,
        )
    }

    private fun stripBaseUrl(url: String, baseUrl: String): String {
        val trimmed = url.trim()
        val cleanBase = baseUrl.trimEnd('/')
        if (cleanBase.isNotEmpty() && trimmed.startsWith(cleanBase, ignoreCase = true)) {
            return trimmed.substring(cleanBase.length).ifEmpty { "/" }
        }
        return trimmed
    }

    private fun resolveFullUrl(url: String, baseUrl: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        if (trimmed.startsWith("//")) return "https:$trimmed"
        val cleanBase = baseUrl.trimEnd('/')
        return if (cleanBase.isNotEmpty()) "$cleanBase/${trimmed.trimStart('/')}" else trimmed
    }

    private fun statusLabel(code: Int): String = when (code) {
        SManga.ONGOING -> "Ongoing"
        SManga.COMPLETED -> "Completed"
        SManga.LICENSED -> "Licensed"
        SManga.PUBLISHING_FINISHED -> "Finished"
        SManga.CANCELLED -> "Cancelled"
        SManga.ON_HIATUS -> "Hiatus"
        else -> ""
    }
}
