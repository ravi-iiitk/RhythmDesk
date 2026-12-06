package app.rhythmdesk.mobile

import android.content.Context

/** Account selection only controls RhythmDesk; it never changes Android accounts or calendars. */
class SelectedCalendarAccounts(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("phone_calendar_selection", Context.MODE_PRIVATE)
    fun load(): Set<String> = prefs.getStringSet("accounts", emptySet())?.toSet() ?: emptySet()
    fun setSelected(account: String, selected: Boolean): Set<String> {
        require(account.isNotBlank())
        val next = load().toMutableSet().apply { if (selected) add(account) else remove(account) }.toSet()
        check(prefs.edit().putStringSet("accounts", next).commit()) { "Could not save calendar selection." }
        return next
    }
}
