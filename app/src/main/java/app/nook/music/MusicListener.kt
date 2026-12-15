package app.nook.music

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import app.nook.NookApp

/**
 * Android only lets an app see what others are playing if it holds notification access. That's all this is for:
 * notifications themselves are never read.
 */
class MusicListener : NotificationListenerService() {
    override fun onListenerConnected() = (application as NookApp).player.watch()
    override fun onListenerDisconnected() = (application as NookApp).player.unwatch()

    companion object {
        fun name(context: Context) = ComponentName(context, MusicListener::class.java)
        fun allowed(context: Context) =
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(name(context))
    }
}
