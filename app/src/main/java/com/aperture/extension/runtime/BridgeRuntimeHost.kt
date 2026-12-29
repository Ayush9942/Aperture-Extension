package com.aperture.extension.runtime

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import dalvik.system.PathClassLoader
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap

/**
 * Bootstraps shared runtime dependencies (HTTP client, cookie jar, JSON serializer,
 * Application context) for dynamically loaded manga extension APKs inside the
 * isolated companion bridge process.
 */
object BridgeRuntimeHost {
    @Volatile
    private var initialized = false

    private val loadedSourcesCache = ConcurrentHashMap<String, List<Source>>()

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext
        val app = appContext as? Application
        if (app != null) {
            Injekt.addSingletonFactory<Application> { app }
        }
        Injekt.addSingletonFactory<Context> { appContext }
        NetworkHelper.initUserAgent(appContext)
        Injekt.addSingletonFactory { NetworkHelper(appContext) }
        Injekt.addSingletonFactory<OkHttpClient> { Injekt.get<NetworkHelper>().client }
        Injekt.addSingletonFactory {
            Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            }
        }
        initialized = true
    }

    fun clearCache(packageName: String? = null) {
        if (packageName.isNullOrBlank()) {
            loadedSourcesCache.clear()
        } else {
            loadedSourcesCache.remove(packageName)
        }
    }

    fun loadExternalMangaSources(context: Context, packageName: String): Result<List<Source>> {
        ensureInitialized(context)
        loadedSourcesCache[packageName]?.let { return Result.success(it) }

        val pm = context.packageManager
        val appInfo = runCatching {
            pm.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
        }.getOrElse {
            return Result.failure(IllegalStateException("Cannot inspect package $packageName: ${it.message}"))
        }

        val rawClasses = appInfo.metaData?.getString("tachiyomi.extension.class")?.trim().orEmpty()
        if (rawClasses.isEmpty()) {
            return Result.failure(
                IllegalStateException("Package $packageName does not declare a manga extension entrypoint."),
            )
        }

        return runCatching {
            val loader = PathClassLoader(
                appInfo.sourceDir,
                appInfo.nativeLibraryDir,
                BridgeRuntimeHost::class.java.classLoader ?: context.classLoader,
            )
            val sources = rawClasses
                .split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { className ->
                    if (className.startsWith(".")) "$packageName$className" else className
                }
                .flatMap { fqcn ->
                    val cls = Class.forName(fqcn, false, loader)
                    when (val instance = cls.getDeclaredConstructor().newInstance()) {
                        is Source -> listOf(instance)
                        is SourceFactory -> instance.createSources()
                        else -> throw IllegalStateException("Unsupported source entrypoint type: ${instance.javaClass.name}")
                    }
                }
            if (sources.isEmpty()) {
                throw IllegalStateException("Extension $packageName registered zero sources.")
            }
            loadedSourcesCache[packageName] = sources
            sources
        }.recoverCatching { err ->
            throw IllegalStateException("Failed to load manga extension $packageName: ${err.message}", err)
        }
    }

    fun resolveSource(
        context: Context,
        extensionId: String,
        packageName: String,
        preferredSourceId: String? = null,
    ): Result<CatalogueSource> {
        val sources = loadExternalMangaSources(context, packageName).getOrElse { return Result.failure(it) }
        val catalogueSources = sources.filterIsInstance<CatalogueSource>()
        if (catalogueSources.isEmpty()) {
            return Result.failure(IllegalStateException("Extension $packageName exposes no browseable sources."))
        }
        val targetId = preferredSourceId?.takeIf { it.isNotBlank() }
            ?: extensionId.substringAfter('#', missingDelimiterValue = "").takeIf { it.isNotBlank() }
        val chosen = if (targetId != null) {
            catalogueSources.firstOrNull {
                it.id.toString() == targetId || it.lang.equals(targetId, ignoreCase = true)
            } ?: catalogueSources.first()
        } else {
            catalogueSources.firstOrNull { it.lang.equals("en", ignoreCase = true) }
                ?: catalogueSources.first()
        }
        return Result.success(chosen)
    }
}
