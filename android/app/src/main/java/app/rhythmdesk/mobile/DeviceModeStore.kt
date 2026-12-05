package app.rhythmdesk.mobile

import android.content.Context

class DeviceModeStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("device_mode", Context.MODE_PRIVATE)
    fun load(): DeviceMode = DeviceMode.entries.firstOrNull { it.name == preferences.getString("mode", null) } ?: DeviceMode.PHONE_ONLY
    fun save(mode: DeviceMode) { check(preferences.edit().putString("mode", mode.name).commit()) { "Could not save device mode." } }
}
