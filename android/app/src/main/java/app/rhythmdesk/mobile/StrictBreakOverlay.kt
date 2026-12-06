package app.rhythmdesk.mobile

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import java.util.Locale

/** Overlay owned by the running timer service. Android may cover or remove app overlays. */
class StrictBreakOverlay(private val service: PreviewTimerService) {
    private val windows = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: LinearLayout? = null
    private var challenge: EmergencyChallenge? = null
    private var challengeStartedAt = 0L
    private var countdown: TextView? = null
    private var seen = emptySet<String>()
    private var message: String? = null
    private var state: PhoneFlowState? = null
    private var contentScrollY = 0
    private var contentScroller: ScrollView? = null
    private var dismissedCustomKey: String? = null
    private fun customKey(value: PhoneFlowState) = "${value.schedule.id}:${value.index}:${value.deadlineMs}"
    fun customVisible(value: PhoneFlowState): Boolean = value.periodic.active == null && value.current.kind == ActivityKind.CUSTOM && value.current.showOverlay && !value.current.strict && dismissedCustomKey != customKey(value)
    private fun dp(value: Int) = (value * service.resources.displayMetrics.density + .5f).toInt()
    private fun background(color: Int, stroke: Int = color) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(18).toFloat(); setStroke(dp(1), stroke)
    }
    private val ink = Color.rgb(11, 18, 35)
    private val panel = Color.rgb(23, 35, 57)
    private val mint = Color.rgb(101, 224, 195)
    private val muted = Color.rgb(177, 193, 215)
    private fun label(value: String, size: Float) = TextView(service).apply {
        text = value; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(dp(8), dp(6), dp(8), dp(6))
    }
    private fun button(value: String, action: () -> Unit) = Button(service).apply {
        text = value; isAllCaps = false; textSize = 14f; minHeight = dp(48)
        setTextColor(Color.WHITE); background = background(panel, Color.rgb(63, 84, 111))
        setPadding(dp(16), 0, dp(16), 0)
        setOnClickListener { action() }
    }
    private fun addActionGrid(content: LinearLayout, actions: List<Button>) {
        actions.chunked(2).forEach { pair ->
            val row = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { index, action ->
                val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = dp(8)
                    bottomMargin = dp(8)
                }
                row.addView(action, params)
            }
            if (pair.size == 1) row.addView(android.view.View(service), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(8) })
            content.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }
    private fun emergencyButton() = button("Emergency access") {
        challengeStartedAt = SystemClock.elapsedRealtime(); challenge = EmergencyChallenge.create(challengeStartedAt, seen)
        seen = seen + challenge!!.questions.map { it.prompt }; message = null; contentScroller?.scrollTo(0, 0); render()
    }.apply {
        setTextColor(ink); setTypeface(null, Typeface.BOLD); background = background(mint)
        contentDescription = "Emergency access. Complete the arithmetic challenge to end this session."
    }
    private fun send(action: String, minutes: Int = 0) {
        val intent = Intent(service, PreviewTimerService::class.java).setAction(action)
        if (minutes > 0) intent.putExtra(PreviewTimerService.MINUTES, minutes)
        try { service.startForegroundService(intent) } catch (_: RuntimeException) { message = "Timer controls are unavailable." }
    }
    fun update(value: PhoneFlowState) {
        state = value
        if (root == null) {
            try {
                val layout = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(16)); setBackgroundColor(ink) }
                val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 0, PixelFormat.TRANSLUCENT).apply { softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE }
                windows.addView(layout, params); root = layout
            } catch (_: RuntimeException) { return }
        }
        val active = challenge
        if (active?.expired(SystemClock.elapsedRealtime()) == true) {
            challengeStartedAt = SystemClock.elapsedRealtime()
            challenge = EmergencyChallenge.create(challengeStartedAt, seen)
            seen = seen + challenge!!.questions.map { it.prompt }
            message = "Time expired. A fresh set has started."
        }
        // Do not rebuild a question while the user is typing.
        if (challenge == null || active !== challenge) render() else updateCountdown()
    }
    private fun render() {
        val target = root ?: return
        val current = state ?: return
        contentScroller?.let { contentScrollY = it.scrollY }
        contentScroller = null
        countdown = null
        target.removeAllViews()
        val question = challenge
        // Keep the escape action outside the scrolling content, even on a small display.
        val content = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(12), dp(18), dp(12), dp(18)); background = background(panel) }
        val scroll = ScrollView(service).apply { addView(content) }
        contentScroller = scroll
        scroll.post { scroll.scrollTo(0, contentScrollY) }
        target.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val footer = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        target.addView(footer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        if (question == null) {
            val rest = current.manualRest
            if (rest != null) {
                val seconds = ((rest.endAt - System.currentTimeMillis()).coerceAtLeast(0) + 999) / 1000
                content.addView(label(rest.name, 20f).apply { setTextColor(mint); setTypeface(null, Typeface.BOLD) })
                content.addView(label(String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60), 46f).apply { setTypeface(null, Typeface.BOLD) })
                content.addView(label("Take this time to rest", 18f))
                content.addView(label("Strict rest · emergency access is available below", 14f).apply { setTextColor(muted) })
                footer.addView(emergencyButton())
                return
            }
            val kind = current.periodic.active
            val isShort = kind == BreakKind.SHORT || (kind == null && current.current.kind == ActivityKind.SHORT_BREAK)
            val isTransition = kind == null && (current.current.kind == ActivityKind.SIT_TO_STAND || current.current.kind == ActivityKind.STAND_TO_SIT)
            val isCustom = kind == null && current.current.kind == ActivityKind.CUSTOM && current.current.showOverlay
            if (isTransition || isCustom) {
                val seconds = (PhoneFlowEngine.remaining(current, System.currentTimeMillis()) + 999) / 1000
                content.addView(label(if (isCustom) "FOCUS ACTIVITY" else "TIME TO CHANGE POSTURE", 15f).apply { setTextColor(mint); setTypeface(null, Typeface.BOLD) })
                content.addView(label(current.current.displayLabel(), 26f).apply { setTypeface(null, Typeface.BOLD); if (isCustom && current.current.color.matches(Regex("#[0-9a-fA-F]{6}"))) setTextColor(Color.parseColor(current.current.color)) })
                if (isCustom && current.current.message.isNotBlank()) content.addView(label(current.current.message, 16f))
                content.addView(label(String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60), 46f).apply { setTypeface(null, Typeface.BOLD) })
                val controls = mutableListOf<Button>()
                val pending = current.periodic.pending
                val canSkip = if (pending != null) {
                    val options = current.schedule.breakFor(pending)
                    val usage = current.periodic.usageFor(pending)
                    BreakPolicy.actions(options.policy(), usage).canSkip
                } else if (current.pendingShort != null) ShortBreakActions.skipPending(current) is PhoneFlowResult.Applied
                else PhoneFlowEngine.skip(current, System.currentTimeMillis(), java.time.ZoneId.systemDefault()) is PhoneFlowResult.Applied
                controls.add(button(if (pending != null || current.pendingShort != null) "Skip pending break" else "Skip") { send(PreviewTimerService.SKIP) }.apply { isEnabled = canSkip })
                if (isCustom && !current.current.strict && current.current.allowPause) controls.add(button(if (current.paused) "Resume" else "Pause") { send(if (current.paused) PreviewTimerService.RESUME else PreviewTimerService.PAUSE) })
                (if (isTransition) current.schedule.transitionPostponeMinutes.sorted() else emptyList()).filter { TransitionActions.postpone(current, it, System.currentTimeMillis()) is PhoneFlowResult.Applied }.forEach { minutes ->
                    controls.add(button(if (current.current.kind == ActivityKind.SIT_TO_STAND) "Stay seated ${minutes}m" else "Stay standing ${minutes}m") { send(PreviewTimerService.POSTPONE_TRANSITION, minutes) })
                }
                content.addView(label("Available controls", 14f).apply { setTextColor(muted) })
                content.addView(controls.removeAt(0), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                addActionGrid(content, controls)
                if (isCustom && !current.current.strict) footer.addView(button("Close") { dismissedCustomKey = customKey(current); hide() }) else footer.addView(emergencyButton())
                return
            }
            if (kind == null && !isShort) return
            val options = if (isShort) current.schedule.shortBreak else if (kind == BreakKind.MEGA) current.schedule.megaBreak else current.schedule.longBreak
            val usage = if (kind == BreakKind.SHORT) current.periodic.shortUsage else if (isShort) BreakUsage(current.shortSkips, current.shortPostpones) else if (kind == BreakKind.MEGA) current.periodic.megaUsage else current.periodic.longUsage
            val allowed = BreakPolicy.actions(options.policy(), usage)
            val remaining = current.periodic.endAt?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) } ?: PhoneFlowEngine.remaining(current, System.currentTimeMillis())
            val seconds = (remaining + 999) / 1000
            content.addView(label("TIME FOR A BREAK", 15f).apply { setTextColor(mint); setTypeface(null, Typeface.BOLD) })
            content.addView(label(if (isShort) "Short break" else if (kind == BreakKind.MEGA) current.schedule.megaName else "Long break", 26f).apply { setTypeface(null, Typeface.BOLD) })
            content.addView(label(String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60), 46f).apply { setTypeface(null, Typeface.BOLD) })
            content.addView(label("Strict break · experimental", 14f).apply { setTextColor(muted) })
            val controls = mutableListOf<Button>()
            val pending = current.periodic.pending
            val pendingCanSkip = if (isShort && pending != null) {
                val pendingOptions = current.schedule.breakFor(pending)
                val pendingUsage = current.periodic.usageFor(pending)
                BreakPolicy.actions(pendingOptions.policy(), pendingUsage).canSkip
            } else allowed.canSkip
            controls.add(button(if (isShort && (pending != null || current.pendingShort != null)) "Skip pending break" else "Skip") { send(PreviewTimerService.SKIP) }.apply { isEnabled = pendingCanSkip })
            listOf(2, 5).forEach { minutes -> controls.add(button("Extend ${minutes}m") { send(PreviewTimerService.EXTEND, minutes) }) }
            allowed.postponeMinutes.sorted().forEach { minutes -> controls.add(button("Postpone ${minutes}m") { send(PreviewTimerService.POSTPONE, minutes) }.apply { isEnabled = !isShort || current.pendingShort == null }) }
            content.addView(label("Available controls", 14f).apply { setTextColor(muted) })
            content.addView(controls.removeAt(0), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
            content.addView(label("Extend break", 14f).apply { setTextColor(muted) })
            addActionGrid(content, controls.take(2))
            if (controls.size > 2) {
                content.addView(label("Postpone break", 14f).apply { setTextColor(muted) })
                addActionGrid(content, controls.drop(2))
            }
            footer.addView(emergencyButton())
        } else {
            content.addView(label("EMERGENCY ACCESS", 15f).apply { setTextColor(mint); setTypeface(null, Typeface.BOLD) })
            content.addView(label("Question ${question.currentIndex + 1} of 20", 22f).apply { setTypeface(null, Typeface.BOLD) })
            countdown = label("", 15f).also { it.setTextColor(muted); content.addView(it) }; updateCountdown()
            content.addView(label(question.current(SystemClock.elapsedRealtime())?.prompt ?: "Preparing…", 24f))
            val answer = EditText(service).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED; setSingleLine(); setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY); hint = "Answer" }
            content.addView(answer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            message?.let { content.addView(label(it, 15f).apply { setTextColor(Color.rgb(255, 177, 177)) }) }
            footer.addView(button("Check answer") {
                val now = SystemClock.elapsedRealtime(); val value = answer.text.toString().trim().toIntOrNull()
                when {
                    question.expired(now) -> { challengeStartedAt = now; challenge = EmergencyChallenge.create(now, seen); seen = seen + challenge!!.questions.map { it.prompt }; message = "Time expired. A fresh set has started."; render() }
                    value == null || !question.submit(value, now) -> { message = "Incorrect answer. Try again."; render() }
                    question.complete(now) -> { hide(); service.emergencyStopPreview() }
                    else -> { message = null; render() }
                }
            }.apply { setTextColor(ink); setTypeface(null, Typeface.BOLD); background = background(mint) })
            footer.addView(button("Back to session") { challenge = null; message = null; contentScroller?.scrollTo(0, 0); render() })
        }
    }
    private fun updateCountdown() {
        val seconds = ((EmergencyChallenge.TIME_LIMIT_MS - (SystemClock.elapsedRealtime() - challengeStartedAt)).coerceAtLeast(0) + 999) / 1000
        countdown?.text = String.format(Locale.US, "%d:%02d left", seconds / 60, seconds % 60)
    }
    fun hide() {
        root?.let { try { windows.removeView(it) } catch (_: RuntimeException) { } }
        root = null; challenge = null; state = null; message = null; countdown = null
        contentScroller = null; contentScrollY = 0
    }
}
