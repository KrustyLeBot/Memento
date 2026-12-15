// @ts-check
// The Télétravail API and the page's small rules (calendar grid, labels), as in windows/memento_win/ui/telework_view.py.
// The year's numbers come from the server (core telework.py).
import { lists, request } from '../../lib/api.js';

/**
 * @typedef {{ date: string, weekend: boolean, holiday: string, am: string, pm: string, overridden: boolean }} Day
 * @typedef {{ worked: number, remote: number, on_site: number, leave: number, remote_pct: number, on_site_pct: number,
 *   over_threshold: boolean, to_recover: number, threshold: number }} Summary
 * @typedef {{ version: string, year: number, years: number[], remote_days: number[], import_available: boolean,
 *   summary: Summary, days: Day[], overrides: Record<string, { am: string, pm: string }> }} State
 */

export const STATES = /** @type {const} */ ({
  office: { label: 'Bureau', color: '#4C7BD9' },
  remote: { label: 'Télétravail', color: '#2E9E78' },
  leave: { label: 'Congé', color: '#E0882A' },
});
export const HOLIDAY = '#9A6AD6';
export const MONTHS = ['Janvier', 'Février', 'Mars', 'Avril', 'Mai', 'Juin', 'Juillet', 'Août', 'Septembre', 'Octobre',
  'Novembre', 'Décembre'];
const DAY_NAMES = ['dimanche', 'lundi', 'mardi', 'mercredi', 'jeudi', 'vendredi', 'samedi'];
/** The file's weekday numbers (0 = Sunday) of the default chips. */
export const WEEKDAYS = [[1, 'Lun'], [2, 'Mar'], [3, 'Mer'], [4, 'Jeu'], [5, 'Ven']];

const path = (/** @type {number} */ year) => `/api/telework?year=${year}`;

export const api = {
  /** @returns {Promise<State>} */
  get: (/** @type {number} */ year, /** @type {((s: State) => void) | undefined} */ onFresh = undefined) =>
    lists.get(path(year), 'telework', { onFresh }),
  prefetch: () => lists.prefetch(path(new Date().getFullYear()), 'telework'),
  /** @returns {Promise<State>} */
  setDays: (/** @type {string} */ version, /** @type {number} */ year, /** @type {string[]} */ dates,
    /** @type {string | null} */ am, /** @type {string | null} */ pm) =>
    request('PUT', '/api/telework/days', { version, json: { dates, am, pm, year } }),
  /** @returns {Promise<State>} */
  setDefaults: (/** @type {string} */ version, /** @type {number} */ year, /** @type {number[]} */ remoteDays) =>
    request('PUT', '/api/telework/defaults', { version, json: { remote_days: remoteDays, year } }),
};

/** @param {string} iso 'YYYY-MM-DD' */
export function parseDay(iso) {
  const [y, m, d] = iso.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d));
}

/** "Lundi 2 mars 2026", "Jeudi 1er janvier 2026". @param {string} iso */
export function dayText(iso) {
  const t = parseDay(iso);
  const d = t.getUTCDate();
  const name = DAY_NAMES[t.getUTCDay()];
  return `${name[0].toUpperCase()}${name.slice(1)} ${d}${d === 1 ? 'er' : ''} ${MONTHS[t.getUTCMonth()].toLowerCase()} ${t.getUTCFullYear()}`;
}

/** The year's days as 12 months of Monday-first week rows (null = padding). @param {Day[]} days @returns {(Day | null)[][][]} */
export function monthGrids(days) {
  /** @type {(Day | null)[][][]} */
  const months = Array.from({ length: 12 }, () => []);
  for (const day of days) {
    const t = parseDay(day.date);
    const grid = months[t.getUTCMonth()];
    const col = (t.getUTCDay() + 6) % 7;
    if (!grid.length || (col === 0 && t.getUTCDate() !== 1)) grid.push(Array(7).fill(null));
    grid[grid.length - 1][col] = day;
  }
  return months;
}

/** Workable days between two dates (either order), inclusive. @param {Day[]} days @param {string} a @param {string} b */
export function between(days, a, b) {
  const [lo, hi] = a <= b ? [a, b] : [b, a];
  return days.filter((d) => d.date >= lo && d.date <= hi && !d.weekend && !d.holiday).map((d) => d.date);
}
