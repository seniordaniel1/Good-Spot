import { BusynessLevel } from './best-court';

/** A 0..1 value as a whole percentage, clamped so a meter never overflows. */
export function toPercent(value: number): number {
  const clamped = Math.min(1, Math.max(0, value));
  // Not Math.round(clamped * 100): 0.285 * 100 is 28.499999999999996 in
  // binary floating point and would round down. The API sends three decimals,
  // so going through whole thousandths first (285 -> 28.5) is exact.
  return Math.round(Math.round(clamped * 1000) / 10);
}

/**
 * Confidence in words. The thresholds are presentation choices, not
 * calibrated probabilities: v1 has no field data to calibrate against (v2).
 * The API's confidence means "how much of the expected evidence was there",
 * so High is roughly "every signal answered", Low "the forecast is mostly
 * the day/time baseline".
 */
export function confidenceLabel(confidence: number): 'High' | 'Medium' | 'Low' {
  if (confidence >= 0.75) {
    return 'High';
  }
  return confidence >= 0.5 ? 'Medium' : 'Low';
}

const LEVEL_WORDS: Record<BusynessLevel, string> = {
  QUIET: 'Quiet',
  MODERATE: 'Moderate',
  BUSY: 'Busy',
};

export function levelLabel(level: BusynessLevel): string {
  return LEVEL_WORDS[level];
}

export function formatDistance(km: number): string {
  if (km < 1) {
    return `${Math.round(km * 100) * 10} m`;
  }
  return `${km.toFixed(1)} km`;
}
