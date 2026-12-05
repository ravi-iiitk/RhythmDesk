/**
 * RhythmDesk Schedule Form Component
 * Create and edit schedules
 */

import React, { useState, useEffect, useRef } from 'react';
import { v4 as uuidv4 } from 'uuid';
import { Schedule, DayOfWeek, DEFAULT_SCHEDULE, DEFAULT_MEGA_BREAK_CONFIG, MEGA_BREAK_DURATION_TILES, ScheduleMode, FlowStep, FlowStepType, FocusSession, POSTPONE_DURATION_PRESETS, DEFAULT_POSTPONE_DURATION_OPTIONS, MAX_DAILY_ACTION_COUNT, MAX_TRANSITION_EXTENSIONS_PER_DAY, TRANSITION_ACTIVITY_EXTENSION_OPTIONS, withTwoMinutePostpone, normalizePostponeDurationOptions, normalizeTransitionExtensionOptions } from '../../shared/types';
import { DAY_SHORT_LABELS } from '../../shared/constants';
import {
  getDefaultFlowSteps,
  createFlowStep,
  getFlowStepDisplayName,
  removeFlowStep,
  validateFlowSteps,
} from '../../core/flowUtils';

const FLOW_STEP_TYPES: FlowStepType[] = [
  'sit',
  'stand',
  'sit-to-stand-transition',
  'stand-to-sit-transition',
  'short-break',
  'custom',
];

interface ScheduleFormProps {
  schedule: Schedule | null;
  onSave: (schedule: Schedule) => void;
  onCancel: () => void;
}

const ALL_DAYS: DayOfWeek[] = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'];

function ScheduleForm({ schedule, onSave, onCancel }: ScheduleFormProps) {
  const [formData, setFormData] = useState<Omit<Schedule, 'id' | 'createdAt'>>({
    ...DEFAULT_SCHEDULE,
    name: '',
  });
  
  // Flow-based mode state
  const [scheduleMode, setScheduleMode] = useState<ScheduleMode>('rule-based');
  const [flowSteps, setFlowSteps] = useState<FlowStep[]>(getDefaultFlowSteps());
  const [flowValidationErrors, setFlowValidationErrors] = useState<string[]>([]);
  
  // Transition pause toggle (shared for both sit-to-stand and stand-to-sit)
  const [transitionAllowPause, setTransitionAllowPause] = useState<boolean>(true);
  
  // Focus Sessions state
  const [focusSessions, setFocusSessions] = useState<FocusSession[]>([]);
  const [focusSessionForm, setFocusSessionForm] = useState<{
    open: boolean;
    editId: string | null;
    name: string;
    mode: 'strict' | 'semi-strict';
    startTime: string;
    endTime: string;
    daysOfWeek: number[];
    dateMode: 'recurring' | 'specific'; // 'recurring' uses daysOfWeek, 'specific' uses dates
    dates: string[];     // YYYY-MM-DD list for specific-date mode
    enabled: boolean;
  }>({
    open: false,
    editId: null,
    name: '',
    mode: 'strict',
    startTime: '09:00',
    endTime: '17:00',
    daysOfWeek: [1, 2, 3, 4, 5],
    dateMode: 'recurring',
    dates: [],
    enabled: true,
  });

  // Drag and drop state
  const [draggedIndex, setDraggedIndex] = useState<number | null>(null);
  const [dragOverIndex, setDragOverIndex] = useState<number | null>(null);
  const dragNodeRef = useRef<HTMLDivElement | null>(null);
  
  useEffect(() => {
    if (schedule) {
      const { id, createdAt, focusSessions: loadedFocusSessions, ...rest } = schedule;
      // Ensure ALL legacy fields have safe defaults when loading existing schedule
      // This prevents crashes when editing schedules from before migration
      // Note: focusSessions is destructured out — the separate focusSessions state
      // is the single source of truth (set below via setFocusSessions).
      setFormData({
        ...rest,
        // Transition durations
        sitToStandTransitionSeconds: rest.sitToStandTransitionSeconds ?? 60,
        standToSitTransitionSeconds: rest.standToSitTransitionSeconds ?? 60,
        // Short break fields
        shortBreakEnabled: rest.shortBreakEnabled ?? true,
        shortBreakEveryMinutes: rest.shortBreakEveryMinutes ?? 60,
        shortBreakDurationMinutes: rest.shortBreakDurationMinutes ?? 5,
        // Long break fields
        longBreakEnabled: rest.longBreakEnabled ?? true,
        longBreakEveryMinutes: rest.longBreakEveryMinutes ?? 150,
        longBreakDurationMinutes: rest.longBreakDurationMinutes ?? 15,
        megaBreak: { ...DEFAULT_MEGA_BREAK_CONFIG, ...rest.megaBreak },
        // Strict mode
        strictModeEnabled: rest.strictModeEnabled ?? true,
        // No skip mode
        noSkipEnabled: rest.noSkipEnabled ?? false,
        // Auto start next activity
        autoStartNextActivity: rest.autoStartNextActivity ?? true,
        // Postpone fields
        allowPostpone: rest.allowPostpone ?? true,
        postponeOptionsMinutes: normalizePostponeDurationOptions(rest.postponeOptionsMinutes ?? rest.shortBreak?.postponeOptionsMinutes),
        maxPostponesPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, rest.maxPostponesPerDay ?? 3)),
        maxSkipsPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, rest.maxSkipsPerDay ?? rest.shortBreak?.maxSkipsPerDay ?? 2)),
        maxTransitionExtensionsPerDay: Math.min(MAX_TRANSITION_EXTENSIONS_PER_DAY, Math.max(0, rest.maxTransitionExtensionsPerDay ?? 3)),
        strictTransitions: rest.strictTransitions ?? false,
        transitionExtensionOptionsMinutes: normalizeTransitionExtensionOptions(rest.transitionExtensionOptionsMinutes),
        // Cumulative work time settings
        transitionsCountAsCumulativeWork: rest.transitionsCountAsCumulativeWork ?? true,
        shortBreaksCountAsCumulativeWork: rest.shortBreaksCountAsCumulativeWork ?? true,
        // Break spacing
        minBreakGapMinutes: rest.minBreakGapMinutes ?? 0,
      });
      
      // Load transition allowPause from nested config
      setTransitionAllowPause(schedule.transitions?.sitToStand?.allowPause ?? true);
      
      // Load schedule mode and flow steps
      setScheduleMode(rest.mode ?? 'rule-based');
      if (rest.flowSteps && rest.flowSteps.length > 0) {
        setFlowSteps(rest.flowSteps);
      } else {
        setFlowSteps(getDefaultFlowSteps());
      }
      setFocusSessions((loadedFocusSessions ?? []).map(session => ({
        ...session,
        mode: session.mode ?? 'strict',
      })));
      
    }
  }, [schedule]);

  const handleChange = (field: keyof typeof formData, value: any) => {
    setFormData((prev) => {
      const boundedValue = ['maxPostponesPerDay', 'maxSkipsPerDay', 'maxTransitionExtensionsPerDay'].includes(field as string)
        && value !== '' && Number.isFinite(Number(value))
        ? Math.min(field === 'maxTransitionExtensionsPerDay' ? MAX_TRANSITION_EXTENSIONS_PER_DAY : MAX_DAILY_ACTION_COUNT, Math.max(0, Math.floor(Number(value))))
        : value;
      const updated = { ...prev, [field]: boundedValue };
      
      // When enabling features, ensure their related fields have safe defaults
      if (field === 'shortBreakEnabled' && value === true) {
        if (!updated.shortBreakEveryMinutes) updated.shortBreakEveryMinutes = 60;
        if (!updated.shortBreakDurationMinutes) updated.shortBreakDurationMinutes = 5;
      }
      
      if (field === 'longBreakEnabled' && value === true) {
        if (!updated.longBreakEveryMinutes) updated.longBreakEveryMinutes = 150;
        if (!updated.longBreakDurationMinutes) updated.longBreakDurationMinutes = 15;
      }
      
      if (field === 'allowPostpone' && value === true) {
        if (!updated.postponeOptionsMinutes || updated.postponeOptionsMinutes.length === 0) {
          updated.postponeOptionsMinutes = [...DEFAULT_POSTPONE_DURATION_OPTIONS];
        }
        if (updated.maxPostponesPerDay === undefined || updated.maxPostponesPerDay === null) {
          updated.maxPostponesPerDay = 3;
        }
      }
      
      return updated;
    });
  };

  const updateMegaBreak = (changes: Partial<NonNullable<Schedule['megaBreak']>>) => {
    setFormData(prev => ({ ...prev, megaBreak: { ...DEFAULT_MEGA_BREAK_CONFIG, ...prev.megaBreak, ...changes } }));
  };

  const handleDayToggle = (day: DayOfWeek) => {
    const newDays = formData.activeDays.includes(day)
      ? formData.activeDays.filter((d) => d !== day)
      : [...formData.activeDays, day];
    handleChange('activeDays', newDays);
  };

  const updateBreakPostpone = (kind: 'shortBreak' | 'longBreak', changes: Partial<Schedule['shortBreak']>) => {
    setFormData(prev => ({ ...prev, [kind]: { ...prev[kind], ...changes } }));
  };

  const toggleBreakPostponePreset = (kind: 'shortBreak' | 'longBreak', minutes: number) => {
    const selected = withTwoMinutePostpone(formData[kind]?.postponeOptionsMinutes ?? formData.postponeOptionsMinutes);
    const next = selected.includes(minutes) ? selected.filter(value => value !== minutes) : [...selected, minutes];
    updateBreakPostpone(kind, { postponeOptionsMinutes: withTwoMinutePostpone(next) });
  };

  // Flow builder handlers
  const handleAddFlowStep = (type: FlowStepType) => {
    const newStep = createFlowStep(type);
    setFlowSteps([...flowSteps, newStep]);
  };

  const handleRemoveFlowStep = (index: number) => {
    setFlowSteps(removeFlowStep(flowSteps, index));
  };

  // Drag and drop handlers for flow steps
  const handleDragStart = (e: React.DragEvent<HTMLDivElement>, index: number) => {
    setDraggedIndex(index);
    dragNodeRef.current = e.currentTarget;
    e.dataTransfer.effectAllowed = 'move';
    e.dataTransfer.setData('text/plain', index.toString());
    // Add visual feedback after a brief delay
    setTimeout(() => {
      if (dragNodeRef.current) {
        dragNodeRef.current.style.opacity = '0.5';
      }
    }, 0);
  };

  const handleDragEnd = () => {
    if (dragNodeRef.current) {
      dragNodeRef.current.style.opacity = '1';
    }
    setDraggedIndex(null);
    setDragOverIndex(null);
    dragNodeRef.current = null;
  };

  const handleDragOver = (e: React.DragEvent<HTMLDivElement>, index: number) => {
    e.preventDefault();
    e.dataTransfer.dropEffect = 'move';
    if (draggedIndex !== null && draggedIndex !== index) {
      setDragOverIndex(index);
    }
  };

  const handleDragLeave = () => {
    setDragOverIndex(null);
  };

  const handleDrop = (e: React.DragEvent<HTMLDivElement>, dropIndex: number) => {
    e.preventDefault();
    if (draggedIndex === null || draggedIndex === dropIndex) {
      setDragOverIndex(null);
      return;
    }
    
    // Reorder the flow steps
    const newSteps = [...flowSteps];
    const [draggedStep] = newSteps.splice(draggedIndex, 1);
    newSteps.splice(dropIndex, 0, draggedStep);
    setFlowSteps(newSteps);
    
    setDraggedIndex(null);
    setDragOverIndex(null);
  };

  const handleFlowStepDurationChange = (index: number, durationSeconds: number) => {
    const newSteps = [...flowSteps];
    newSteps[index] = { ...newSteps[index], durationSeconds: Math.max(1, durationSeconds) };
    setFlowSteps(newSteps);
  };

  const handleFlowStepLabelChange = (index: number, label: string) => {
    const newSteps = [...flowSteps];
    // Store raw value while typing - trim only on save
    newSteps[index] = { ...newSteps[index], label: label || undefined };
    setFlowSteps(newSteps);
  };

  const handleCustomStepPropChange = (index: number, prop: keyof FlowStep, value: unknown) => {
    const newSteps = [...flowSteps];
    newSteps[index] = { ...newSteps[index], [prop]: value };
    setFlowSteps(newSteps);
  };

  // Convert seconds to h:m:s components
  const secondsToHMS = (totalSeconds: number): { h: number; m: number; s: number } => {
    const h = Math.floor(totalSeconds / 3600);
    const m = Math.floor((totalSeconds % 3600) / 60);
    const s = totalSeconds % 60;
    return { h, m, s };
  };

  // Handle individual h/m/s field changes
  const handleHMSChange = (index: number, field: 'h' | 'm' | 's', value: number) => {
    const current = secondsToHMS(flowSteps[index].durationSeconds);
    current[field] = Math.max(0, value || 0);
    const totalSeconds = current.h * 3600 + current.m * 60 + current.s;
    handleFlowStepDurationChange(index, totalSeconds || 1);
  };

  const handleModeChange = (mode: ScheduleMode) => {
    setScheduleMode(mode);
    // Clear validation errors when switching modes
    setFlowValidationErrors([]);
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    
    // Validate flow steps if in flow-based mode
    if (scheduleMode === 'flow-based') {
      const errors = validateFlowSteps(flowSteps);
      if (errors.length > 0) {
        setFlowValidationErrors(errors);
        return;
      }
    }
    
    // Sync legacy fields to nested config structures
    // This ensures timer engine picks up the updated values
    const savedSchedule: Schedule = {
      id: schedule?.id || uuidv4(),
      createdAt: schedule?.createdAt || Date.now(),
      ...formData,
      focusSessions,
      // Schedule mode
      mode: scheduleMode,
      // Flow steps (only used in flow-based mode) - trim labels on save
      flowSteps: scheduleMode === 'flow-based' 
        ? flowSteps.map(step => ({
            ...step,
            label: step.label?.trim() || undefined,
          }))
        : undefined,
      // Sync to nested transition configs
      transitions: {
        sitToStand: {
          durationSeconds: formData.sitToStandTransitionSeconds ?? 60,
          strictModeEnabled: formData.strictModeEnabled ?? true,
          allowPostpone: formData.allowPostpone ?? true,
          allowPause: transitionAllowPause,
          postponeOptionsMinutes: normalizePostponeDurationOptions(formData.postponeOptionsMinutes),
          maxPostponesPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, formData.maxPostponesPerDay ?? 3)),
        },
        standToSit: {
          durationSeconds: formData.standToSitTransitionSeconds ?? 60,
          strictModeEnabled: formData.strictModeEnabled ?? true,
          allowPostpone: formData.allowPostpone ?? true,
          allowPause: transitionAllowPause,
          postponeOptionsMinutes: normalizePostponeDurationOptions(formData.postponeOptionsMinutes),
          maxPostponesPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, formData.maxPostponesPerDay ?? 3)),
        },
      },
      // Sync to nested break configs
      shortBreak: {
        ...formData.shortBreak,
        enabled: formData.shortBreakEnabled ?? true,
        everyMinutes: formData.shortBreakEveryMinutes ?? 60,
        durationMinutes: formData.shortBreakDurationMinutes ?? 5,
        strictModeEnabled: formData.shortBreak?.strictModeEnabled ?? formData.strictModeEnabled ?? true,
        allowPostpone: formData.shortBreak?.allowPostpone ?? formData.allowPostpone ?? true,
        allowSkip: formData.shortBreak?.allowSkip ?? true,
        postponeOptionsMinutes: withTwoMinutePostpone(formData.shortBreak?.postponeOptionsMinutes ?? formData.postponeOptionsMinutes),
        maxPostponesPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, formData.shortBreak?.maxPostponesPerDay ?? formData.maxPostponesPerDay ?? 3)),
        maxSkipsPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, formData.shortBreak?.maxSkipsPerDay ?? formData.maxSkipsPerDay ?? 2)),
      },
      longBreak: {
        ...formData.longBreak,
        enabled: formData.longBreakEnabled ?? true,
        everyMinutes: formData.longBreakEveryMinutes ?? 150,
        durationMinutes: formData.longBreakDurationMinutes ?? 15,
        strictModeEnabled: formData.longBreak?.strictModeEnabled ?? formData.strictModeEnabled ?? true,
        allowPostpone: formData.longBreak?.allowPostpone ?? formData.allowPostpone ?? true,
        allowSkip: formData.longBreak?.allowSkip ?? true,
        postponeOptionsMinutes: withTwoMinutePostpone(formData.longBreak?.postponeOptionsMinutes ?? formData.postponeOptionsMinutes),
        maxPostponesPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, formData.longBreak?.maxPostponesPerDay ?? formData.maxPostponesPerDay ?? 3)),
        maxSkipsPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, formData.longBreak?.maxSkipsPerDay ?? formData.maxSkipsPerDay ?? 1)),
      },
      megaBreak: {
        ...DEFAULT_MEGA_BREAK_CONFIG,
        ...formData.megaBreak,
        allowSkip: formData.megaBreak?.allowSkip ?? true,
        name: formData.megaBreak?.name?.trim() || 'Mega Break',
        durationMinutes: Math.max(5, formData.megaBreak?.durationMinutes ?? 30),
        everyMinutes: Math.max(1, formData.megaBreak?.everyMinutes ?? 240),
        postponeOptionsMinutes: withTwoMinutePostpone(formData.megaBreak?.postponeOptionsMinutes),
        maxPostponesPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, formData.megaBreak?.maxPostponesPerDay ?? 2)),
        maxSkipsPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, formData.megaBreak?.maxSkipsPerDay ?? 1)),
      },
      // Legacy compatibility
      maxSkipsPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, formData.maxSkipsPerDay ?? 2)),
      maxTransitionExtensionsPerDay: Math.min(MAX_TRANSITION_EXTENSIONS_PER_DAY, Math.max(0, formData.maxTransitionExtensionsPerDay ?? 3)),
      strictTransitions: formData.strictTransitions ?? false,
      transitionExtensionOptionsMinutes: normalizeTransitionExtensionOptions(formData.transitionExtensionOptionsMinutes),
    };
    
    onSave(savedSchedule);
  };

  const renderBreakPostpone = (kind: 'shortBreak' | 'longBreak') => {
        const settings = formData[kind];
        const name = kind === 'shortBreak' ? (scheduleMode === 'flow-based' ? 'Flow / short break' : 'Short break') : 'Long break';
        const durations = withTwoMinutePostpone(settings?.postponeOptionsMinutes ?? formData.postponeOptionsMinutes);
        const breakEnabled = kind === 'longBreak' ? formData.longBreakEnabled !== false
          : scheduleMode === 'flow-based' ? flowSteps.some(step => step.type === 'short-break') : formData.shortBreakEnabled !== false;
        const postponeEnabled = breakEnabled && (settings?.allowPostpone ?? true);
        const hasCapacity = (settings?.maxPostponesPerDay ?? formData.maxPostponesPerDay ?? 3) > 0;
        return <section className="schedule-option-group" data-section={`${kind}-postponement`}>
          <h4>{name} controls</h4>
          {kind === 'shortBreak' && scheduleMode === 'flow-based' && <p className="text-muted">Applies to every short break in this flow.</p>}
          <label className="form-checkbox">
            <input type="checkbox" checked={settings?.strictModeEnabled ?? formData.strictModeEnabled ?? true}
              onChange={event => updateBreakPostpone(kind, { strictModeEnabled: event.target.checked })} />
            Strict {name.toLowerCase()}
          </label>
          <p className="text-muted">Prevents closing or marking the break done early. Skip and postponement are controlled separately.</p>
          <label className="form-checkbox">
            <input type="checkbox" checked={settings?.allowSkip ?? true}
              onChange={event => updateBreakPostpone(kind, { allowSkip: event.target.checked })} />
            Allow {name.toLowerCase()} skip
          </label>
          <label className="form-label" htmlFor={`${kind}-skip-limit`}>Max {name.toLowerCase()} skips per day</label>
          <input id={`${kind}-skip-limit`} type="number" className="form-input" min="0" max={MAX_DAILY_ACTION_COUNT}
            disabled={!breakEnabled || settings?.allowSkip === false}
            value={settings?.maxSkipsPerDay ?? formData.maxSkipsPerDay ?? (kind === 'shortBreak' ? 2 : 1)}
            onChange={event => updateBreakPostpone(kind, { maxSkipsPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, Math.floor(Number(event.target.value) || 0))) })} />
          <label className="form-checkbox">
            <input type="checkbox" checked={settings?.allowPostpone ?? true}
              onChange={event => updateBreakPostpone(kind, { allowPostpone: event.target.checked })} />
            Allow {name.toLowerCase()} postponement
          </label>
          {!breakEnabled ? <p className="text-muted">Enable this break to use its postponement settings. You can choose it now.</p>
              : !postponeEnabled ? <p className="text-muted">Enable postponement to use these settings.</p> : null}
          <fieldset className="dependent-settings" disabled={!postponeEnabled}>
            <label className="form-label">{name} postpone durations</label>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.5rem' }}>
              {POSTPONE_DURATION_PRESETS.map(minutes => <button key={minutes} type="button"
                className={`btn ${durations.includes(minutes) ? 'btn-primary' : 'btn-secondary'}`}
                aria-pressed={durations.includes(minutes)} disabled={minutes === 2 || !hasCapacity}
                title={minutes === 2 ? '2 minutes is included when postponement is available' : undefined}
                onClick={() => toggleBreakPostponePreset(kind, minutes)}>{minutes === 60 ? '1 hr' : `${minutes} min`}</button>)}
            </div>
            <p className="text-muted">2 minutes is included when postponement is available.</p>
            {!hasCapacity && <p className="text-muted">Set a daily limit above zero to use these durations.</p>}
            <label className="form-label" htmlFor={`${kind}-postpone-limit`}>Max {name.toLowerCase()} postponements per day</label>
            <input id={`${kind}-postpone-limit`} type="number" className="form-input" min="0" max={MAX_DAILY_ACTION_COUNT}
              value={settings?.maxPostponesPerDay ?? formData.maxPostponesPerDay ?? 3}
              onChange={event => updateBreakPostpone(kind, { maxPostponesPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, Math.floor(Number(event.target.value) || 0))) })} />
          </fieldset>
        </section>;
  };


  const hasFlowTransition = flowSteps.some(step => step.type === 'sit-to-stand-transition' || step.type === 'stand-to-sit-transition');
  const transitionAvailable = scheduleMode === 'rule-based' || hasFlowTransition;

  const renderTransitionPostpone = () => (
    <section className="schedule-option-group" data-section="transition-postponement">
      <h4>Activity transition postponement</h4>
      <div className="form-group">
        <label className="form-checkbox">
          <input type="checkbox" checked={formData.allowPostpone !== false && formData.strictTransitions !== true}
            onChange={e => setFormData(prev => ({ ...prev, allowPostpone: e.target.checked, strictTransitions: false }))} />
          Allow transition postponement
        </label>
        <p className="text-muted">{!transitionAvailable ? 'Add a sit/stand transition to the flow to use these settings.' : 'Allows Stay seated / Stay standing when a transition is due, even with activity Strict Mode on. Breaks have their own settings.'}</p>
      </div>
      <fieldset className="dependent-settings" disabled={formData.strictTransitions === true || formData.allowPostpone === false || !transitionAvailable}>
      <div className="form-group">
        <label className="form-label">Max transition postponements per day</label>
        <input
          type="number"
          className="form-input"
          value={formData.maxTransitionExtensionsPerDay ?? 3}
          onChange={(e) => handleChange('maxTransitionExtensionsPerDay', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
          onBlur={(e) => !e.target.value && handleChange('maxTransitionExtensionsPerDay', 0)}
          min="0"
          max={MAX_TRANSITION_EXTENSIONS_PER_DAY}
        />
        <p className="text-muted" style={{ fontSize: '0.72rem', marginTop: '0.25rem' }}>
          Limits how many times you can continue the current activity before a sit/stand transition. Maximum {MAX_TRANSITION_EXTENSIONS_PER_DAY} per day.
        </p>
      </div>
      <div className="form-group">
        <label className="form-label">Transition postponement durations</label>
        <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.5rem' }}>
          {TRANSITION_ACTIVITY_EXTENSION_OPTIONS.map(minutes => {
            const selected = normalizeTransitionExtensionOptions(formData.transitionExtensionOptionsMinutes);
            const active = selected.includes(minutes);
            return <button key={minutes} type="button" className={`btn ${active ? 'btn-primary' : 'btn-secondary'}`} aria-pressed={active} disabled={(formData.maxTransitionExtensionsPerDay ?? 3) <= 0}
              onClick={() => {
                const next = active ? selected.filter(option => option !== minutes) : [...selected, minutes];
                if (next.length) handleChange('transitionExtensionOptionsMinutes', normalizeTransitionExtensionOptions(next));
              }}>{minutes} min</button>;
          })}
        </div>
        <p className="text-muted">Choose one or more durations for Stay seated / Stay standing.</p>
        {(formData.maxTransitionExtensionsPerDay ?? 3) <= 0 && <p className="text-muted">Set a daily limit above zero to use these durations.</p>}
      </div>
      </fieldset>

    </section>
  );

  return (
    <form onSubmit={handleSubmit} className="card">
      <div className="card-header">
        <span className="card-title">
          {schedule ? 'Edit Schedule' : 'Create Schedule'}
        </span>
      </div>

      {/* Basic Info */}
      <div className="form-group">
        <label className="form-label">Schedule Name</label>
        <input
          type="text"
          className="form-input"
          value={formData.name}
          onChange={(e) => handleChange('name', e.target.value)}
          placeholder="e.g., Weekday Work"
          required
        />
      </div>

      {/* Active Days */}
      <div className="form-group">
        <label className="form-label">Active Days</label>
        <div className="days-selector">
          {ALL_DAYS.map((day) => (
            <button
              key={day}
              type="button"
              className={`day-toggle ${formData.activeDays.includes(day) ? 'selected' : ''}`}
              onClick={() => handleDayToggle(day)}
            >
              {DAY_SHORT_LABELS[day]}
            </button>
          ))}
        </div>
      </div>

      {/* Time Range */}
      <div className="form-row">
        <div className="form-group">
          <label className="form-label">Start Time</label>
          <input
            type="time"
            className="form-input"
            value={formData.startTime}
            onChange={(e) => handleChange('startTime', e.target.value)}
            required
          />
        </div>
        <div className="form-group">
          <label className="form-label">End Time</label>
          <input
            type="time"
            className="form-input"
            value={formData.endTime}
            onChange={(e) => handleChange('endTime', e.target.value)}
            required
          />
        </div>
      </div>

      {/* Schedule Mode Selector */}
      <div className="form-group">
        <label className="form-label">Schedule Mode</label>
        <div className="mode-selector" style={{ display: 'flex', gap: '0.5rem' }}>
          <button
            type="button"
            className={`btn ${scheduleMode === 'rule-based' ? 'btn-primary' : 'btn-secondary'}`}
            onClick={() => handleModeChange('rule-based')}
            style={{ flex: 1 }}
          >
            Rule-Based
          </button>
          <button
            type="button"
            className={`btn ${scheduleMode === 'flow-based' ? 'btn-primary' : 'btn-secondary'}`}
            onClick={() => handleModeChange('flow-based')}
            style={{ flex: 1 }}
          >
            Flow-Based
          </button>
        </div>
        <p className="text-muted" style={{ fontSize: '0.75rem', marginTop: '0.25rem' }}>
          {scheduleMode === 'rule-based' 
            ? 'Breaks trigger based on cumulative work time (sitting + standing only)'
            : 'Activities follow the exact sequence defined below. The cycle repeats after the final step.'}
        </p>
      </div>

      {/* Flow Builder (only shown in flow-based mode) */}
      {scheduleMode === 'flow-based' && (
        <div className="form-group">
          <label className="form-label">Flow Steps</label>
          <p className="text-muted" style={{ fontSize: '0.75rem', marginBottom: '0.5rem', padding: '0.5rem', backgroundColor: 'rgba(59, 130, 246, 0.1)', borderRadius: '4px', border: '1px solid rgba(59, 130, 246, 0.2)' }}>
            💡 In Flow Mode, activities follow the exact sequence defined below. The cycle repeats after the final step.
          </p>
          {flowValidationErrors.length > 0 && (
            <div style={{ color: '#ef4444', fontSize: '0.75rem', marginBottom: '0.5rem' }}>
              {flowValidationErrors.map((err, i) => (
                <div key={i}>⚠ {err}</div>
              ))}
            </div>
          )}
          <div className="flow-steps" style={{ display: 'flex', flexDirection: 'column', gap: '0.5rem' }}>
            {flowSteps.map((step, index) => (
              <React.Fragment key={step.id}>
              <div 
                className="flow-step"
                draggable
                onDragStart={(e) => handleDragStart(e, index)}
                onDragEnd={handleDragEnd}
                onDragOver={(e) => handleDragOver(e, index)}
                onDragLeave={handleDragLeave}
                onDrop={(e) => handleDrop(e, index)}
                style={{ 
                  display: 'flex', 
                  alignItems: 'center', 
                  gap: '0.5rem',
                  padding: '0.5rem',
                  background: dragOverIndex === index ? 'var(--primary-hover)' : 'var(--bg-secondary)',
                  borderRadius: '0.375rem',
                  cursor: 'grab',
                  transition: 'background 0.15s ease',
                  border: dragOverIndex === index ? '2px dashed var(--primary)' : '2px solid transparent',
                }}
              >
                {/* Drag handle */}
                <span 
                  style={{ 
                    width: '1.5rem', 
                    textAlign: 'center', 
                    color: 'var(--text-muted)',
                    cursor: 'grab',
                    fontSize: '1rem',
                    userSelect: 'none',
                  }}
                  title="Drag to reorder"
                >
                  ⋮⋮
                </span>
                <span style={{ width: '1.5rem', textAlign: 'center', color: 'var(--text-muted)' }}>
                  {index + 1}.
                </span>
                <span style={{ minWidth: '8rem', fontWeight: 500, color: step.type === 'custom' ? (step.color || '#14b8a6') : 'var(--text-muted)', fontSize: '0.85rem' }}>
                  {getFlowStepDisplayName(step.type, step.label)}
                </span>
                <input
                  type="text"
                  value={step.label || ''}
                  onChange={(e) => handleFlowStepLabelChange(index, e.target.value)}
                  placeholder="Custom label (optional)"
                  style={{ flex: 1, padding: '0.35rem 0.5rem', fontSize: '0.85rem', minWidth: '8rem' }}
                  className="form-input"
                  draggable={false}
                  maxLength={50}
                />
                <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
                  <input
                    type="text"
                    inputMode="numeric"
                    pattern="[0-9]*"
                    value={secondsToHMS(step.durationSeconds).h}
                    onChange={(e) => handleHMSChange(index, 'h', parseInt(e.target.value, 10) || 0)}
                    style={{ width: '3.5rem', textAlign: 'center', padding: '0.5rem' }}
                    className="form-input"
                    placeholder="0"
                    draggable={false}
                  />
                  <span style={{ color: 'var(--text-muted)', fontSize: '0.85rem', fontWeight: 500 }}>h</span>
                  <input
                    type="text"
                    inputMode="numeric"
                    pattern="[0-9]*"
                    value={secondsToHMS(step.durationSeconds).m}
                    onChange={(e) => handleHMSChange(index, 'm', Math.min(59, parseInt(e.target.value, 10) || 0))}
                    style={{ width: '3.5rem', textAlign: 'center', padding: '0.5rem' }}
                    className="form-input"
                    placeholder="0"
                    draggable={false}
                  />
                  <span style={{ color: 'var(--text-muted)', fontSize: '0.85rem', fontWeight: 500 }}>m</span>
                  <input
                    type="text"
                    inputMode="numeric"
                    pattern="[0-9]*"
                    value={secondsToHMS(step.durationSeconds).s}
                    onChange={(e) => handleHMSChange(index, 's', Math.min(59, parseInt(e.target.value, 10) || 0))}
                    style={{ width: '3.5rem', textAlign: 'center', padding: '0.5rem' }}
                    className="form-input"
                    placeholder="0"
                    draggable={false}
                  />
                  <span style={{ color: 'var(--text-muted)', fontSize: '0.85rem', fontWeight: 500 }}>s</span>
                </div>
                <button
                  type="button"
                  onClick={() => handleRemoveFlowStep(index)}
                  className="btn btn-secondary"
                  style={{ padding: '0.25rem 0.5rem', fontSize: '0.75rem', color: '#ef4444' }}
                  title="Remove"
                  draggable={false}
                >
                  ✕
                </button>
              </div>
              {/* Custom step configuration panel */}
              {step.type === 'custom' && (
                <div style={{
                  marginLeft: '3rem',
                  padding: '0.5rem 0.75rem',
                  background: 'rgba(20, 184, 166, 0.05)',
                  borderRadius: '0.375rem',
                  border: '1px solid rgba(20, 184, 166, 0.15)',
                  display: 'flex',
                  flexWrap: 'wrap',
                  gap: '0.75rem',
                  alignItems: 'center',
                  fontSize: '0.8rem',
                }}>
                  <label style={{ display: 'flex', alignItems: 'center', gap: '0.3rem', cursor: 'pointer' }}>
                    <input
                      type="checkbox"
                      checked={step.showOverlay ?? true}
                      onChange={(e) => handleCustomStepPropChange(index, 'showOverlay', e.target.checked)}
                    />
                    Show Overlay
                  </label>
                  <label style={{ display: 'flex', alignItems: 'center', gap: '0.3rem', cursor: 'pointer' }}>
                    <input
                      type="checkbox"
                      checked={step.allowPause ?? false}
                      onChange={(e) => handleCustomStepPropChange(index, 'allowPause', e.target.checked)}
                    />
                    Allow Pause
                  </label>
                  <label style={{ display: 'flex', alignItems: 'center', gap: '0.3rem', cursor: 'pointer' }}>
                    <input
                      type="checkbox"
                      checked={step.strictMode ?? false}
                      onChange={(e) => handleCustomStepPropChange(index, 'strictMode', e.target.checked)}
                    />
                    Strict Mode
                  </label>
                  <label style={{ display: 'flex', alignItems: 'center', gap: '0.3rem', cursor: 'pointer' }}>
                    <input
                      type="checkbox"
                      checked={step.countsAsWork ?? false}
                      onChange={(e) => handleCustomStepPropChange(index, 'countsAsWork', e.target.checked)}
                    />
                    Counts as Work
                  </label>
                  <label style={{ display: 'flex', alignItems: 'center', gap: '0.3rem' }}>
                    Color:
                    <input
                      type="color"
                      value={step.color || '#14b8a6'}
                      onChange={(e) => handleCustomStepPropChange(index, 'color', e.target.value)}
                      style={{ width: '2rem', height: '1.5rem', padding: 0, border: 'none', cursor: 'pointer' }}
                    />
                  </label>
                  <input
                    type="text"
                    value={step.message || ''}
                    onChange={(e) => handleCustomStepPropChange(index, 'message', e.target.value || undefined)}
                    placeholder="Overlay message (optional)"
                    style={{ flex: 1, minWidth: '10rem', padding: '0.3rem 0.5rem', fontSize: '0.8rem' }}
                    className="form-input"
                    maxLength={100}
                  />
                </div>
              )}
            </React.Fragment>
            ))}
          </div>
          <div style={{ marginTop: '0.5rem' }}>
            <label className="form-label" style={{ fontSize: '0.75rem' }}>Add Step:</label>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.25rem' }}>
              {FLOW_STEP_TYPES.map((type) => (
                <button
                  key={type}
                  type="button"
                  onClick={() => handleAddFlowStep(type)}
                  className="btn btn-secondary"
                  style={{ fontSize: '0.75rem', padding: '0.25rem 0.5rem' }}
                >
                  + {getFlowStepDisplayName(type)}
                </button>
              ))}
            </div>
          </div>
          <p className="text-muted" style={{ fontSize: '0.75rem', marginTop: '0.5rem' }}>
            Long breaks still trigger based on cumulative work time if enabled below.
          </p>
        </div>
      )}

      {scheduleMode === 'flow-based' && <>
        {renderBreakPostpone('shortBreak')}
        {renderTransitionPostpone()}
      </>}

      {/* Sit/Stand Durations (only shown in rule-based mode) */}
      {scheduleMode === 'rule-based' && (
        <>
          <div className="form-row">
            <div className="form-group">
              <label className="form-label">Sit Duration (minutes)</label>
              <input
                type="number"
                className="form-input"
                value={formData.sitMinutes}
                onChange={(e) => handleChange('sitMinutes', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
                onBlur={(e) => !e.target.value && handleChange('sitMinutes', 1)}
                min="1"
                required
              />
            </div>
            <div className="form-group">
              <label className="form-label">Stand Duration (minutes)</label>
              <input
                type="number"
                className="form-input"
                value={formData.standMinutes}
                onChange={(e) => handleChange('standMinutes', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
                onBlur={(e) => !e.target.value && handleChange('standMinutes', 1)}
                min="1"
                required
              />
            </div>
          </div>

          {/* Transition Durations */}
          <div className="form-row">
            <div className="form-group">
              <label className="form-label">Sit→Stand Transition (seconds)</label>
              <input
                type="number"
                className="form-input"
                value={formData.sitToStandTransitionSeconds ?? 60}
                onChange={(e) => handleChange('sitToStandTransitionSeconds', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
                onBlur={(e) => !e.target.value && handleChange('sitToStandTransitionSeconds', 60)}
                min="10"
                required
              />
            </div>
            <div className="form-group">
              <label className="form-label">Stand→Sit Transition (seconds)</label>
              <input
                type="number"
                className="form-input"
                value={formData.standToSitTransitionSeconds ?? 60}
                onChange={(e) => handleChange('standToSitTransitionSeconds', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
                onBlur={(e) => !e.target.value && handleChange('standToSitTransitionSeconds', 60)}
                min="10"
                required
              />
            </div>
          </div>

          {/* Transition Pause Toggle */}
          <div className="form-group">
            <label className="form-checkbox">
              <input
                type="checkbox"
                checked={transitionAllowPause}
                onChange={(e) => setTransitionAllowPause(e.target.checked)}
              />
              Allow Pause on Transitions
            </label>
            <p className="text-muted" style={{ fontSize: '0.75rem', marginTop: '0.25rem' }}>
              Show a pause button on the transition overlay so you can take your time adjusting your desk.
            </p>
          </div>

          {renderTransitionPostpone()}

          {/* Short Break */}
          <div className="form-group">
            <label className="form-checkbox">
              <input
                type="checkbox"
                checked={formData.shortBreakEnabled ?? true}
                onChange={(e) => handleChange('shortBreakEnabled', e.target.checked)}
              />
              Enable Short Breaks
            </label>
          </div>
          {formData.shortBreakEnabled && (
            <>
              <div className="form-row">
                <div className="form-group">
                  <label className="form-label">Short Break Every (work minutes)</label>
                  <input
                    type="number"
                    className="form-input"
                    value={formData.shortBreakEveryMinutes ?? 60}
                    onChange={(e) => handleChange('shortBreakEveryMinutes', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
                    onBlur={(e) => !e.target.value && handleChange('shortBreakEveryMinutes', 60)}
                    min="1"
                  />
                </div>
                <div className="form-group">
                  <label className="form-label">Short Break Duration (minutes)</label>
                  <input
                    type="number"
                    className="form-input"
                    value={formData.shortBreakDurationMinutes ?? 5}
                    onChange={(e) => handleChange('shortBreakDurationMinutes', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
                    onBlur={(e) => !e.target.value && handleChange('shortBreakDurationMinutes', 5)}
                    min="1"
                  />
                </div>
              </div>
              <p className="text-muted" style={{ fontSize: '0.7rem', marginTop: '-0.25rem' }}>
                Work time = sitting + standing only. Transitions and breaks don't count unless configured below.
              </p>
            </>
          )}
          {renderBreakPostpone('shortBreak')}
        </>
      )}

      {/* Long Break */}
      <div className="form-group">
        <label className="form-checkbox">
          <input
            type="checkbox"
            checked={formData.longBreakEnabled ?? true}
            onChange={(e) => handleChange('longBreakEnabled', e.target.checked)}
          />
          Enable Long Breaks
        </label>
      </div>
      {formData.longBreakEnabled && (
        <>
          <div className="form-row">
            <div className="form-group">
              <label className="form-label">Long Break Every (work minutes)</label>
              <input
                type="number"
                className="form-input"
                value={formData.longBreakEveryMinutes ?? 150}
                onChange={(e) => handleChange('longBreakEveryMinutes', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
                onBlur={(e) => !e.target.value && handleChange('longBreakEveryMinutes', 150)}
                min="1"
              />
            </div>
            <div className="form-group">
              <label className="form-label">Long Break Duration (minutes)</label>
              <input
                type="number"
                className="form-input"
                value={formData.longBreakDurationMinutes ?? 15}
                onChange={(e) => handleChange('longBreakDurationMinutes', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
                onBlur={(e) => !e.target.value && handleChange('longBreakDurationMinutes', 15)}
                min="1"
              />
            </div>
          </div>
        </>
      )}

      {renderBreakPostpone('longBreak')}

      <section className="schedule-option-group" data-section="mega-break">
      <h4>Mega Break</h4>
      <div className="form-group">
        <label className="form-checkbox">
          <input type="checkbox" checked={formData.megaBreak?.enabled ?? false}
            onChange={e => updateMegaBreak({ enabled: e.target.checked })} />
          Enable Mega Breaks
        </label>
      </div>
      {formData.megaBreak?.enabled && (
        <>
          <div className="form-row">
            <div className="form-group">
              <label className="form-label">Break Name</label>
              <input className="form-input" type="text" maxLength={50}
                value={formData.megaBreak.name}
                onChange={e => updateMegaBreak({ name: e.target.value })} />
            </div>
            <div className="form-group">
              <label className="form-label">Every (work minutes)</label>
              <input className="form-input" type="number" min="1"
                value={formData.megaBreak.everyMinutes}
                onChange={e => updateMegaBreak({ everyMinutes: Number(e.target.value) })}
                onBlur={e => { if (!Number.isFinite(Number(e.target.value)) || Number(e.target.value) < 1) updateMegaBreak({ everyMinutes: 240 }); }} />
            </div>
          </div>
          <div className="form-group">
            <label className="form-label">Duration</label>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.5rem' }}>
              {MEGA_BREAK_DURATION_TILES.map(minutes => (
                <button key={minutes} type="button"
                  className={`btn ${formData.megaBreak?.durationMinutes === minutes ? 'btn-primary' : 'btn-secondary'}`}
                  onClick={() => updateMegaBreak({ durationMinutes: minutes })}>
                  {minutes < 60 ? `${minutes} min` : '1 hr'}
                </button>
              ))}
            </div>
          </div>
          <div className="form-group">
            <label className="form-checkbox">
              <input type="checkbox" checked={formData.megaBreak.strictModeEnabled}
                onChange={e => updateMegaBreak({ strictModeEnabled: e.target.checked })} />
              Strict Mega Break
            </label>
            <p className="text-muted">Prevents closing or marking the break done early. Skip and Postpone are controlled separately.</p>
          </div>
          <div className="form-group">
            <label className="form-checkbox">
              <input type="checkbox" checked={formData.megaBreak.allowPostpone}
                onChange={e => updateMegaBreak({ allowPostpone: e.target.checked })} />
              Allow Mega Break Postpone
            </label>
            <p className="text-muted">Allow delaying the break, including in Semi-Strict Focus, subject to the daily limit.</p>
          </div>
          {!formData.megaBreak.allowPostpone && <p className="text-muted">Turn on Mega Break postponement to use these settings.</p>}
          <fieldset className="dependent-settings" disabled={!formData.megaBreak.allowPostpone}>
              <div className="form-group">
                <label className="form-label">Mega Break postpone durations</label>
                <div style={{ display: 'flex', flexWrap: 'wrap', gap: '0.5rem' }}>
                  {POSTPONE_DURATION_PRESETS.map(minutes => {
                    const selected = withTwoMinutePostpone(formData.megaBreak?.postponeOptionsMinutes).includes(minutes);
                    return (
                      <button key={minutes} type="button" className={`btn ${selected ? 'btn-primary' : 'btn-secondary'}`} disabled={minutes === 2 || (formData.megaBreak?.maxPostponesPerDay ?? 0) <= 0}
                        aria-pressed={selected}
                        onClick={() => {
                          if (minutes === 2) return;
                          const options = withTwoMinutePostpone(formData.megaBreak?.postponeOptionsMinutes);
                          const next = selected ? options.filter(option => option !== minutes) : [...options, minutes];
                          updateMegaBreak({ postponeOptionsMinutes: next.length ? next : options });
                        }}>
                        {minutes === 60 ? '1 hr' : `${minutes} min`}
                      </button>
                    );
                  })}
                </div>
                {(formData.megaBreak.maxPostponesPerDay ?? 0) <= 0 && <p className="text-muted">Set a daily limit above zero to use these durations.</p>}
              </div>
              <div className="form-group">
                <label className="form-label">Max Mega Break Postpones Per Day</label>
                <input type="number" className="form-input" min="0" max={MAX_DAILY_ACTION_COUNT}
                  value={formData.megaBreak.maxPostponesPerDay}
                  onChange={e => updateMegaBreak({ maxPostponesPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, Number(e.target.value))) })} />
              </div>
          </fieldset>
          <div className="form-group">
            <label className="form-checkbox"><input type="checkbox" checked={formData.megaBreak.allowSkip ?? true}
              onChange={e => updateMegaBreak({ allowSkip: e.target.checked })} /> Allow Mega Break Skip</label>
            <label className="form-label" htmlFor="megaBreak-skip-limit">Max Mega Break Skips Per Day</label>
            <input id="megaBreak-skip-limit" type="number" className="form-input" min="0" max={MAX_DAILY_ACTION_COUNT} disabled={formData.megaBreak.allowSkip === false}
              value={formData.megaBreak.maxSkipsPerDay}
              onChange={e => updateMegaBreak({ maxSkipsPerDay: Math.min(MAX_DAILY_ACTION_COUNT, Math.max(0, Number(e.target.value))) })} />
          </div>
        </>
      )}
      </section>

      {(formData.longBreakEnabled || formData.megaBreak?.enabled) && (
        <div style={{ marginTop: '0.5rem', padding: '0.75rem', background: 'var(--bg-secondary)', borderRadius: '0.375rem' }}>
          <p className="form-label" style={{ marginBottom: '0.5rem' }}>Count toward cumulative work time:</p>
          <div style={{ display: 'flex', gap: '1.5rem' }}>
            <label className="form-checkbox">
              <input type="checkbox" checked={formData.transitionsCountAsCumulativeWork ?? true}
                onChange={e => handleChange('transitionsCountAsCumulativeWork', e.target.checked)} />
              Transitions
            </label>
            <label className="form-checkbox">
              <input type="checkbox" checked={formData.shortBreaksCountAsCumulativeWork ?? true}
                onChange={e => handleChange('shortBreaksCountAsCumulativeWork', e.target.checked)} />
              Short Breaks
            </label>
          </div>
          <p className="text-muted" style={{ fontSize: '0.7rem', marginTop: '0.25rem' }}>
            Checked items count toward long and Mega Break trigger thresholds when those activities are present.
          </p>
        </div>
      )}

      {/* Break Spacing - prevents back-to-back breaks (e.g. long break right after/before a short break) */}
      <div className="form-group">
        <label className="form-label">Minimum Gap Between Breaks (minutes)</label>
        <input
          type="number"
          className="form-input"
          value={formData.minBreakGapMinutes ?? 0}
          disabled={!formData.longBreakEnabled && !formData.megaBreak?.enabled}
          onChange={(e) => handleChange('minBreakGapMinutes', e.target.value === '' ? '' : parseInt(e.target.value, 10))}
          onBlur={(e) => !e.target.value && handleChange('minBreakGapMinutes', 0)}
          min="0"
        />
        <p className="text-muted" style={{ fontSize: '0.7rem', marginTop: '0.25rem' }}>
          Prevents two breaks firing back-to-back. A due Long or Mega Break is deferred after a recent
          lower-tier break; a flow Short Break is skipped after a recent Long or Mega Break. Set to 0 to disable.
        </p>
        {!formData.longBreakEnabled && !formData.megaBreak?.enabled && <p className="text-muted">Enable Long or Mega Breaks to use break spacing.</p>}
        {scheduleMode === 'rule-based' &&
          (formData.minBreakGapMinutes ?? 0) > 0 &&
          (formData.minBreakGapMinutes ?? 0) >= (formData.shortBreakEveryMinutes ?? 60) && (
            <p style={{ fontSize: '0.7rem', marginTop: '0.25rem', color: '#f59e0b' }}>
              ⚠️ This gap is ≥ your short break interval ({formData.shortBreakEveryMinutes ?? 60} min).
              A new short break will always happen before the gap elapses, so the long break may be
              deferred for a very long time. Consider setting this below your short break interval.
            </p>
        )}
        {scheduleMode === 'flow-based' && (formData.minBreakGapMinutes ?? 0) > 0 && (
          <p style={{ fontSize: '0.7rem', marginTop: '0.25rem', color: '#f59e0b' }}>
            ⚠️ In Flow Mode, keep this gap shorter than the time it takes your flow to complete one full
            cycle (Sit → Transition → Stand → Transition → Short Break). If it's longer, the long break
            may be deferred for a while (it will still eventually fire).
          </p>
        )}
      </div>

      {/* Strict Mode */}
      <div className="form-group">
        <label className="form-checkbox">
          <input
            type="checkbox"
            checked={formData.strictModeEnabled ?? true}
            onChange={(e) => handleChange('strictModeEnabled', e.target.checked)}
          />
          Enable Strict Mode for activities and transitions
        </label>
        <p className="text-muted" style={{ fontSize: '0.75rem', marginTop: '0.25rem' }}>
          Activity and transition overlays cannot be dismissed early. Configure each break's Strict setting above.
        </p>
      </div>

      {/* No Skip Mode */}
      <div className="form-group">
        <label className="form-checkbox">
          <input
            type="checkbox"
            checked={formData.noSkipEnabled ?? false}
            onChange={(e) => handleChange('noSkipEnabled', e.target.checked)}
          />
          Disable activity skip
        </label>
        <p className="text-muted" style={{ fontSize: '0.75rem', marginTop: '0.25rem' }}>
          Prevents skipping work activities and transitions. Each break has its own Skip setting above.
        </p>
      </div>

      {/* Auto Start Next Activity */}
      <div className="form-group">
        <label className="form-checkbox">
          <input
            type="checkbox"
            checked={formData.autoStartNextActivity ?? true}
            onChange={(e) => handleChange('autoStartNextActivity', e.target.checked)}
          />
          Auto-start next activity
        </label>
        <p className="text-muted" style={{ fontSize: '0.75rem', marginTop: '0.25rem' }}>
          When disabled, the timer pauses after each activity ends and waits for you to manually start the next one
        </p>
      </div>


      {/* ── Focus Sessions ── */}
      <div className="form-group" style={{ borderTop: '1px solid var(--border-color)', paddingTop: '1.25rem', marginTop: '0.5rem' }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '0.75rem' }}>
          <div>
            <label className="form-label" style={{ marginBottom: 0 }}>🔒 Focus Sessions</label>
            <p className="text-muted" style={{ fontSize: '0.72rem', marginTop: '0.2rem' }}>
              Time blocks where the app takes over the entire screen. No other app is accessible. Breaks still run normally inside.
            </p>
          </div>
          <button
            type="button"
            className="btn btn-primary"
            style={{ fontSize: '0.8rem', padding: '0.35rem 0.75rem', whiteSpace: 'nowrap', marginLeft: '1rem' }}
            onClick={() => setFocusSessionForm({ open: true, editId: null, name: '', mode: 'strict', startTime: '09:00', endTime: '17:00', daysOfWeek: [1,2,3,4,5], dateMode: 'recurring', dates: [], enabled: true })}
          >
            + Add Session
          </button>
        </div>

        {/* Session list */}
        {focusSessions.length === 0 ? (
          <p className="text-muted" style={{ fontSize: '0.8rem', fontStyle: 'italic' }}>No focus sessions configured.</p>
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: '0.5rem' }}>
            {focusSessions.map((fs) => (
              <div key={fs.id} style={{
                display: 'flex', alignItems: 'center', justifyContent: 'space-between',
                padding: '0.6rem 0.85rem',
                borderRadius: '6px',
                background: fs.enabled ? 'rgba(99,102,241,0.08)' : 'rgba(255,255,255,0.03)',
                border: `1px solid ${fs.enabled ? 'rgba(99,102,241,0.3)' : 'var(--border-color)'}`,
              }}>
                <div style={{ display: 'flex', flexDirection: 'column', gap: '0.15rem' }}>
                  <span style={{ fontWeight: 600, fontSize: '0.85rem', color: fs.enabled ? '#a5b4fc' : 'var(--text-muted)' }}>
                    {fs.name || 'Unnamed'}
                  </span>
                  <span style={{ fontSize: '0.75rem', color: 'var(--text-muted)' }}>
                    {fs.startTime} – {fs.endTime}
                    {' · '}
                    {fs.mode === 'semi-strict' ? 'Semi-Strict' : 'Strict'}
                    {' · '}
                    {fs.dates && fs.dates.length > 0
                      ? fs.dates.join(', ')
                      : fs.daysOfWeek.length === 0 || fs.daysOfWeek.length === 7
                      ? 'Every day'
                      : fs.daysOfWeek.map(d => ['Su','Mo','Tu','We','Th','Fr','Sa'][d]).join(', ')}
                    {!fs.enabled && <span style={{ marginLeft: '0.4rem', opacity: 0.6 }}>(disabled)</span>}
                    {fs.dates && fs.dates.length > 0 && fs.dates.every(d => d < new Date().toISOString().slice(0, 10)) && (
                      <span style={{ marginLeft: '0.4rem', color: '#f87171', opacity: 0.8 }}>(expired)</span>
                    )}
                  </span>
                </div>
                <div style={{ display: 'flex', gap: '0.4rem' }}>
                  <button type="button" className="btn btn-secondary" style={{ fontSize: '0.75rem', padding: '0.25rem 0.6rem' }}
                    onClick={() => setFocusSessionForm({ open: true, editId: fs.id, name: fs.name, mode: fs.mode ?? 'strict', startTime: fs.startTime, endTime: fs.endTime, daysOfWeek: fs.daysOfWeek, dateMode: (fs.dates && fs.dates.length > 0) ? 'specific' : 'recurring', dates: fs.dates ?? [], enabled: fs.enabled })}
                  >Edit</button>
                  <button type="button" className="btn btn-secondary" style={{ fontSize: '0.75rem', padding: '0.25rem 0.6rem', color: '#f87171', borderColor: 'rgba(248,113,113,0.3)' }}
                    onClick={() => setFocusSessions(prev => prev.filter(s => s.id !== fs.id))}
                  >Remove</button>
                </div>
              </div>
            ))}
          </div>
        )}

        {/* Inline editor */}
        {focusSessionForm.open && (
          <div style={{
            marginTop: '0.75rem', padding: '1rem',
            borderRadius: '8px',
            background: 'rgba(99,102,241,0.06)',
            border: '1px solid rgba(99,102,241,0.25)',
            display: 'flex', flexDirection: 'column', gap: '0.75rem',
          }}>
            <span style={{ fontWeight: 600, fontSize: '0.85rem' }}>
              {focusSessionForm.editId ? 'Edit Focus Session' : 'New Focus Session'}
            </span>

            {/* Name */}
            <div style={{ display: 'flex', flexDirection: 'column', gap: '0.25rem' }}>
              <label style={{ fontSize: '0.78rem', color: 'var(--text-muted)' }}>Name</label>
              <input className="form-input" type="text" placeholder="e.g., Deep Work"
                value={focusSessionForm.name}
                onChange={e => setFocusSessionForm(f => ({ ...f, name: e.target.value }))}
              />
            </div>

            {/* Focus behavior */}
            <div style={{ display: 'flex', flexDirection: 'column', gap: '0.25rem' }}>
              <label style={{ fontSize: '0.78rem', color: 'var(--text-muted)' }}>Focus behavior</label>
              <select
                className="form-input"
                value={focusSessionForm.mode}
                onChange={e => setFocusSessionForm(f => ({ ...f, mode: e.target.value as 'strict' | 'semi-strict' }))}
              >
                <option value="strict">Strict</option>
                <option value="semi-strict">Semi-Strict</option>
              </select>
            </div>

            {/* Time range */}
            <div style={{ display: 'flex', gap: '0.75rem' }}>
              <div style={{ flex: 1, display: 'flex', flexDirection: 'column', gap: '0.25rem' }}>
                <label style={{ fontSize: '0.78rem', color: 'var(--text-muted)' }}>Start Time</label>
                <input className="form-input" type="time"
                  value={focusSessionForm.startTime}
                  onChange={e => setFocusSessionForm(f => ({ ...f, startTime: e.target.value }))}
                />
              </div>
              <div style={{ flex: 1, display: 'flex', flexDirection: 'column', gap: '0.25rem' }}>
                <label style={{ fontSize: '0.78rem', color: 'var(--text-muted)' }}>End Time</label>
                <input className="form-input" type="time"
                  value={focusSessionForm.endTime}
                  onChange={e => setFocusSessionForm(f => ({ ...f, endTime: e.target.value }))}
                />
              </div>
            </div>

            {/* Schedule mode toggle: recurring vs specific dates */}
            <div style={{ display: 'flex', flexDirection: 'column', gap: '0.4rem' }}>
              <label style={{ fontSize: '0.78rem', color: 'var(--text-muted)' }}>When</label>
              <div style={{ display: 'flex', gap: '0.5rem' }}>
                {(['recurring', 'specific'] as const).map(mode => (
                  <button key={mode} type="button"
                    className={`btn ${focusSessionForm.dateMode === mode ? 'btn-primary' : 'btn-secondary'}`}
                    style={{ fontSize: '0.78rem', padding: '0.25rem 0.75rem' }}
                    onClick={() => setFocusSessionForm(f => ({ ...f, dateMode: mode }))}
                  >
                    {mode === 'recurring' ? '🔁 Recurring days' : '📅 Specific dates'}
                  </button>
                ))}
              </div>

              {focusSessionForm.dateMode === 'recurring' ? (
                <div>
                  <label style={{ fontSize: '0.75rem', color: 'var(--text-muted)' }}>Days (empty = every day)</label>
                  <div style={{ display: 'flex', gap: '0.4rem', flexWrap: 'wrap', marginTop: '0.3rem' }}>
                    {['Su','Mo','Tu','We','Th','Fr','Sa'].map((label, dow) => (
                      <button key={dow} type="button"
                        className={`day-toggle ${focusSessionForm.daysOfWeek.includes(dow) ? 'selected' : ''}`}
                        onClick={() => setFocusSessionForm(f => ({
                          ...f,
                          daysOfWeek: f.daysOfWeek.includes(dow)
                            ? f.daysOfWeek.filter(d => d !== dow)
                            : [...f.daysOfWeek, dow].sort(),
                        }))}
                      >{label}</button>
                    ))}
                  </div>
                </div>
              ) : (
                <div style={{ display: 'flex', flexDirection: 'column', gap: '0.4rem' }}>
                  <label style={{ fontSize: '0.75rem', color: 'var(--text-muted)' }}>Pick one or more dates</label>
                  <input
                    type="date"
                    className="form-input"
                    style={{ maxWidth: '180px' }}
                    min={new Date().toISOString().slice(0, 10)}
                    onChange={e => {
                      const val = e.target.value;
                      if (!val) return;
                      setFocusSessionForm(f => ({
                        ...f,
                        dates: f.dates.includes(val) ? f.dates : [...f.dates, val].sort(),
                      }));
                      e.target.value = ''; // reset picker so user can add another
                    }}
                  />
                  {focusSessionForm.dates.length > 0 && (
                    <div style={{ display: 'flex', gap: '0.35rem', flexWrap: 'wrap' }}>
                      {focusSessionForm.dates.map(d => (
                        <span key={d} style={{
                          display: 'inline-flex', alignItems: 'center', gap: '0.3rem',
                          background: 'rgba(99,102,241,0.15)', border: '1px solid rgba(99,102,241,0.35)',
                          borderRadius: '6px', padding: '0.15rem 0.5rem', fontSize: '0.78rem',
                        }}>
                          {d}
                          <button type="button"
                            style={{ background: 'none', border: 'none', cursor: 'pointer', color: '#f87171', padding: 0, lineHeight: 1 }}
                            onClick={() => setFocusSessionForm(f => ({ ...f, dates: f.dates.filter(x => x !== d) }))}
                          >✕</button>
                        </span>
                      ))}
                    </div>
                  )}
                  {focusSessionForm.dates.length === 0 && (
                    <p style={{ fontSize: '0.73rem', color: '#f87171', margin: 0 }}>⚠ Add at least one date.</p>
                  )}
                </div>
              )}
            </div>

            {/* Enabled toggle */}
            <label className="form-checkbox" style={{ fontSize: '0.82rem' }}>
              <input type="checkbox" checked={focusSessionForm.enabled}
                onChange={e => setFocusSessionForm(f => ({ ...f, enabled: e.target.checked }))}
              />
              Enabled
            </label>

            {/* Validation warnings */}
            {focusSessionForm.startTime >= focusSessionForm.endTime && (
              <p style={{ fontSize: '0.75rem', color: '#f87171', margin: 0 }}>⚠ End time must be after start time.</p>
            )}
            {focusSessionForm.startTime < focusSessionForm.endTime && (() => {
              // Bounds check: handles overnight schedules (endTime < startTime = crosses midnight)
              const schedStart = formData.startTime;
              const schedEnd = formData.endTime;
              const fsStart = focusSessionForm.startTime;
              const fsEnd = focusSessionForm.endTime;
              const isOvernightSchedule = schedEnd <= schedStart;
              const inBounds = isOvernightSchedule
                ? (fsStart >= schedStart || fsEnd <= schedEnd)  // session fits in either half
                : (fsStart >= schedStart && fsEnd <= schedEnd); // simple range check
              return !inBounds ? (
                <p style={{ fontSize: '0.75rem', color: '#f87171', margin: 0 }}>
                  ⚠ Focus session must be within the schedule time ({schedStart} – {schedEnd}).
                </p>
              ) : null;
            })()}
            {focusSessionForm.startTime < focusSessionForm.endTime && (() => {
              const timeOverlaps = (s: FocusSession) =>
                focusSessionForm.startTime < s.endTime && focusSessionForm.endTime > s.startTime;
              const overlap = focusSessions.find(s => {
                if (s.id === focusSessionForm.editId) return false;
                if (!timeOverlaps(s)) return false;
                if (focusSessionForm.dateMode === 'specific') {
                  // Specific-date: overlap only if other session shares at least one date
                  const otherDates = s.dates ?? [];
                  if (otherDates.length > 0) return focusSessionForm.dates.some(d => otherDates.includes(d));
                  // Specific vs recurring: check if any of our dates fall on a matching day-of-week
                  return focusSessionForm.dates.some(d => {
                    const dow = new Date(d + 'T00:00:00').getDay();
                    return s.daysOfWeek.length === 0 || s.daysOfWeek.includes(dow);
                  });
                } else {
                  // Recurring: existing date-specific sessions — check if any date falls on our days
                  if (s.dates && s.dates.length > 0) {
                    return s.dates.some(d => {
                      const dow = new Date(d + 'T00:00:00').getDay();
                      return focusSessionForm.daysOfWeek.length === 0 || focusSessionForm.daysOfWeek.includes(dow);
                    });
                  }
                  const fsDays = focusSessionForm.daysOfWeek;
                  const sDays = s.daysOfWeek;
                  return fsDays.length === 0 || sDays.length === 0 || fsDays.some(d => sDays.includes(d));
                }
              });
              return overlap ? (
                <p style={{ fontSize: '0.75rem', color: '#f87171', margin: 0 }}>
                  ⚠ Overlaps with "{overlap.name || 'Unnamed'}" ({overlap.startTime} – {overlap.endTime}).
                </p>
              ) : null;
            })()}

            {/* Actions */}
            <div style={{ display: 'flex', gap: '0.5rem', justifyContent: 'flex-end' }}>
              <button type="button" className="btn btn-secondary" style={{ fontSize: '0.8rem' }}
                onClick={() => setFocusSessionForm(f => ({ ...f, open: false, editId: null }))}
              >Cancel</button>
              <button type="button" className="btn btn-primary" style={{ fontSize: '0.8rem' }}
                disabled={
                  !focusSessionForm.name.trim()
                  || focusSessionForm.startTime >= focusSessionForm.endTime
                  || (focusSessionForm.dateMode === 'specific' && focusSessionForm.dates.length === 0)
                  || (() => {
                    const schedStart = formData.startTime;
                    const schedEnd = formData.endTime;
                    const fsStart = focusSessionForm.startTime;
                    const fsEnd = focusSessionForm.endTime;
                    const isOvernightSchedule = schedEnd <= schedStart;
                    return isOvernightSchedule
                      ? !(fsStart >= schedStart || fsEnd <= schedEnd)
                      : !(fsStart >= schedStart && fsEnd <= schedEnd);
                  })()
                  || focusSessions.some(s => {
                    if (s.id === focusSessionForm.editId) return false;
                    if (!(focusSessionForm.startTime < s.endTime && focusSessionForm.endTime > s.startTime)) return false;
                    if (focusSessionForm.dateMode === 'specific') {
                      const otherDates = s.dates ?? [];
                      if (otherDates.length > 0) return focusSessionForm.dates.some(d => otherDates.includes(d));
                      return focusSessionForm.dates.some(d => {
                        const dow = new Date(d + 'T00:00:00').getDay();
                        return s.daysOfWeek.length === 0 || s.daysOfWeek.includes(dow);
                      });
                    }
                    if (s.dates && s.dates.length > 0) {
                      return s.dates.some(d => {
                        const dow = new Date(d + 'T00:00:00').getDay();
                        return focusSessionForm.daysOfWeek.length === 0 || focusSessionForm.daysOfWeek.includes(dow);
                      });
                    }
                    const fsDays = focusSessionForm.daysOfWeek;
                    const sDays = s.daysOfWeek;
                    return fsDays.length === 0 || sDays.length === 0 || fsDays.some(d => sDays.includes(d));
                  })
                }
                onClick={() => {
                  const { open, editId, dateMode, dates, daysOfWeek, ...rest } = focusSessionForm;
                  const sessionData: Omit<FocusSession, 'id'> = {
                    ...rest,
                    daysOfWeek: dateMode === 'specific' ? [] : daysOfWeek,
                    dates: dateMode === 'specific' ? dates : [],
                  };
                  if (editId) {
                    setFocusSessions(prev => prev.map(s => s.id === editId ? { ...s, ...sessionData } : s));
                  } else {
                    setFocusSessions(prev => [...prev, { id: uuidv4(), ...sessionData }]);
                  }
                  setFocusSessionForm(f => ({ ...f, open: false, editId: null }));
                }}
              >{focusSessionForm.editId ? 'Save Changes' : 'Add Session'}</button>
            </div>
          </div>
        )}
      </div>

      {/* Form Actions */}
      <div className="modal-footer">
        <button type="button" className="btn btn-secondary" onClick={onCancel}>
          Cancel
        </button>
        <button type="submit" className="btn btn-primary">
          {schedule ? 'Save Changes' : 'Create Schedule'}
        </button>
      </div>
    </form>
  );
}

export default ScheduleForm;
