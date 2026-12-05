import type { BreakProgress } from './types';

export function isLongBreakCoveredByMega(progress: Pick<BreakProgress,
  'longBreakEnabled' | 'megaBreakEnabled' | 'msUntilNextLongBreak' | 'msUntilNextMegaBreak'>): boolean {
  return progress.longBreakEnabled
    && progress.megaBreakEnabled
    && progress.msUntilNextMegaBreak <= progress.msUntilNextLongBreak;
}
