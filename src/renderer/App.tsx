/**
 * RhythmDesk Main App Component
 */

import { useEffect, useState, useCallback, useRef } from 'react';
import { Routes, Route, NavLink, useLocation, useNavigate } from 'react-router-dom';
import DashboardPage from './pages/DashboardPage';
import SchedulesPage from './pages/SchedulesPage';
import DisciplinePage from './pages/DisciplinePage';
import SettingsPage from './pages/SettingsPage';
import HelpPage from './pages/HelpPage';
import ActivityLogPage from './pages/ActivityLogPage';
import OverlayView from './components/OverlayView';
import DailyAccessCheckIn from './components/DailyAccessCheckIn';
import ImportantTimePage from './pages/ImportantTimePage';
import {
  TimerTick,
  RestBlockState,
  BreakProgress,
  ConfiguredDurations,
  FocusSessionMode,
  INITIAL_OFFICE_FOCUS_LOCK_STATE,
  ImportantInterruption,
} from '../shared/types';

const FALLBACK_BREAK_PROGRESS: BreakProgress = {
  shortBreakEnabled: false,
  shortBreakEveryMinutes: 0,
  shortBreakDurationMinutes: 0,
  workTimeSinceShortBreakMs: 0,
  msUntilNextShortBreak: 0,
  shortBreakProgress: 0,
  longBreakEnabled: false,
  longBreakEveryMinutes: 0,
  longBreakDurationMinutes: 0,
  workTimeSinceLongBreakMs: 0,
  msUntilNextLongBreak: 0,
  longBreakProgress: 0,
  megaBreakEnabled: false,
  megaBreakName: 'Mega Break',
  megaBreakEveryMinutes: 0,
  megaBreakDurationMinutes: 0,
  workTimeSinceMegaBreakMs: 0,
  msUntilNextMegaBreak: 0,
  megaBreakProgress: 0,
  nextBreakType: null,
  nextBreakInMs: 0,
  shortBreakCountToday: 0,
  longBreakCountToday: 0,
  megaBreakCountToday: 0,
};

const FALLBACK_CONFIGURED_DURATIONS: ConfiguredDurations = {
  sitMinutes: 0,
  standMinutes: 0,
  sitToStandTransitionSeconds: 0,
  standToSitTransitionSeconds: 0,
  shortBreakDurationMinutes: 0,
  longBreakDurationMinutes: 0,
  megaBreakDurationMinutes: 0,
};

function createFallbackTickForRestBlock(restBlockState: RestBlockState): TimerTick {
  return {
    scheduleId: null,
    scheduleName: 'Rest Block',
    scheduleMode: null,
    currentPhase: 'short-break',
    currentPhaseLabel: 'Rest Block',
    nextPhaseLabel: 'Resume',
    thenPhaseLabel: 'Resume',
    phaseRemainingMs: restBlockState.remainingMs,
    phaseTotalMs: restBlockState.durationMs,
    phaseOriginalDurationMs: restBlockState.durationMs,
    isContinuingAfterTransition: false,
    nextPhase: 'sit',
    nextPhaseDurationMs: 0,
    thenPhase: 'stand',
    thenPhaseDurationMs: 0,
    cumulativeWorkTimeMs: 0,
    isPaused: false,
    isWaitingForNextActivity: false,
    waitingNextPhase: null,
    isPostponed: false,
    pendingBreakPhase: null,
    pendingBreakInMs: 0,
    isFlowStale: false,
    postponeCountToday: 0,
    currentBreakPostponeCountToday: 0,
    maxPostponesPerDay: 0,
    canPostpone: false,
    postponeOptions: [],
    isStrictMode: restBlockState.isStrictMode,
    noSkipEnabled: false,
    breakSkipCountToday: 0,
    maxBreakSkipsPerDay: 0,
    canSkipCurrentBreak: false,
    officeFocusLock: INITIAL_OFFICE_FOCUS_LOCK_STATE,
    restBlock: restBlockState,
    breakProgress: FALLBACK_BREAK_PROGRESS,
    configuredDurations: FALLBACK_CONFIGURED_DURATIONS,
  };
}

function App() {
  const location = useLocation();
  const navigate = useNavigate();
  const [currentTick, setCurrentTick] = useState<TimerTick | null>(null);
  const [activeFocusSession, setActiveFocusSession] = useState<{ name: string; mode?: FocusSessionMode | null } | null>(null);
  const isOverlay = location.pathname === '/overlay';
  const [interruption, setInterruption] = useState<ImportantInterruption | null>(null);
  const [interruptionNow, setInterruptionNow] = useState(Date.now());

  useEffect(() => {
    if (isOverlay) return;
    const refresh = () => { setInterruptionNow(Date.now()); void window.rhythmDesk.getInterruption().then(setInterruption).catch(() => {}); };
    refresh();
    const interval = setInterval(refresh, 1000);
    return () => clearInterval(interval);
  }, [isOverlay]);

  useEffect(() => {
    if (isOverlay) return;
    return window.rhythmDesk.onNavigateTo(route => navigate(route));
  }, [isOverlay, navigate]);

  // Keep the overlay's session name/mode current immediately when a scheduled
  // Focus Session starts or ends. Timer ticks provide a second source of truth.
  useEffect(() => {
    const applyFocusSessionState = (state: any) => {
      const session = state?.isActive && state.activeSession;
      setActiveFocusSession(session?.name ? {
        name: session.name,
        mode: session.mode ?? null,
      } : null);
    };

    window.rhythmDesk.getFocusSessionState()
      .then(applyFocusSessionState)
      .catch(() => {});

    return window.rhythmDesk.onFocusSessionChanged(applyFocusSessionState);
  }, []);

  // Memoized tick updater that merges rest block state
  const updateTickWithRestBlock = useCallback((restBlockState: RestBlockState) => {
    setCurrentTick((prevTick) => {
      if (!prevTick) {
        // CRITICAL: After overlay reload during long rest block, timer ticks can be paused.
        // Build a safe fallback tick so overlay never becomes blank.
        return createFallbackTickForRestBlock(restBlockState);
      }
      return {
        ...prevTick,
        restBlock: restBlockState,
      };
    });
  }, []);

  useEffect(() => {
    // Subscribe to timer ticks
    const unsubscribeTick = window.rhythmDesk.onTimerTick((tick) => {
      setCurrentTick((prevTick) => {
        // When a rest block is active and the incoming tick is idle (no schedule),
        // preserve the existing fallback rest block tick so the overlay doesn't
        // render a frozen blank screen.
        if (
          tick.currentPhase === 'idle' &&
          prevTick?.restBlock?.isActive
        ) {
          return {
            ...prevTick,
            // Merge any updated fields from the tick but keep rest block overlay working
            isPaused: tick.isPaused,
          };
        }
        return tick;
      });
    });

    return () => {
      unsubscribeTick();
    };
  }, []);

  // CRITICAL: Main window health check - respond to prove renderer is alive
  // This allows main process to detect zombie states after system resume
  useEffect(() => {
    if (isOverlay) return; // Only for main window
    
    const unsubscribeHealthCheck = window.rhythmDesk.onHealthCheck(() => {
      // Respond immediately to prove the renderer is alive and functional
      window.rhythmDesk.sendHealthCheckResponse();
    });

    return () => {
      unsubscribeHealthCheck();
    };
  }, [isOverlay]);

  // Subscribe to REST_BLOCK_CHANGED for ALL windows (dashboard + overlay)
  // Dashboard needs this to show live rest block countdown when no schedule is active.
  // Overlay needs this to keep its countdown in sync for long rest blocks.
  useEffect(() => {
    const unsubscribeRestBlock = window.rhythmDesk.onRestBlockChanged((state: RestBlockState) => {
      if (state.isActive) {
        updateTickWithRestBlock(state);
      } else {
        // Rest block stopped — update tick so UI reflects the stopped state
        setCurrentTick((prevTick) => {
          if (!prevTick) return null;
          return { ...prevTick, restBlock: state };
        });
      }
    });

    return () => {
      unsubscribeRestBlock();
    };
  }, [updateTickWithRestBlock]);

  // Overlay-specific: Subscribe to resync data and request initial state
  useEffect(() => {
    if (!isOverlay) return;

    const unsubscribeResyncData = window.rhythmDesk.onOverlayResyncData((data: {
      tick?: TimerTick | null;
      restBlock?: RestBlockState;
      reason?: string;
      pauseReminder?: { pausedForMs: number; pausedAt: number } | null;
    }) => {
      const restBlockState = data.restBlock;
      if (!restBlockState) return;

      if (data.tick) {
        setCurrentTick({ ...data.tick, restBlock: restBlockState });
      } else {
        setCurrentTick(createFallbackTickForRestBlock(restBlockState));
      }

      // If resync includes pause reminder data, dispatch it as a custom DOM event
      // so OverlayView's listener picks it up (avoids IPC race condition)
      if (data.pauseReminder) {
        window.dispatchEvent(new CustomEvent('rhythmdesk:pauseReminder', { 
          detail: data.pauseReminder 
        }));
      }

      lastUpdateRef.current = Date.now();
      console.log('[Overlay] Resynced from main process snapshot', {
        reason: data.reason,
        restActive: restBlockState.isActive,
        remainingMs: restBlockState.remainingMs,
      });
    });

    // Request current rest block state immediately on mount
    window.rhythmDesk.getRestBlockState().then((state: RestBlockState) => {
      if (state.isActive) {
        console.log('[Overlay] Syncing rest block state on mount:', state.name, state.remainingMs);
        updateTickWithRestBlock(state);
      }
    }).catch((err: Error) => {
      console.error('[Overlay] Failed to get rest block state:', err);
    });

    // Ask main process for authoritative overlay snapshot.
    window.rhythmDesk.requestOverlayResync();

    return () => {
      unsubscribeResyncData();
    };
  }, [isOverlay, updateTickWithRestBlock]);
  
  // Watchdog: Detect stale overlay state and request resync
  const lastUpdateRef = useRef<number>(Date.now());
  
  useEffect(() => {
    if (!isOverlay) return;
    
    // Update timestamp on every tick
    lastUpdateRef.current = Date.now();
  }, [currentTick, isOverlay]);
  
  useEffect(() => {
    if (!isOverlay) return;
    
    // Watchdog interval - check every 5 seconds if we've received updates
    const watchdogInterval = setInterval(() => {
      const timeSinceLastUpdate = Date.now() - lastUpdateRef.current;
      
      // If no update in 10 seconds and rest block is supposed to be active, request resync
      if (timeSinceLastUpdate > 10000) {
        console.warn('[Overlay Watchdog] No updates for', timeSinceLastUpdate, 'ms - requesting resync');

        // Request authoritative snapshot from main process.
        window.rhythmDesk.requestOverlayResync();
      }
    }, 5000);
    
    return () => clearInterval(watchdogInterval);
  }, [isOverlay, updateTickWithRestBlock]);

  // Render overlay view for overlay route
  if (location.pathname === '/overlay') {
    return <OverlayView tick={currentTick} focusSession={activeFocusSession} />;
  }

  return (
    <div className="app">
      <nav className="sidebar">
        <div className="sidebar-header">
          <h1>RhythmDesk</h1>
        </div>
        <ul className="nav-links">
          <li>
            <NavLink to="/" className={({ isActive }) => isActive ? 'active' : ''}>
              <span className="nav-icon">📊</span>
              Dashboard
            </NavLink>
          </li>
          <li>
            <NavLink to="/schedules" className={({ isActive }) => isActive ? 'active' : ''}>
              <span className="nav-icon">📅</span>
              Schedules
            </NavLink>
          </li>
          <li>
            <NavLink to="/discipline" className={({ isActive }) => isActive ? 'active' : ''}>
              <span className="nav-icon">🌙</span>
              Discipline
            </NavLink>
          </li>
          <li>
            <NavLink to="/important-time" className={({ isActive }) => isActive ? 'active' : ''}>
              <span className="nav-icon">🗓️</span>
              Important Time
            </NavLink>
          </li>
          <li>
            <NavLink to="/log" className={({ isActive }) => isActive ? 'active' : ''}>
              <span className="nav-icon">📜</span>
              Activity Log
            </NavLink>
          </li>
          <li>
            <NavLink to="/settings" className={({ isActive }) => isActive ? 'active' : ''}>
              <span className="nav-icon">⚙️</span>
              Settings
            </NavLink>
          </li>
          <li>
            <NavLink to="/help" className={({ isActive }) => isActive ? 'active' : ''}>
              <span className="nav-icon">❓</span>
              Help
            </NavLink>
          </li>
        </ul>
        <div className="sidebar-footer">
          <button 
            className="btn-minimize"
            onClick={() => window.rhythmDesk.minimizeToTray()}
          >
            Minimize to Tray
          </button>
        </div>
      </nav>
      <main className="main-content">
        <DailyAccessCheckIn />
        {interruption && <div className="interruption-banner" role="status">
          <span>{interruption.reason} · temporary access: {Math.max(0, Math.ceil((interruption.endsAt - interruptionNow) / 60000))} min remaining</span>
          {interruption.source !== 'calendar-or-planned' && <button className="btn btn-secondary" onClick={() => void window.rhythmDesk.endInterruption()}>End access and resume now</button>}
        </div>}
        <Routes>
          <Route path="/" element={<DashboardPage tick={currentTick} />} />
          <Route path="/schedules" element={<SchedulesPage />} />
          <Route path="/discipline" element={<DisciplinePage tick={currentTick} />} />
          <Route path="/important-time" element={<ImportantTimePage />} />
          <Route path="/log" element={<ActivityLogPage />} />
          <Route path="/settings" element={<SettingsPage />} />
          <Route path="/help" element={<HelpPage />} />
        </Routes>
      </main>
    </div>
  );
}

export default App;
