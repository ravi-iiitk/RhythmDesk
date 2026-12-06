package app.rhythmdesk.mobile

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

internal data class PhoneEventChannel(val id: String, val title: String, val settingsLabel: String, val notificationId: Int)

internal object PhoneEventNotifications {
    val postpone = PhoneEventChannel("break_postponed", "Break postponements", "Break postponement sound", 1110)
    val reset = PhoneEventChannel("session_reset", "Session resets", "Session reset sound", 1111)
    val focusStart = PhoneEventChannel("focus_started", "Focus started", "Focus start sound", 1112)
    val focusEnd = PhoneEventChannel("focus_ended", "Focus ended", "Focus end sound", 1113)
    val restStart = PhoneEventChannel("rest_started", "Rest started", "Rest start sound", 1114)
    val restEnd = PhoneEventChannel("rest_ended", "Rest ended", "Rest end sound", 1115)
    val configurable = listOf(postpone, reset, focusStart, focusEnd, restStart, restEnd)

    fun forAction(action: String?): PhoneEventChannel? = when (action) {
        PreviewTimerService.POSTPONE -> postpone
        PreviewTimerService.RESET_SESSION -> reset
        PreviewTimerService.START_REST, PreviewTimerService.START_STRICT_REST -> restStart
        PreviewTimerService.FINISH_REST -> restEnd
        else -> null
    }
    fun register(context: Context, channel: PhoneEventChannel) {
        PhoneSounds.register(context, channel.id, channel.title)
    }
    fun notify(context: Context, channel: PhoneEventChannel, title: String) {
        register(context, channel)
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, PhoneSounds.channelId(channel.id)).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(title).setContentIntent(open).setAutoCancel(true).build()
        try { (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(channel.notificationId, notification); PhoneSounds.play(context, channel.id) } catch (_: SecurityException) { }
    }
}
