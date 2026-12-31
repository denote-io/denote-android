package dev.mbianchi.denote.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import dev.mbianchi.denote.MainActivity
import dev.mbianchi.denote.R

/** What the app says while it is not on screen. Android drops it without the permission; the app shows the same. */
class Notifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val preferences = context.getSharedPreferences("notifications", Context.MODE_PRIVATE)

    fun createChannels() = manager.createNotificationChannels(
        listOf(
            NotificationChannel(UPDATES, context.getString(R.string.channel_update), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(SYNC, context.getString(R.string.channel_sync), NotificationManager.IMPORTANCE_DEFAULT),
        ),
    )

    /** Once per version. */
    fun updateReady(version: String) {
        if (preferences.getString(TOLD_VERSION, null) == version) return
        preferences.edit { putString(TOLD_VERSION, version) }
        show(
            UPDATE_ID, UPDATES, MainActivity.INSTALL_UPDATE,
            context.getString(R.string.update_ready_title, version), context.getString(R.string.update_ready_text),
        )
    }

    /** Tells about conflicts that are new since the last time, and withdraws the notification when none are left. */
    fun conflicts(ids: Set<String>) {
        val told = preferences.getStringSet(TOLD_CONFLICTS, null).orEmpty()
        if (ids == told) return
        preferences.edit { putStringSet(TOLD_CONFLICTS, ids) }
        if (ids.isEmpty()) return manager.cancel(CONFLICT_ID)
        if ((ids - told).isEmpty()) return
        show(
            CONFLICT_ID, SYNC, Intent.ACTION_MAIN,
            context.resources.getQuantityString(R.plurals.conflicts_title, ids.size, ids.size), context.getString(R.string.conflicts_text),
        )
    }

    private fun show(id: Int, channel: String, action: String, title: String, text: String) {
        val open = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            id,
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private companion object {
        const val UPDATES = "app-update"
        const val SYNC = "sync"
        const val UPDATE_ID = 1
        const val CONFLICT_ID = 2
        const val TOLD_VERSION = "update"
        const val TOLD_CONFLICTS = "conflicts"
    }
}
