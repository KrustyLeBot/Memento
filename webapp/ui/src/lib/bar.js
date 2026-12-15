// @ts-check
// The phone's bottom bar has room for five entries: when the modules (and Réglages) do not fit, it shows the first
// ones, the current module always among them, and a "Plus" entry for the others and Réglages. Same rule as the
// Android app (ModuleBar.kt barModules).
export const BAR_SLOTS = 5;

/**
 * @template {{ key: string }} M
 * @param {M[]} modules @param {string} current
 * @returns {{ shown: M[], more: M[] }} `more` empty: everything fits, Réglages has its own entry
 */
export function barModules(modules, current) {
  if (modules.length < BAR_SLOTS) return { shown: modules, more: [] };
  const shown = modules.slice(0, BAR_SLOTS - 1);
  const cur = modules.find((m) => m.key === current);
  if (cur && !shown.includes(cur)) shown[shown.length - 1] = cur;
  return { shown, more: modules.filter((m) => !shown.includes(m)) };
}
