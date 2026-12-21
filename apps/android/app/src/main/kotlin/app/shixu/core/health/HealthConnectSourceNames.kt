package app.shixu.core.health

import android.content.Context
import android.content.pm.PackageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Resolves Health Connect data-origin packages to their source application labels. */
interface HealthConnectSourceNameResolver {
    fun resolve(packageNames: Set<String>): List<String>
}

@Singleton
class PackageManagerHealthConnectSourceNameResolver @Inject constructor(
    @ApplicationContext private val context: Context,
) : HealthConnectSourceNameResolver {
    override fun resolve(packageNames: Set<String>): List<String> =
        HealthConnectSourceNames.resolve(packageNames) { packageName ->
            runCatching {
                val appInfo = context.packageManager.getApplicationInfo(packageName, 0)
                context.packageManager.getApplicationLabel(appInfo).toString()
            }.getOrNull()
        }
}

/** Pure formatting and fallback logic so source-app display can be covered by JVM tests. */
object HealthConnectSourceNames {
    fun resolve(
        packageNames: Set<String>,
        applicationLabel: (String) -> String?,
    ): List<String> = packageNames
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
        .sorted()
        .map { packageName ->
            applicationLabel(packageName)?.trim()?.takeIf(String::isNotEmpty) ?: packageName
        }
        .distinct()

    fun display(names: List<String>): String {
        val uniqueNames = names.map(String::trim).filter(String::isNotEmpty).distinct()
        return if (uniqueNames.isEmpty()) "来源应用：暂无记录来源"
        else "来源应用：${uniqueNames.joinToString("、")}"
    }
}
