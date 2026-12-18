package com.mitz.hexcore

import android.app.Notification
import android.app.PendingIntent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Notificações recentes dos apps escolhidos, já mastigadas pro menu desenhar. */
object NotifStore {
    class Item(
        val key: String,
        val pkg: String,
        val app: String,
        val title: String,
        val text: String,
        val time: Long,
        val intent: PendingIntent?,
        val autoCancel: Boolean,
        val icon: Bitmap?
    )

    private const val MAX = 12
    private val items = ArrayList<Item>()

    /** Muda a cada alteração; o menu compara pra saber se precisa refazer o cache. */
    @Volatile var version = 0
        private set
    @Volatile var connected = false
        internal set

    @Synchronized fun snapshot(): List<Item> = ArrayList(items)

    @Synchronized internal fun put(it: Item) {
        items.removeAll { old -> old.key == it.key }
        items.add(0, it)
        while (items.size > MAX) items.removeAt(items.size - 1)
        version++
    }

    @Synchronized internal fun remove(key: String) {
        if (items.removeAll { it.key == key }) version++
    }

    @Synchronized internal fun clear() {
        items.clear(); version++
    }
}

/**
 * Escuta as notificações do sistema e guarda só as dos apps marcados nas configurações.
 * Ignora notificações fixas (música, downloads) e resumos de grupo.
 */
class HexNotifService : NotificationListenerService(), SharedPreferences.OnSharedPreferenceChangeListener {

    companion object {
        @Volatile private var instance: HexNotifService? = null

        fun dismiss(key: String) {
            try { instance?.cancelNotification(key) } catch (_: Exception) {}
            NotifStore.remove(key)
        }
    }

    private var allowed: Set<String> = emptySet()
    private val labelCache = HashMap<String, String>()
    private val iconCache = HashMap<String, Bitmap?>()

    override fun onListenerConnected() {
        instance = this
        NotifStore.connected = true
        allowed = Prefs.notifPkgs(this)
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(this)
        reloadAll()
    }

    override fun onListenerDisconnected() {
        NotifStore.connected = false
        instance = null
        try { Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(this) } catch (_: Exception) {}
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        if (key == "notif_pkgs") {
            allowed = Prefs.notifPkgs(this)
            reloadAll()
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName !in allowed) return
        toItem(sbn)?.let { NotifStore.put(it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        NotifStore.remove(sbn.key)
    }

    private fun reloadAll() {
        NotifStore.clear()
        val active = try { activeNotifications } catch (_: Exception) { null } ?: return
        active.filter { it.packageName in allowed }
            .sortedBy { it.postTime }
            .forEach { s -> toItem(s)?.let { NotifStore.put(it) } }
    }

    private fun toItem(s: StatusBarNotification): NotifStore.Item? {
        val n = s.notification ?: return null
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return null
        val ex = n.extras ?: return null
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.replace('\n', ' ')?.trim() ?: ""
        if (title.isEmpty() && text.isEmpty()) return null
        return NotifStore.Item(
            key = s.key,
            pkg = s.packageName,
            app = label(s.packageName),
            title = title,
            text = text,
            time = s.postTime,
            intent = n.contentIntent,
            autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
            icon = icon(s.packageName)
        )
    }

    private fun label(pkg: String) = labelCache.getOrPut(pkg) {
        try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString().uppercase()
        } catch (_: Exception) {
            pkg.substringAfterLast('.').uppercase()
        }
    }

    private fun icon(pkg: String) = iconCache.getOrPut(pkg) {
        try {
            val px = (24 * resources.displayMetrics.density).toInt()
            val d = packageManager.getApplicationIcon(pkg)
            Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { b ->
                d.setBounds(0, 0, px, px); d.draw(Canvas(b))
            }
        } catch (_: Exception) {
            null
        }
    }
}
