package com.aperture.extension.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

@Serializable
data class BridgeRepoCatalogEntry(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val type: String = "manga",
    val lang: String = "all",
    val languages: List<String> = emptyList(),
    val nsfw: Boolean = false,
    val format: String = "apk",
    val packageName: String = "",
    val downloadUrl: String = "",
    val baseUrl: String = "",
    val iconUrl: String = "",
    val repoUrl: String = "",
    val sourceCount: Int = 1,
)

/**
 * Fetches, validates, parses, and caches remote extension repository indexes
 * (`index.min.json`, `index.json`, `repo.json`) with zero hardcoded URLs or APIs.
 */
class RepoIndexFetcher(
    private val cacheDir: File,
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        if (!cacheDir.exists()) cacheDir.mkdirs()
    }

    fun fetchAndCache(rawRepoUrl: String): Result<List<BridgeRepoCatalogEntry>> {
        val cleanUrl = validateHttpUrl(rawRepoUrl)
            ?: return Result.failure(IllegalArgumentException("Enter a valid http:// or https:// repository URL."))

        val candidates = buildCandidateUrls(cleanUrl)
        var lastError: Throwable? = null
        for (target in candidates) {
            val res = runCatching {
                val req = Request.Builder()
                    .url(target)
                    .header("User-Agent", "ApertureExtension/2.0")
                    .header("Accept", "application/json,*/*;q=0.5")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code} fetching $target")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty response body.")
                    val len = body.contentLength()
                    if (len > MAX_INDEX_BYTES) {
                        throw IllegalStateException("Repository index exceeds 8 MB limit.")
                    }
                    val bytes = body.bytes()
                    if (bytes.size > MAX_INDEX_BYTES) {
                        throw IllegalStateException("Repository index exceeds 8 MB limit.")
                    }
                    bytes.toString(Charsets.UTF_8)
                }
            }
            val rawJson = res.getOrNull()
            if (rawJson == null) {
                lastError = res.exceptionOrNull()
                continue
            }
            val parsed = parseRepoIndex(rawJson, target, json)
            if (parsed.isSuccess) {
                val entries = parsed.getOrThrow()
                cacheFileFor(cleanUrl).writeText(json.encodeToString(entries))
                return Result.success(entries)
            }
            lastError = parsed.exceptionOrNull()
        }
        return Result.failure(lastError ?: IllegalStateException("Unable to fetch repository index."))
    }

    fun listCachedEntries(
        repoUrl: String = "",
        query: String = "",
        lang: String = "",
        type: String = "",
    ): List<BridgeRepoCatalogEntry> {
        val all = if (repoUrl.isNotBlank()) {
            val file = cacheFileFor(repoUrl.trim())
            if (file.exists()) {
                runCatching { json.decodeFromString<List<BridgeRepoCatalogEntry>>(file.readText()) }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }
        } else {
            cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                .orEmpty()
                .flatMap { file ->
                    runCatching { json.decodeFromString<List<BridgeRepoCatalogEntry>>(file.readText()) }
                        .getOrDefault(emptyList())
                }
                .distinctBy { "${it.repoUrl}|${it.id}" }
        }

        val q = query.trim().lowercase(Locale.ROOT)
        val l = lang.trim().lowercase(Locale.ROOT)
        val t = type.trim().lowercase(Locale.ROOT)
        return all.filter { entry ->
            val matchQuery = q.isEmpty() ||
                entry.name.contains(q, ignoreCase = true) ||
                entry.packageName.contains(q, ignoreCase = true) ||
                entry.baseUrl.contains(q, ignoreCase = true)
            val matchLang = l.isEmpty() || l == "all" ||
                entry.lang.equals(l, ignoreCase = true) ||
                entry.languages.any { it.equals(l, ignoreCase = true) }
            val matchType = t.isEmpty() || t == "all" || entry.type.equals(t, ignoreCase = true)
            matchQuery && matchLang && matchType
        }
    }

    fun deleteCache(repoUrl: String) {
        val file = cacheFileFor(repoUrl.trim())
        if (file.exists()) file.delete()
    }

    private fun cacheFileFor(url: String): File {
        val key = url.lowercase(Locale.ROOT).hashCode().toUInt().toString(16)
        return File(cacheDir, "repo_$key.json")
    }

    companion object {
        private const val MAX_INDEX_BYTES = 8 * 1024 * 1024

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        internal fun validateHttpUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            return trimmed
        }

        internal fun buildCandidateUrls(cleanUrl: String): List<String> = buildList {
            add(cleanUrl)
            val base = cleanUrl.substringBefore('?').trimEnd('/')
            val hasFileExt = base.endsWith(".json", ignoreCase = true) ||
                base.endsWith(".js", ignoreCase = true)
            if (!hasFileExt) {
                add("$base/index.min.json")
                add("$base/index.json")
                add("$base/repo.json")
            }
        }

        internal fun resolveRelativeUrl(raw: String, repoFileUrl: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return validateHttpUrl(trimmed).orEmpty()
            }
            return runCatching {
                val baseDir = repoFileUrl.substringBefore('?').substringBeforeLast('/') + "/"
                URI(baseDir).resolve(trimmed).toString()
            }.getOrDefault("")
        }

        internal fun parseRepoIndex(
            rawJson: String,
            sourceUrl: String,
            json: Json = Json { ignoreUnknownKeys = true },
        ): Result<List<BridgeRepoCatalogEntry>> {
            val root = runCatching { json.parseToJsonElement(rawJson) }.getOrElse {
                return Result.failure(IllegalArgumentException("Invalid JSON in repository index."))
            }
            val array = when (root) {
                is JsonArray -> root
                is JsonObject -> (root["extensions"] as? JsonArray)
                    ?: (root["sources"] as? JsonArray)
                    ?: (root["plugins"] as? JsonArray)
                    ?: (root["data"] as? JsonArray)
                    ?: return Result.failure(IllegalArgumentException("No extension list found in repository JSON."))
                else -> return Result.failure(IllegalArgumentException("Unsupported repository JSON root."))
            }

            val looksLikeApkIndex = array.any { elem ->
                val obj = elem as? JsonObject ?: return@any false
                obj.containsKey("pkg") && (obj.containsKey("apk") || obj.containsKey("sources"))
            }
            val entries = if (looksLikeApkIndex) {
                parseApkIndexEntries(array, sourceUrl)
            } else {
                parseJsIndexEntries(array, sourceUrl)
            }
            if (entries.isEmpty()) {
                return Result.failure(IllegalArgumentException("Repository index contains no valid extensions."))
            }
            return Result.success(entries)
        }

        private fun parseApkIndexEntries(
            array: JsonArray,
            sourceUrl: String,
        ): List<BridgeRepoCatalogEntry> {
            val lowerUrl = sourceUrl.lowercase(Locale.ROOT)
            val isAnimeRepo = lowerUrl.contains("anime") && !lowerUrl.contains("manga")
            return array.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val rawName = obj.str("name")
                val pkg = obj.str("pkg")
                if (rawName.isEmpty() && pkg.isEmpty()) return@mapNotNull null
                val cleanName = stripKnownPrefixes(rawName).ifBlank { pkg }
                val apk = obj.str("apk")
                val lang = obj.str("lang").lowercase(Locale.ROOT).ifBlank { "all" }
                val version = obj.str("version").ifBlank { "1.0.0" }
                val nsfw = obj.nsfwFlag()
                val sourceObjs = (obj["sources"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
                val firstBase = sourceObjs.firstOrNull()?.str("baseUrl").orEmpty()
                val langs = (listOf(lang) + sourceObjs.mapNotNull { s ->
                    s.str("lang").lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
                }).distinct()
                val type = when {
                    pkg.contains("novel", ignoreCase = true) -> "novel"
                    pkg.contains("animeextension", ignoreCase = true) || isAnimeRepo -> "anime"
                    else -> "manga"
                }
                val downloadUrl = if (apk.isNotEmpty()) {
                    resolveRelativeUrl("apk/$apk", sourceUrl)
                } else {
                    ""
                }
                val iconUrl = if (pkg.isNotEmpty()) {
                    resolveRelativeUrl("icon/$pkg.png", sourceUrl)
                } else {
                    ""
                }
                BridgeRepoCatalogEntry(
                    id = pkg.ifBlank { cleanName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]+"), "-") },
                    name = cleanName,
                    version = version,
                    type = type,
                    lang = lang,
                    languages = langs,
                    nsfw = nsfw,
                    format = "apk",
                    packageName = pkg,
                    downloadUrl = downloadUrl,
                    baseUrl = validateHttpUrl(firstBase).orEmpty(),
                    iconUrl = iconUrl,
                    repoUrl = sourceUrl,
                    sourceCount = sourceObjs.size.coerceAtLeast(1),
                )
            }.distinctBy { it.id }
        }

        private fun parseJsIndexEntries(
            array: JsonArray,
            sourceUrl: String,
        ): List<BridgeRepoCatalogEntry> = array.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val name = obj.str("name")
            val rawCodeUrl = obj.str("sourceCodeUrl").ifBlank { obj.str("scriptUrl") }
            val rawBase = obj.str("baseUrl").ifBlank { obj.str("apiUrl") }
            if (name.isEmpty() && rawCodeUrl.isEmpty() && rawBase.isEmpty()) return@mapNotNull null
            val resolvedCodeUrl = resolveRelativeUrl(rawCodeUrl, sourceUrl)
            val lang = obj.str("lang").lowercase(Locale.ROOT).ifBlank { "all" }
            val version = obj.str("version").ifBlank { "1.0.0" }
            val id = obj.str("id").ifBlank {
                name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]+"), "-")
            }
            val typeInt = (obj["itemType"] as? JsonPrimitive)?.intOrNull
                ?: (obj["typeCode"] as? JsonPrimitive)?.intOrNull
            val typeStr = obj.str("type").lowercase(Locale.ROOT)
            val type = when {
                typeInt == 2 || typeStr == "novel" -> "novel"
                typeInt == 1 || typeStr == "anime" -> "anime"
                typeInt == 3 || typeStr == "movie" || typeStr == "series" -> "video"
                else -> "manga"
            }
            val codeLangInt = (obj["sourceCodeLanguage"] as? JsonPrimitive)?.intOrNull
            val isJs = codeLangInt == 1 ||
                resolvedCodeUrl.substringBefore('?').endsWith(".js", ignoreCase = true)
            BridgeRepoCatalogEntry(
                id = id,
                name = name.ifBlank { id },
                version = version,
                type = type,
                lang = lang,
                languages = listOf(lang),
                nsfw = obj.nsfwFlag(),
                format = if (isJs) "js" else "descriptor",
                downloadUrl = resolvedCodeUrl,
                baseUrl = validateHttpUrl(rawBase).orEmpty(),
                iconUrl = validateHttpUrl(obj.str("iconUrl")).orEmpty(),
                repoUrl = sourceUrl,
            )
        }.distinctBy { it.id }

        private fun JsonObject.str(key: String): String =
            (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

        private fun JsonObject.nsfwFlag(): Boolean {
            val boolVal = (this["isNsfw"] as? JsonPrimitive)?.booleanOrNull
                ?: (this["nsfw"] as? JsonPrimitive)?.booleanOrNull
            if (boolVal != null) return boolVal
            val intVal = (this["nsfw"] as? JsonPrimitive)?.intOrNull
            if (intVal != null) return intVal > 0
            return false
        }

        private fun stripKnownPrefixes(raw: String): String {
            val prefixes = listOf(
                "Tachiyomi:", "TachiyomiSY:", "TachiyomiJ2K:", "TachiyomiAZ:",
                "Aniyomi:", "Mihon:", "Komikku:", "Animiru:", "Anikku:", "Kuukiyomi:",
            )
            return prefixes.fold(raw) { acc, prefix ->
                if (acc.startsWith(prefix, ignoreCase = true)) acc.substring(prefix.length).trim() else acc
            }
        }
    }
}
