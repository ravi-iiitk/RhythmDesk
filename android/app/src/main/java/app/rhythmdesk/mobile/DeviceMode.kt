package app.rhythmdesk.mobile

enum class DeviceMode(val label: String, val phoneEnabled: Boolean, val laptopEnabled: Boolean) {
    PHONE_ONLY("Phone only", true, false),
    LAPTOP_REMOTE("Laptop remote only", false, true),
    BOTH("Phone and laptop", true, true),
}
