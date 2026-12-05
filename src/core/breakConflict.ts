/**
 * Break Conflict Resolution Module
 * 
 * Implements the break conflict policy to ensure the runtime never holds
 * conflicting break states.
 * 
 * BREAK PRIORITY: Mega Break > Long Break > Short Break
 * 
 * CONFLICT RULES:
 * 
 * 1. At most one active break at a time
 * 2. At most one pending break at a time
 * 3. Never allow: active break + same-type pending break
 * 4. Higher-tier breaks supersede lower-tier breaks
 * 
 * FLOW MODE RULES:
 * - If pending break exists and flow reaches break step, skip the break step
 * - Continue to next valid work step
 * 
 * RULE-BASED MODE RULES:
 * - If break already pending, don't enqueue another equal/lower-priority break
 */

import { PhaseType } from '../shared/types';
import logger from './logger';

export type BreakPhaseType = 'short-break' | 'long-break' | 'mega-break';

/**
 * Break priority levels (higher number = higher priority)
 */
export const BREAK_PRIORITY: Record<BreakPhaseType, number> = {
  'short-break': 1,
  'long-break': 2,
  'mega-break': 3,
};

/**
 * Check if a phase is a break phase
 */
export function isBreakPhase(phase: PhaseType): phase is BreakPhaseType {
  return phase === 'short-break' || phase === 'long-break' || phase === 'mega-break';
}

/**
 * Get break priority (returns 0 for non-break phases)
 */
export function getBreakPriority(phase: PhaseType): number {
  if (isBreakPhase(phase)) {
    return BREAK_PRIORITY[phase];
  }
  return 0;
}

/**
 * Current break state for conflict resolution
 */
export interface BreakState {
  activeBreak: BreakPhaseType | null;     // Currently active break phase
  pendingBreak: BreakPhaseType | null;    // Pending (postponed) break
  pendingBreakDueAt: number | null;       // When pending break should trigger
}

/**
 * Result of break conflict resolution
 */
export interface BreakConflictResult {
  action: 'allow' | 'skip' | 'replace' | 'merge';
  reason: string;
  shouldClearPending?: boolean;           // Clear the pending break
  replacePendingWith?: BreakPhaseType;    // Replace pending with this break
}

/**
 * Resolve break conflict when a new break becomes due
 * 
 * @param currentState Current break state
 * @param newBreak The new break that is trying to trigger
 * @returns Resolution action to take
 */
export function resolveBreakConflict(
  currentState: BreakState,
  newBreak: BreakPhaseType
): BreakConflictResult {
  const { activeBreak, pendingBreak } = currentState;
  const newPriority = getBreakPriority(newBreak);
  
  // Case 1: Active break of same type exists - skip (can't have duplicate)
  if (activeBreak === newBreak) {
    logger.info('BreakConflict', 'Skipping duplicate active break', {
      activeBreak,
      newBreak,
    });
    return {
      action: 'skip',
      reason: `Already in ${newBreak}, skipping duplicate`,
    };
  }
  
  // Case 2: Active break exists (different type)
  if (activeBreak !== null) {
    const activePriority = getBreakPriority(activeBreak);
    
    if (newPriority > activePriority) {
      // Higher priority break - this shouldn't happen during normal flow
      // as breaks should interrupt work phases, not other breaks
      logger.warn('BreakConflict', 'Higher priority break while in break', {
        activeBreak,
        newBreak,
      });
      return {
        action: 'skip',
        reason: `Cannot interrupt ${activeBreak} with ${newBreak}`,
      };
    } else {
      // Same or lower priority - skip
      return {
        action: 'skip',
        reason: `Already in ${activeBreak}, skipping ${newBreak}`,
      };
    }
  }
  
  // Case 3: No active break, check pending break
  if (pendingBreak !== null) {
    const pendingPriority = getBreakPriority(pendingBreak);
    
    // Same type pending - skip/merge
    if (pendingBreak === newBreak) {
      logger.info('BreakConflict', 'Same-type break already pending, merging', {
        pendingBreak,
        newBreak,
      });
      return {
        action: 'merge',
        reason: `${newBreak} already pending, no action needed`,
      };
    }
    
    // Higher priority new break - replace pending
    if (newPriority > pendingPriority) {
      logger.info('BreakConflict', 'Higher priority break supersedes pending', {
        pendingBreak,
        newBreak,
      });
      return {
        action: 'replace',
        reason: `${newBreak} supersedes pending ${pendingBreak}`,
        shouldClearPending: true,
        replacePendingWith: newBreak,
      };
    }
    
    // Lower or equal priority - skip
    logger.info('BreakConflict', 'Lower priority break skipped', {
      pendingBreak,
      newBreak,
    });
    return {
      action: 'skip',
      reason: `${pendingBreak} pending (higher/equal priority), skipping ${newBreak}`,
    };
  }
  
  // Case 4: No conflicts - allow the break
  return {
    action: 'allow',
    reason: 'No conflict, break allowed',
  };
}

/**
 * Check if entering a break phase should clear a pending break
 * 
 * Called when transitioning to a break phase to determine if
 * the pending break should be cleared (because we're taking a break now)
 */
export function shouldClearPendingOnBreakEntry(
  pendingBreak: BreakPhaseType | null,
  enteringBreak: BreakPhaseType
): { clear: boolean; reason: string } {
  if (!pendingBreak) {
    return { clear: false, reason: 'No pending break' };
  }
  
  // Same type - clear the pending since we're taking that break now
  if (pendingBreak === enteringBreak) {
    return {
      clear: true,
      reason: `Entering ${enteringBreak}, clearing same-type pending break`,
    };
  }
  
  const pendingPriority = getBreakPriority(pendingBreak);
  const enteringPriority = getBreakPriority(enteringBreak);
  
  // Entering higher or equal priority break - clear pending
  if (enteringPriority >= pendingPriority) {
    return {
      clear: true,
      reason: `Entering ${enteringBreak} (priority ${enteringPriority}) clears pending ${pendingBreak} (priority ${pendingPriority})`,
    };
  }
  
  // Entering lower priority break (e.g., short break while long break pending)
  // Don't clear - the higher priority break should still trigger after
  return {
    clear: false,
    reason: `Pending ${pendingBreak} has higher priority than ${enteringBreak}, keeping pending`,
  };
}

/**
 * Determine if a flow break step should be skipped due to pending break
 * 
 * In flow-based mode, if a pending break exists and the flow reaches
 * a break step, we should skip it to avoid duplicate breaks.
 */
export function shouldSkipFlowBreakStep(
  pendingBreak: BreakPhaseType | null,
  flowStepBreak: BreakPhaseType
): { skip: boolean; reason: string } {
  if (!pendingBreak) {
    return { skip: false, reason: 'No pending break' };
  }
  
  // Same type pending - definitely skip
  if (pendingBreak === flowStepBreak) {
    return {
      skip: true,
      reason: `${flowStepBreak} already pending, skipping flow break step`,
    };
  }
  
  const pendingPriority = getBreakPriority(pendingBreak);
  const flowStepPriority = getBreakPriority(flowStepBreak);
  
  // Higher priority pending - skip the lower priority flow step
  if (pendingPriority > flowStepPriority) {
    return {
      skip: true,
      reason: `${pendingBreak} pending (higher priority), skipping ${flowStepBreak} flow step`,
    };
  }
  
  // Flow step is higher priority - don't skip, but this is unusual
  // The flow step should proceed and will clear the pending break
  return {
    skip: false,
    reason: `${flowStepBreak} has higher priority than pending ${pendingBreak}`,
  };
}

/**
 * Validate break state consistency
 * Returns errors if state is inconsistent
 */
export function validateBreakState(state: BreakState): string[] {
  const errors: string[] = [];
  
  // Can't have same-type active and pending
  if (state.activeBreak && state.pendingBreak && state.activeBreak === state.pendingBreak) {
    errors.push(`Invalid: active ${state.activeBreak} and pending ${state.pendingBreak} are same type`);
  }
  
  // Pending break must have due time
  if (state.pendingBreak && !state.pendingBreakDueAt) {
    errors.push(`Invalid: pending ${state.pendingBreak} has no due time`);
  }
  
  // No pending break should have no due time
  if (!state.pendingBreak && state.pendingBreakDueAt) {
    errors.push(`Invalid: pending due time set but no pending break`);
  }
  
  return errors;
}
