// Portfolio and Télétravail rules of the web pages: French amounts as the apps, the phone's bottom bar overflow,
// the calendar grid and range picking, the PersonalDashboard files picked for the import.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { barModules } from '../src/lib/bar.js';
import { compactEur, days, eur, niceTicks, parse, pct, signedEur } from '../src/lib/finance.js';
import { between, dayText, monthGrids } from '../src/modules/telework/telework.js';
import { pickImportFiles, slotText, stats } from '../src/modules/portfolio/portfolio.js';

const nb = (s) => s.replace(/[  ]/g, ' ');

test('amounts are French and hidden in confidential mode', () => {
  assert.equal(nb(eur(147803.67)), '147 804 €');
  assert.equal(nb(eur(-0.3)), '0 €');
  assert.equal(nb(eur(545.2, false, 2)), '545,20 €');
  assert.equal(eur(10, true), '••••');
  assert.equal(nb(signedEur(1200)), '+1 200 €');
  assert.equal(nb(pct(38.97, false)), '38,97 %');
  assert.equal(pct(null), '—');
  assert.equal(nb(compactEur(1_234_567)), '1,2 M€');
  assert.equal(days(12.5), '12,5');
  assert.equal(parse('1 234,5'), 1234.5);
  assert.equal(parse('abc'), null);
  assert.deepEqual(niceTicks(0, 100), [0, 25, 50, 75, 100]);
});

test('the bottom bar keeps the current module and puts the rest under Plus', () => {
  const m = ['notes', 'agenda', 'activities', 'contacts', 'telework', 'portfolio'].map((key) => ({ key }));
  assert.deepEqual(barModules(m.slice(0, 4), 'notes').more, []);
  const { shown, more } = barModules(m, 'portfolio');
  assert.deepEqual(shown.map((x) => x.key), ['notes', 'agenda', 'activities', 'portfolio']);
  assert.deepEqual(more.map((x) => x.key), ['contacts', 'telework']);
  assert.deepEqual(barModules(m, 'agenda').shown.map((x) => x.key), ['notes', 'agenda', 'activities', 'contacts']);
});

test('calendar grid and ranges', () => {
  const all = [];
  for (let t = Date.UTC(2026, 0, 1); t < Date.UTC(2027, 0, 1); t += 86_400_000) {
    const d = new Date(t);
    const iso = d.toISOString().slice(0, 10);
    all.push({ date: iso, weekend: d.getUTCDay() === 0 || d.getUTCDay() === 6, holiday: iso === '2026-01-01' ? 'Nouvel An' : '', am: '', pm: '', overridden: false });
  }
  const months = monthGrids(all);
  assert.equal(months.length, 12);
  assert.equal(months[0][0][3].date, '2026-01-01'); // a Thursday
  assert.equal(months[1][0][6].date, '2026-02-01'); // a Sunday, last column
  assert.deepEqual(between(all, '2026-01-06', '2026-01-01'), ['2026-01-02', '2026-01-05', '2026-01-06']);
  assert.equal(dayText('2026-03-01'), 'Dimanche 1er mars 2026');
});

test('history helpers and the import files', () => {
  assert.deepEqual(stats([100, 110, 90], 0, 2), { start: 100, end: 90, diff: -10, pct: -10 });
  assert.equal(slotText(false, '1A', Date.UTC(2026, 2, 5), false), '5 mars');
  assert.equal(slotText(false, '5A', Date.UTC(2026, 2, 5), false), 'mars 26');
  const picked = pickImportFiles([{ name: 'portfolio (1).json', text: '{}' }, { name: 'x.json', text: '{"remote_days": [4]}' }]);
  assert.equal(picked.portfolio, '{}');
  assert.equal(picked.telework, '{"remote_days": [4]}');
});
