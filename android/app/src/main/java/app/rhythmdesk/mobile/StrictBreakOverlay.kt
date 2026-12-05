package app.rhythmdesk.mobile

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.HorizontalScrollView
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
    private fun label(value: String, size: Float) = TextView(service).apply { text = value; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, 8, 0, 8) }
    private fun button(value: String, action: () -> Unit) = Button(service).apply { text = value; setOnClickListener { action() } }
    private fun send(action: String, minutes: Int = 0) {
        val intent = Intent(service, PreviewTimerService::class.java).setAction(action)
        if (minutes > 0) intent.putExtra(PreviewTimerService.MINUTES, minutes)
        try { service.startForegroundService(intent) } catch (_: RuntimeException) { message = "Timer controls are unavailable." }
    }
    fun update(value: PhoneFlowState) {
        state = value
        if (root == null) {
            try {
                val layout = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(24, 24, 24, 24); setBackgroundColor(Color.rgb(21, 19, 44)) }
                val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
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
        countdown = null
        target.removeAllViews()
        val question = challenge
        if (question == null) {
            val kind = current.periodic.active
            val isShort = kind == null && current.current.kind == ActivityKind.SHORT_BREAK
            if (kind == null && !isShort) return
            val options = if (isShort) current.schedule.shortBreak else if (kind == BreakKind.MEGA) current.schedule.megaBreak else current.schedule.longBreak
            val usage = if (isShort) BreakUsage(current.shortSkips, current.shortPostpones) else if (kind == BreakKind.MEGA) current.periodic.megaUsage else current.periodic.longUsage
            val allowed = BreakPolicy.actions(options.policy(), usage)
            val remaining = current.periodic.endAt?.let { (it - System.currentTimeMillis()).coerceAtLeast(0) } ?: PhoneFlowEngine.remaining(current, System.currentTimeMillis())
            val seconds = (remaining + 999) / 1000
            target.addView(label(if (isShort) "Short break" else if (kind == BreakKind.MEGA) current.schedule.megaName else "Long break", 28f))
            target.addView(label(String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60), 40f))
            target.addView(label("Experimental strict break overlay", 15f))
            val controls = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            val pending = current.periodic.pending
            val pendingCanSkip = if (isShort && pending != null) {
                val pendingOptions = if (pending == BreakKind.MEGA) current.schedule.megaBreak else current.schedule.longBreak
                val pendingUsage = if (pending == BreakKind.MEGA) current.periodic.megaUsage else current.periodic.longUsage
                BreakPolicy.actions(pendingOptions.policy(), pendingUsage).canSkip
            } else allowed.canSkip
            controls.addView(button(if (isShort && (pending != null || current.pendingShort != null)) "Skip pending break" else "Skip") { send(PreviewTimerService.SKIP) }.apply { isEnabled = pendingCanSkip })
            allowed.postponeMinutes.sorted().forEach { minutes -> controls.addView(button("Postpone ${minutes}m") { send(PreviewTimerService.POSTPONE, minutes) }.apply { isEnabled = !isShort || current.pendingShort == null }) }
            target.addView(HorizontalScrollView(service).apply { addView(controls) })
            target.addView(button("Emergency access") { challengeStartedAt = SystemClock.elapsedRealtime(); challenge = EmergencyChallenge.create(challengeStartedAt, seen); seen = seen + challenge!!.questions.map { it.prompt }; message = null; render() })
        } else {
            target.addView(label("Emergency access · ${question.currentIndex + 1} of 20", 21f))
            countdown = label("", 15f).also { target.addView(it) }; updateCountdown()
            target.addView(label(question.current(SystemClock.elapsedRealtime())?.prompt ?: "Preparing…", 22f))
            val answer = EditText(service).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED; setSingleLine(); setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY); hint = "Answer" }
            target.addView(answer)
            message?.let { target.addView(label(it, 15f)) }
            target.addView(button("Check answer") {
                val now = SystemClock.elapsedRealtime(); val value = answer.text.toString().trim().toIntOrNull()
                when {
                    question.expired(now) -> { challengeStartedAt = now; challenge = EmergencyChallenge.create(now, seen); seen = seen + challenge!!.questions.map { it.prompt }; message = "Time expired. A fresh set has started."; render() }
                    value == null || !question.submit(value, now) -> { message = "Incorrect answer. Try again."; render() }
                    question.complete(now) -> { hide(); service.emergencyStopPreview() }
                    else -> { message = null; render() }
                }
            })
            target.addView(button("Back") { challenge = null; message = null; render() })
        }
    }
    private fun updateCountdown() {
        val seconds = ((EmergencyChallenge.TIME_LIMIT_MS - (SystemClock.elapsedRealtime() - challengeStartedAt)).coerceAtLeast(0) + 999) / 1000
        countdown?.text = String.format(Locale.US, "%d:%02d left", seconds / 60, seconds % 60)
    }
    fun hide() {
        root?.let { try { windows.removeView(it) } catch (_: RuntimeException) { } }
        root = null; challenge = null; state = null; message = null; countdown = null
    }
}
