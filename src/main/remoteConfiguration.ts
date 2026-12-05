import { GeneralSettings, Schedule } from '../shared/types';

/** Only schedule data and shared duration controls leave the laptop. */
export function remoteConfiguration(schedules: Schedule[], settings: GeneralSettings): unknown {
  return {
    version: 1,
    schedules: schedules.map(schedule => ({
      id: schedule.id, name: schedule.name, enabled: schedule.enabled, activeDays: schedule.activeDays,
      startTime: schedule.startTime, endTime: schedule.endTime, priority: schedule.priority, createdAt: schedule.createdAt,
      mode: schedule.mode, flowSteps: schedule.flowSteps, sitMinutes: schedule.sitMinutes, standMinutes: schedule.standMinutes,
      transitions: schedule.transitions, shortBreak: schedule.shortBreak, longBreak: schedule.longBreak, megaBreak: schedule.megaBreak,
      transitionsCountAsCumulativeWork: schedule.transitionsCountAsCumulativeWork,
      shortBreaksCountAsCumulativeWork: schedule.shortBreaksCountAsCumulativeWork, minBreakGapMinutes: schedule.minBreakGapMinutes,
      maxTransitionExtensionsPerDay: schedule.maxTransitionExtensionsPerDay, strictTransitions: schedule.strictTransitions,
      transitionExtensionOptionsMinutes: schedule.transitionExtensionOptionsMinutes, strictModeEnabled: schedule.strictModeEnabled,
      noSkipEnabled: schedule.noSkipEnabled, autoStartNextActivity: schedule.autoStartNextActivity,
      breakControlsIndependent: schedule.breakControlsIndependent, focusSessions: schedule.focusSessions,
      allowPostpone: schedule.allowPostpone, postponeOptionsMinutes: schedule.postponeOptionsMinutes,
      maxPostponesPerDay: schedule.maxPostponesPerDay, maxSkipsPerDay: schedule.maxSkipsPerDay,
      sitToStandTransitionSeconds: schedule.sitToStandTransitionSeconds, standToSitTransitionSeconds: schedule.standToSitTransitionSeconds,
      shortBreakEnabled: schedule.shortBreakEnabled, shortBreakEveryMinutes: schedule.shortBreakEveryMinutes,
      shortBreakDurationMinutes: schedule.shortBreakDurationMinutes, longBreakEnabled: schedule.longBreakEnabled,
      longBreakEveryMinutes: schedule.longBreakEveryMinutes, longBreakDurationMinutes: schedule.longBreakDurationMinutes,
    })),
    settings: { extendOptions: settings.extendOptions, preponeOptions: settings.preponeOptions },
  };
}
