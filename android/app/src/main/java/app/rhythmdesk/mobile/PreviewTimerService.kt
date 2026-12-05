package app.rhythmdesk.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.time.LocalTime
import java.time.ZoneId
import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Experimental phone flow service. It does not enforce break screens or phone locks. */
class PreviewTimerService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: PhoneFlowStateStore
    private lateinit var breakOverlay: StrictBreakOverlay
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lastTransitionNotice: String? = null
    private val tick = object : Runnable {
        override fun run() {
            val original = store.load() ?: run { stopSelf(); return }
            var current = original
            val now = System.currentTimeMillis()
            val optedIn = getSharedPreferences("phone_protection", MODE_PRIVATE).getBoolean("strict_breaks", false)
            val permission = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            val planned = runCatching { PlannedPhoneAccess(this@PreviewTimerService).list(now).any { it.active(now) } }.getOrDefault(false)
            val eventActive = planned || PhoneCalendarSnapshots.active(now, permission) || LaptopImportantTime.active(now, DeviceModeStore(this@PreviewTimerService).load() == DeviceMode.BOTH)
            // Important Time suppresses blocking, not posture reminders. Release holds
            // persisted by older versions while retaining independent Discipline holds.
            current = PhoneImportantTimePolicy.releaseOldAccessHolds(current, now)
            val updated = PhoneSessionCoordinator.advance(current, now, ZoneId.systemDefault())
            if (updated != original) store.save(updated)
            if (eventActive && updated.holdSince == null && !updated.paused && updated.periodic.active == null &&
                (updated.current.kind == ActivityKind.SIT_TO_STAND || updated.current.kind == ActivityKind.STAND_TO_SIT)) {
                val key = "${updated.schedule.id}:${updated.index}:${updated.deadlineMs}"
                if (key != lastTransitionNotice) {
                    lastTransitionNotice = key
                    notifyPosture(updated)
                }
            }
            val kind = updated.periodic.active
            val strict = when (kind) { BreakKind.MEGA -> updated.schedule.megaBreak.strict; BreakKind.LONG -> updated.schedule.longBreak.strict; else -> updated.current.kind == ActivityKind.SHORT_BREAK && updated.schedule.shortBreak.strict && !updated.paused }
            if (optedIn && strict && !eventActive && updated.holdSince == null && Settings.canDrawOverlays(this@PreviewTimerService) && !FocusProtectionService.overlayShowing) breakOverlay.update(updated) else breakOverlay.hide()
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification(updated))
            handler.postDelayed(this, 1000)
        }
    }
    override fun onCreate() {
        super.onCreate()
        store = PhoneFlowStateStore(this)
        breakOverlay = StrictBreakOverlay(this)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(NotificationChannel(CHANNEL, "Preview timer", NotificationManager.IMPORTANCE_LOW))
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(NotificationChannel(POSTURE_CHANNEL, "Posture reminders", NotificationManager.IMPORTANCE_DEFAULT))
        scope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                if (checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
                    val result = withContext(Dispatchers.IO) { runCatching { DeviceCalendar(this@PreviewTimerService).load(now, now + 2 * 24 * 60 * 60_000L) } }
                    result.onSuccess { PhoneCalendarSnapshots.update(it, now, System.currentTimeMillis()) }
                } else PhoneCalendarSnapshots.clear(now)
                delay(5 * 60_000L)
            }
        }
        scope.launch {
            while (true) {
                withContext(Dispatchers.IO) { LaptopImportantTime.refresh(this@PreviewTimerService) }
                delay(LaptopImportantTime.REFRESH_INTERVAL_MS)
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        // Never remove the ordinary escape route if Android has revoked overlay access.
        val protectionEnabled = getSharedPreferences("phone_protection", MODE_PRIVATE).getBoolean("strict_breaks", false) && Settings.canDrawOverlays(this)
        if (action == STOP) {
            val active = store.load()?.let { PhoneSessionCoordinator.advance(it, System.currentTimeMillis(), ZoneId.systemDefault()) }
            if (active == null || !PhoneProtectionPolicy.strictBreak(active, protectionEnabled)) { store.save(null); stopSelf(); return START_NOT_STICKY }
        }
        if (action == RECONCILE) startForeground(NOTIFICATION_ID, Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Checking phone schedule").setOngoing(true).build())
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        var current = store.load()
        if (action == RECONCILE) {
            val schedules = ScheduleStore(this).load()
            val wake = ScheduleWake(this)
            val existing = current?.let { CurrentRun(it.schedule.id, it.origin) }
            when (val transition = ScheduleReconciliation.decide(schedules, existing, wake.enabled() && wake.canSchedule(), now, zone, DeviceModeStore(this).load())) {
                is ScheduleTransition.Start -> current = schedules.firstOrNull { it.id == transition.scheduleId }?.let { store.start(it, now, zone).copy(origin = RunOrigin.SCHEDULED) }
                ScheduleTransition.Stop -> { store.save(null); current = null }
                ScheduleTransition.Keep -> Unit
            }
        } else if (action == START_FLOW) {
            val id = intent.getStringExtra(SCHEDULE_ID)
            val schedule = if (DeviceModeStore(this).load().phoneEnabled) ScheduleStore(this).load().firstOrNull { it.id == id && it.mode == ScheduleMode.FLOW_BASED } else null
            if (schedule != null && (current == null || !PhoneProtectionPolicy.strictBreak(PhoneSessionCoordinator.advance(current, now, zone), protectionEnabled))) current = store.start(schedule, now, zone)
        } else if (action == START && current == null) {
            if (DeviceModeStore(this).load().phoneEnabled) current = store.start(defaultSchedule("Preview flow", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()), now, zone)
        }
        if (current == null) { stopSelf(); return START_NOT_STICKY }
        val runtime = DisciplineRuntimeStore(this)
        val activeDiscipline = runtime.enabled() && DeviceModeStore(this).load().phoneEnabled && DisciplineWindows.active(DisciplineStore(this).load(), now, zone, runtime.dismissed(now)) != null
        current = PhoneImportantTimePolicy.releaseOldAccessHolds(current, now)
        if ("discipline" in current.holdOwners && !activeDiscipline) current = PhoneTimerHold.release(current, "discipline", now)
        current = PhoneSessionCoordinator.advance(current, now, zone)
        // Legacy Important Time hold commands must not stop the posture timer.
        if (action == RELEASE_IMPORTANT) current = PhoneTimerHold.release(current, "important-time", now)
        if (action == HOLD_DISCIPLINE) current = PhoneTimerHold.acquire(current, "discipline", now)
        if (action == RELEASE_DISCIPLINE) current = PhoneTimerHold.release(current, "discipline", now)
        current = when (action) {
            PAUSE -> if (current.periodic.active == null && current.holdSince == null && !PhoneProtectionPolicy.strictBreak(current, protectionEnabled)) PhoneFlowEngine.pause(current, now, zone) else current
            RESUME -> if (current.periodic.active == null && current.holdSince == null) PhoneFlowEngine.resume(current, now, zone) else current
            RESTART -> if (current.periodic.active == null && current.holdSince == null && !(current.current.kind == ActivityKind.SHORT_BREAK && current.schedule.shortBreak.strict)) PhoneFlowEngine.restart(current, now, zone) else current
            SKIP -> if (current.holdSince != null) current else if (current.periodic.active != null || current.periodic.pending != null) {
                when (val result = PeriodicBreakController.skip(current.periodic, current.schedule)) {
                    is PeriodicBreakResult.Applied -> if (current.periodic.active != null) PhoneSessionCoordinator.resumeFlowAfterBreak(current, result.state, now, zone) else current.copy(periodic = result.state)
                    is PeriodicBreakResult.Denied -> current
                }
            } else when (val result = if (current.pendingShort != null) ShortBreakActions.skipPending(current) else if (current.shortReturn != null) ShortBreakActions.skipActiveInterrupt(current, now) else PhoneFlowEngine.skip(current, now, zone)) {
                is PhoneFlowResult.Applied -> if (current.current.kind == ActivityKind.SHORT_BREAK && current.shortReturn == null && current.pendingShort == null) result.state.copy(periodic = result.state.periodic.copy(progress = result.state.periodic.progress.completed(BreakKind.SHORT))) else result.state
                is PhoneFlowResult.Denied -> result.state
            }
            POSTPONE -> if (current.holdSince != null) current else if (current.periodic.active == null) when (val result = ShortBreakActions.postpone(current, intent?.getIntExtra(MINUTES, 0) ?: 0, now)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            } else when (val result = PeriodicBreakController.postpone(current.periodic, current.schedule, intent?.getIntExtra(MINUTES, 0) ?: 0, now)) {
                is PeriodicBreakResult.Applied -> PhoneSessionCoordinator.resumeFlowAfterBreak(current, result.state, now, zone)
                is PeriodicBreakResult.Denied -> current
            }
            FINISH_BREAK -> if (current.holdSince != null) current else when (val result = PeriodicBreakController.finish(current.periodic, current.schedule, now)) {
                is PeriodicBreakResult.Applied -> PhoneSessionCoordinator.resumeFlowAfterBreak(current, result.state, now, zone)
                is PeriodicBreakResult.Denied -> current
            }
            else -> current
        }
        store.save(current)
        startForeground(NOTIFICATION_ID, notification(current))
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }
    override fun onDestroy() { handler.removeCallbacks(tick); scope.cancel(); breakOverlay.hide(); super.onDestroy() }
    internal fun emergencyStopPreview() { store.save(null); stopSelf() }
    override fun onBind(intent: Intent?): IBinder? = null
    private fun notifyPosture(state: PhoneFlowState) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val reminder = Notification.Builder(this, POSTURE_CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(state.current.displayLabel())
            .setContentText("Your posture schedule continues during Important Time.")
            .setContentIntent(open).setAutoCancel(true).build()
        try { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(POSTURE_NOTIFICATION_ID, reminder) } catch (_: SecurityException) { }
    }
    private fun notification(state: PhoneFlowState): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val effectiveNow = state.holdSince ?: System.currentTimeMillis()
        val remaining = (state.periodic.endAt?.let { (it - effectiveNow).coerceAtLeast(0) } ?: PhoneFlowEngine.remaining(state, effectiveNow)) / 1000
        val label = when (state.periodic.active) { BreakKind.LONG -> "Long break"; BreakKind.MEGA -> state.schedule.megaName; else -> state.current.displayLabel() }
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Preview: $label")
            .setContentText(if (state.holdSince != null) "Held for important time" else if (state.paused && state.periodic.active == null) "Paused" else "%02d:%02d remaining".format(remaining / 60, remaining % 60))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
    }
    companion object {
        const val START = "app.rhythmdesk.mobile.preview.START"
        const val RECONCILE = "app.rhythmdesk.mobile.preview.RECONCILE"
        const val START_FLOW = "app.rhythmdesk.mobile.preview.START_FLOW"
        const val SCHEDULE_ID = "schedule_id"
        const val STOP = "app.rhythmdesk.mobile.preview.STOP"
        const val PAUSE = "app.rhythmdesk.mobile.preview.PAUSE"
        const val RESUME = "app.rhythmdesk.mobile.preview.RESUME"
        const val RESTART = "app.rhythmdesk.mobile.preview.RESTART"
        const val SKIP = "app.rhythmdesk.mobile.preview.SKIP"
        const val POSTPONE = "app.rhythmdesk.mobile.preview.POSTPONE"
        const val FINISH_BREAK = "app.rhythmdesk.mobile.preview.FINISH_BREAK"
        const val HOLD_IMPORTANT = "app.rhythmdesk.mobile.preview.HOLD_IMPORTANT"
        const val RELEASE_IMPORTANT = "app.rhythmdesk.mobile.preview.RELEASE_IMPORTANT"
        const val HOLD_DISCIPLINE = "app.rhythmdesk.mobile.preview.HOLD_DISCIPLINE"
        const val RELEASE_DISCIPLINE = "app.rhythmdesk.mobile.preview.RELEASE_DISCIPLINE"
        const val MINUTES = "minutes"
        private const val CHANNEL = "preview_timer"
        private const val POSTURE_CHANNEL = "posture_reminders"
        private const val NOTIFICATION_ID = 1001
        private const val POSTURE_NOTIFICATION_ID = 1003
    }
}
