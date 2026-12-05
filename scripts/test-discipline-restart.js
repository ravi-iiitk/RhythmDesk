const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const { app } = require('electron');
const args = process.argv.slice(process.argv.findIndex(arg => path.resolve(arg) === __filename) + 1);
const stage = args[0];
const root = args[1] || fs.mkdtempSync(path.join(os.tmpdir(), 'rhythmdesk-restart-'));
app.setPath('userData', path.join(root, 'profile'));
app.disableHardwareAcceleration();
app.whenReady().then(() => {
  if (!stage) {
    for (const number of [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13]) {
      execFileSync(process.execPath, ['--no-sandbox', __filename, String(number), root], { env: process.env, timeout: 15_000, stdio: 'pipe' });
    }
    console.log('Restart regression passed: strict recovery, interruption persistence, emergency dismissal persistence, and future occurrences.');
    return;
  }
  const { configStore } = require('../dist/main/core/storage/configStore');
  const config = require('../dist/main/core/configService').default;
  config.initialize();
  const { getRestBlockService } = require('../dist/main/core/restBlockService');
  const service = getRestBlockService();
  const hour = 3_600_000;
  const start = new Date(2026, 10, 30, 22).getTime();
  const week = 7 * 24 * hour;
  let now = start;
  Date.now = () => now;
  const session = { id: 'sleep', name: 'Sleep', enabled: true, mode: 'strict', startTime: '22:00', endTime: '07:00', daysOfWeek: [1] };
  const focusSchedule = { id: 'focus-restart', focusSessions: [{ id: 'focus-window', name: 'Focus', enabled: true, mode: 'strict', startTime: '22:00', endTime: '23:30', daysOfWeek: [1] }] };
  switch (stage) {
    case '1':
      configStore.saveDisciplineSession(session);
      service.checkDiscipline();
      service.setDisciplineResumeTimer(true);
      assert.equal(service.getState().remainingMs, 9 * hour);
      break;
    case '2':
      now += 4 * hour;
      assert.equal(configStore.getDisciplineSessions()[0].name, 'Sleep');
      service.checkDiscipline();
      assert.equal(service.getState().remainingMs, 5 * hour);
      assert.equal(service.getState().endsAt, start + 9 * hour);
      assert.equal(service.getState().resumeTimerOnEnd, true);
      assert.equal(service.stop(), false);
      break;
    case '3': {
      now += 10 * hour;
      let recovered = false;
      service.on('disciplineRecoveredExpired', saved => { recovered = saved.resumeTimerOnEnd; });
      service.checkDiscipline();
      assert.ok(recovered);
      assert.equal(service.isActive(), false);
      assert.equal(configStore.getDisciplineRuntime().active, null);
      break;
    }
    case '4':
      now += week;
      configStore.saveDisciplineSession({ ...session, mode: 'non-strict' });
      service.checkDiscipline();
      assert.equal(service.stop(), true);
      break;
    case '5':
      now += week + hour;
      service.checkDiscipline();
      assert.equal(service.isActive(), false);
      assert.equal(configStore.getDisciplineSessions().length, 1);
      break;
    case '6':
      now += 2 * week;
      service.checkDiscipline();
      assert.equal(service.isActive(), true);
      assert.equal(service.getState().remainingMs, 9 * hour);
      break;
    case '7': {
      now += 2 * week;
      service.checkDiscipline();
      assert.equal(service.isActive(), true);
      service.dismissCurrentOccurrences(now);
      const { FocusSessionService } = require('../dist/main/core/focusSessionService');
      const focus = new FocusSessionService();
      focus.dismissCurrentOccurrences(focusSchedule, now);
      assert.equal(focus.check(focusSchedule, now), false);
      // Simulate a crash after durable dismissal, before stale focus state is cleared.
      config.saveSessionStateImmediate({ ...config.getSessionState(), activeScheduleId: focusSchedule.id,
        isFocusSessionActive: true, activeFocusSessionId: 'focus-window', focusSessionEndsAt: now + 90 * 60_000 });
      break;
    }
    case '8': {
      now += 2 * week + 30 * 60_000;
      service.checkDiscipline();
      assert.equal(service.isActive(), false);
      const { FocusSessionService } = require('../dist/main/core/focusSessionService');
      const focus = new FocusSessionService();
      const saved = config.getSessionState();
      assert.equal(focus.isOccurrenceDismissed(saved.activeScheduleId, saved.activeFocusSessionId, saved.focusSessionEndsAt, now), true);
      assert.equal(focus.check(focusSchedule, now), false);
      break;
    }
    case '9': {
      now += 3 * week;
      service.checkDiscipline();
      assert.equal(service.isActive(), true);
      const { FocusSessionService } = require('../dist/main/core/focusSessionService');
      assert.equal(new FocusSessionService().check(focusSchedule, now), true);
      break;
    }
    case '10': {
      now += 3 * week;
      const interruption = require('../dist/main/core/importantInterruption').importantInterruption;
      interruption.start('Interview', 30);
      assert.equal(interruption.get().endsAt, now + 30 * 60_000);
      break;
    }
    case '11': {
      now += 3 * week + 10 * 60_000;
      const interruption = require('../dist/main/core/importantInterruption').importantInterruption;
      assert.equal(interruption.get().reason, 'Interview');
      assert.equal(interruption.get().endsAt, start + 3 * week + 30 * 60_000);
      now += 21 * 60_000;
      interruption.expireIfNeeded();
      assert.equal(interruption.get(), null);
      assert.equal(configStore.getImportantInterruption(), null);
      service.checkDiscipline();
      assert.equal(service.isActive(), true, 'The original Discipline occurrence survives interruption and restart');
      break;
    }
    case '12': {
      now += 4 * week;
      const interruption = require('../dist/main/core/importantInterruption').importantInterruption;
      interruption.startWindow(now + 30 * 60_000, 'Calendar event', true, 'work-schedule');
      break;
    }
    case '13': {
      now += 4 * week + 10 * 60_000;
      const interruption = require('../dist/main/core/importantInterruption').importantInterruption;
      const recovered = interruption.get();
      assert.equal(recovered.source, 'calendar-or-planned');
      assert.equal(recovered.pausedByAccess, true);
      assert.equal(recovered.pausedScheduleId, 'work-schedule');
      assert.equal(recovered.endsAt, start + 4 * week + 30 * 60_000);
      now += 21 * 60_000;
      interruption.expireIfNeeded();
      assert.equal(interruption.get(), null);
      break;
    }
    default: throw new Error(`Unknown stage ${stage}`);
  }
  // Exit without cleanup to exercise the durable transition state on next boot.
}).then(() => app.exit(0)).catch(error => { console.error(error); app.exit(1); });
