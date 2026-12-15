// @ts-check
// The Portfolio API and the page's small rules, as in windows/memento_win/ui/portfolio_view.py. Valuation,
// projection, quotes and history are the server's (core portfolio.py, projection.py, market.py).
import { lists, request } from '../../lib/api.js';

/**
 * @typedef {{ index: number, ticker: string, shares: number, price: number, value: number,
 *   day_change_pct: number | null, category: string }} Line
 * @typedef {{ start_date: string, duration_months: number, taeg: number, amount_borrowed: number, monthly: number,
 *   remaining: number }} Loan
 * @typedef {{ id: number, type: string, name: string, value: number, input_value: number, rate: number | null,
 *   loan: Loan | null, loan_monthly: number, holdings: { ticker: string, shares: number, price: number | null }[],
 *   lines: Line[] }} Asset
 * @typedef {{ version: string, import_available: boolean, last_refresh: string | null, stale: boolean,
 *   types: { key: string, label: string }[], ticker_types: string[], rated_types: string[], total: number,
 *   by_type: { key: string, label: string, value: number }[], by_category: { label: string, value: number }[],
 *   assets: Asset[], account_rates: { asset_id: number, name: string, type: string, key: string, rate: number | null }[],
 *   category_rates: { label: string, key: string, rate: number, override: number | null, source_url: string }[],
 *   categories: string[], ticker_categories: Record<string, string>, has_stocks: boolean,
 *   projection: { years: number[], assets: { id: number, name: string, type: string, rate: number | null, values: number[] }[],
 *     total: number[] } }} State
 * @typedef {{ range: string, hourly: boolean, x: number[], total: number[], missing: string[],
 *   series: { label: string, tickers: string[], values: number[] }[] }} History
 */

export const RANGES = [['1S', '5 derniers jours de bourse'], ['1M', '30 derniers jours'], ['3M', '3 derniers mois'],
  ['1A', '12 derniers mois'], ['5A', '5 dernières années']];
export const VIEWS = [['charts', 'Répartition'], ['projection', 'Projection'], ['history', 'Historique']];
const MONTHS = ['janv.', 'févr.', 'mars', 'avr.', 'mai', 'juin', 'juil.', 'août', 'sept.', 'oct.', 'nov.', 'déc.'];
const DAYS = ['dim.', 'lun.', 'mar.', 'mer.', 'jeu.', 'ven.', 'sam.'];

export const api = {
  /** @returns {Promise<State>} */
  get: (/** @type {((s: State) => void) | undefined} */ onFresh = undefined) =>
    lists.get('/api/portfolio', 'portfolio', { onFresh }),
  prefetch: () => lists.prefetch('/api/portfolio', 'portfolio'),
  /** @returns {Promise<State>} */
  refresh: () => request('POST', '/api/portfolio/refresh'),
  /** @returns {Promise<State>} */
  addAsset: (/** @type {string} */ version, /** @type {object} */ fields) =>
    request('POST', '/api/portfolio/assets', { version, json: fields }),
  /** @returns {Promise<State>} */
  updateAsset: (/** @type {string} */ version, /** @type {number} */ id, /** @type {object} */ fields) =>
    request('PUT', `/api/portfolio/assets/${id}`, { version, json: fields }),
  /** @returns {Promise<State & { undo: string }>} */
  deleteAsset: (/** @type {string} */ version, /** @type {number} */ id) =>
    request('DELETE', `/api/portfolio/assets/${id}`, { version }),
  /** @returns {Promise<State>} */
  setHolding: (/** @type {string} */ version, /** @type {number} */ id, /** @type {object} */ fields) =>
    request('PUT', `/api/portfolio/assets/${id}/holdings`, { version, json: fields }),
  /** @returns {Promise<State & { undo: string }>} */
  deleteHolding: (/** @type {string} */ version, /** @type {number} */ id, /** @type {number} */ index) =>
    request('DELETE', `/api/portfolio/assets/${id}/holdings/${index}`, { version }),
  /** @returns {Promise<State>} */
  setRate: (/** @type {string} */ version, /** @type {string} */ key, /** @type {number | null} */ override) =>
    request('PUT', '/api/portfolio/rates', { version, json: { key, override } }),
  /** @returns {Promise<History>} */
  history: (/** @type {string} */ range) => request('GET', `/api/portfolio/history?range=${encodeURIComponent(range)}`),
  /** @returns {Promise<{ assets: number, overrides: number }>} */
  importPd: (/** @type {string | null} */ portfolio, /** @type {string | null} */ telework) =>
    request('POST', '/api/portfolio/import', { json: { portfolio, telework } }),
};

/** "Cours du 15 déc. à 08:00". @param {string | null} iso */
export function refreshText(iso) {
  if (!iso) return 'Cours jamais actualisés';
  const t = new Date(iso);
  return `Cours du ${t.getDate()} ${MONTHS[t.getMonth()]} à ${String(t.getHours()).padStart(2, '0')}:${String(t.getMinutes()).padStart(2, '0')}`;
}

/**
 * A history slot: day slots are UTC midnights of the exchange's day; hour slots are instants, shown in local time.
 * @param {boolean} hourly @param {string} range @param {number} ms @param {boolean} long
 */
export function slotText(hourly, range, ms, long) {
  const t = new Date(ms);
  if (hourly) {
    const hh = String(t.getHours()).padStart(2, '0');
    return long ? `${DAYS[t.getDay()]} ${t.getDate()} ${MONTHS[t.getMonth()]} ${hh}:${String(t.getMinutes()).padStart(2, '0')}`
      : `${DAYS[t.getDay()]} ${hh}h`;
  }
  if (long) return `${DAYS[t.getUTCDay()]} ${t.getUTCDate()} ${MONTHS[t.getUTCMonth()]} ${t.getUTCFullYear()}`;
  if (range === '5A') return `${MONTHS[t.getUTCMonth()]} ${String(t.getUTCFullYear()).slice(2)}`;
  return `${t.getUTCDate()} ${MONTHS[t.getUTCMonth()]}`;
}

/** (start, end, difference, change %) between two indices. @param {number[]} values @param {number} lo @param {number} hi */
export function stats(values, lo, hi) {
  const start = values[lo];
  const end = values[hi];
  return { start, end, diff: end - start, pct: start > 0 ? ((end - start) / start) * 100 : null };
}

/** Groups the accounts by type, in the summary's order. @param {Asset[]} assets */
export function groupByType(assets) {
  /** @type {Map<string, Asset[]>} */
  const groups = new Map();
  for (const a of assets) groups.set(a.type, [...(groups.get(a.type) || []), a]);
  return [...groups];
}

/** Picks portfolio.json and telework.json among chosen files (by name, else by content). @param {{ name: string, text: string }[]} files */
export function pickImportFiles(files) {
  /** @type {{ portfolio: string | null, telework: string | null }} */
  const out = { portfolio: null, telework: null };
  for (const f of files) {
    const name = f.name.toLowerCase();
    if (name.includes('portfolio')) out.portfolio = f.text;
    else if (name.includes('telework')) out.telework = f.text;
    else if (/"assets"\s*:/.test(f.text)) out.portfolio = f.text;
    else if (/"overrides"\s*:|"remote_days"\s*:/.test(f.text)) out.telework = f.text;
  }
  return out;
}
