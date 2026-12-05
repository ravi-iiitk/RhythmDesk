package app.rhythmdesk.mobile

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import java.time.ZoneId

/** Schedules the next phone timer, work schedule or Discipline boundary. */
class ScheduleWake(private val context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("phone_schedule_wake", Context.MODE_PRIVATE)
    private val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    fun enabled(): Boolean = prefs.getBoolean("enabled", false)
    fun canSchedule(): Boolean = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    fun setEnabled(enabled: Boolean) { check(prefs.edit().putBoolean("enabled", enabled).commit()); refresh() }
    private fun pending(): PendingIntent = PendingIntent.getBroadcast(app, 0, Intent(app, ScheduleWakeReceiver::class.java).setAction(ACTION_WAKE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun refresh() {
        alarms.cancel(pending())
        if (!canSchedule()) return
        val now = System.currentTimeMillis(); val zone = ZoneId.systemDefault()
        val phoneEnabled = DeviceModeStore(app).load().phoneEnabled
        val scheduleNext = if (phoneEnabled && enabled()) ScheduleBoundaries.nextChange(LaptopConfiguration(app).timerSchedules(ScheduleStore(app).load()).map { it.schedule() }, now, zone) else null
        val discipline = DisciplineRuntimeStore(app)
        val disciplineNext = if (phoneEnabled && discipline.enabled()) DisciplineWindows.nextChange(DisciplineStore(app).load(), now, zone, discipline.dismissed(now)) else null
        val timerNext = runCatching { PhoneWakeTimes.next(PhoneFlowStateStore(app).load(), now) }.getOrNull()
        val next = listOfNotNull(scheduleNext, disciplineNext, timerNext).minOrNull() ?: return
        try { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending()) }
        catch (_: SecurityException) { /* Permission was revoked between checking and scheduling. */ }
    }
    companion object { const val ACTION_WAKE = "app.rhythmdesk.mobile.SCHEDULE_WAKE" }
}

class ScheduleWakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val wake = ScheduleWake(context)
        wake.refresh()
        // Exact alarm delivery can start the foreground service. On boot/time changes Android
        // may deny the start; the next launch or boundary will reconcile it again.
        val hasTimer = runCatching { PhoneFlowStateStore(context).load() != null }.getOrDefault(false)
        if ((wake.enabled() || hasTimer) && wake.canSchedule()) try {
            context.startForegroundService(Intent(context, PreviewTimerService::class.java).setAction(PreviewTimerService.RECONCILE))
        } catch (_: IllegalStateException) { }
          catch (_: SecurityException) { }
        val focusUntil = context.getSharedPreferences("manual_focus", Context.MODE_PRIVATE).getLong("endsAt", 0)
        val now = System.currentTimeMillis()
        val discipline = DisciplineRuntimeStore(context)
        val activeDiscipline = discipline.enabled() && DeviceModeStore(context).load().phoneEnabled && DisciplineWindows.active(DisciplineStore(context).load(), now, ZoneId.systemDefault(), discipline.dismissed(now)) != null
        if ((focusUntil > now || activeDiscipline) && Settings.canDrawOverlays(context)) try {
            context.startForegroundService(Intent(context, FocusProtectionService::class.java))
        } catch (_: IllegalStateException) { }
          catch (_: SecurityException) { }
    }
}
