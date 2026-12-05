package app.rhythmdesk.mobile

enum class SessionKind { FOCUS, DISCIPLINE }

data class ProtectedSession(val id: String, val kind: SessionKind, val startsAt: Long, val endsAt: Long, val strict: Boolean) {
    init { require(id.isNotBlank() && endsAt > startsAt) }
    fun active(now: Long): Boolean = now >= startsAt && now < endsAt
}

data class ProtectionDecision(val activeSession: ProtectedSession?, val accessWindow: AccessWindow?, val shouldBlock: Boolean, val shouldPauseWork: Boolean)

/** Pure policy only. Android overlay enforcement and permissions are separate. */
object SessionPolicy {
    fun decide(sessions: List<ProtectedSession>, access: List<AccessWindow>, now: Long): ProtectionDecision {
        val active = sessions.filter { it.active(now) }.sortedWith(
            compareByDescending<ProtectedSession> { it.kind == SessionKind.DISCIPLINE }
                .thenByDescending { it.strict }.thenBy { it.startsAt }.thenBy { it.id }
        ).firstOrNull()
        val window = AccessWindows.active(AccessWindows.merge(access), now)
        return ProtectionDecision(active, window, active != null && window == null, window != null || active?.kind == SessionKind.DISCIPLINE)
    }
}
