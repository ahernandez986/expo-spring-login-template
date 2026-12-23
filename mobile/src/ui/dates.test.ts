import { dateAndTime, fullDate, recentDate, timeAgo } from './dates';

/** 23 December 2026, 10:00 in Mexico City. */
const NOW = Date.parse('2026-12-23T16:00:00Z');

describe('dates', () => {
  it.each([
    ['2026-12-23T13:30:00Z', 'Hoy 7:30'],
    ['2026-12-23T06:05:00Z', 'Hoy 0:05'],
    ['2026-12-23T05:59:00Z', 'Ayer 23:59'],
    ['2026-12-22T06:00:00Z', 'Ayer 0:00'],
    ['2026-12-22T05:59:00Z', '21 dic'],
    ['2026-12-12T18:00:00Z', '12 dic'],
    ['2025-12-12T18:00:00Z', '12 dic 2025'],
  ])('shows %s as %s', (iso, text) => expect(recentDate(iso, NOW)).toBe(text));

  it('uses the day of Mexico City in the full date', () => {
    expect(fullDate('2027-01-05T05:59:59Z')).toBe('4 ene 2027');
    expect(dateAndTime('2026-12-24T13:30:00Z')).toBe('24 dic a las 7:30');
  });

  it.each([
    [-60_000, 'hace un momento'],
    [59_000, 'hace un momento'],
    [60_000, 'hace 1 min'],
    [59 * 60_000, 'hace 59 min'],
    [60 * 60_000, 'hace 1 h'],
    [24 * 60 * 60_000, 'hace 1 día'],
    [3 * 24 * 60 * 60_000, 'hace 3 días'],
  ])('measures %i ms as %s', (elapsed, text) =>
    expect(timeAgo(new Date(NOW - elapsed).toISOString(), NOW)).toBe(text),
  );
});
