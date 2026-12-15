<script>
  // #/telework → the year's share of remote work against the 40 % threshold (canton of Geneva), the default remote
  // weekdays and the calendar of half-days. Wide screens put the numbers beside the calendar, a phone above it.
  import { onDestroy } from 'svelte';
  import { onChange } from '../../lib/events.js';
  import { showError, showSnack } from '../../lib/ui.js';
  import { days as fmtDays, num } from '../../lib/finance.js';
  import ImportDialog from '../portfolio/ImportDialog.svelte';
  import DaysDialog from './DaysDialog.svelte';
  import YearCalendar from './YearCalendar.svelte';
  import { HOLIDAY, STATES, WEEKDAYS, api } from './telework.js';

  /** @type {import('../../lib/router.js').Route} */
  export let route;
  $: void route;

  const now = new Date();
  const todayIso = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
  let year = now.getFullYear();
  /** @type {import('./telework.js').State | null} */
  let state = null;
  let error = '';
  /** @type {string[] | null} */
  let editing = null;
  let importing = false;
  let saving = false;

  async function load() {
    try {
      state = await api.get(year, (fresh) => (state = fresh));
      error = '';
    } catch (e) {
      const status = /** @type {any} */ (e).status;
      if (status === 422) error = /** @type {Error} */ (e).message;
      else showError(e, 'Télétravail');
    }
  }

  /** @param {() => Promise<import('./telework.js').State>} run */
  async function change(run) {
    saving = true;
    try {
      state = await run();
    } catch (e) {
      showError(e);
      await load();
    } finally {
      saving = false;
    }
  }

  /** @param {number} n */
  function toggleWeekday(n) {
    if (!state) return;
    const set = new Set(state.remote_days);
    if (set.has(n)) set.delete(n);
    else set.add(n);
    const version = state.version;
    change(() => api.setDefaults(version, year, [...set].sort()));
  }

  /** @param {CustomEvent<{ am: string | null, pm: string | null }>} e */
  function apply(e) {
    if (!state || !editing) return;
    const dates = editing;
    const version = state.version;
    editing = null;
    change(() => api.setDays(version, year, dates, e.detail.am, e.detail.pm));
  }

  function imported() {
    importing = false;
    showSnack('Données de PersonalDashboard importées');
    load();
  }

  $: year, load();
  $: s = state?.summary;
  $: accent = s?.over_threshold ? 'var(--error)' : STATES.remote.color;
  const stop = onChange((areas) => areas.includes('telework') && load());
  onDestroy(stop);
</script>

<div class="page">
  <header>
    <h1>Télétravail</h1>
    {#if state}
      <select class="field year" bind:value={year} aria-label="Année">
        {#each state.years as y}<option value={y}>{y}</option>{/each}
      </select>
    {/if}
    <span class="grow"></span>
    {#if state?.import_available}
      <button class="btn tonal" on:click={() => (importing = true)}>Importer depuis PersonalDashboard…</button>
    {/if}
  </header>

  {#if error}
    <p class="error">{error}</p>
  {:else if state && s}
    <div class="body" class:busy={saving}>
      <aside>
        <section class="card">
          <div class="big">
            <span class="pct" style="color: {accent}">{num(s.remote_pct, 2, true)}&nbsp;%</span>
            <span class="muted">de télétravail en {state.year}</span>
          </div>
          <div class="gauge" role="meter" aria-valuenow={s.remote_pct} aria-valuemin="0" aria-valuemax="100" aria-label="Part de télétravail">
            <span class="fill" style="width: {Math.min(100, s.remote_pct)}%; background: {accent}"></span>
            <span class="mark" style="left: {s.threshold}%"></span>
          </div>
          {#if s.over_threshold}
            <p class="verdict over">Au-dessus du seuil de 40 % : encore {fmtDays(s.to_recover)} jour{s.to_recover > 1 ? 's' : ''} au bureau pour y revenir.</p>
          {:else}
            <p class="verdict">Sous le seuil de 40 % (canton de Genève, fériés compris).</p>
          {/if}
          <div class="tiles">
            {#each [['Travaillés', s.worked, ''], ['Bureau', s.on_site, STATES.office.color], ['Télétravail', s.remote, STATES.remote.color], ['Congés', s.leave, STATES.leave.color]] as [label, value, c]}
              <div class="tile">
                <span class="muted small">{#if c}<i style="background: {c}"></i>{/if}{label}</span>
                <strong>{fmtDays(Number(value))}</strong>
              </div>
            {/each}
          </div>
          <p class="muted small">Présence : {num(s.on_site_pct, 2, true)} % · jours comptés par demi-journée</p>
        </section>
        <section class="card">
          <h2>Jours de télétravail par défaut</h2>
          <div class="chips">
            {#each WEEKDAYS as [n, label]}
              <button class="chip" class:on={state.remote_days.includes(Number(n))} on:click={() => toggleWeekday(Number(n))}>{label}</button>
            {/each}
          </div>
          <div class="legend">
            {#each [...Object.values(STATES).map((x) => [x.label, x.color]), ['Férié', HOLIDAY]] as [label, c]}
              <span><i style="background: {c}"></i>{label}</span>
            {/each}
          </div>
          <p class="muted small">Touchez un jour pour le modifier ; glissez à la souris, ou appui long puis touchez le dernier jour, pour une plage. Le haut d'une case est le matin, le bas l'après-midi ; un point marque un jour modifié.</p>
        </section>
      </aside>
      <div class="calendar">
        <YearCalendar days={state.days} today={todayIso} on:pick={(e) => (editing = e.detail)} />
      </div>
    </div>
  {:else}
    <p class="muted loading">Chargement…</p>
  {/if}
</div>

{#if editing && state}
  <DaysDialog dates={editing} current={editing.length === 1 ? state.overrides[editing[0]] : undefined}
    on:apply={apply} on:close={() => (editing = null)} />
{/if}
{#if importing}
  <ImportDialog on:done={imported} on:close={() => (importing = false)} />
{/if}

<style>
  .page { height: 100%; overflow-y: auto; padding: 12px 20px calc(24px + var(--bottom-bar)); }
  header { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin-bottom: 12px; }
  h1 { margin: 0; font-size: 24px; font-weight: 600; }
  .year { width: auto; padding: 6px 10px; }
  .grow { flex: 1; }
  .error { color: var(--error); }
  .loading { padding: 40px; text-align: center; }
  .body { display: flex; gap: 24px; align-items: flex-start; }
  .busy { opacity: 0.75; pointer-events: none; }
  aside { width: 360px; flex: none; display: flex; flex-direction: column; gap: 14px; position: sticky; top: 0; }
  .calendar { flex: 1; min-width: 0; }
  .card { background: var(--surface); border-radius: 22px; padding: 18px 20px; }
  .card h2 { margin: 0 0 10px; font-size: 15px; font-weight: 700; }
  .big { display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; }
  .pct { font-size: 36px; font-weight: 650; line-height: 1.1; }
  .gauge { position: relative; height: 14px; border-radius: 7px; background: var(--surface-high); margin: 12px 0 10px; }
  .fill { position: absolute; left: 0; top: 0; bottom: 0; border-radius: 7px; min-width: 14px; }
  .mark { position: absolute; top: -3px; bottom: -3px; width: 2px; background: var(--on-surface); }
  .verdict { margin: 0 0 12px; font-size: 14px; }
  .verdict.over { color: var(--error); }
  .tiles { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; margin-bottom: 8px; }
  .tile { background: var(--surface-high); border-radius: 14px; padding: 8px; display: flex; flex-direction: column; min-width: 0; }
  .tile span { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .tile strong { font-size: 19px; font-weight: 650; }
  .small { font-size: 12px; margin: 0; }
  i { display: inline-block; width: 8px; height: 8px; border-radius: 50%; margin-right: 5px; vertical-align: 1px; }
  .chips { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 12px; }
  .legend { display: flex; gap: 12px; flex-wrap: wrap; font-size: 13px; margin-bottom: 8px; }
  @media (max-width: 959px) {
    .body { flex-direction: column; align-items: stretch; }
    aside { width: auto; position: static; }
  }
  @media (max-width: 600px) {
    .page { padding: 10px 12px calc(20px + var(--bottom-bar)); }
    .tiles { grid-template-columns: repeat(2, 1fr); }
    .tile { flex-direction: row; justify-content: space-between; align-items: baseline; padding: 8px 12px; }
    .tile strong { font-size: 16px; }
    .pct { font-size: 30px; }
  }
</style>
