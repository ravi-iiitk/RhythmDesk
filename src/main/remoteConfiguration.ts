import { DEFAULT_GENERAL_SETTINGS, DisciplineSession, GeneralSettings, Schedule } from '../shared/types';

/** Only schedule data and shared duration controls leave the laptop. */
export function remoteConfiguration(schedules: Schedule[], settings: GeneralSettings, disciplineSessions: DisciplineSession[] = []): unknown {
  const durationOptions = (value: unknown, fallback: number[]): number[] => {
    if (!Array.isArray(value)) return [...fallback];
    const valid = [...new Set(value.filter((item): item is number => Number.isSafeInteger(item) && item >= 1 && item <= 60))];
    return valid.length ? valid : [...fallback];
  };
  return {
    version: 1,
    disciplineSessions: disciplineSessions.map(({ id, name, startTime, endTime, daysOfWeek, dates, enabled, mode }) => ({
      id, name, startTime, endTime, daysOfWeek, dates, enabled, mode,
    })),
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
    settings: {
      extendOptions: durationOptions(settings.extendOptions, DEFAULT_GENERAL_SETTINGS.extendOptions),
      preponeOptions: durationOptions(settings.preponeOptions, DEFAULT_GENERAL_SETTINGS.preponeOptions),
      waterReminderEnabled: typeof settings.waterReminderEnabled === 'boolean' ? settings.waterReminderEnabled : DEFAULT_GENERAL_SETTINGS.waterReminderEnabled,
      waterReminderIntervalMinutes: Number.isSafeInteger(settings.waterReminderIntervalMinutes) && settings.waterReminderIntervalMinutes >= 5 && settings.waterReminderIntervalMinutes <= 60 ? settings.waterReminderIntervalMinutes : DEFAULT_GENERAL_SETTINGS.waterReminderIntervalMinutes,
      waterReminderAutoDismissSeconds: Number.isSafeInteger(settings.waterReminderAutoDismissSeconds) && settings.waterReminderAutoDismissSeconds >= 10 && settings.waterReminderAutoDismissSeconds <= 120 ? settings.waterReminderAutoDismissSeconds : DEFAULT_GENERAL_SETTINGS.waterReminderAutoDismissSeconds,
    },
  };
}
