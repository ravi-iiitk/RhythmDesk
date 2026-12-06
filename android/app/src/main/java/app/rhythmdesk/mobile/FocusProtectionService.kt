package app.rhythmdesk.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.HorizontalScrollView
import android.Manifest
import android.content.pm.PackageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.time.ZoneId

/** Experimental Focus/Discipline overlay. Android and OEMs can remove or cover application overlays. */
class FocusProtectionService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var view: LinearLayout? = null
    private lateinit var windows: WindowManager
    private var endsAt = 0L
    private var discipline: DisciplineWindow? = null
    private var scheduledFocus: ScheduledFocusWindow? = null
    private var manualFocusActive = false
    private var challenge: EmergencyChallenge? = null
    private var challengeStartedAt = 0L
    private var challengeCountdown: TextView? = null
    private var prompts = emptySet<String>()
    private var challengeVisible = false
    private val protectionLog = PhoneProtectionLog()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (!resolveProtection(now) || !Settings.canDrawOverlays(this@FocusProtectionService)) { stopProtection(); return }
            val permitted = checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
            val eventActive = PhoneCalendarSnapshots.active(now, permitted, SelectedCalendarAccounts(this@FocusProtectionService).load()) || LaptopImportantTime.active(now, DeviceModeStore(this@FocusProtectionService).load() == DeviceMode.BOTH) || runCatching { PlannedPhoneAccess(this@FocusProtectionService).list(now).any { it.active(now) } }.getOrDefault(false)
            val flow = runCatching { PhoneFlowStateStore(this@FocusProtectionService).load() }.getOrNull()
            if (flow != null && "important-time" in flow.holdOwners) sendTimerHold("important-time", false)
            // A commitment temporarily releases the Discipline hold as well: the phone
            // can keep the user's posture routine running throughout the commitment.
            val holdForDiscipline = PhoneImportantTimePolicy.holdForDiscipline(discipline != null, eventActive)
            if (flow != null && holdForDiscipline != ("discipline" in flow.holdOwners)) sendTimerHold("discipline", holdForDiscipline)
            if (eventActive) {
                challengeVisible = false; challenge = null
                detach()
            } else if (view == null && !attach()) { stopProtection(); return }
            if (challengeVisible && challenge?.expired(SystemClock.elapsedRealtime()) == true) {
                challengeStartedAt = SystemClock.elapsedRealtime()
                challenge = EmergencyChallenge.create(challengeStartedAt, prompts)
                prompts = prompts + challenge!!.questions.map { it.prompt }
                render("Time expired. A fresh set of questions has started.")
            } else if (!challengeVisible) render() else updateChallengeCountdown()
            handler.postDelayed(this, 1000)
        }
    }
    override fun onCreate() {
        super.onCreate()
        LaptopImportantTime.restore(this)
        running = true
        windows = getSystemService(WINDOW_SERVICE) as WindowManager
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(NotificationChannel(CHANNEL, "Focus protection", NotificationManager.IMPORTANCE_LOW))
        scope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                if (checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
                    val result = withContext(Dispatchers.IO) { runCatching { DeviceCalendar(this@FocusProtectionService).load(now, now + 2 * 24 * 60 * 60_000L) } }
                    result.onSuccess { PhoneCalendarSnapshots.update(it, now, System.currentTimeMillis()) }
                } else PhoneCalendarSnapshots.clear(now)
                delay(5 * 60_000L)
            }
        }
        scope.launch {
            while (true) {
                withContext(Dispatchers.IO) { LaptopImportantTime.refresh(this@FocusProtectionService) }
                delay(LaptopImportantTime.REFRESH_INTERVAL_MS)
            }
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ID, Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_lock).setContentTitle("Experimental phone Focus active").setContentText("Emergency access is on the overlay.").setOngoing(true).build())
        val prefs = getSharedPreferences("manual_focus", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val focusEnd = prefs.getLong("endsAt", 0)
        if (intent?.action == START && intent.getBooleanExtra(VOICE_REQUEST, false)) {
            val current = runCatching { PhoneFlowStateStore(this).load()?.let { PhoneSessionCoordinator.advance(it, now, ZoneId.systemDefault()) } }.getOrNull()
            val permitted = current != null && DeviceModeStore(this).load().phoneEnabled && Settings.canDrawOverlays(this) && current.manualRest == null && current.holdSince == null && current.periodic.active == null && current.periodic.pending == null && current.pendingShort == null && current.current.kind != ActivityKind.SHORT_BREAK && !PhoneProtectionPolicy.protected(current, true) && !resolveProtection(now)
            if (!permitted) { android.widget.Toast.makeText(this, "Focus could not start while protection or a break is active.", android.widget.Toast.LENGTH_LONG).show(); if (!resolveProtection(now)) stopSelf(); return START_NOT_STICKY }
        }
        if (focusEnd <= now && intent?.action == START) {
            val minutes = intent.getIntExtra(MINUTES, 0)
            if (minutes !in 1..240) { stopProtection(); return START_NOT_STICKY }
            val mode = if (intent.getStringExtra(MODE) == "semi-strict") "semi-strict" else "strict"
            if (!prefs.edit().putLong("endsAt", now + minutes * 60_000L).putString("mode", mode).commit()) { stopProtection(); return START_NOT_STICKY }
            ScheduleWake(this).refresh()
        }
        if (!resolveProtection(now) || !Settings.canDrawOverlays(this)) { stopProtection(); return START_NOT_STICKY }
        if (view == null && !attach()) { stopProtection(); return START_NOT_STICKY }
        handler.removeCallbacks(tick); handler.post(tick)
        return START_STICKY
    }
    private fun resolveProtection(now: Long): Boolean {
        val runtime = DisciplineRuntimeStore(this)
        discipline = if (runtime.enabled() && DeviceModeStore(this).load().phoneEnabled) DisciplineWindows.active(DisciplineStore(this).load(), now, ZoneId.systemDefault(), runtime.dismissed(now)) else null
        val phoneSchedule = if (DeviceModeStore(this).load().phoneEnabled) runCatching { PhoneFlowStateStore(this).load()?.schedule }.getOrNull() else null
        scheduledFocus = ScheduledFocusWindows.activePhone(phoneSchedule, now, ZoneId.systemDefault(), runtime.dismissed(now)) ?: ScheduledFocusWindows.active(LaptopConfiguration(this).load(), phoneSchedule?.id, now, ZoneId.systemDefault(), runtime.dismissed(now))
        val focusEnd = getSharedPreferences("manual_focus", MODE_PRIVATE).getLong("endsAt", 0)
        manualFocusActive = focusEnd > now
        endsAt = discipline?.end ?: if (focusEnd > now) focusEnd else scheduledFocus?.window?.end ?: 0L
        val observedDiscipline = discipline?.let { ObservedProtection(it.key, it.rule.name) }
        val observedFocus = if (manualFocusActive) ObservedProtection("manual:$focusEnd", "Phone Focus") else scheduledFocus?.window?.let { ObservedProtection(it.key, it.rule.name) }
        val important = PhoneCalendarSnapshots.active(now, checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED, SelectedCalendarAccounts(this).load()) || LaptopImportantTime.active(now, DeviceModeStore(this).load() == DeviceMode.BOTH) || runCatching { PlannedPhoneAccess(this).list(now).any { it.active(now) } }.getOrDefault(false)
        protectionLog.update(observedDiscipline, observedFocus).forEach { event ->
            runCatching {
                PhoneActivityLog(this).record("Actions", event, phoneSchedule?.name ?: "Phone", now)
                if (!important && event.startsWith("Focus active:")) PhoneEventNotifications.notify(this, PhoneEventNotifications.focusStart, event)
                else if (!important && event.startsWith("Focus no longer active:")) PhoneEventNotifications.notify(this, PhoneEventNotifications.focusEnd, event)
            }
        }
        return discipline != null || focusEnd > now || scheduledFocus != null
    }
    private fun attach(): Boolean = try {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(32, 32, 32, 32); setBackgroundColor(Color.rgb(21, 19, 44)) }
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        windows.addView(root, params); view = root; overlayShowing = true; render(); true
    } catch (_: RuntimeException) { false }
    private fun text(value: String, size: Float): TextView = TextView(this).apply { text = value; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, 8, 0, 8) }
    private fun button(value: String, action: () -> Unit): Button = Button(this).apply { text = value; setOnClickListener { action() } }
    private fun render(message: String? = null) {
        val root = view ?: return
        challengeCountdown = null
        root.removeAllViews()
        if (!challengeVisible) {
            val seconds = ((endsAt - System.currentTimeMillis()).coerceAtLeast(0) + 999) / 1000
            root.addView(text(if (discipline != null) "Discipline · ${discipline!!.rule.name}" else if (manualFocusActive) "Phone Focus" else scheduledFocus?.let { "Focus · ${it.window.rule.name}" } ?: "Phone Focus", 26f))
            root.addView(text(String.format(Locale.US, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60), 40f))
            root.addView(text("Experimental overlay. Android may allow system navigation and calls.", 15f))
            val flow = runCatching { PhoneFlowStateStore(this).load() }.getOrNull()
            if (flow != null && discipline == null) {
                val kind = flow.periodic.active
                val focusMode = ScheduledFocusActions.effectiveMode(manualFocusActive, scheduledFocus?.mode, getSharedPreferences("manual_focus", MODE_PRIVATE).getString("mode", "strict") ?: "strict")
                val activeBreak = kind != null || flow.current.kind == ActivityKind.SHORT_BREAK
                fun allowed(action: String) = ScheduledFocusActions.allows(focusMode, action, activeBreak)
                val label = when (kind) { BreakKind.SHORT -> "Short break"; BreakKind.LONG -> "Long break"; BreakKind.MEGA -> flow.schedule.megaName; else -> flow.current.displayLabel() }
                val remaining = (flow.periodic.endAt?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) } ?: PhoneFlowEngine.remaining(flow, System.currentTimeMillis())) / 1000
                root.addView(text(String.format(Locale.US, "%s · %02d:%02d", label, remaining / 60, remaining % 60), 18f))
                val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                fun send(action: String, minutes: Int = 0) {
                    val intent = Intent(this, PreviewTimerService::class.java).setAction(action)
                    if (minutes > 0) intent.putExtra(PreviewTimerService.MINUTES, minutes)
                    try { startForegroundService(intent) } catch (_: RuntimeException) { android.widget.Toast.makeText(this, "Timer controls are currently unavailable.", android.widget.Toast.LENGTH_SHORT).show() }
                }
                if (kind == null) {
                    controls.addView(button(if (flow.paused) "Resume" else "Pause") { send(if (flow.paused) PreviewTimerService.RESUME else PreviewTimerService.PAUSE) }.apply {
                        isEnabled = flow.paused || allowed(PreviewTimerService.PAUSE) && !PhoneProtectionPolicy.protected(flow, getSharedPreferences("phone_protection", MODE_PRIVATE).getBoolean("strict_breaks", false))
                    })
                    controls.addView(button("Restart") { send(PreviewTimerService.RESTART) }.apply { isEnabled = allowed(PreviewTimerService.RESTART) && !(flow.current.kind == ActivityKind.SHORT_BREAK && flow.schedule.shortBreak.strict) })
                    val canSkip = if (flow.periodic.pending != null) {
                        val options = if (flow.periodic.pending == BreakKind.MEGA) flow.schedule.megaBreak else flow.schedule.longBreak
                        val usage = if (flow.periodic.pending == BreakKind.MEGA) flow.periodic.megaUsage else flow.periodic.longUsage
                        BreakPolicy.actions(options.policy(), usage).canSkip
                    } else if (flow.pendingShort != null) ShortBreakActions.skipPending(flow) is PhoneFlowResult.Applied else PhoneFlowEngine.skip(flow, System.currentTimeMillis(), ZoneId.systemDefault()) is PhoneFlowResult.Applied
                    controls.addView(button(if (flow.periodic.pending != null || flow.pendingShort != null) "Skip pending" else "Skip") { send(PreviewTimerService.SKIP) }.apply { isEnabled = canSkip && allowed(PreviewTimerService.SKIP) })
                    if (flow.current.kind == ActivityKind.SIT_TO_STAND || flow.current.kind == ActivityKind.STAND_TO_SIT) {
                        flow.schedule.transitionPostponeMinutes.sorted().filter { TransitionActions.postpone(flow, it, System.currentTimeMillis()) is PhoneFlowResult.Applied }.forEach { minutes ->
                            controls.addView(button(if (flow.current.kind == ActivityKind.SIT_TO_STAND) "Stay seated ${minutes}m" else "Stay standing ${minutes}m") { send(PreviewTimerService.POSTPONE_TRANSITION, minutes) }.apply { isEnabled = allowed(PreviewTimerService.POSTPONE_TRANSITION) })
                        }
                    }
                    if (flow.current.kind == ActivityKind.SHORT_BREAK) {
                        val available = BreakPolicy.actions(flow.schedule.shortBreak.policy(), BreakUsage(flow.shortSkips, flow.shortPostpones))
                        available.postponeMinutes.sorted().forEach { minutes -> controls.addView(button("Postpone ${minutes}m") { send(PreviewTimerService.POSTPONE, minutes) }.apply { isEnabled = flow.pendingShort == null && allowed(PreviewTimerService.POSTPONE) }) }
                    }
                } else {
                    val options = flow.schedule.breakFor(kind)
                    val usage = flow.periodic.usageFor(kind)
                    val available = BreakPolicy.actions(options.policy(), usage)
                    controls.addView(button("Skip break") { send(PreviewTimerService.SKIP) }.apply { isEnabled = available.canSkip && allowed(PreviewTimerService.SKIP) })
                    available.postponeMinutes.sorted().forEach { minutes -> controls.addView(button("Postpone ${minutes}m") { send(PreviewTimerService.POSTPONE, minutes) }.apply { isEnabled = allowed(PreviewTimerService.POSTPONE) }) }
                }
                if (allowed(PreviewTimerService.EXTEND) && PhoneDurationActions.extend(flow, 2) is PhoneFlowResult.Applied) controls.addView(button("Extend 2m") { send(PreviewTimerService.EXTEND, 2) })
                root.addView(HorizontalScrollView(this).apply { addView(controls) })
            }
            val activeDiscipline = discipline
            if (activeDiscipline != null && !activeDiscipline.rule.strict) root.addView(button("End Discipline early") {
                DisciplineRuntimeStore(this).dismiss(activeDiscipline, System.currentTimeMillis()); ScheduleWake(this).refresh(); handler.post(tick)
            })
            root.addView(button("Emergency access") {
                challengeVisible = true
                challengeStartedAt = SystemClock.elapsedRealtime()
                challenge = EmergencyChallenge.create(challengeStartedAt, prompts)
                prompts = prompts + challenge!!.questions.map { it.prompt }
                render()
            })
        } else {
            val current = challenge ?: return
            root.addView(text("Emergency access · ${current.currentIndex + 1} of 20", 21f))
            challengeCountdown = text("", 15f).also { root.addView(it) }
            updateChallengeCountdown()
            root.addView(text(current.current(SystemClock.elapsedRealtime())?.prompt ?: "Preparing a new challenge…", 23f))
            val answer = EditText(this).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED; setSingleLine(); setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY); hint = "Answer" }
            root.addView(answer)
            if (message != null) root.addView(text(message, 15f))
            root.addView(button("Check answer") {
                val time = SystemClock.elapsedRealtime()
                val value = answer.text.toString().trim().toIntOrNull()
                when {
                    current.expired(time) -> { challengeStartedAt = time; challenge = EmergencyChallenge.create(time, prompts); prompts = prompts + challenge!!.questions.map { it.prompt }; render("Time expired. A fresh set has started.") }
                    value == null || !current.submit(value, time) -> render("Incorrect answer. Try again.")
                    current.complete(time) -> emergencyExit()
                    else -> render()
                }
            })
            root.addView(button("Back") { challengeVisible = false; challenge = null; (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(answer.windowToken, 0); render() })
        }
    }
    private fun updateChallengeCountdown() {
        val seconds = ((EmergencyChallenge.TIME_LIMIT_MS - (SystemClock.elapsedRealtime() - challengeStartedAt)).coerceAtLeast(0) + 999) / 1000
        challengeCountdown?.text = String.format(Locale.US, "%d:%02d left", seconds / 60, seconds % 60)
    }
    private fun sendTimerHold(owner: String, hold: Boolean) {
        val action = if (owner == "discipline") { if (hold) PreviewTimerService.HOLD_DISCIPLINE else PreviewTimerService.RELEASE_DISCIPLINE } else { if (hold) PreviewTimerService.HOLD_IMPORTANT else PreviewTimerService.RELEASE_IMPORTANT }
        try { startForegroundService(Intent(this, PreviewTimerService::class.java).setAction(action)) } catch (_: RuntimeException) { }
    }
    private fun emergencyExit() {
        val now = System.currentTimeMillis()
        DisciplineRuntimeStore(this).dismissCurrent(DisciplineStore(this).load(), now, ZoneId.systemDefault())
        val runtime = DisciplineRuntimeStore(this)
        val phoneSchedule = runCatching { PhoneFlowStateStore(this).load()?.schedule }.getOrNull()
        while (true) {
            val window = ScheduledFocusWindows.activePhone(phoneSchedule, now, ZoneId.systemDefault(), runtime.dismissed(now)) ?: ScheduledFocusWindows.active(LaptopConfiguration(this).load(), phoneSchedule?.id, now, ZoneId.systemDefault(), runtime.dismissed(now)) ?: break
            runtime.dismiss(window.window, now)
        }
        getSharedPreferences("manual_focus", MODE_PRIVATE).edit().remove("endsAt").remove("mode").commit()
        resolveProtection(now)
        ScheduleWake(this).refresh()
        stopProtection()
    }
    private fun stopProtection() {
        val now = System.currentTimeMillis()
        val prefs = getSharedPreferences("manual_focus", MODE_PRIVATE)
        if (prefs.getLong("endsAt", 0) <= now) prefs.edit().remove("endsAt").remove("mode").apply()
        sendTimerHold("important-time", false); sendTimerHold("discipline", false); stopSelf()
    }
    private fun detach() { view?.let { try { windows.removeView(it) } catch (_: RuntimeException) { } }; view = null; overlayShowing = false; challengeCountdown = null }
    override fun onDestroy() { running = false; handler.removeCallbacks(tick); scope.cancel(); detach(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
    companion object { const val START = "app.rhythmdesk.mobile.FOCUS_START"; const val MINUTES = "minutes"; const val MODE = "mode"; const val VOICE_REQUEST = "voice_request"; private const val CHANNEL = "phone_focus"; private const val ID = 1002; @Volatile var overlayShowing = false; private set; @Volatile var running = false; private set }
}
