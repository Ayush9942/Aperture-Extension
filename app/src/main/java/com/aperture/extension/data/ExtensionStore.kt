package com.aperture.extension.data

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class BridgeRepoRecord(
    val url: String,
    val name: String = "",
    val type: String = "auto",
    val addedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class BridgeExtensionRecord(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val type: String = "manga",
    val lang: String = "all",
    val nsfw: Boolean = false,
    val backend: String = "external_apk",
    val packageName: String = "",
    val sourceUrl: String = "",
    val iconUrl: String = "",
)

/**
 * Lightweight JSON-backed registry stored inside Aperture Extension's private filesDir.
 * Tracks synced repository URLs and discovers installed compatible extension APKs.
 */
class ExtensionStore(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val reposFile: File get() = File(context.filesDir, "bridge_repos.json")
    private val extensionsFile: File get() = File(context.filesDir, "bridge_extensions.json")

    @Synchronized
    fun listRepos(): List<BridgeRepoRecord> {
        if (!reposFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<BridgeRepoRecord>>(reposFile.readText())
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun addRepo(url: String, name: String = "", type: String = "auto"): List<BridgeRepoRecord> {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return listRepos()
        val current = listRepos().filterNot { it.url.equals(cleanUrl, ignoreCase = true) }
        val derivedName = name.trim().ifBlank {
            cleanUrl.substringBefore('?').substringAfterLast('/').ifBlank { cleanUrl }
        }
        val updated = current + BridgeRepoRecord(
            url = cleanUrl,
            name = derivedName,
            type = type.trim().ifBlank { "auto" },
        )
        reposFile.writeText(json.encodeToString(updated))
        return updated
    }

    @Synchronized
    fun removeRepo(url: String): List<BridgeRepoRecord> {
        val cleanUrl = url.trim()
        val updated = listRepos().filterNot { it.url.equals(cleanUrl, ignoreCase = true) }
        reposFile.writeText(json.encodeToString(updated))
        return updated
    }

    @Synchronized
    fun listExtensions(): List<BridgeExtensionRecord> {
        val stored = if (extensionsFile.exists()) {
            runCatching {
                json.decodeFromString<List<BridgeExtensionRecord>>(extensionsFile.readText())
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val discovered = discoverExternalExtensionApks()
        return (discovered + stored).distinctBy { it.id }
    }

    @Synchronized
    fun discoverExternalExtensionApks(): List<BridgeExtensionRecord> {
        val pm = context.packageManager
        val packages = runCatching {
            pm.getInstalledPackages(PackageManager.GET_META_DATA or PackageManager.GET_CONFIGURATIONS)
        }.getOrDefault(emptyList())

        return packages.mapNotNull { pkgInfo ->
            val pkg = pkgInfo.packageName ?: return@mapNotNull null
            val features = pkgInfo.reqFeatures?.mapNotNull { it.name }.orEmpty()
            val isMangaExt = features.any { it.contains("tachiyomi.extension", ignoreCase = true) } ||
                pkg.startsWith("eu.kanade.tachiyomi.extension.")
            val isAnimeExt = features.any { it.contains("tachiyomi.animeextension", ignoreCase = true) } ||
                pkg.startsWith("eu.kanade.tachiyomi.animeextension.")
            val isAperturePlugin = features.any { it.contains("aperture.extension", ignoreCase = true) } ||
                pkg.startsWith("com.aperture.ext.")

            if (!isMangaExt && !isAnimeExt && !isAperturePlugin) return@mapNotNull null

            val appInfo = pkgInfo.applicationInfo
            val label = appInfo?.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
            val cleanName = listOf(
                "Tachiyomi:", "TachiyomiSY:", "Aniyomi:", "Mihon:", "Komikku:", "Aperture:",
            ).fold(label) { acc, prefix ->
                if (acc.startsWith(prefix, ignoreCase = true)) acc.substring(prefix.length).trim() else acc
            }
            val meta = appInfo?.metaData
            val nsfw = (meta?.getInt("tachiyomi.extension.nsfw", 0) ?: 0) > 0 ||
                (meta?.getInt("aperture.extension.nsfw", 0) ?: 0) > 0
            val lang = pkg.split('.').getOrNull(4).orEmpty().ifBlank { "all" }
            val type = when {
                isAnimeExt -> "anime"
                isMangaExt -> "manga"
                else -> meta?.getString("aperture.extension.type").orEmpty().ifBlank { "manga" }
            }

            val hasApertureClass = !meta?.getString("aperture.extension.class").isNullOrBlank()
            val hasMangaRuntimeClass = !meta?.getString("tachiyomi.extension.class").isNullOrBlank()
            val backend = when {
                hasApertureClass -> "aperture_apk"
                hasMangaRuntimeClass -> "manga_runtime"
                else -> "external_apk"
            }

            BridgeExtensionRecord(
                id = pkg,
                name = cleanName.ifBlank { label },
                version = pkgInfo.versionName ?: "1.0.0",
                type = type,
                lang = lang,
                nsfw = nsfw,
                backend = backend,
                packageName = pkg,
            )
        }
    }

    @Synchronized
    fun saveExtensions(list: List<BridgeExtensionRecord>) {
        extensionsFile.writeText(json.encodeToString(list.distinctBy { it.id }))
    }

    fun encodeRepos(list: List<BridgeRepoRecord>): String = json.encodeToString(list)
    fun encodeExtensions(list: List<BridgeExtensionRecord>): String = json.encodeToString(list)
}
