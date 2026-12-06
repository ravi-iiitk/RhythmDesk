package app.rhythmdesk.mobile

internal data class ObservedProtection(val key: String, val name: String)

/** Tracks only state observed during this service lifetime; it cannot infer missed events. */
internal class PhoneProtectionLog {
    private var discipline: ObservedProtection? = null
    private var focus: ObservedProtection? = null

    fun update(nextDiscipline: ObservedProtection?, nextFocus: ObservedProtection?): List<String> {
        val events = mutableListOf<String>()
        if (discipline?.key != nextDiscipline?.key) {
            discipline?.let { events += "Discipline no longer active: ${it.name}" }
            nextDiscipline?.let { events += "Discipline active: ${it.name}" }
        }
        if (focus?.key != nextFocus?.key) {
            focus?.let { events += "Focus no longer active: ${it.name}" }
            nextFocus?.let { events += "Focus active: ${it.name}" }
        }
        discipline = nextDiscipline
        focus = nextFocus
        return events
    }
}
