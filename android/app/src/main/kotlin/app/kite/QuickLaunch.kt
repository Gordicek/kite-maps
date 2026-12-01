package app.kite

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.service.quicksettings.TileService
import app.kite.core.Place

internal object QuickLaunch {
    private const val PREFIX = "shortcut:"
    @Volatile var syncedCount: Int = 0; private set
    @Volatile var lastSyncError: String? = null; private set

    fun intent(context: Context, target: Uri = Uri.parse("kite://map")) =
        Intent(Intent.ACTION_VIEW, target, context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    private fun actionIntent(context: Context, action: String) =
        Intent(action, null, context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    private fun customShortcut(context: Context, place: Place, activity: ComponentName, rank: Int = 0): ShortcutInfo {
        val link = Uri.Builder().scheme("kite").authority("shortcut").appendQueryParameter("id", place.id).build()
        val label = place.name.trim().ifEmpty { context.getString(R.string.shortcut_home) }
        return ShortcutInfo.Builder(context, place.id)
            .setActivity(activity)
            .setRank(rank)
            .setShortLabel(label.take(35))
            .setLongLabel(label.take(100))
            .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_place))
            .setIntent(intent(context, link))
            .build()
    }

    private fun builtInShortcut(
        context: Context,
        id: String,
        action: String,
        labelRes: Int,
        iconRes: Int,
        activity: ComponentName,
        rank: Int,
    ): ShortcutInfo {
        val label = context.getString(labelRes)
        return ShortcutInfo.Builder(context, id)
            .setActivity(activity)
            .setRank(rank)
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(Icon.createWithResource(context, iconRes))
            .setIntent(actionIntent(context, action))
            .build()
    }

    fun sync(
        context: Context,
        places: List<Place>,
        home: Place? = AppSettings.home,
        work: Place? = AppSettings.work,
        parking: Place? = AppSettings.parking,
    ) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        val activity = LauncherAppearance.activeComponent(context)
        val entries = places.filter { it.id.isNotBlank() && it.name.isNotBlank() }
        val ids = entries.mapTo(mutableSetOf()) { it.id }
        val slots = (manager.maxShortcutCountPerActivity - manager.manifestShortcuts.size).coerceAtLeast(1)

        // Build prioritized launcher shortcuts: configured Home & Work + ALL custom user shortcuts
        // (and Parked Car when saved and a slot is available). If there are many custom shortcuts,
        // ensure custom shortcuts always get launcher slots rather than being crowded out by unconfigured items.
        val dynamic = mutableListOf<ShortcutInfo>()
        fun addBuiltIn(id: String, action: String, labelRes: Int, iconRes: Int) {
            if (dynamic.size < slots) {
                dynamic += builtInShortcut(context, id, action, labelRes, iconRes, activity, dynamic.size)
            }
        }

        val hasHome = home != null
        val hasWork = work != null
        val reserveForBuiltIns = when {
            entries.isEmpty() -> slots
            entries.size + (if (hasHome) 1 else 0) + (if (hasWork) 1 else 0) <= slots -> 2
            slots >= 4 && hasHome && hasWork -> 2
            hasHome -> 1
            hasWork -> 1
            else -> 0
        }
        var builtInsAdded = 0
        if (hasHome && builtInsAdded < reserveForBuiltIns) {
            addBuiltIn("kite_home", "app.kite.HOME", R.string.shortcut_home, R.drawable.ic_shortcut_home)
            builtInsAdded++
        }
        if (hasWork && builtInsAdded < reserveForBuiltIns) {
            addBuiltIn("kite_work", "app.kite.WORK", R.string.shortcut_work, R.drawable.ic_shortcut_work)
            builtInsAdded++
        }
        for (place in entries) {
            if (dynamic.size >= slots) break
            dynamic += customShortcut(context, place, activity, dynamic.size)
        }
        if (parking != null && dynamic.size < slots) {
            addBuiltIn("kite_car", "app.kite.CAR", R.string.shortcut_car, R.drawable.ic_shortcut_car)
        }
        // If user has neither custom shortcuts nor Home/Work configured yet, still expose Home & Work.
        if (dynamic.isEmpty()) {
            addBuiltIn("kite_home", "app.kite.HOME", R.string.shortcut_home, R.drawable.ic_shortcut_home)
            addBuiltIn("kite_work", "app.kite.WORK", R.string.shortcut_work, R.drawable.ic_shortcut_work)
        }

        val obsolete = manager.pinnedShortcuts.filter { it.id.startsWith(PREFIX) && it.id !in ids }.map { it.id }
        if (obsolete.isNotEmpty()) runCatching { manager.disableShortcuts(obsolete, "This place was removed from Kite.") }
        val pinned = manager.pinnedShortcuts.associateBy { it.id }
        val renamed = entries.filter { place ->
            pinned[place.id]?.let {
                it.shortLabel != place.name.take(35) || it.longLabel != place.name.take(100)
            } == true
        }
        if (renamed.isNotEmpty()) runCatching { manager.updateShortcuts(renamed.map { customShortcut(context, it, activity) }) }
        val ok = runCatching {
            val current = manager.dynamicShortcuts
            if (dynamic.map { Triple(it.id, it.shortLabel, it.activity) } !=
                current.map { Triple(it.id, it.shortLabel, it.activity) }) {
                manager.dynamicShortcuts = dynamic
            }
            syncedCount = dynamic.size
            lastSyncError = null
        }
        ok.onFailure {
            lastSyncError = it.message ?: it.javaClass.simpleName
            syncedCount = manager.dynamicShortcuts.size
        }
    }

    fun shareLink(place: Place): String = Uri.Builder().scheme("kite").authority("place")
        .appendQueryParameter("lat", place.location.lat.toString())
        .appendQueryParameter("lng", place.location.lng.toString())
        .appendQueryParameter("name", place.name).build().toString()

    fun pin(context: Context, place: Place): Boolean {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
        val activity = LauncherAppearance.activeComponent(context)
        return manager.isRequestPinShortcutSupported && manager.requestPinShortcut(customShortcut(context, place, activity), null)
    }
}

class QuickMapTile : TileService() {
    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        val intent = QuickLaunch.intent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else startActivityAndCollapse(intent)
    }
}
