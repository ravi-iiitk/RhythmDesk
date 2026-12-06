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
import android.os.PowerManager
import android.os.SystemClock
import android.media.AudioManager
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
    private lateinit var waterOverlay: WaterOverlay
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lastTransitionNotice: String? = null
    private var nextWake: Long? = null
    private var screenOffSince: Long? = null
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
                current.manualRest?.let { rest -> runCatching { PhoneActivityLog(this@PreviewTimerService).record("Actions", "Rest completed: ${rest.name}", current.schedule.name, now); PhoneEventNotifications.notify(this@PreviewTimerService, PhoneEventNotifications.restEnd, "Rest completed: ${rest.name}") } }
                store.save(null); breakOverlay.hide(); updateWake(null, now)
                startService(Intent(this@PreviewTimerService, PreviewTimerService::class.java).setAction(RECONCILE))
                return
            }
            val optedIn = getSharedPreferences("phone_protection", MODE_PRIVATE).getBoolean("strict_breaks", false)
            val idleSettings = PhoneSettings(this@PreviewTimerService)
            val screenOn = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
            val audioMode = (getSystemService(AUDIO_SERVICE) as AudioManager).mode
            val inCall = audioMode == AudioManager.MODE_RINGTONE || audioMode == AudioManager.MODE_IN_CALL || audioMode == AudioManager.MODE_IN_COMMUNICATION
            val permission = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            val planned = runCatching { PlannedPhoneAccess(this@PreviewTimerService).list(now).any { it.active(now) } }.getOrDefault(false)
            val eventActive = planned || PhoneCalendarSnapshots.active(now, permission, SelectedCalendarAccounts(this@PreviewTimerService).load()) || LaptopImportantTime.active(now, DeviceModeStore(this@PreviewTimerService).load() == DeviceMode.BOTH)
            if (!WaterReminder.overlayAllowed(screenOn, eventActive, FocusProtectionService.running, PhoneProtectionPolicy.protected(current, optedIn), current.periodic.active != null || current.current.kind == ActivityKind.SHORT_BREAK, current.manualRest != null, inCall)) waterOverlay.hide()
            val idleAllowed = PhoneScreenOffPause.eligible(idleSettings.screenOffIdleEnabled(), DeviceModeStore(this@PreviewTimerService).load(), eventActive, screenOn)
            if (!idleAllowed) screenOffSince = null
            else if (screenOffSince == null) screenOffSince = SystemClock.elapsedRealtime()
            if (!idleAllowed) current = PhoneTimerHold.release(current, "screen-off-idle", now)
            // Important Time suppresses blocking, not posture reminders. Release holds
            // persisted by older versions while retaining independent Discipline holds.
            current = PhoneImportantTimePolicy.releaseOldAccessHolds(current, now)
            val both = DeviceModeStore(this@PreviewTimerService).load() == DeviceMode.BOTH
            val linked = LaptopLinkHolds.apply(current, LaptopImportantTime.timer(), LaptopDisciplineStore(this@PreviewTimerService).load(now), now, both, eventActive, optedIn)
            var advanced = PhoneSessionCoordinator.advance(linked, now, ZoneId.systemDefault())
            linked.manualRest?.let { rest ->
                if (advanced.manualRest == null && now >= rest.endAt && now - rest.endAt <= 3_000) runCatching { PhoneActivityLog(this@PreviewTimerService).record("Actions", "Rest completed: ${rest.name}", linked.schedule.name, now); PhoneEventNotifications.notify(this@PreviewTimerService, PhoneEventNotifications.restEnd, "Rest completed: ${rest.name}") }
            }
            val offSince = screenOffSince
            if (offSince != null && SystemClock.elapsedRealtime() - offSince >= idleSettings.screenOffIdleMinutes() * 60_000L && PhoneScreenOffPause.mayHold(advanced, optedIn)) {
                advanced = PhoneTimerHold.acquire(advanced, "screen-off-idle", now)
            }
            val updated = LaptopTimerFollow.apply(advanced, LaptopImportantTime.timer(), now, both, eventActive, optedIn)
            if (updated != original) store.save(updated)
            PhoneLogTransitions.completed(linked, advanced, now)?.let { event ->
                runCatching { PhoneActivityLog(this@PreviewTimerService).record(event.category, event.text, linked.schedule.name, now) }
                if (event.category == "Breaks" && !eventActive) notifyBreak(event.text, BREAK_END_CHANNEL, BREAK_END_NOTIFICATION_ID)
            }
            if (optedIn && Settings.canDrawOverlays(this@PreviewTimerService) && DeviceModeStore(this@PreviewTimerService).load().phoneEnabled && !FocusProtectionService.running) {
                val dismissed = DisciplineRuntimeStore(this@PreviewTimerService).dismissed(now)
                val focus = ScheduledFocusWindows.activePhone(updated.schedule, now, ZoneId.systemDefault(), dismissed) ?: ScheduledFocusWindows.active(LaptopConfiguration(this@PreviewTimerService).load(), updated.schedule.id, now, ZoneId.systemDefault(), dismissed)
                if (focus != null) try { startForegroundService(Intent(this@PreviewTimerService, FocusProtectionService::class.java)) } catch (_: RuntimeException) { }
            }
            if (original.origin != RunOrigin.STANDALONE_REST && reconciliationProtected(original, optedIn) && !reconciliationProtected(updated, optedIn)) {
                startService(Intent(this@PreviewTimerService, PreviewTimerService::class.java).setAction(RECONCILE))
            }
            if (updated.periodic.active != original.periodic.active || updated.index != original.index) runCatching {
                val log = PhoneActivityLog(this@PreviewTimerService)
                val label = when (updated.periodic.active) { BreakKind.SHORT -> "Short break"; BreakKind.LONG -> "Long break"; BreakKind.MEGA -> updated.schedule.megaName; else -> updated.current.displayLabel() }
                val isBreak = updated.periodic.active != null || updated.current.kind == ActivityKind.SHORT_BREAK
                log.record(if (isBreak) "Breaks" else "Activities", "$label started", updated.schedule.name, now)
                if (isBreak && !eventActive) notifyBreak("$label started", BREAK_START_CHANNEL, BREAK_START_NOTIFICATION_ID)
            }
            updateWake(updated, now)
            val water = PhoneSettings(this@PreviewTimerService)
            if (water.waterEnabled()) {
                val available = !eventActive && updated.origin != RunOrigin.STANDALONE_REST && updated.manualRest == null && updated.holdSince == null && !updated.paused && updated.periodic.active == null && updated.current.kind != ActivityKind.SHORT_BREAK && !PhoneProtectionPolicy.protected(updated, optedIn) && !FocusProtectionService.running
                if (original.holdSince != null && updated.holdSince == null) water.setWaterLast(now)
                val last = water.waterLast()
                if (last <= 0 || now < last) water.setWaterLast(now)
                else if (WaterReminder.due(true, water.waterInterval(), last, now, available)) {
                    water.setWaterLast(now)
                    notifyWater()
                    if (WaterReminder.overlayAllowed(screenOn, eventActive, FocusProtectionService.running, PhoneProtectionPolicy.protected(updated, optedIn), updated.periodic.active != null || updated.current.kind == ActivityKind.SHORT_BREAK, updated.manualRest != null, inCall)) waterOverlay.show(water.waterDismissSeconds())
                }
            }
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
        LaptopImportantTime.restore(this)
        store = PhoneFlowStateStore(this)
        durationUndo = null
        dashboardUndo = null
        durationReset = PhoneDurationResetStore(this).load()
        breakOverlay = StrictBreakOverlay(this)
        waterOverlay = WaterOverlay(this, handler)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(NotificationChannel(CHANNEL, "Preview timer", NotificationManager.IMPORTANCE_LOW))
        PhoneSounds.register(this, POSTURE_CHANNEL, "Posture reminders")
        PhoneSounds.register(this, WATER_CHANNEL, "Water reminders")
        PhoneSounds.register(this, BREAK_START_CHANNEL, "Break starts")
        PhoneSounds.register(this, BREAK_END_CHANNEL, "Break completions")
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
                val laptop = LaptopImportantTime.timer()
                val current = store.load()
                if (DeviceModeStore(this@PreviewTimerService).load() == DeviceMode.BOTH && ScheduleWake(this@PreviewTimerService).enabled() &&
                    laptop != null && current?.schedule?.id != "laptop:${laptop.scheduleId}") {
                    startService(Intent(this@PreviewTimerService, PreviewTimerService::class.java).setAction(RECONCILE))
                }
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
        val accessActive = PhoneCalendarSnapshots.active(actionNow, checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED, SelectedCalendarAccounts(this).load()) ||
            LaptopImportantTime.active(actionNow, DeviceModeStore(this).load() == DeviceMode.BOTH) ||
            runCatching { PlannedPhoneAccess(this).list(actionNow).any { it.active(actionNow) } }.getOrDefault(false)
        val recovered = store.load()?.let { LaptopLinkHolds.recover(it, LaptopImportantTime.timer(), LaptopDisciplineStore(this).load(actionNow), actionNow, DeviceModeStore(this).load() == DeviceMode.BOTH, accessActive, protectionEnabled) }
        if (recovered != null) store.save(recovered)
        val actionState = recovered?.let { PhoneSessionCoordinator.advance(it, actionNow, ZoneId.systemDefault()) }
        val focusMode = if (!accessActive && DeviceModeStore(this).load().phoneEnabled) {
            val manual = getSharedPreferences("manual_focus", MODE_PRIVATE).getLong("endsAt", 0) > actionNow
            val scheduled = if (protectionEnabled) (ScheduledFocusWindows.activePhone(actionState?.schedule, actionNow, ZoneId.systemDefault(), DisciplineRuntimeStore(this).dismissed(actionNow)) ?: ScheduledFocusWindows.active(LaptopConfiguration(this).load(), actionState?.schedule?.id, actionNow, ZoneId.systemDefault(), DisciplineRuntimeStore(this).dismissed(actionNow)))?.mode else null
            ScheduledFocusActions.effectiveMode(manual, scheduled, getSharedPreferences("manual_focus", MODE_PRIVATE).getString("mode", "strict") ?: "strict")
        } else null
        val activeBreak = actionState?.let { it.periodic.active != null || it.current.kind == ActivityKind.SHORT_BREAK } == true
        if (!ScheduledFocusActions.allows(focusMode, action, activeBreak)) {
            if (actionState != null) startForeground(NOTIFICATION_ID, notification(actionState))
            return START_STICKY
        }
        if (action == STOP) {
            val active = store.load()?.let { PhoneSessionCoordinator.advance(it, System.currentTimeMillis(), ZoneId.systemDefault()) }
            if (active == null || !PhoneProtectionPolicy.protected(active, protectionEnabled)) { if (active != null) { store.save(active); runCatching { PhoneActivityLog(this).record("Actions", "Phone timer stopped", active.schedule.name) } }; durationUndo = null; durationReset = null; dashboardUndo = null; PhoneDurationResetStore(this).save(null); store.save(null); updateWake(null, System.currentTimeMillis()); stopSelf(); return START_NOT_STICKY }
        }
        if (action == RECONCILE || action == RECONCILE_LAPTOP) startForeground(NOTIFICATION_ID, Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Checking phone schedule").setOngoing(true).build())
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
                val result = PhoneManualRestActions.standalone(intent?.getIntExtra(MINUTES, 0) ?: 0, action == START_STRICT_REST, now, protectionEnabled, zone, intent?.getStringExtra(REST_NAME) ?: "Rest")
                if (result is PhoneFlowResult.Applied) { current = result.state; standaloneStarted = true }
            }
        }
        val disciplineRuntime = DisciplineRuntimeStore(this)
        val disciplineActiveForReconciliation = disciplineRuntime.enabled() && DeviceModeStore(this).load().phoneEnabled &&
            DisciplineWindows.active(DisciplineStore(this).load(), now, zone, disciplineRuntime.dismissed(now)) != null
        if ((action == RECONCILE || action == RECONCILE_LAPTOP) && focusMode == null && !disciplineActiveForReconciliation && current?.manualRest == null && (current == null || !reconciliationProtected(current, protectionEnabled))) {
            val schedules = LaptopConfiguration(this).timerSchedules(ScheduleStore(this).load())
            val wake = ScheduleWake(this)
            val existing = current?.let { CurrentRun(it.schedule.id, it.origin, isDefaultPreview(it)) }
            when (val transition = ScheduleReconciliation.decide(schedules, existing, wake.enabled() && wake.canSchedule(), now, zone, DeviceModeStore(this).load(), LaptopImportantTime.timer(), accessActive)) {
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
        if (current == null && action == RECONCILE && DeviceModeStore(this).load() == DeviceMode.BOTH && ScheduleWake(this).enabled() && ScheduleWake(this).canSchedule()) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    LaptopImportantTime.refresh(this@PreviewTimerService)
                    runCatching { LaptopConfiguration(this@PreviewTimerService).refresh(PairingVault(this@PreviewTimerService)) }
                }
                startService(Intent(this@PreviewTimerService, PreviewTimerService::class.java).setAction(RECONCILE_LAPTOP))
            }
            return START_STICKY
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
        if (standaloneStarted) beforeAction.manualRest?.let { rest -> runCatching { PhoneActivityLog(this).record("Actions", "Rest started: ${rest.name}", beforeAction.schedule.name, now); PhoneEventNotifications.notify(this, PhoneEventNotifications.restStart, "Rest started: ${rest.name}") } }
        current = when (action) {
            START_REST, START_STRICT_REST -> if (standaloneStarted) current else when (val result = PhoneManualRestActions.start(current, intent?.getIntExtra(MINUTES, 0) ?: 0, action == START_STRICT_REST, now, protectionEnabled, intent?.getStringExtra(REST_NAME) ?: "Rest")) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            FINISH_REST -> when (val result = PhoneManualRestActions.finish(current, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            PAUSE -> if (current.periodic.active == null && current.holdSince == null && !PhoneProtectionPolicy.protected(current, protectionEnabled)) PhoneFlowEngine.pause(current, now, zone) else current
            RESUME -> if (current.periodic.active == null && current.holdSince == null) PhoneFlowEngine.resume(current, now, zone) else current
            START_NEXT -> if (current.waitingForNext && current.paused && current.periodic.active == null && current.holdSince == null) PhoneFlowEngine.resume(current, now, zone) else current
            RESET_SESSION -> when (val result = PhoneDashboardActions.resetSession(current, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            RESET_LIMITS -> when (val result = PhoneDashboardActions.resetLimits(current, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            RESET_COUNTERS -> when (val result = PhoneDashboardActions.resetCounters(current, now, zone, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            APPLY_FLOW_ORDER -> when (val result = PhoneDashboardActions.applyFlowOrder(current, ScheduleStore(this).load().firstOrNull { it.id == beforeAction.schedule.id }, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            SHUFFLE_FLOW, REVERSE_FLOW -> when (val result = PhoneDashboardActions.reorderFlow(current, action == REVERSE_FLOW, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            START_PENDING -> when (val result = PhoneDashboardActions.startPending(current, now, zone, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                is PhoneFlowResult.Denied -> result.state
            }
            START_AD_HOC_BREAK -> when (val result = PhoneDashboardActions.startAdHocBreak(current, intent?.getIntExtra(MINUTES, 0) ?: 0, now, zone, protectionEnabled)) {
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
            UNDO_DURATION -> when (val result = durationUndo?.apply(current, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                else -> current
            }
            RESET_DURATION -> when (val result = durationReset?.apply(current, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                else -> current
            }
            UNDO_ACTION -> when (val result = dashboardUndo?.apply(current, now, protectionEnabled)) {
                is PhoneFlowResult.Applied -> result.state
                else -> current
            }
            FINISH_BREAK -> if (current.holdSince != null) current else when (val result = PeriodicBreakController.finish(current.periodic, current.schedule, now)) {
                is PeriodicBreakResult.Applied -> PhoneSessionCoordinator.resumeFlowAfterBreak(current, result.state, now, zone)
                is PeriodicBreakResult.Denied -> current
            }
            else -> current
        }
        if (current != beforeAction && (action == EXTEND || action == REDUCE)) {
            durationUndo = PhoneDurationUndo.capture(beforeAction, current)
            val previous = durationReset
            val priorDeadline = if (previous?.periodicKind != null) beforeAction.periodic.endAt else beforeAction.deadlineMs
            val nextDeadline = if (previous?.periodicKind != null) current.periodic.endAt else current.deadlineMs
            durationReset = if (previous != null && previous.scheduleId == beforeAction.schedule.id && previous.index == beforeAction.index && previous.periodicKind == beforeAction.periodic.active && previous.afterDeadline == priorDeadline && nextDeadline != null) previous.copy(afterDeadline = nextDeadline, afterRemaining = current.remainingMs) else durationUndo
            PhoneDurationResetStore(this).save(durationReset)
        } else if (action != null && action !in setOf(START, RECONCILE, RECONCILE_LAPTOP) && action != EXTEND && action != REDUCE) { durationUndo = null; durationReset = null; PhoneDurationResetStore(this).save(null) }
        val undoable = mapOf(RESTART to "restart", SKIP to if (beforeAction.periodic.active != null || beforeAction.periodic.pending != null || beforeAction.pendingShort != null || beforeAction.current.kind == ActivityKind.SHORT_BREAK) "break skip" else "skip", POSTPONE to "break postponement", START_PENDING to "start postponed break", RESET_SESSION to "session reset", RESET_LIMITS to "limit reset", RESET_COUNTERS to "counter reset", APPLY_FLOW_ORDER to "flow order", SHUFFLE_FLOW to "flow order", REVERSE_FLOW to "flow order")
        if (action != null && action in undoable && current != beforeAction) dashboardUndo = PhoneDashboardUndo.capture(undoable.getValue(action), beforeAction, current, now, protectionEnabled)
        else if (action != null && action !in setOf(START, RECONCILE, RECONCILE_LAPTOP)) dashboardUndo = null
        if (current.origin == RunOrigin.STANDALONE_REST && current.manualRest == null) {
            if (action == FINISH_REST && beforeAction.manualRest != null) runCatching {
                PhoneActivityLog(this).record("Actions", "Ended rest early: ${beforeAction.manualRest.name}", beforeAction.schedule.name, now)
                PhoneEventNotifications.notify(this, PhoneEventNotifications.restEnd, "Rest ended: ${beforeAction.manualRest.name}")
            }
            store.save(null); breakOverlay.hide(); updateWake(null, now)
            startService(Intent(this, PreviewTimerService::class.java).setAction(RECONCILE))
            return START_NOT_STICKY
        }
        if (current.origin != RunOrigin.STANDALONE_REST && (originalRun == null || originalRun.schedule.id != current.schedule.id)) {
            PhoneSettings(this).setWaterLast(now)
            runCatching { PhoneActivityLog(this).record("Activities", "Schedule started: ${current.current.displayLabel()}", current.schedule.name, now) }
        }
        if (current != beforeAction) {
            val label = when (action) { PAUSE -> "Paused timer"; RESUME -> "Resumed timer"; START_NEXT -> "Started next activity"; RESTART -> "Restarted activity"; SKIP -> "Skipped activity or break"; POSTPONE -> "Postponed break"; POSTPONE_TRANSITION -> "Postponed transition"; EXTEND -> "Extended duration"; REDUCE -> "Reduced duration"; FINISH_BREAK -> "Ended break early"; RESET_SESSION -> "Reset session"; RESET_LIMITS -> "Reset daily limits"; RESET_COUNTERS -> "Reset counters and limits"; UNDO_ACTION, UNDO_DURATION -> "Undid dashboard action"; RESET_DURATION -> "Reset duration"; SHUFFLE_FLOW -> "Shuffled flow"; REVERSE_FLOW -> "Reversed flow"; APPLY_FLOW_ORDER -> "Applied flow order"; START_AD_HOC_BREAK -> "Started a break"; START_PENDING -> "Started postponed break"; START_REST, START_STRICT_REST -> "Started rest"; FINISH_REST -> "Ended rest"; else -> null }
            if (label != null) runCatching {
                val category = if ((action == SKIP && (beforeAction.periodic.active != null || beforeAction.periodic.pending != null || beforeAction.pendingShort != null || beforeAction.current.kind == ActivityKind.SHORT_BREAK)) || action == POSTPONE || action == START_AD_HOC_BREAK || action == START_PENDING || action == FINISH_BREAK) "Breaks" else "Actions"
                PhoneActivityLog(this).record(category, label, current.schedule.name, now)
                PhoneEventNotifications.forAction(action)?.let { PhoneEventNotifications.notify(this, it, label) }
            }
        }
        store.save(current)
        updateWake(current, now)
        startForeground(NOTIFICATION_ID, notification(current))
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }
    override fun onDestroy() { handler.removeCallbacks(tick); scope.cancel(); breakOverlay.hide(); waterOverlay.hide(); super.onDestroy() }
    internal fun emergencyStopPreview() { durationUndo = null; durationReset = null; dashboardUndo = null; PhoneDurationResetStore(this).save(null); store.save(null); updateWake(null, System.currentTimeMillis()); stopSelf() }
    override fun onBind(intent: Intent?): IBinder? = null
    private fun notifyPosture(state: PhoneFlowState, importantTime: Boolean) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val reminder = Notification.Builder(this, PhoneSounds.channelId(POSTURE_CHANNEL)).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(state.current.displayLabel())
            .setContentText(if (importantTime) "Your posture schedule continues during Important Time." else "It's time to change posture.")
            .setContentIntent(open).setAutoCancel(true).build()
        try { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(POSTURE_NOTIFICATION_ID, reminder); if (!importantTime) PhoneSounds.play(this, POSTURE_CHANNEL) } catch (_: SecurityException) { }
    }
    private fun notifyWater() {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val reminder = Notification.Builder(this, PhoneSounds.channelId(WATER_CHANNEL)).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Time to drink water").setContentText("Take a moment to hydrate.").setContentIntent(open).setAutoCancel(true).setTimeoutAfter(PhoneSettings(this).waterDismissSeconds() * 1000L).build()
        try { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WATER_NOTIFICATION_ID, reminder); PhoneSounds.play(this, WATER_CHANNEL) } catch (_: SecurityException) { }
    }
    private fun notifyBreak(text: String, channel: String, id: Int) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val reminder = Notification.Builder(this, PhoneSounds.channelId(channel)).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(text).setContentText("Your phone schedule has changed.").setContentIntent(open).setAutoCancel(true).build()
        try { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(id, reminder); PhoneSounds.play(this, channel) } catch (_: SecurityException) { }
    }
    private fun notification(state: PhoneFlowState): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val effectiveNow = state.holdSince ?: System.currentTimeMillis()
        val remaining = (state.manualRest?.endAt?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) } ?: state.periodic.endAt?.let { (it - effectiveNow).coerceAtLeast(0) } ?: PhoneFlowEngine.remaining(state, effectiveNow)) / 1000
        val label = if (state.manualRest != null) "Rest" else when (state.periodic.active) { BreakKind.SHORT -> "Short break"; BreakKind.LONG -> "Long break"; BreakKind.MEGA -> state.schedule.megaName; else -> state.current.displayLabel() }
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (isDefaultPreview(state)) "Preview: $label" else label)
            .setContentText(if (state.manualRest != null) "%02d:%02d remaining".format(remaining / 60, remaining % 60) else if (LaptopLinkHolds.DISCIPLINE in state.holdOwners) "On hold for laptop Discipline" else if (LaptopLinkHolds.OFFLINE in state.holdOwners) "Laptop disconnected · timer on hold" else if ("laptop-pause" in state.holdOwners) "Paused with laptop" else if ("screen-off-idle" in state.holdOwners) "Paused while screen is off" else if (state.holdSince != null) "Held for Discipline" else if (state.paused && state.periodic.active == null) "Paused" else "%02d:%02d remaining".format(remaining / 60, remaining % 60))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
    }
    companion object {
        const val START_REST = "app.rhythmdesk.mobile.preview.START_REST"
        const val START_STRICT_REST = "app.rhythmdesk.mobile.preview.START_STRICT_REST"
        const val FINISH_REST = "app.rhythmdesk.mobile.preview.FINISH_REST"
        const val START = "app.rhythmdesk.mobile.preview.START"
        const val RECONCILE = "app.rhythmdesk.mobile.preview.RECONCILE"
        private const val RECONCILE_LAPTOP = "app.rhythmdesk.mobile.preview.RECONCILE_LAPTOP"
        const val START_FLOW = "app.rhythmdesk.mobile.preview.START_FLOW"
        const val SCHEDULE_ID = "schedule_id"
        const val STOP = "app.rhythmdesk.mobile.preview.STOP"
        const val PAUSE = "app.rhythmdesk.mobile.preview.PAUSE"
        const val RESUME = "app.rhythmdesk.mobile.preview.RESUME"
        const val RESET_SESSION = "app.rhythmdesk.mobile.preview.RESET_SESSION"
        const val RESET_LIMITS = "app.rhythmdesk.mobile.preview.RESET_LIMITS"
        const val RESET_COUNTERS = "app.rhythmdesk.mobile.preview.RESET_COUNTERS"
        const val APPLY_FLOW_ORDER = "app.rhythmdesk.mobile.preview.APPLY_FLOW_ORDER"
        const val START_PENDING = "app.rhythmdesk.mobile.preview.START_PENDING"
        const val SHUFFLE_FLOW = "app.rhythmdesk.mobile.preview.SHUFFLE_FLOW"
        const val REVERSE_FLOW = "app.rhythmdesk.mobile.preview.REVERSE_FLOW"
        const val START_NEXT = "app.rhythmdesk.mobile.preview.START_NEXT"
        const val START_AD_HOC_BREAK = "app.rhythmdesk.mobile.preview.START_AD_HOC_BREAK"
        const val RESTART = "app.rhythmdesk.mobile.preview.RESTART"
        const val SKIP = "app.rhythmdesk.mobile.preview.SKIP"
        const val POSTPONE = "app.rhythmdesk.mobile.preview.POSTPONE"
        const val POSTPONE_TRANSITION = "app.rhythmdesk.mobile.preview.POSTPONE_TRANSITION"
        const val REDUCE = "app.rhythmdesk.mobile.preview.REDUCE"
        const val EXTEND = "app.rhythmdesk.mobile.preview.EXTEND"
        const val UNDO_DURATION = "app.rhythmdesk.mobile.preview.UNDO_DURATION"
        const val RESET_DURATION = "app.rhythmdesk.mobile.preview.RESET_DURATION"
        const val UNDO_ACTION = "app.rhythmdesk.mobile.preview.UNDO_ACTION"
        @Volatile var durationUndo: PhoneDurationUndo? = null
            private set
        @Volatile var durationReset: PhoneDurationUndo? = null
            private set
        @Volatile var dashboardUndo: PhoneDashboardUndo? = null
            private set
        const val FINISH_BREAK = "app.rhythmdesk.mobile.preview.FINISH_BREAK"
        const val HOLD_IMPORTANT = "app.rhythmdesk.mobile.preview.HOLD_IMPORTANT"
        const val RELEASE_IMPORTANT = "app.rhythmdesk.mobile.preview.RELEASE_IMPORTANT"
        const val HOLD_DISCIPLINE = "app.rhythmdesk.mobile.preview.HOLD_DISCIPLINE"
        const val RELEASE_DISCIPLINE = "app.rhythmdesk.mobile.preview.RELEASE_DISCIPLINE"
        const val MINUTES = "minutes"
        const val REST_NAME = "rest_name"
        private const val CHANNEL = "preview_timer"
        private const val POSTURE_CHANNEL = "posture_reminders"
        private const val WATER_CHANNEL = "water_reminders"
        private const val BREAK_START_CHANNEL = "break_starts"
        private const val BREAK_END_CHANNEL = "break_completions"
        private const val BREAK_START_NOTIFICATION_ID = 1105
        private const val BREAK_END_NOTIFICATION_ID = 1106
        private const val NOTIFICATION_ID = 1001
        private const val POSTURE_NOTIFICATION_ID = 1003
        private const val WATER_NOTIFICATION_ID = 1004
    }
}
