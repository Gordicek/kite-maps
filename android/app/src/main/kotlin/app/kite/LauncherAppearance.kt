package app.kite

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object LauncherAppearance {
    private val names = listOf("LauncherDefault", "LauncherMaps", "LauncherNight", "LauncherNightMaps")

    @Volatile
    private var pendingChange = false

    val hasPending: Boolean get() = pendingChange

    private fun desiredComponent(
        context: Context,
        night: Boolean = AppSettings.launcherNightIcon,
        maps: Boolean = AppSettings.launcherMapsName,
    ): ComponentName {
        val active = (if (night) 2 else 0) + (if (maps) 1 else 0)
        return ComponentName(context.packageName, "app.kite.${names[active]}")
    }

    fun activeComponent(context: Context): ComponentName {
        if (pendingChange) return desiredComponent(context)
        val launcherIntent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            .setPackage(context.packageName)
        val resolved = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        resolved.firstOrNull()?.activityInfo?.let {
            return ComponentName(it.packageName, it.name)
        }
        return desiredComponent(context)
    }

    /**
     * Persists the desired launcher icon/label and schedules the PackageManager alias swap for when
     * the app moves to the background (onStop). Disabling the currently running CATEGORY_LAUNCHER
     * alias while foregrounded causes Android to force-finish / SIGKILL the process even with
     * DONT_KILL_APP, so deferring to background guarantees zero crashes.
     */
    fun apply(context: Context, night: Boolean, maps: Boolean) {
        val appCtx = context.applicationContext
        AppSettings.launcherNightIcon = night
        AppSettings.launcherMapsName = maps
        pendingChange = true
        runCatching {
            QuickLaunch.sync(
                appCtx,
                AppSettings.placeShortcuts,
                AppSettings.home,
                AppSettings.work,
                AppSettings.parking,
            )
        }
    }

    fun applyPendingIfNeeded(context: Context) {
        if (!pendingChange) return
        pendingChange = false
        val appCtx = context.applicationContext
        val manager = appCtx.packageManager
        val active = (if (AppSettings.launcherNightIcon) 2 else 0) + (if (AppSettings.launcherMapsName) 1 else 0)
        val newComponent = ComponentName(appCtx.packageName, "app.kite.${names[active]}")
        val others = names.mapIndexedNotNull { index, name ->
            if (index == active) null else ComponentName(appCtx.packageName, "app.kite.$name")
        }
        runCatching {
            manager.setComponentEnabledSetting(
                newComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        others.forEach { other ->
            runCatching {
                manager.setComponentEnabledSetting(
                    other,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
        runCatching {
            QuickLaunch.sync(
                appCtx,
                AppSettings.placeShortcuts,
                AppSettings.home,
                AppSettings.work,
                AppSettings.parking,
            )
        }
    }
}
