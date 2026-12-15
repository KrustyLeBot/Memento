// @ts-check
// Amounts of the Portfolio and Télétravail pages, French style (same output as the apps' Fmt / finance_format.py),
// and the charts' shared palette.
export const HIDDEN = '••••';
export const PALETTE = ['#4C7BD9', '#2E9E78', '#E0882A', '#9A6AD6', '#D9506A', '#2A9DB8', '#B8932A', '#6C8A2E', '#C0619E', '#7D7F8C'];
export const GAIN = '#2E9E6A';
export const LOSS = '#D9475A';

/** @param {number} i */
export const color = (i) => PALETTE[((i % PALETTE.length) + PALETTE.length) % PALETTE.length];

/** @param {number} v @param {number} decimals @param {boolean} [keepZeros] */
export function num(v, decimals, keepZeros = false) {
  return new Intl.NumberFormat('fr-FR', { minimumFractionDigits: keepZeros ? decimals : 0, maximumFractionDigits: decimals })
    .format(v === 0 ? 0 : v); // no "-0"
}

/** @param {number} v @param {boolean} [hidden] @param {number} [decimals] */
export function eur(v, hidden = false, decimals = 0) {
  if (hidden) return HIDDEN;
  if (decimals === 0 && Math.abs(v) < 0.5) v = 0;
  return `${num(v, decimals, true)} €`;
}

/** @param {number} v @param {boolean} [hidden] */
export const signedEur = (v, hidden = false) => (hidden ? HIDDEN : (v > 0 ? '+' : '') + eur(v));

/** Axis labels: 1,2 M€, 350 k€, 900 €. @param {number} v */
export function compactEur(v) {
  const a = Math.abs(v);
  if (a >= 1e6) return `${num(v / 1e6, a >= 1e7 ? 0 : 1)} M€`;
  if (a >= 1e3) return `${num(v / 1e3, a >= 1e4 ? 0 : 1)} k€`;
  return `${num(v, 0)} €`;
}

/** @param {number} v @param {boolean} [hidden] */
export const shares = (v, hidden = false) => (hidden ? '••' : num(v, 6));

/** @param {number | null | undefined} v @param {boolean} [signed] */
export function pct(v, signed = true) {
  if (v == null || !Number.isFinite(v)) return '—';
  return `${signed && v > 0 ? '+' : ''}${num(v, 2, true)} %`;
}

/** @param {number} v */
export const rate = (v) => `${num(v, 2)} %/an`;

/** Half-day totals: 12, 12,5. @param {number} v */
export const days = (v) => (Number.isInteger(v) ? String(v) : num(v, 1));

/** A number typed by the user, comma or point, spaces ignored; null when empty or invalid. @param {string} text */
export function parse(text) {
  const cleaned = String(text ?? '').replace(/[\s  ]/g, '').replace(',', '.');
  if (!cleaned) return null;
  const v = Number(cleaned);
  return Number.isFinite(v) ? v : null;
}

/** Text for a number in an input (no grouping). @param {number | null | undefined} v */
export const inputText = (v) => (v == null ? '' : String(v).replace('.', ','));

/** "Nice" steps (1, 2, 2.5, 5 × 10^n) covering [lo, hi] with about `count` ticks. @param {number} lo @param {number} hi */
export function niceTicks(lo, hi, count = 4) {
  if (!(hi > lo)) return [lo];
  const raw = (hi - lo) / count;
  const mag = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * mag).find((s) => s >= raw) ?? 10 * mag;
  const out = [];
  for (let v = Math.ceil(lo / step) * step; v <= hi + step * 1e-9; v += step) out.push(Math.round(v / step) * step);
  return out;
}

/** @param {number | null | undefined} v */
export const changeColor = (v) => (!v ? 'var(--on-surface-variant)' : v > 0 ? GAIN : LOSS);
