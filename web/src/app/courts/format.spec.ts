import { confidenceLabel, formatDistance, levelLabel, toPercent } from './format';

describe('toPercent', () => {
  it('rounds a 0..1 value to a whole percent', () => {
    expect(toPercent(0.284)).toBe(28);
    expect(toPercent(0.285)).toBe(29);
  });

  it('clamps values outside 0..1 so the meter never overflows', () => {
    expect(toPercent(-0.2)).toBe(0);
    expect(toPercent(1.7)).toBe(100);
  });
});

describe('confidenceLabel', () => {
  it('is High from 0.75', () => {
    expect(confidenceLabel(0.75)).toBe('High');
    expect(confidenceLabel(1)).toBe('High');
  });

  it('is Medium from 0.5 up to just under 0.75', () => {
    expect(confidenceLabel(0.5)).toBe('Medium');
    expect(confidenceLabel(0.749)).toBe('Medium');
  });

  it('is Low below 0.5', () => {
    expect(confidenceLabel(0.499)).toBe('Low');
    expect(confidenceLabel(0)).toBe('Low');
  });
});

describe('levelLabel', () => {
  it('turns the API enum into words', () => {
    expect(levelLabel('QUIET')).toBe('Quiet');
    expect(levelLabel('MODERATE')).toBe('Moderate');
    expect(levelLabel('BUSY')).toBe('Busy');
  });
});

describe('formatDistance', () => {
  it('shows one decimal place in km', () => {
    expect(formatDistance(3.456)).toBe('3.5 km');
  });

  it('shows metres under 1 km, rounded to 10 m', () => {
    expect(formatDistance(0.234)).toBe('230 m');
  });
});
