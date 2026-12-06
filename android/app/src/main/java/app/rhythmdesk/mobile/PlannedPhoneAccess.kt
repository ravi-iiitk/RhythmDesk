package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

enum class PhoneCommitmentReason(val label: String) { INTERVIEW("Interview"), CALL("Important Call"), ASSIGNMENT("Timed Assignment") }
data class PhoneCommitment(val id: String, val reason: PhoneCommitmentReason, val start: Long, val end: Long) {
    init { require(id.isNotBlank() && end > start) }
    fun active(now: Long): Boolean = now >= start && now < end
}
object PhoneCommitmentCodec {
    fun encode(values: List<PhoneCommitment>): String {
        require(values.map { it.id }.toSet().size == values.size)
        val rows = JSONArray()
        values.forEach { rows.put(JSONObject().put("id", it.id).put("reason", it.reason.name).put("start", it.start).put("end", it.end)) }
        return JSONObject().put("version", 1).put("items", rows).toString()
    }
    fun decode(text: String): List<PhoneCommitment> {
        val obj = JSONObject(text); require(obj.getInt("version") == 1)
        val rows = obj.getJSONArray("items")
        val values = (0 until rows.length()).map { rows.getJSONObject(it).let { row -> PhoneCommitment(row.getString("id"), PhoneCommitmentReason.valueOf(row.getString("reason")), row.getLong("start"), row.getLong("end")) } }
        require(values.map { it.id }.toSet().size == values.size)
        return values
    }
}
internal object PhoneCommitmentTiming {
    fun valid(start: Long, end: Long, now: Long, zone: ZoneId): Boolean =
        end > start && end > now && !Instant.ofEpochMilli(start).atZone(zone).toLocalDate().isBefore(Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
}
class PlannedPhoneAccess(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("phone_commitments", Context.MODE_PRIVATE)
    @Synchronized fun list(now: Long): List<PhoneCommitment> = prefs.getString("data", null)?.let(PhoneCommitmentCodec::decode)?.filter { it.end > now } ?: emptyList()
    internal fun ensureEditable(now: Long) {
        check(app.getSharedPreferences("manual_focus", Context.MODE_PRIVATE).getLong("endsAt", 0) <= now) { "Plan commitments before Focus starts." }
        val runtime = DisciplineRuntimeStore(app)
        check(!runtime.enabled() || DisciplineWindows.active(DisciplineStore(app).load(), now, ZoneId.systemDefault(), runtime.dismissed(now)) == null) { "Plan commitments before Discipline starts." }
        val flow = PhoneFlowStateStore(app).load()
        val zone = ZoneId.systemDefault()
        check(ScheduledFocusWindows.activePhone(flow?.schedule, now, zone, runtime.dismissed(now)) == null &&
            ScheduledFocusWindows.active(LaptopConfiguration(app).load(), flow?.schedule?.id, now, zone, runtime.dismissed(now)) == null) { "Plan commitments before scheduled Focus starts." }
        if (DeviceModeStore(app).load() == DeviceMode.BOTH) {
            check(LaptopDisciplineStore(app).load(now) == null) { "Plan commitments before laptop Discipline starts." }
            val laptop = LaptopImportantTime.status()
            check(laptop == null || !laptop.connected || now - laptop.receivedAt > 25_000 || laptop.focus == null) { "Plan commitments before laptop Focus starts." }
        }
        val strictBreak = when (flow?.periodic?.active) {
            BreakKind.LONG -> flow.schedule.longBreak.strict
            BreakKind.MEGA -> flow.schedule.megaBreak.strict
            else -> flow?.current?.kind == ActivityKind.SHORT_BREAK && flow.schedule.shortBreak.strict
        }
        check(!strictBreak && (flow == null || !PhoneProtectionPolicy.protected(flow, true))) { "Plan commitments before a strict activity starts." }
    }
    @Synchronized fun add(reason: PhoneCommitmentReason, start: Long, end: Long, now: Long, zone: ZoneId) {
        ensureEditable(now)
        require(PhoneCommitmentTiming.valid(start, end, now, zone)) { "Choose a valid time starting today or later." }
        val value = PhoneCommitment(UUID.randomUUID().toString(), reason, start, end)
        check(prefs.edit().putString("data", PhoneCommitmentCodec.encode(list(now) + value)).commit())
    }
    @Synchronized fun remove(id: String, now: Long) {
        ensureEditable(now)
        check(prefs.edit().putString("data", PhoneCommitmentCodec.encode(list(now).filterNot { it.id == id })).commit())
    }
}
