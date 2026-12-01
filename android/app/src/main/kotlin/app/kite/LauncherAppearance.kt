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
        val manager = context.packageManager
        val entries = names.mapIndexed { index, name ->
            ComponentName(context.packageName, "app.kite.$name") to if (index == active) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        if (Build.VERSION.SDK_INT >= 33) {
            manager.setComponentEnabledSettings(entries.map { (component, state) ->
                PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            })
        } else {
            val (component, state) = entries[active]
            manager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            entries.filter { it.first != component }.forEach { (other, disabled) ->
                manager.setComponentEnabledSetting(other, disabled, PackageManager.DONT_KILL_APP)
            }
        }
        AppSettings.launcherNightIcon = night
        AppSettings.launcherMapsName = maps
        runCatching {
            QuickLaunch.sync(
                context.applicationContext,
                AppSettings.placeShortcuts,
                AppSettings.home,
                AppSettings.work,
                AppSettings.parking,
            )
        }
    }
}
