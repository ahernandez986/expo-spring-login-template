/**
 * Dates in the time of Mexico City, whatever the phone says. The city stopped changing its clock in
 * October 2022, before any date that this app stores, so the difference is fixed.
 */
const MEXICO_CITY_OFFSET_MS = -6 * 60 * 60 * 1000;

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

const MONTHS = ['ene', 'feb', 'mar', 'abr', 'may', 'jun', 'jul', 'ago', 'sep', 'oct', 'nov', 'dic'];

function local(milliseconds: number) {
  const date = new Date(milliseconds + MEXICO_CITY_OFFSET_MS);
  return {
    /** Days since 1970, to compare dates. */
    day: Math.floor(date.getTime() / DAY),
    year: date.getUTCFullYear(),
    dayAndMonth: `${date.getUTCDate()} ${MONTHS[date.getUTCMonth()]}`,
    time: `${date.getUTCHours()}:${String(date.getUTCMinutes()).padStart(2, '0')}`,
  };
}

/** "4 ene 2027". */
export function fullDate(iso: string): string {
  const { dayAndMonth, year } = local(Date.parse(iso));
  return `${dayAndMonth} ${year}`;
}

/** "24 dic a las 7:30". */
export function dateAndTime(iso: string): string {
  const { dayAndMonth, time } = local(Date.parse(iso));
  return `${dayAndMonth} a las ${time}`;
}

/** "Hoy 7:30", "Ayer 7:30", "12 dic" or "12 dic 2026". */
export function recentDate(iso: string, now = Date.now()): string {
  const date = local(Date.parse(iso));
  const today = local(now);
  if (date.day === today.day) {
    return `Hoy ${date.time}`;
  }
  if (date.day === today.day - 1) {
    return `Ayer ${date.time}`;
  }
  return date.year === today.year ? date.dayAndMonth : `${date.dayAndMonth} ${date.year}`;
}

/** "hace 3 días". A phone with a slow clock does not show the future. */
export function timeAgo(iso: string, now = Date.now()): string {
  const elapsed = now - Date.parse(iso);
  if (elapsed < MINUTE) {
    return 'hace un momento';
  }
  if (elapsed < HOUR) {
    return `hace ${Math.floor(elapsed / MINUTE)} min`;
  }
  if (elapsed < DAY) {
    return `hace ${Math.floor(elapsed / HOUR)} h`;
  }
  const days = Math.floor(elapsed / DAY);
  return days === 1 ? 'hace 1 día' : `hace ${days} días`;
}
