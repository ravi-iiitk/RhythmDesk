package app.rhythmdesk.mobile

internal object PhoneScreenOffPause {
    fun eligible(enabled: Boolean, mode: DeviceMode, important: Boolean, screenOn: Boolean): Boolean =
        enabled && mode == DeviceMode.PHONE_ONLY && !important && !screenOn

    fun mayHold(state: PhoneFlowState, protection: Boolean): Boolean =
        state.periodic.active == null && state.current.kind != ActivityKind.SHORT_BREAK && state.manualRest == null && !PhoneProtectionPolicy.protected(state, protection)
}
