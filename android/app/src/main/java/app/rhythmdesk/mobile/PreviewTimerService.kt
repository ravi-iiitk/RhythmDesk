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
    private var nextWake: Long? = null
    private fun updateWake(state: PhoneFlowState?, now: Long) {
        val candidate = PhoneWakeTimes.next(state, now)
        if (candidate != nextWake) { nextWake = candidate; ScheduleWake(this).refresh() }
    }
    private val tick = object : Runnable {
        override fun run() {
            val original = store.load() ?: run { stopSelf(); return }
            var current = original
            val now = System.currentTimeMillis()
            if (PhoneManualRestActions.standaloneFinished(current, now)) {
                store.save(null); breakOverlay.hide(); updateWake(null, now)
                startService(Intent(this@PreviewTimerService, PreviewTimerService::class.java).setAction(RECONCILE))
                return
            }
            val optedIn = getSharedPreferences("phone_protection", MODE_PRIVATE).getBoolean("strict_breaks", false)
            val permission = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            val planned = runCatching { PlannedPhoneAccess(this@PreviewTimerService).list(now).any { it.active(now) } }.getOrDefault(false)
            val eventActive = planned || PhoneCalendarSnapshots.active(now, permission) || LaptopImportantTime.active(now, DeviceModeStore(this@PreviewTimerService).load() == DeviceMode.BOTH)
            // Important Time suppresses blocking, not posture reminders. Release holds
            // persisted by older versions while retaining independent Discipline holds.
            current = PhoneImportantTimePolicy.releaseOldAccessHolds(current, now)
            val updated = PhoneSessionCoordinator.advance(current, now, ZoneId.systemDefault())
            if (updated != original) store.save(updated)
            if (optedIn && Settings.canDrawOverlays(this@PreviewTimerService) && DeviceModeStore(this@PreviewTimerService).load().phoneEnabled && !FocusProtectionService.running) {
                val focus = ScheduledFocusWindows.active(LaptopConfiguration(this@PreviewTimerService).load(), updated.schedule.id, now, ZoneId.systemDefault(), DisciplineRuntimeStore(this@PreviewTimerService).dismissed(now))
                if (focus != null) try { startForegroundService(Intent(this@PreviewTimerService, FocusProtectionService::class.java)) } catch (_: RuntimeException) { }
            }
            if ((original.origin == RunOrigin.SCHEDULED || isDefaultPreview(original)) && reconciliationProtected(original, optedIn) && !reconciliationProtected(updated, optedIn)) {
                startService(Intent(this@PreviewTimerService, PreviewTimerService::class.java).setAction(RECONCILE))
            }
            if (updated.periodic.active != original.periodic.active || updated.index != original.index) runCatching {
                val log = PhoneActivityLog(this@PreviewTimerService)
                val label = when (updated.periodic.active) { BreakKind.SHORT -> "Short break"; BreakKind.LONG -> "Long break"; BreakKind.MEGA -> updated.schedule.megaName; else -> updated.current.displayLabel() }
                val isBreak = updated.periodic.active != null || updated.current.kind == ActivityKind.SHORT_BREAK
                log.record(if (isBreak) "Breaks" else "Activities", "$label started", updated.schedule.name, now)
            }
            updateWake(updated, now)
            if (updated.holdSince == null && !updated.paused && updated.periodic.active == null &&
                (updated.current.kind == ActivityKind.SIT_TO_STAND || updated.current.kind == ActivityKind.STAND_TO_SIT)) {
                val key = "${updated.schedule.id}:${updated.index}:${updated.deadlineMs}"
                if (key != lastTransitionNotice) {
                    lastTransitionNotice = key
                    notifyPosture(updated, eventActive)
                }
            }
            val kind = updated.periodic.active
            val restOnlyHold = updated.manualRest != null && updated.holdOwners == setOf("manual-rest")
            val strict = updated.manualRest?.strict == true || when (kind) { BreakKind.SHORT -> updated.schedule.shortBreak.strict; BreakKind.MEGA -> updated.schedule.megaBreak.strict; BreakKind.LONG -> updated.schedule.longBreak.strict; else -> !updated.paused && PhoneProtectionPolicy.protected(updated, true) }
            if (optedIn && (strict || breakOverlay.customVisible(updated)) && !eventActive && (updated.holdSince == null || restOnlyHold) && Settings.canDrawOverlays(this@PreviewTimerService) && !FocusProtectionService.overlayShowing) breakOverlay.update(updated) else breakOverlay.hide()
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
        scope.launch {
            while (true) {
                val synced = withContext(Dispatchers.IO) {
                    runCatching { LaptopConfiguration(this@PreviewTimerService).refresh(PairingVault(this@PreviewTimerService)); true }.getOrDefault(false)
                }
                if (synced) {
                    ScheduleWake(this@PreviewTimerService).refresh()
                    startService(Intent(this@PreviewTimerService, PreviewTimerService::class.java).setAction(RECONCILE))
                }
                delay(5 * 60_000L)
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        // Never remove the ordinary escape route if Android has revoked overlay access.
        val protectionEnabled = getSharedPreferences("phone_protection", MODE_PRIVATE).getBoolean("strict_breaks", false) && Settings.canDrawOverlays(this)
        val actionNow = System.currentTimeMillis()
        val actionState = store.load()?.let { PhoneSessionCoordinator.advance(it, actionNow, ZoneId.systemDefault()) }
        val accessActive = PhoneCalendarSnapshots.active(actionNow, checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED) ||
            LaptopImportantTime.active(actionNow, DeviceModeStore(this).load() == DeviceMode.BOTH) ||
            runCatching { PlannedPhoneAccess(this).list(actionNow).any { it.active(actionNow) } }.getOrDefault(false)
        val focusMode = if (protectionEnabled && !accessActive && DeviceModeStore(this).load().phoneEnabled)
            ScheduledFocusWindows.active(LaptopConfiguration(this).load(), actionState?.schedule?.id, actionNow, ZoneId.systemDefault(), DisciplineRuntimeStore(this).dismissed(actionNow))?.mode else null
        val activeBreak = actionState?.let { it.periodic.active != null || it.current.kind == ActivityKind.SHORT_BREAK } == true
        if (!ScheduledFocusActions.allows(focusMode, action, activeBreak)) {
            if (actionState != null) startForeground(NOTIFICATION_ID, notification(actionState))
            return START_STICKY
        }
        if (action == STOP) {
            val active = store.load()?.let { PhoneSessionCoordinator.advance(it, System.currentTimeMillis(), ZoneId.systemDefault()) }
            if (active == null || !PhoneProtectionPolicy.protected(active, protectionEnabled)) { if (active != null) { store.save(active); runCatching { PhoneActivityLog(this).record("Actions", "Phone timer stopped", active.schedule.name) } }; store.save(null); updateWake(null, System.currentTimeMillis()); stopSelf(); return START_NOT_STICKY }
        }
        if (action == RECONCILE) startForeground(NOTIFICATION_ID, Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Checking phone schedule").setOngoing(true).build())
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        var current = store.load()
        val originalRun = current
        if (current != null && PhoneManualRestActions.standaloneFinished(current, now)) { store.save(null); current = null }
        var standaloneStarted = false
        if ((action == START_REST || action == START_STRICT_REST) && current == null && DeviceModeStore(this).load().phoneEnabled) {
            val runtime = DisciplineRuntimeStore(this)
            val discipline = runtime.enabled() && DisciplineWindows.active(DisciplineStore(this).load(), now, zone, runtime.dismissed(now)) != null
            if (!discipline) {
                val result = PhoneManualRestActions.standalone(intent?.getIntExtra(MINUTES, 0) ?: 0, action == START_STRICT_REST, now, protectionEnabled, zone)
                if (result is PhoneFlowResult.Applied) { current = result.state; standaloneStarted = true }
            }
        }
        if (action == RECONCILE && current?.manualRest == null && (current == null || !reconciliationProtected(current, protectionEnabled))) {
            val schedules = LaptopConfiguration(this).timerSchedules(ScheduleStore(this).load())
            val wake = ScheduleWake(this)
            val existing = current?.let { CurrentRun(it.schedule.id, it.origin, isDefaultPreview(it)) }
            when (val transition = ScheduleReconciliation.decide(schedules, existing, wake.enabled() && wake.canSchedule(), now, zone, DeviceModeStore(this).load())) {
                is ScheduleTransition.Start -> current = schedules.firstOrNull { it.id == transition.scheduleId }?.let { store.start(it, now, zone).copy(origin = RunOrigin.SCHEDULED) }
                ScheduleTransition.Stop -> { store.save(null); current = null }
                ScheduleTransition.Keep -> Unit
            }
        } else if (action == START_FLOW) {
            val id = intent.getStringExtra(SCHEDULE_ID)
            val schedule = if (DeviceModeStore(this).load().phoneEnabled) LaptopConfiguration(this).timerSchedules(ScheduleStore(this).load()).firstOrNull { it.id == id && it.steps.isNotEmpty() } else null
            if (schedule != null && current?.manualRest == null && (current == null || !reconciliationProtected(PhoneSessionCoordinator.advance(current, now, zone), protectionEnabled))) current = store.start(schedule, now, zone)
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
        val beforeAction = current
        current = when (action) {
            START_REST, START_STRICT_REST -> if (standaloneStarted) current else when (val result = PhoneManualRestActions.start(current, intent?.getIntExtra(MINUTES, 0) ?: 0, action == START_STRICT_REST, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            FINISH_REST -> when (val result = PhoneManualRestActions.finish(current, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            PAUSE -> if (current.periodic.active == null && current.holdSince == null && !PhoneProtectionPolicy.protected(current, protectionEnabled)) PhoneFlowEngine.pause(current, now, zone) else current
            RESUME -> if (current.periodic.active == null && current.holdSince == null) PhoneFlowEngine.resume(current, now, zone) else current
            RESET_SESSION -> when (val result = PhoneDashboardActions.resetSession(current, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            RESET_LIMITS -> when (val result = PhoneDashboardActions.resetLimits(current, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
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
            POSTPONE_TRANSITION -> when (val result = TransitionActions.postpone(current, intent?.getIntExtra(MINUTES, 0) ?: 0, now)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            EXTEND -> when (val result = PhoneDurationActions.extend(current, intent?.getIntExtra(MINUTES, 0) ?: 0)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            REDUCE -> when (val result = PhoneDurationActions.reduce(current, intent?.getIntExtra(MINUTES, 0) ?: 0, now)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            FINISH_BREAK -> if (current.holdSince != null) current else when (val result = PeriodicBreakController.finish(current.periodic, current.schedule, now)) {
                is PeriodicBreakResult.Applied -> PhoneSessionCoordinator.resumeFlowAfterBreak(current, result.state, now, zone)
                is PeriodicBreakResult.Denied -> current
            }
            else -> current
        }
        if (current.origin == RunOrigin.STANDALONE_REST && current.manualRest == null) {
            store.save(null); breakOverlay.hide(); updateWake(null, now)
            startService(Intent(this, PreviewTimerService::class.java).setAction(RECONCILE))
            return START_NOT_STICKY
        }
        if (current.origin != RunOrigin.STANDALONE_REST && (originalRun == null || originalRun.schedule.id != current.schedule.id)) runCatching { PhoneActivityLog(this).record("Activities", "Schedule started: ${current.current.displayLabel()}", current.schedule.name, now) }
        if (current != beforeAction) {
            val label = when (action) { PAUSE -> "Paused timer"; RESUME -> "Resumed timer"; RESTART -> "Restarted activity"; SKIP -> "Skipped activity or break"; POSTPONE -> "Postponed break"; POSTPONE_TRANSITION -> "Postponed transition"; EXTEND -> "Extended duration"; REDUCE -> "Reduced duration"; FINISH_BREAK -> "Ended break"; RESET_SESSION -> "Reset session"; RESET_LIMITS -> "Reset daily limits"; else -> null }
            if (label != null) runCatching { PhoneActivityLog(this).record("Actions", label, current.schedule.name, now) }
        }
        store.save(current)
        updateWake(current, now)
        startForeground(NOTIFICATION_ID, notification(current))
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }
    override fun onDestroy() { handler.removeCallbacks(tick); scope.cancel(); breakOverlay.hide(); super.onDestroy() }
    internal fun emergencyStopPreview() { store.save(null); updateWake(null, System.currentTimeMillis()); stopSelf() }
    override fun onBind(intent: Intent?): IBinder? = null
    private fun notifyPosture(state: PhoneFlowState, importantTime: Boolean) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val reminder = Notification.Builder(this, POSTURE_CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(state.current.displayLabel())
            .setContentText(if (importantTime) "Your posture schedule continues during Important Time." else "It's time to change posture.")
            .setContentIntent(open).setAutoCancel(true).build()
        try { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(POSTURE_NOTIFICATION_ID, reminder) } catch (_: SecurityException) { }
    }
    private fun notification(state: PhoneFlowState): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val effectiveNow = state.holdSince ?: System.currentTimeMillis()
        val remaining = (state.manualRest?.endAt?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) } ?: state.periodic.endAt?.let { (it - effectiveNow).coerceAtLeast(0) } ?: PhoneFlowEngine.remaining(state, effectiveNow)) / 1000
        val label = if (state.manualRest != null) "Rest" else when (state.periodic.active) { BreakKind.SHORT -> "Short break"; BreakKind.LONG -> "Long break"; BreakKind.MEGA -> state.schedule.megaName; else -> state.current.displayLabel() }
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Preview: $label")
            .setContentText(if (state.manualRest != null) "%02d:%02d remaining".format(remaining / 60, remaining % 60) else if (state.holdSince != null) "Held for Discipline" else if (state.paused && state.periodic.active == null) "Paused" else "%02d:%02d remaining".format(remaining / 60, remaining % 60))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
    }
    companion object {
        const val START_REST = "app.rhythmdesk.mobile.preview.START_REST"
        const val START_STRICT_REST = "app.rhythmdesk.mobile.preview.START_STRICT_REST"
        const val FINISH_REST = "app.rhythmdesk.mobile.preview.FINISH_REST"
        const val START = "app.rhythmdesk.mobile.preview.START"
        const val RECONCILE = "app.rhythmdesk.mobile.preview.RECONCILE"
        const val START_FLOW = "app.rhythmdesk.mobile.preview.START_FLOW"
        const val SCHEDULE_ID = "schedule_id"
        const val STOP = "app.rhythmdesk.mobile.preview.STOP"
        const val PAUSE = "app.rhythmdesk.mobile.preview.PAUSE"
        const val RESUME = "app.rhythmdesk.mobile.preview.RESUME"
        const val RESET_SESSION = "app.rhythmdesk.mobile.preview.RESET_SESSION"
        const val RESET_LIMITS = "app.rhythmdesk.mobile.preview.RESET_LIMITS"
        const val RESTART = "app.rhythmdesk.mobile.preview.RESTART"
        const val SKIP = "app.rhythmdesk.mobile.preview.SKIP"
        const val POSTPONE = "app.rhythmdesk.mobile.preview.POSTPONE"
        const val POSTPONE_TRANSITION = "app.rhythmdesk.mobile.preview.POSTPONE_TRANSITION"
        const val REDUCE = "app.rhythmdesk.mobile.preview.REDUCE"
        const val EXTEND = "app.rhythmdesk.mobile.preview.EXTEND"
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
