package app.rhythmdesk.mobile

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer

internal data class PhoneSoundEvent(val id: String, val label: String, val defaultSound: String)

/** App-selected tones use silent notification channels to avoid playing two sounds. */
internal object PhoneSounds {
    val events = listOf(
        PhoneSoundEvent("posture_reminders", "Transition", "ding"), PhoneSoundEvent("water_reminders", "Water reminder", "chime"),
        PhoneSoundEvent("break_starts", "Break starting", "chime"), PhoneSoundEvent("break_completions", "Break ending", "bell"),
        PhoneSoundEvent("break_postponed", "Break postponed", "swoosh"), PhoneSoundEvent("session_reset", "Session reset", "reset"),
        PhoneSoundEvent("focus_started", "Focus started", "lock"), PhoneSoundEvent("focus_ended", "Focus ended", "unlock"),
        PhoneSoundEvent("rest_started", "Rest started", "rest"), PhoneSoundEvent("rest_ended", "Rest ended", "bell"),
    )
    val tones = linkedMapOf("chime" to R.raw.chime, "bell" to R.raw.bell, "ding" to R.raw.ding, "swoosh" to R.raw.swoosh, "reset" to R.raw.reset, "lock" to R.raw.lock, "unlock" to R.raw.unlock, "rest" to R.raw.rest)
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("phone_sounds", Context.MODE_PRIVATE)
    fun volume(context: Context) = prefs(context).getInt("volume", 50).coerceIn(0, 100)
    fun setVolume(context: Context, volume: Int) { require(volume in 0..100); prefs(context).edit().putInt("volume", volume).apply() }
    fun enabled(context: Context, id: String) = prefs(context).getBoolean("enabled_$id", true)
    fun setEnabled(context: Context, id: String, value: Boolean) { require(events.any { it.id == id }); prefs(context).edit().putBoolean("enabled_$id", value).apply() }
    fun selected(context: Context, event: PhoneSoundEvent): String = prefs(context).getString("tone_${event.id}", event.defaultSound)?.takeIf { it in tones } ?: event.defaultSound
    fun setSelected(context: Context, id: String, tone: String) { require(events.any { it.id == id } && tone in tones); prefs(context).edit().putString("tone_$id", tone).apply() }
    fun channelId(id: String) = "${id}_app_sound_v1"
    fun mayPlay(enabled: Boolean, volume: Int, notifications: Boolean, channelAllowed: Boolean, dndOff: Boolean, ringerNormal: Boolean, inCall: Boolean): Boolean =
        enabled && volume > 0 && notifications && channelAllowed && dndOff && ringerNormal && !inCall
    fun register(context: Context, id: String, name: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val importance = if (manager.getNotificationChannel(id)?.importance == NotificationManager.IMPORTANCE_NONE) NotificationManager.IMPORTANCE_NONE else NotificationManager.IMPORTANCE_DEFAULT
        val channel = NotificationChannel(channelId(id), name, importance).apply { setSound(null, null) }
        manager.createNotificationChannel(channel)
    }
    fun play(context: Context, id: String, toneOverride: String? = null) {
        val event = events.firstOrNull { it.id == id } ?: return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val allowed = mayPlay(enabled(context, id), volume(context), manager.areNotificationsEnabled(), manager.getNotificationChannel(channelId(id))?.importance != NotificationManager.IMPORTANCE_NONE, manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL, audio.ringerMode == AudioManager.RINGER_MODE_NORMAL, audio.mode == AudioManager.MODE_RINGTONE || audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION)
        if (!allowed) return
        val resource = tones[toneOverride ?: selected(context, event)] ?: return
        runCatching {
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val player = MediaPlayer.create(context, resource, attributes, 0) ?: return
            val level = volume(context) / 100f
            player.setVolume(level, level)
            player.setOnCompletionListener { it.release() }
            player.setOnErrorListener { failed, _, _ -> failed.release(); true }
            player.start()
        }
    }
}
