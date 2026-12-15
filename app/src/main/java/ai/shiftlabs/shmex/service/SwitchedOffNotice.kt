package ai.shiftlabs.shmex.service

import ai.shiftlabs.shmex.R
import ai.shiftlabs.shmex.core.TAG
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log

/**
 * Says so when Android switches the bubble off. It can happen without the person meaning it
 * (the accessibility shortcut turns a service off with one tap), and otherwise the only sign
 * is a bubble that no longer appears. Tapping the notice opens the screen that turns it back on.
 */
internal object SwitchedOffNotice {
    private const val CHANNEL = "bubble"
    private const val NOTIFICATION_ID = 8

    fun show(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.switched_off_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notice = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(context.getString(R.string.switched_off_title))
            .setContentText(context.getString(R.string.switched_off_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notice)
        } catch (e: Exception) {
            Log.w(TAG, "switched-off notice not shown: ${e.javaClass.simpleName}")
        }
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
}
