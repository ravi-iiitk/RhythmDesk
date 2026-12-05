/**
 * RhythmDesk Overlay View
 * Fullscreen overlay for phase transitions and breaks
 * 
 * Phase 2: Added heartbeat response for overlay sync watchdog
 */

import React, { useEffect, useState, useCallback, useRef } from 'react';
import { TimerTick, UndoStatus, PhaseType, FocusSessionMode, DEFAULT_EXTEND_DURATION_OPTIONS, normalizePostponeDurationOptions, normalizeTransitionExtensionOptions } from '../../shared/types';
import { PHASE_DISPLAY_NAMES, PHASE_COLORS } from '../../shared/constants';
import { formatDuration, formatDurationHuman } from '../../shared/timeUtils';
import EmergencyAccess from './EmergencyAccess';

// Format current time as 12-hour format with seconds (e.g., 10:42:18 PM)
function formatCurrentTime(): string {
  const now = new Date();
  return now.toLocaleTimeString([], { 
    hour: '2-digit', 
    minute: '2-digit', 
    second: '2-digit',
    hour12: true 
  });
}

interface OverlayViewProps {
  tick: TimerTick | null;
  focusSession?: { name: string; mode?: FocusSessionMode | null } | null;
}

// Format minutes into human-readable format (e.g., "1h 15m" or "30m")
function formatPostponeMinutes(minutes: number): string {
  if (minutes <= 60) {
    return `${minutes}m`;
  }
  const hours = Math.floor(minutes / 60);
  const mins = minutes % 60;
  if (mins === 0) {
    return `${hours}h`;
  }
  return `${hours}h ${mins}m`;
}

function CompactDurationActions({
  options,
  onSelect,
  title,
  style,
  disabled = false,
  className,
  visibleCount = 3,
}: {
  options: number[];
  onSelect: (minutes: number) => void;
  title: (minutes: number) => string;
  style?: React.CSSProperties;
  disabled?: boolean;
  className?: string;
  visibleCount?: number;
}) {
  const [expanded, setExpanded] = useState(false);
  const ordered = [...new Set(options)].sort((a, b) => a - b);
  const visible = expanded ? ordered : ordered.slice(0, visibleCount);
  const hasMore = ordered.length > visibleCount;

  return (
    <div className={className} style={{ display: 'flex', alignItems: 'center', justifyContent: 'center', flexWrap: 'wrap', gap: '0.5rem' }}>
      {visible.map((minutes) => (
        <button
          key={minutes}
          className="btn btn-secondary"
          onClick={() => onSelect(minutes)}
          disabled={disabled}
          title={title(minutes)}
          style={style}
        >
          +{formatPostponeMinutes(minutes)}
        </button>
      ))}
      {hasMore && (
        <button
          type="button"
          className="btn btn-secondary"
          aria-expanded={expanded}
          onClick={() => setExpanded((value) => !value)}
          style={{ color: 'var(--text-muted)', borderColor: 'rgba(148,163,184,0.3)', fontSize: '0.85rem' }}
        >
          {expanded ? 'Less' : 'More'}
        </button>
      )}
    </div>
  );
}

// Phase-specific messages
const PHASE_MESSAGES: Record<PhaseType, string> = {
  'sit': 'Time to work while sitting',
  'stand': 'Time to work while standing',
  'sit-to-stand-transition': 'Stand up and adjust your desk',
  'stand-to-sit-transition': 'Sit down and adjust your desk',
  'short-break': 'Take a short break - stretch and rest your eyes',
  'long-break': 'Take a longer break - walk around and hydrate',
  'mega-break': 'Take time for an extended rest',
  'custom': 'Custom activity',
  'idle': 'No active schedule',
};

function OverlayView({ tick, focusSession }: OverlayViewProps) {
  // A paused activity does not end its focus window. Keep rendering that
  // window even when the normal work overlay would otherwise close.
  const focusOverlayActive = !!focusSession || tick?.focusSessionActive === true
    || tick?.officeFocusLock?.isActive === true;
  // Current time state - updates every second
  const [currentTime, setCurrentTime] = useState(formatCurrentTime());
  // Pause reminder state
  const [pauseReminderData, setPauseReminderData] = useState<{ pausedForMs: number; pausedAt: number } | null>(null);
  // When pause reminder was shown (for minimum display time before dismiss is allowed)
  const [pauseReminderShownAt, setPauseReminderShownAt] = useState<number | null>(null);
  // Water reminder state
  const [waterReminderActive, setWaterReminderActive] = useState(false);
  const [waterAutoDismissSec, setWaterAutoDismissSec] = useState(30);
  const [waterCountdown, setWaterCountdown] = useState<number | null>(null);
  const waterReminderDismissedRef = useRef(false);
  // Break extend minutes from settings (use first option)
  const [breakExtendMinutes, setBreakExtendMinutes] = useState(2);
  // All extend options from settings
  const [extendOptions, setExtendOptions] = useState<number[]>([...DEFAULT_EXTEND_DURATION_OPTIONS]);
  // Prepone options from settings
  const [preponeOptions, setPreponeOptions] = useState<number[]>([1, 2, 5]);
  const [undoStatus, setUndoStatus] = useState<UndoStatus | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [focusControlsExpanded, setFocusControlsExpanded] = useState(false);
  const [focusBreaksExpanded, setFocusBreaksExpanded] = useState(false);
  const [focusBreakMinutes, setFocusBreakMinutes] = useState('10');
  useEffect(() => {
    if (!focusOverlayActive) return;
    let active = true;
    const refresh = () => window.rhythmDesk.getUndoStatus().then(status => { if (active) setUndoStatus(status); }).catch(() => {});
    void refresh();
    const interval = setInterval(refresh, 1000);
    return () => { active = false; clearInterval(interval); };
  }, [focusOverlayActive]);
  // Update current time every second
  useEffect(() => {
    const interval = setInterval(() => {
      setCurrentTime(formatCurrentTime());
    }, 1000);
    return () => clearInterval(interval);
  }, []);

  // Listen for pause reminder events (from IPC)
  useEffect(() => {
    const cleanup = window.rhythmDesk.onShowPauseReminder((data) => {
      setPauseReminderData(data);
      setPauseReminderShownAt(Date.now());
    });
    return cleanup;
  }, []);

  // Also listen for pause reminder from resync snapshot (custom DOM event)
  // This handles the race condition where the overlay loads and receives
  // tick data (isPaused=true) before the SHOW_PAUSE_REMINDER IPC arrives.
  useEffect(() => {
    const handler = (e: Event) => {
      const detail = (e as CustomEvent).detail;
      if (detail && detail.pausedAt) {
        setPauseReminderData(detail);
        setPauseReminderShownAt(Date.now());
      }
    };
    window.addEventListener('rhythmdesk:pauseReminder', handler);
    return () => window.removeEventListener('rhythmdesk:pauseReminder', handler);
  }, []);

  // Fetch auto-dismiss seconds from settings
  useEffect(() => {
    window.rhythmDesk.getConfig()
      .then((config) => {
        const secs = config?.generalSettings?.waterReminderAutoDismissSeconds ?? 30;
        setWaterAutoDismissSec(secs);
      })
      .catch(() => {});
  }, []);

  // Listen for water reminder events
  useEffect(() => {
    const cleanup = window.rhythmDesk.onShowWaterReminder((data: any) => {
      if (data?.autoDismissed) {
        waterReminderDismissedRef.current = true;
        setWaterReminderActive(false);
        setWaterCountdown(null);
        return;
      }
      // Prefer autoDismissSec sent from main (authoritative), fall back to loaded setting
      const secs = (typeof data?.autoDismissSec === 'number' && data.autoDismissSec > 0)
        ? data.autoDismissSec
        : waterAutoDismissSec;
      waterReminderDismissedRef.current = false;
      setWaterAutoDismissSec(secs);
      setWaterReminderActive(true);
      setWaterCountdown(secs);
    });
    return cleanup;
  }, [waterAutoDismissSec]);

  // Countdown timer while water reminder is active
  useEffect(() => {
    if (!waterReminderActive || waterCountdown === null) return;
    if (waterCountdown <= 0) {
      waterReminderDismissedRef.current = true;
      setWaterReminderActive(false);
      setWaterCountdown(null);
      void window.rhythmDesk.dismissWaterReminder().catch(() => {});
      return;
    }
    const t = setTimeout(() => setWaterCountdown(c => (c !== null ? c - 1 : null)), 1000);
    return () => clearTimeout(t);
  }, [waterReminderActive, waterCountdown]);

  // Sync water reminder state from tick data (handles overlay recreation)
  // If tick says water reminder is active but our local state doesn't know, sync it
  useEffect(() => {
    if (tick?.waterReminderActive && !waterReminderActive && !waterReminderDismissedRef.current) {
      console.log('[OverlayView] Restoring water reminder state from tick');
      setWaterReminderActive(true);
      // Also start countdown — it was never started because the IPC event was missed
      if (waterCountdown === null) {
        setWaterCountdown(waterAutoDismissSec);
      }
    } else if (!tick?.waterReminderActive) {
      waterReminderDismissedRef.current = false;
    }
  }, [tick?.waterReminderActive, waterReminderActive, waterCountdown, waterAutoDismissSec]);

  // Emergency escape key - ALWAYS works to close overlay (even for water/pause reminders)
  // This prevents users from being locked out of their system
  useEffect(() => {
    const handleEmergencyEscape = (e: KeyboardEvent) => {
      // Ctrl+Shift+Escape = emergency close (works even in strict mode)
      if (e.ctrlKey && e.shiftKey && e.key === 'Escape') {
        console.log('[OverlayView] Emergency escape triggered');
        // Dismiss any active reminders
        if (waterReminderActive) {
          waterReminderDismissedRef.current = true;
          setWaterReminderActive(false);
          window.rhythmDesk.dismissWaterReminder();
        }
        if (pauseReminderData) {
          setPauseReminderData(null);
        }
        // Close overlay
        window.rhythmDesk.closeOverlay();
      }
      // Regular Escape for water reminder (since it has no strict mode)
      if (e.key === 'Escape' && waterReminderActive) {
        waterReminderDismissedRef.current = true;
        setWaterReminderActive(false);
        window.rhythmDesk.dismissWaterReminder();
      }
      // Regular Escape for pause reminder
      if (e.key === 'Escape' && pauseReminderData) {
        setPauseReminderData(null);
        window.rhythmDesk.dismissPauseReminder();
      }
    };
    window.addEventListener('keydown', handleEmergencyEscape);
    return () => window.removeEventListener('keydown', handleEmergencyEscape);
  }, [waterReminderActive, pauseReminderData]);

  // Fetch break extend minutes and prepone options from settings
  useEffect(() => {
    window.rhythmDesk.getConfig()
      .then((config) => {
        const extOptions = config?.generalSettings?.extendOptions;
        if (extOptions && extOptions.length > 0) {
          const normalized = normalizePostponeDurationOptions(extOptions, DEFAULT_EXTEND_DURATION_OPTIONS);
          setExtendOptions(normalized);
          setBreakExtendMinutes(2);
        } else if (config?.generalSettings?.breakExtendMinutes) {
          const fallback = config.generalSettings.breakExtendMinutes;
          setExtendOptions([fallback]);
          setBreakExtendMinutes(2);
        }
        const prepOptions = config?.generalSettings?.preponeOptions;
        if (prepOptions && prepOptions.length > 0) {
          setPreponeOptions(prepOptions);
        }
      })
      .catch((err) => {
        console.error('[OverlayView] Failed to fetch config:', err);
      });
  }, []);

  // Clear pause reminder when timer resumes
  useEffect(() => {
    if (tick?.isPaused === false && pauseReminderData) {
      setPauseReminderData(null);
    }
  }, [tick?.isPaused, pauseReminderData]);

  // When paused during a WORK phase (no overlay content to show) with no
  // pause/water reminder, close the overlay after a short delay.
  // Transitions and breaks keep their overlay open with a PAUSED badge.
  const isOverlayPhase = tick ? [
    'sit-to-stand-transition', 'stand-to-sit-transition',
    'short-break', 'long-break', 'mega-break'
  ].includes(tick.currentPhase) || (tick.currentPhase === 'custom' && tick.currentStepShowOverlay) : false;
  const isPaused = tick?.isPaused;
  const isRestBlockActiveForPauseOverlay = tick?.restBlock?.isActive;

  useEffect(() => {
    if (isPaused && !pauseReminderData && !waterReminderActive
        && !isRestBlockActiveForPauseOverlay && !isOverlayPhase && !focusOverlayActive) {
      const timer = setTimeout(() => {
        window.rhythmDesk.closeOverlay();
      }, 500); // 500ms grace for IPC events to arrive
      return () => clearTimeout(timer);
    }
  }, [isPaused, pauseReminderData, waterReminderActive, isRestBlockActiveForPauseOverlay, isOverlayPhase, focusOverlayActive]);

  // Phase 2: Respond to heartbeat requests from main process
  // CRITICAL: Must be before ALL early returns — if tick is null this still needs to fire
  // otherwise the watchdog marks the overlay stale and force-recreates it in strict mode
  useEffect(() => {
    const cleanup = window.rhythmDesk.onHeartbeatRequest(() => {
      window.rhythmDesk.sendHeartbeatResponse();
    });
    return cleanup;
  }, []);

  // Keyboard shortcuts for overlay
  // CRITICAL: Must be before ALL early returns — hooks must always be called in the same order
  const handleKeyDown = useCallback((e: KeyboardEvent) => {
    if (!tick || tick.restBlock?.kind === 'discipline') return; // Away sessions only expose their own actions
    const isBreakOrTransition = [
      'sit-to-stand-transition', 'stand-to-sit-transition', 
      'short-break', 'long-break', 'mega-break'
    ].includes(tick.currentPhase);
    const hasFocusSession = tick.focusSessionActive === true || !!focusSession;
    const focusMode = focusSession?.mode ?? tick.focusSessionMode ?? null;
    const strictFocus = hasFocusSession && focusMode !== 'semi-strict';
    const semiStrictFocus = hasFocusSession && focusMode === 'semi-strict';
    const isActiveBreak = tick.currentPhase === 'short-break' || tick.currentPhase === 'long-break' || tick.currentPhase === 'mega-break';
    const canClose = !strictFocus && !semiStrictFocus && !tick.isStrictMode && !tick.officeFocusLock.isActive;
    const canSkip = tick.canSkipPhase !== false && (semiStrictFocus ? isActiveBreak
      : !strictFocus && isBreakOrTransition);

    // When pause reminder is showing, ignore all keyboard shortcuts to prevent
    // accidental resume from typing (e.g. spacebar while working). User must
    // deliberately click the Resume/Dismiss buttons instead.
    if (pauseReminderData) return;

    switch (e.key) {
      case ' ': // Shift+Space - pause/resume (requires Shift to avoid accidental pause while typing)
        if (!e.shiftKey || strictFocus || semiStrictFocus) break;
        e.preventDefault();
        if (tick.isPaused) {
          window.rhythmDesk.resume();
        } else {
          window.rhythmDesk.pause();
        }
        break;
      case 'Enter': // Enter - complete/done
        if (!strictFocus && !semiStrictFocus && isBreakOrTransition && !tick.isStrictMode) {
          window.rhythmDesk.completePhase();
        }
        break;
      case 's': // S - skip
      case 'S':
        if (canSkip) {
          window.rhythmDesk.skipPhase();
        }
        break;
      case 'e': // E - extend break (only on breaks, not transitions)
      case 'E':
        if (!strictFocus && !semiStrictFocus && (tick.currentPhase === 'short-break' || tick.currentPhase === 'long-break' || tick.currentPhase === 'mega-break')) {
          window.rhythmDesk.extendBreak(breakExtendMinutes);
        }
        break;
      case 'p': // P - prepone (reduce remaining time by first option)
      case 'P':
        if (!strictFocus && !semiStrictFocus && preponeOptions.length > 0 && tick.phaseRemainingMs > (preponeOptions[0] * 60000) + 30000) {
          window.rhythmDesk.preponePhase(preponeOptions[0]);
        }
        break;
      case 'Escape': // Escape - close overlay
        if (canClose) {
          window.rhythmDesk.closeOverlay();
        }
        break;
      case '1': // 1-5 - postpone options
      case '2':
      case '3':
      case '4':
      case '5':
        if (!strictFocus && tick.canPostpone && tick.postponeOptions && tick.postponeOptions.length > 0
            && (!semiStrictFocus || isActiveBreak)) {
          const index = parseInt(e.key) - 1;
          if (index < tick.postponeOptions.length) {
            window.rhythmDesk.postpone(tick.postponeOptions[index]);
          }
        }
        break;
    }
  }, [tick, focusSession, breakExtendMinutes, preponeOptions, pauseReminderData]);

  useEffect(() => {
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [handleKeyDown]);

  // SAFETY NET: If overlay has no meaningful content for >3 seconds, auto-close.
  // This prevents blank frozen overlays after system crashes, suspend/resume,
  // or race conditions where the overlay was opened but never received state.
  const blankSinceRef = useRef<number | null>(null);
  const isBlank = !tick && !pauseReminderData && !waterReminderActive;
  useEffect(() => {
    if (isBlank) {
      if (!blankSinceRef.current) {
        blankSinceRef.current = Date.now();
      }
      const timer = setTimeout(() => {
        // Still blank after 3 seconds — close the overlay
        console.warn('[OverlayView] Blank overlay safety close triggered (no tick for 3s)');
        window.rhythmDesk.closeOverlay();
      }, 3000);
      return () => clearTimeout(timer);
    } else {
      blankSinceRef.current = null;
    }
  }, [isBlank]);

  // Show nothing while waiting for first tick - prevents idle flash
  // NOTE: all hooks above must stay before this return
  if (isBlank) {
    return <div className="overlay" style={{ backgroundColor: '#0f0f1a' }} />;
  }

  // Pause reminder overlay (can render even without tick data)
  if (pauseReminderData && tick?.restBlock?.kind !== 'discipline') {
    const pausedMinutes = Math.floor((Date.now() - pauseReminderData.pausedAt) / 60000);
    // Minimum display time before dismiss is allowed (30 seconds)
    const MIN_DISPLAY_SECONDS = 30;
    const shownForSeconds = pauseReminderShownAt ? Math.floor((Date.now() - pauseReminderShownAt) / 1000) : 0;
    const canDismiss = shownForSeconds >= MIN_DISPLAY_SECONDS;
    const dismissCountdown = MIN_DISPLAY_SECONDS - shownForSeconds;
    
    return (
      <div className="overlay">
        <div className="overlay-content">
          <div style={{
            textAlign: 'center',
            marginBottom: '0.5rem',
          }}>
            <div style={{
              fontSize: '5rem',
              fontWeight: 600,
              color: 'rgba(148, 163, 184, 0.9)',
              fontFamily: 'system-ui, -apple-system, sans-serif',
              fontVariantNumeric: 'tabular-nums',
              letterSpacing: '0.02em',
              textShadow: '0 2px 20px rgba(148, 163, 184, 0.15)',
            }}>{currentTime}</div>
          </div>

          <div style={{
            fontSize: '4rem',
            marginBottom: '0.5rem',
          }}>⏸️</div>

          <div className="overlay-phase" style={{ color: '#fbbf24' }}>
            Schedule is Paused
          </div>

          <div className="overlay-message" style={{ fontSize: '1.5rem', marginTop: '1rem' }}>
            Paused for {pausedMinutes} minute{pausedMinutes !== 1 ? 's' : ''}
          </div>

          <div className="overlay-message" style={{ opacity: 0.6, marginTop: '0.5rem' }}>
            Your posture schedule is not running. Resume to continue tracking.
          </div>

          <div className="overlay-actions" style={{ marginTop: '2rem', gap: '1rem' }}>
            <button
              className="btn btn-success"
              style={{
                fontSize: '1.2rem',
                padding: '0.75rem 2rem',
              }}
              onClick={() => {
                window.rhythmDesk.resume();
                setPauseReminderData(null);
                window.rhythmDesk.dismissPauseReminder();
              }}
            >
              ▶ Resume Schedule
            </button>
            <button
              className="btn btn-secondary"
              disabled={!canDismiss}
              style={{
                fontSize: '1rem',
                padding: '0.5rem 1.5rem',
                ...(canDismiss ? {} : { opacity: 0.5, cursor: 'not-allowed' }),
              }}
              onClick={() => {
                if (canDismiss) {
                  setPauseReminderData(null);
                  window.rhythmDesk.dismissPauseReminder();
                }
              }}
            >
              {canDismiss ? 'Dismiss' : `Dismiss (${dismissCountdown}s)`}
            </button>
          </div>
        </div>
      </div>
    );
  }

  // Water reminder overlay - hydration reminder with water-themed colors
  if (waterReminderActive && tick?.restBlock?.kind !== 'discipline') {
    return (
      <div className="overlay" style={{ 
        background: 'linear-gradient(135deg, #0077b6 0%, #00b4d8 50%, #90e0ef 100%)',
      }}>
        <div className="overlay-content">
          <div style={{
            textAlign: 'center',
            marginBottom: '0.5rem',
          }}>
            <div style={{
              fontSize: '5rem',
              fontWeight: 600,
              color: 'rgba(255, 255, 255, 0.9)',
              fontFamily: 'system-ui, -apple-system, sans-serif',
              fontVariantNumeric: 'tabular-nums',
              letterSpacing: '0.02em',
              textShadow: '0 2px 20px rgba(0, 0, 0, 0.2)',
            }}>{currentTime}</div>
          </div>

          <div style={{
            fontSize: '6rem',
            marginBottom: '0.5rem',
          }}>💧</div>

          <div className="overlay-phase" style={{ 
            color: '#ffffff',
            fontSize: '2.5rem',
            fontWeight: 700,
            textShadow: '0 2px 10px rgba(0, 0, 0, 0.3)',
          }}>
            Time to Hydrate!
          </div>

          <div className="overlay-message" style={{ 
            fontSize: '1.5rem', 
            marginTop: '1rem',
            color: 'rgba(255, 255, 255, 0.9)',
          }}>
            Take a moment to drink some water
          </div>

          <div className="overlay-message" style={{ 
            opacity: 0.8, 
            marginTop: '0.5rem',
            color: 'rgba(255, 255, 255, 0.8)',
          }}>
            Staying hydrated improves focus and energy
          </div>

          <div className="overlay-actions" style={{ marginTop: '2rem', flexDirection: 'column', alignItems: 'center', gap: '0.75rem' }}>
            <button
              className="btn"
              style={{
                fontSize: '1.3rem',
                padding: '1rem 3rem',
                backgroundColor: '#ffffff',
                color: '#0077b6',
                fontWeight: 700,
                border: 'none',
                borderRadius: '12px',
                boxShadow: '0 4px 20px rgba(0, 0, 0, 0.2)',
                cursor: 'pointer',
              }}
              onClick={() => {
                waterReminderDismissedRef.current = true;
                setWaterReminderActive(false);
                setWaterCountdown(null);
                window.rhythmDesk.dismissWaterReminder();
              }}
            >
              💧 I Drank Water
            </button>
            {waterCountdown !== null && waterCountdown > 0 && (
              <div style={{
                fontSize: '0.9rem',
                color: 'rgba(255, 255, 255, 0.7)',
                fontVariantNumeric: 'tabular-nums',
              }}>
                Auto-dismissing in {waterCountdown}s
              </div>
            )}
          </div>
        </div>
      </div>
    );
  }
  
  // After pause/water reminder, tick must exist for normal rendering
  if (!tick) {
    return <div className="overlay" style={{ backgroundColor: '#0f0f1a' }} />;
  }

  // Hide overlay for idle state - overlay shouldn't show during idle
  // Exception: rest blocks should still render even with no active schedule
  if (tick.currentPhase === 'idle' && !tick.restBlock?.isActive && !focusOverlayActive) {
    return <div className="overlay" style={{ backgroundColor: '#0f0f1a' }} />;
  }

  // When paused during a work phase, don't render the normal work overlay.
  // The useEffect above will close the overlay after a short delay.
  // Transitions and breaks KEEP their overlay open (they show a PAUSED badge).
  const isOverlayPhaseForRender = [
    'sit-to-stand-transition', 'stand-to-sit-transition',
    'short-break', 'long-break', 'mega-break'
  ].includes(tick.currentPhase) || (tick.currentPhase === 'custom' && tick.currentStepShowOverlay);

  if (tick.isPaused && !tick.restBlock?.isActive && !isOverlayPhaseForRender && !focusOverlayActive) {
    return <div className="overlay" style={{ backgroundColor: '#0f0f1a' }} />;
  }


  // Use custom step color/message if provided (from FlowStep flags), otherwise use defaults
  const phaseColor = tick.currentStepColor || PHASE_COLORS[tick.currentPhase] || '#6b7280';
  // Use custom labels from tick (includes user-defined flow step labels)
  const phaseName = tick.currentPhaseLabel || PHASE_DISPLAY_NAMES[tick.currentPhase] || tick.currentPhase;
  const nextPhaseName = tick.nextPhaseLabel || PHASE_DISPLAY_NAMES[tick.nextPhase] || tick.nextPhase;
  const message = tick.currentStepMessage || PHASE_MESSAGES[tick.currentPhase] || '';
  
  // Pause support (transitions + custom steps with allowPause enabled)
  const allowPause = tick.currentStepAllowPause ?? false;

  const handleComplete = () => window.rhythmDesk.completePhase();
  const handlePostpone = (minutes: number) => window.rhythmDesk.postpone(minutes);
  const handleSkip = () => window.rhythmDesk.skipPhase();
  const handleCloseOverlay = () => window.rhythmDesk.closeOverlay();
  const handleStopOfficeFocusLock = () => window.rhythmDesk.stopOfficeFocusLock();
  const handleStopRestBlock = () => window.rhythmDesk.stopRestBlock();
  const handlePause = () => window.rhythmDesk.pause();
  const handleResume = () => window.rhythmDesk.resume();


  // Check if rest block is active - takes priority over normal phases
  const isRestBlockActive = tick.restBlock.isActive;

  // Determine phase type
  const isTransitionOrBreak = [
    'sit-to-stand-transition',
    'stand-to-sit-transition',
    'short-break',
    'long-break',
    'mega-break',
  ].includes(tick.currentPhase) || (tick.currentPhase === 'custom' && tick.currentStepShowOverlay);
  
  const isWorkPhase = tick.currentPhase === 'sit' || tick.currentPhase === 'stand';
  const isActiveBreakPhase = tick.currentPhase === 'short-break' || tick.currentPhase === 'long-break' || tick.currentPhase === 'mega-break';
  const isTransitionPhase = tick.currentPhase === 'sit-to-stand-transition' || tick.currentPhase === 'stand-to-sit-transition';
  const continuedActivity = tick.currentPhase === 'sit-to-stand-transition' ? 'sitting' : 'standing';
  const breakSkipCountToday = tick.breakSkipCountToday ?? 0;
  const maxBreakSkipsPerDay = tick.maxBreakSkipsPerDay ?? 0;
  const breakSkipsLeftToday = Math.max(0, maxBreakSkipsPerDay - breakSkipCountToday);
  const isOfficeFocusLockActive = tick.officeFocusLock.isActive;
  const noSkipEnabled = tick.noSkipEnabled ?? false;
  const hasFocusSession = tick.focusSessionActive === true || !!focusSession;
  const focusSessionMode = focusSession?.mode ?? tick.focusSessionMode ?? null;
  const isStrictFocusSession = hasFocusSession && focusSessionMode !== 'semi-strict';
  const isSemiStrictFocusSession = hasFocusSession && focusSessionMode === 'semi-strict';
  const transitionExtensionsToday = tick.transitionExtensionsToday ?? 0;
  const maxTransitionExtensionsPerDay = tick.maxTransitionExtensionsPerDay ?? 3;
  const transitionExtensionsLeftToday = Math.max(0, maxTransitionExtensionsPerDay - transitionExtensionsToday);
  const transitionExtensionOptions = normalizeTransitionExtensionOptions(tick.transitionExtensionOptionsMinutes);
  const focusSessionName = focusSession?.name
    ?? tick.focusSessionName
    ?? (isOfficeFocusLockActive ? tick.officeFocusLock.label : null);
  const focusSessionRemainingMs = tick.focusSessionRemainingMs
    ?? (isOfficeFocusLockActive ? tick.officeFocusLock.remainingMs : null);
  const showNormalActions = !isStrictFocusSession && !isSemiStrictFocusSession;
  const breakExtendOptions = [...new Set([2, ...extendOptions])].sort((a, b) => a - b);

  // Determine which actions to show based on phase and settings
  // Hide Done button in strict mode - user must wait for timer to complete
  const showDoneButton = showNormalActions && isTransitionOrBreak && !tick.isStrictMode;
  const showPostponeButtons = isSemiStrictFocusSession
    ? isActiveBreakPhase && tick.canPostpone && tick.postponeOptions.length > 0
    : showNormalActions && tick.canPostpone && isTransitionOrBreak;
  
  // Skip button logic:
  // - If noSkipEnabled is true, no skipping allowed at all
  // - For breaks: allowed if canSkipCurrentBreak is true (respects daily limits)
  // - For transitions: allowed only if not in strict mode
  const showSkipButton = tick.isPostponed ? false : isStrictFocusSession
    ? false
    : isSemiStrictFocusSession
      ? isActiveBreakPhase && tick.canSkipPhase !== false
      : isTransitionOrBreak && tick.canSkipPhase !== false && !noSkipEnabled && (
    (isActiveBreakPhase && tick.canSkipCurrentBreak !== false)
    || (!isActiveBreakPhase && !tick.isStrictMode)
  );
  const showSkipPendingBreakButton = !isStrictFocusSession && tick.isPostponed && !!tick.pendingBreakPhase && tick.canSkipPhase !== false;
  // In Office Focus Lock during work phase, show stop button instead of close
  // But hide stop button if Focus Mode strict mode is enabled
  // ALWAYS show close button when paused - user should never be trapped while paused
  const showCloseButton = showNormalActions && (tick.isPaused || (!tick.isStrictMode && !isOfficeFocusLockActive && !hasFocusSession));
  const showStopLockButton = showNormalActions && isOfficeFocusLockActive && isWorkPhase && !tick.officeFocusLock.isStrictMode;

  // Current time display style - readable from distance, ~65% of main countdown (8rem)
  // Clean typography, no label, softer than main timer
  const currentTimeStyle: React.CSSProperties = {
    fontSize: '5rem',
    fontWeight: 600,
    color: 'rgba(148, 163, 184, 0.9)', // Softer slate color
    fontFamily: 'system-ui, -apple-system, sans-serif',
    fontVariantNumeric: 'tabular-nums',
    letterSpacing: '0.02em',
    textShadow: '0 2px 20px rgba(148, 163, 184, 0.15)',
  };
  
  const timeContainerStyle: React.CSSProperties = {
    textAlign: 'center',
    marginBottom: '0.5rem',
  };

  // If rest block is active, show rest block overlay
  if (isRestBlockActive) {
    const isDiscipline = tick.restBlock.kind === 'discipline';
    const restBlockColor = isDiscipline ? '#a78bfa' : '#22c55e';
    return (
      <div className={`overlay${isDiscipline && tick.restBlock.isStrictMode ? ' discipline-emergency-overlay' : ''}`}>
        <div className="overlay-content">
          {/* Current Time - Clean, no label */}
          <div style={timeContainerStyle}>
            <div style={currentTimeStyle}>{currentTime}</div>
          </div>
          {isDiscipline && <div className="text-muted">{new Date().toLocaleDateString(undefined, { weekday: 'long', year: 'numeric', month: 'long', day: 'numeric' })}</div>}
          {/* Rest Block Title */}
          <div className="overlay-schedule-name">
            {isDiscipline ? '🌙 Discipline Session' : '🛋️ Rest Block'}
          </div>
          {!isDiscipline && focusSessionName && (
            <div className="overlay-focus-session-name" style={{ color: '#fb923c', marginTop: '0.35rem' }}>
              🎯 {focusSessionName}{focusSessionRemainingMs !== null ? ` · ${formatDuration(focusSessionRemainingMs)} remaining` : ''}
            </div>
          )}

          {/* Rest Block Name */}
          <div className="overlay-phase" style={{ color: restBlockColor }}>
            {tick.restBlock.name}
          </div>

          {/* Timer */}
          <div className="overlay-timer" style={{ color: restBlockColor }}>
            {formatDuration(tick.restBlock.remainingMs)}
          </div>

          {/* Message */}
          <div className="overlay-message">
            {isDiscipline ? 'Time away from your laptop. All work schedules are on hold.' : 'Take a break and relax'}
          </div>

          {/* Next Activity Info - what resumes when rest block ends */}
          {!isDiscipline && tick.currentPhase !== 'idle' && (
            <div className="overlay-postpone-info" style={{ marginTop: '0.5rem' }}>
              Next: {phaseName}
            </div>
          )}

          {isDiscipline && tick.restBlock.endsAt && <div className="text-muted">
            Until {new Date(tick.restBlock.endsAt).toLocaleString()} · {tick.restBlock.isStrictMode ? 'Strict' : 'Non-strict'}
          </div>}
          {/* Progress Bar */}
          <div style={{ width: '60%', margin: '1rem auto' }}>
            <div style={{ height: '8px', backgroundColor: 'rgba(34, 197, 94, 0.2)', borderRadius: '4px', overflow: 'hidden' }}>
              <div style={{ 
                width: `${((tick.restBlock.durationMs - tick.restBlock.remainingMs) / tick.restBlock.durationMs) * 100}%`, 
                height: '100%', 
                backgroundColor: restBlockColor,
                transition: 'width 0.3s ease'
              }} />
            </div>
          </div>

          {/* Actions */}
          <div className="overlay-actions">
            {tick.restBlock.isStrictMode ? (
              <div style={{ 
                padding: '0.5rem 1rem', 
                backgroundColor: 'rgba(239, 68, 68, 0.2)', 
                borderRadius: '8px',
                color: '#ef4444'
              }}>
                🔒 Strict Mode{isDiscipline ? ' · Emergency access below' : ' - Cannot end early'}
              </div>
            ) : (
              <button className="btn btn-success" onClick={handleStopRestBlock}>
                {isDiscipline ? 'End This Session Early' : 'End Rest'}
              </button>
            )}
          </div>
          {isDiscipline && tick.restBlock.isStrictMode && <EmergencyAccess />}
        </div>
      </div>
    );
  }

  if (focusOverlayActive) {
    const canAdjust = !tick.isWaitingForNextActivity && (isWorkPhase || isActiveBreakPhase || tick.currentPhase === 'custom');
    const canRestart = tick.currentPhase !== 'idle' && !tick.isWaitingForNextActivity
      && !isTransitionPhase && !(isActiveBreakPhase && tick.isStrictMode);
    const canSkip = tick.canSkipPhase !== false;
    const canTakeBreak = (isWorkPhase || (isTransitionPhase && !tick.isStrictMode))
      && !tick.isPaused && !tick.isWaitingForNextActivity;
    const customBreakMinutes = Number(focusBreakMinutes);
    const run = async (action: () => Promise<unknown>) => {
      try {
        setActionError(null);
        const result = await action();
        if (result === false) setActionError('This action is not available for the current activity.');
        else if (result && typeof result === 'object' && 'success' in result && result.success === false) {
          setActionError('message' in result && typeof result.message === 'string' ? result.message : 'This action is not available.');
        }
        setUndoStatus(await window.rhythmDesk.getUndoStatus());
      } catch {
        setActionError('Could not perform this action. Please try again.');
      }
    };
    return (
      <div className="overlay focus-overlay">
        <div className="overlay-content focus-overlay-stage">
          <div style={timeContainerStyle}><div style={currentTimeStyle} className="focus-original-clock">{currentTime}</div></div>
          <div className="overlay-schedule-name">{tick.scheduleName}</div>
          <div className="overlay-focus-session-name focus-session-label">
            🎯 {focusSessionName || 'Focus Mode'}{focusSessionRemainingMs !== null ? ` · ${formatDuration(focusSessionRemainingMs)} remaining` : ''}
          </div>
          <div className="overlay-phase" style={{ color: phaseColor }}>{phaseName}</div>
          <div className="overlay-timer" style={{ color: phaseColor }}>{formatDuration(tick.phaseRemainingMs)}</div>
          <div className="overlay-message">{message}</div>
          <div className="focus-next-activity">Next: {nextPhaseName}</div>
          {tick.isPaused && <div className="status-badge status-paused">⏸ Paused</div>}
          {tick.isPostponed && <div className="focus-next-activity">Pending {tick.pendingBreakPhase ? (PHASE_DISPLAY_NAMES[tick.pendingBreakPhase] || tick.pendingBreakPhase) : 'break'} in {formatDuration(tick.pendingBreakInMs)}</div>}
        </div>
        <section className="focus-controls" aria-label="Activity controls">
          <div className="focus-controls-label">Activity controls <span>· Focus remains locked</span></div>
          <div className="focus-control-row focus-primary-actions">
            {tick.isPaused ? <button className="btn btn-success" onClick={() => void run(() => window.rhythmDesk.resume())}>▶ Resume</button>
              : <button className="btn btn-secondary" disabled={tick.currentPhase === 'idle'} onClick={() => void run(() => window.rhythmDesk.pause())}>⏸ Pause</button>}
            <button className="btn btn-secondary" disabled={!canRestart} onClick={() => void run(() => window.rhythmDesk.restartCurrentActivity())}>↻ Restart</button>
            {tick.isWaitingForNextActivity && <button className="btn btn-success" onClick={() => void run(() => window.rhythmDesk.startNextActivity())}>▶ Start next activity</button>}
            {tick.currentPhase !== 'idle' && <button className="btn btn-secondary" disabled={!canSkip} onClick={() => void run(() => window.rhythmDesk.skipPhase())}>{tick.isPostponed ? 'Skip pending break' : 'Skip'}</button>}
            {tick.isPostponed && <button className="btn btn-secondary" onClick={() => void run(() => window.rhythmDesk.triggerPendingBreakNow())}>Take pending break</button>}
            {isTransitionOrBreak && !tick.isStrictMode && !tick.isWaitingForNextActivity && <button className="btn btn-secondary" onClick={() => void run(() => window.rhythmDesk.completePhase())}>✓ Done</button>}
            {canTakeBreak && <button className="btn btn-secondary" aria-expanded={focusBreaksExpanded} onClick={() => setFocusBreaksExpanded(value => !value)}>☕ Breaks {focusBreaksExpanded ? '▴' : '▾'}</button>}
            {(tick.scheduleId || (isOfficeFocusLockActive && !tick.officeFocusLock.isStrictMode)) && <button className="btn btn-secondary" aria-expanded={focusControlsExpanded} onClick={() => setFocusControlsExpanded(value => !value)}>More {focusControlsExpanded ? '▴' : '▾'}</button>}
            {undoStatus && <button className="btn btn-success" onClick={() => void run(() => window.rhythmDesk.undoLastAction())}>↶ Undo {undoStatus.label}</button>}
          </div>
          {canAdjust && <div className="focus-control-row"><span>Adjust</span>
            {(isActiveBreakPhase ? breakExtendOptions : extendOptions).map(m => <button key={`extend-${m}`} className="btn btn-secondary focus-increase" onClick={() => void run(() => window.rhythmDesk.extendBreak(m))}>+{formatPostponeMinutes(m)}</button>)}
            {preponeOptions.map(m => <button key={`reduce-${m}`} className="btn btn-secondary focus-reduce" disabled={tick.isPaused || tick.phaseRemainingMs < m * 60000 + 30000} onClick={() => void run(() => window.rhythmDesk.preponePhase(m))}>−{formatPostponeMinutes(m)}</button>)}
            {tick.phaseTotalMs !== tick.phaseOriginalDurationMs && <button className="btn btn-secondary" disabled={tick.isPaused} onClick={() => void run(() => window.rhythmDesk.resetPhaseDuration())}>Reset time</button>}
          </div>}
          {isTransitionPhase && !tick.isPaused && tick.transitionExtensionEnabled && <div className="focus-control-row"><span>Stay {continuedActivity}</span>{transitionExtensionOptions.map(m => <button key={m} className="btn btn-secondary focus-increase" disabled={transitionExtensionsLeftToday <= 0} onClick={() => void run(() => window.rhythmDesk.deferTransition(m))}>+{formatPostponeMinutes(m)}</button>)}</div>}
          {tick.canPostpone && <div className="focus-control-row"><span>Postpone</span>{tick.postponeOptions.map(m => <button key={m} className="btn btn-secondary" onClick={() => void run(() => window.rhythmDesk.postpone(m))}>{formatPostponeMinutes(m)}</button>)}</div>}
          {canTakeBreak && focusBreaksExpanded && <div className="focus-control-row"><span>Break</span>
            <button className="btn btn-secondary" onClick={() => void run(() => window.rhythmDesk.startAdHocBreak(tick.configuredDurations.shortBreakDurationMinutes || 5))}>Short · {tick.configuredDurations.shortBreakDurationMinutes || 5}m</button>
            <button className="btn btn-secondary" onClick={() => void run(() => window.rhythmDesk.startAdHocBreak(tick.configuredDurations.longBreakDurationMinutes || 15))}>Long · {tick.configuredDurations.longBreakDurationMinutes || 15}m</button>
            {[10, 20].map(m => <button key={m} className="btn btn-secondary" onClick={() => void run(() => window.rhythmDesk.startAdHocBreak(m))}>{m}m</button>)}
            <label className="focus-custom-break">Custom <input aria-label="Custom break minutes" type="number" min="1" max="1440" value={focusBreakMinutes} onChange={e => setFocusBreakMinutes(e.target.value)} /> min</label>
            <button className="btn btn-secondary" disabled={!Number.isFinite(customBreakMinutes) || customBreakMinutes < 1 || customBreakMinutes > 1440} onClick={() => void run(() => window.rhythmDesk.startAdHocBreak(customBreakMinutes))}>Start break</button>
          </div>}
          {focusControlsExpanded && <div className="focus-control-row focus-more-actions">
            {tick.scheduleMode === 'flow-based' && <><button className="btn btn-secondary" onClick={() => void run(() => window.rhythmDesk.shuffleFlow())}>🔀 Shuffle</button><button className="btn btn-secondary" onClick={() => void run(() => window.rhythmDesk.reverseFlow())}>↩ Reverse</button></>}
            {tick.scheduleId && <><button className="btn btn-secondary" disabled={tick.canResetSession === false} title={tick.canResetSession === false ? 'Complete or resolve any active or pending break first' : 'Reset session and break progress'} onClick={() => void run(() => window.rhythmDesk.resetSession())}>Reset session</button>
            <button className="btn btn-secondary" title="Resets today's counts, skip and postpone limits, and break progress" onClick={() => void run(() => window.rhythmDesk.resetTodayCounters())}>Reset counters &amp; limits</button></>}
            {isOfficeFocusLockActive && !tick.officeFocusLock.isStrictMode && <button className="btn btn-secondary" onClick={handleStopOfficeFocusLock}>Stop Focus Mode</button>}
          </div>}
          {tick.isFlowStale && <div className="focus-control-row"><span>Flow order changed</span><button className="btn btn-secondary" disabled={tick.canResetSession === false} title="Complete or resolve any active or pending break first" onClick={() => void run(() => window.rhythmDesk.applyFlowOrder())}>Apply flow order</button></div>}
          {actionError && <div role="alert" className="focus-action-error">{actionError}</div>}
          <EmergencyAccess editable={!isOfficeFocusLockActive} />
        </section>
      </div>
    );
  }

  return (
    <div className="overlay">
      <div className="overlay-content">
        {/* Current Time - Clean, no label */}
        <div style={timeContainerStyle}>
          <div style={currentTimeStyle}>{currentTime}</div>
        </div>
        {/* Schedule Name */}
        <div className="overlay-schedule-name">
          {tick.scheduleName}
        </div>
        {focusSessionName && (
          <div className="overlay-focus-session-name" style={{ color: '#fb923c', marginTop: '0.35rem' }}>
            🎯 {focusSessionName}{focusSessionRemainingMs !== null ? ` · ${formatDuration(focusSessionRemainingMs)} remaining` : ''}
          </div>
        )}

        {/* Current Phase */}
        <div className="overlay-phase" style={{ color: phaseColor }}>
          {phaseName}
        </div>

        {/* Timer */}
        <div className="overlay-timer" style={{ color: phaseColor }}>
          {formatDuration(tick.phaseRemainingMs)}
        </div>

        {/* Message */}
        <div className="overlay-message">
          {message}
        </div>

        {/* Actions */}
        <div className="overlay-actions">
          {showSkipPendingBreakButton && (
            <button className="btn btn-secondary" onClick={handleSkip}>
              ⏭️ Skip Pending Break
            </button>
          )}

          {showNormalActions && isTransitionPhase && !tick.isPaused && tick.transitionExtensionEnabled && (
            <div className="overlay-transition-deferral">
              <div className="overlay-transition-deferral-row">
                <span style={{ color: 'var(--text-secondary)', fontSize: '1rem' }}>
                  {continuedActivity === 'sitting' ? 'Stay seated:' : 'Stay standing:'}
                </span>
              <CompactDurationActions
                className="overlay-transition-duration-actions"
                options={transitionExtensionOptions}
                visibleCount={transitionExtensionOptions.length}
                onSelect={(minutes) => window.rhythmDesk.deferTransition(minutes)}
                title={(minutes) => `Continue ${continuedActivity} for ${minutes} more minutes before ${nextPhaseName}`}
                disabled={transitionExtensionsLeftToday <= 0}
                style={{ backgroundColor: 'rgba(59,130,246,0.15)', borderColor: 'rgba(59,130,246,0.3)', color: '#3b82f6' }}
              />
              </div>
              <div className="overlay-postpone-info" style={{ marginTop: '0.35rem' }}>
                {transitionExtensionsLeftToday > 0
                  ? `${transitionExtensionsLeftToday} activity extension${transitionExtensionsLeftToday === 1 ? '' : 's'} left today`
                  : 'Activity extension limit reached today'}
              </div>
            </div>
          )}

          {/* Take Break Now — on transition screens only, starts a short-break immediately */}
          {showNormalActions && isTransitionPhase && !tick.isStrictMode && (
            <button
              className="btn btn-secondary"
              onClick={() => window.rhythmDesk.startAdHocBreak(tick.configuredDurations.shortBreakDurationMinutes)}
              style={{ backgroundColor: 'rgba(34,197,94,0.15)', borderColor: 'rgba(34,197,94,0.3)', color: '#22c55e' }}
            >
              ☕ Take Break Now
            </button>
          )}

          {showDoneButton && (
            <button className="btn btn-success" onClick={handleComplete}>
              ✓ Done
            </button>
          )}

          {/* Extend buttons — always visible, can be used multiple times */}
          {showNormalActions && isActiveBreakPhase && extendOptions.length > 0 && (
            <CompactDurationActions
              options={breakExtendOptions}
              onSelect={(minutes) => window.rhythmDesk.extendBreak(minutes)}
              title={(minutes) => `Extend this break by ${minutes} minutes`}
              style={{ backgroundColor: 'rgba(59,130,246,0.15)', borderColor: 'rgba(59,130,246,0.3)', color: '#3b82f6' }}
            />
          )}

          {/* Reduce buttons — always visible, disabled when not enough time remains */}
          {showNormalActions && isActiveBreakPhase && preponeOptions.map((m) => {
            const canReduce = tick.phaseRemainingMs > (m * 60000) + 30000;
            return (
              <button
                key={`prepone-${m}`}
                className="btn btn-secondary"
                disabled={!canReduce}
                onClick={() => canReduce && window.rhythmDesk.preponePhase(m)}
                title={canReduce ? `Reduce by ${m} min` : `Need >${m}m remaining`}
                style={{
                  backgroundColor: 'rgba(239,68,68,0.15)',
                  borderColor: 'rgba(239,68,68,0.3)',
                  color: '#ef4444',
                  ...(canReduce ? {} : { opacity: 0.35, cursor: 'not-allowed' }),
                }}
              >
                -{m} min
              </button>
            );
          })}

          {/* Reset Duration button - only when duration was modified */}
          {showNormalActions && isActiveBreakPhase && tick.phaseTotalMs !== tick.phaseOriginalDurationMs && (
            <button 
              className="btn btn-secondary" 
              onClick={async () => {
                const success = await window.rhythmDesk.resetPhaseDuration();
                if (!success) {
                  alert('Cannot reset — no modification to undo.');
                }
              }}
              style={{
                backgroundColor: 'rgba(168, 85, 247, 0.15)',
                borderColor: 'rgba(168, 85, 247, 0.3)',
                color: '#a855f7',
              }}
            >
              ↺ Reset
            </button>
          )}

          {showSkipButton && (
            <button className="btn btn-secondary" onClick={handleSkip}>
              Skip
            </button>
          )}

          {showNormalActions && allowPause && !tick.isPaused && (
            <button className="btn btn-secondary" onClick={handlePause} style={{
              backgroundColor: 'rgba(251, 191, 36, 0.15)',
              borderColor: 'rgba(251, 191, 36, 0.3)',
              color: '#fbbf24',
            }}>
              ⏸ Pause
            </button>
          )}

          {tick.isPaused && (focusOverlayActive || (showNormalActions && allowPause)) && (
            <button className="btn btn-success" onClick={handleResume} style={{
              backgroundColor: 'rgba(34, 197, 94, 0.2)',
              borderColor: 'rgba(34, 197, 94, 0.3)',
              color: '#22c55e',
            }}>
              ▶ Resume
            </button>
          )}

          {showStopLockButton && (
            <button className="btn btn-secondary" onClick={handleStopOfficeFocusLock}>
              Stop Office Focus Lock
            </button>
          )}

          {showCloseButton && (
            <button className="btn btn-secondary" onClick={handleCloseOverlay}>
              Close Overlay
            </button>
          )}
        </div>

        {/* Skip info - shown below action buttons */}
        {showNormalActions && isActiveBreakPhase && (
          <div className="overlay-postpone-info" style={{ marginTop: '0.75rem' }}>
            {noSkipEnabled
              ? '🚫 Skip not allowed (disabled in schedule settings)'
              : tick.canSkipCurrentBreak === false
                ? `Break skipping is disabled or the daily limit has been reached (${breakSkipCountToday}/${maxBreakSkipsPerDay} used)`
                : `Break skips left today: ${breakSkipsLeftToday} (${breakSkipCountToday}/${maxBreakSkipsPerDay} used)`}
          </div>
        )}
        
        {showNormalActions && isTransitionPhase && noSkipEnabled && (
          <div className="overlay-postpone-info" style={{ marginTop: '0.75rem' }}>
            🚫 Skip not allowed (disabled in schedule settings)
          </div>
        )}

        {/* Postpone — keep common choices visible and reveal longer ones on demand. */}
        {showPostponeButtons && tick.postponeOptions.length > 0 && (() => {
          const opts = tick.postponeOptions;
          return (
            <div className="overlay-postpone-info" style={{ marginTop: '1.5rem' }}>
              <p style={{ marginBottom: '0.6rem' }}>
                Postpone{!isSemiStrictFocusSession && <span style={{ color: 'var(--text-secondary)', fontSize: '0.9em' }}> ({Math.max(0, tick.maxPostponesPerDay - tick.currentBreakPostponeCountToday)} remaining for this break today)</span>}
              </p>
              <CompactDurationActions
                options={opts}
                onSelect={handlePostpone}
                title={(minutes) => `Postpone for ${minutes} minutes`}
                style={{ borderColor: `${phaseColor}55`, color: phaseColor, backgroundColor: `${phaseColor}18`, minWidth: '60px' }}
              />
            </div>
          );
        })()}

        {/* Next Phase Info */}
        <div className="overlay-postpone-info" style={{ marginTop: '2rem' }}>
          Next: {nextPhaseName}
        </div>

        {/* Paused/Postponed Status */}
        {tick.isPaused && (
          <div className="status-badge status-paused" style={{ marginTop: '1rem' }}>
            ⏸ Paused
          </div>
        )}
        {tick.isPostponed && (
          <div className="status-badge status-paused" style={{ marginTop: '1rem' }}>
            ⏳ Pending {tick.pendingBreakPhase === 'mega-break' ? tick.breakProgress.megaBreakName : tick.pendingBreakPhase ? (PHASE_DISPLAY_NAMES[tick.pendingBreakPhase] || tick.pendingBreakPhase) : 'break'} in {tick.pendingBreakInMs > 60 * 60 * 1000 ? formatDurationHuman(tick.pendingBreakInMs) : formatDuration(tick.pendingBreakInMs)}
          </div>
        )}
      </div>
    </div>
  );
}

// Error boundary wrapper to catch render crashes

class OverlayErrorBoundary extends React.Component<{ children: React.ReactNode }, { error: Error | null }> {
  state = { error: null as Error | null };
  static getDerivedStateFromError(error: Error) { return { error }; }
  componentDidCatch(error: Error, info: React.ErrorInfo) {
    console.error('[OverlayView] RENDER CRASH:', error, info.componentStack);
  }
  render() {
    if (this.state.error) {
      return (
        <div className="overlay" style={{ color: '#ef4444', padding: '2rem', textAlign: 'center' }}>
          <h1>Overlay Render Error</h1>
          <pre style={{ fontSize: '1rem', whiteSpace: 'pre-wrap' }}>{this.state.error.message}</pre>
          <pre style={{ fontSize: '0.8rem', opacity: 0.7, whiteSpace: 'pre-wrap' }}>{this.state.error.stack}</pre>
          <button className="btn" onClick={() => window.rhythmDesk.closeOverlay()} style={{ marginTop: '1rem' }}>Close</button>
        </div>
      );
    }
    return this.props.children;
  }
}

function OverlayViewWithErrorBoundary(props: OverlayViewProps) {
  return (
    <OverlayErrorBoundary>
      <OverlayView {...props} />
    </OverlayErrorBoundary>
  );
}

export default OverlayViewWithErrorBoundary;
