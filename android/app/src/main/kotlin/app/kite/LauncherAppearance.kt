package app.kite

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object LauncherAppearance {
    private val names = listOf("LauncherDefault", "LauncherMaps", "LauncherNight", "LauncherNightMaps")

    fun activeComponent(context: Context): ComponentName {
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
        val active = (if (AppSettings.launcherNightIcon) 2 else 0) + (if (AppSettings.launcherMapsName) 1 else 0)
        return ComponentName(context.packageName, "app.kite.${names[active]}")
    }

    fun apply(context: Context, night: Boolean, maps: Boolean) {
        val active = (if (night) 2 else 0) + (if (maps) 1 else 0)
        val appCtx = context.applicationContext
        val manager = appCtx.packageManager
        val newComponent = ComponentName(appCtx.packageName, "app.kite.${names[active]}")
        val others = names.mapIndexedNotNull { index, name ->
            if (index == active) null else ComponentName(appCtx.packageName, "app.kite.$name")
        }
        AppSettings.launcherNightIcon = night
        AppSettings.launcherMapsName = maps
        // 1. Enable the target alias FIRST so it is immediately launchable.
        runCatching {
            manager.setComponentEnabledSetting(
                newComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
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
        // 2. Relaunch onto the newly enabled alias so the task root migrates before old aliases are disabled.
        runCatching {
            val restart = android.content.Intent.makeRestartActivityTask(newComponent)
            restart.addFlags(android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION)
            appCtx.startActivity(restart)
        }
        // 3. Disable previous aliases shortly after task migration so Android doesn't SIGKILL the process.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            others.forEach { other ->
                runCatching {
                    manager.setComponentEnabledSetting(
                        other,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }, 220L)
    }
}
