package com.matheus.darkui.pack

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.matheus.darkui.MainActivity
import com.matheus.darkui.R
import com.matheus.darkui.data.AppScanner

/** Apps installed after the pack was made, which therefore have no dark icon in it. */
class NewApps(private val context: Context) {
    companion object {
        const val ACTION_UPDATE = "com.matheus.darkui.UPDATE_PACK"
        private const val CHANNEL = "new-apps"
        private const val NOTIFICATION = 1
        private const val ANNOUNCED = "announced"
        private val COMPONENT = Regex("ComponentInfo\\{([^/}]+)/")

        internal fun packagesIn(appFilter: String): Set<String> =
            COMPONENT.findAll(appFilter).map { it.groupValues[1] }.toSet()
    }

    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences("new-apps", Context.MODE_PRIVATE)

    /** Asks the installed pack itself, so there is no copy of the list to go stale. */
    fun missing(): Set<String> {
        val inPack = runCatching {
            context.packageManager.getResourcesForApplication(PackInstaller.GENERATED_PACK)
                .assets.open("appfilter.xml").bufferedReader().use { packagesIn(it.readText()) }
        }.getOrNull() ?: return emptySet()
        return AppScanner(context).launcherPackages() - inPack
    }

    /** Tells the user once about each new app. */
    fun check() {
        val missing = missing()
        val announced = prefs.getStringSet(ANNOUNCED, emptySet()).orEmpty()
        if ((missing - announced).isEmpty() || !notifications.areNotificationsEnabled()) return
        announce(missing.map(::label))
        prefs.edit().putStringSet(ANNOUNCED, missing).apply()
    }

    internal fun announce(labels: List<String>) {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Apps novos", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).setAction(ACTION_UPDATE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (labels.size == 1) {
            "${labels.first()} ainda sem ícone escuro"
        } else {
            "${labels.size} apps novos sem ícone escuro"
        }
        val text = "Toque para atualizar os ícones."
        notifications.notify(
            NOTIFICATION,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }

    fun dismiss() = notifications.cancel(NOTIFICATION)

    private fun label(packageName: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)
}
