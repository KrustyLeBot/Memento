<script>
  // #/portfolio → net worth, then Répartition (donuts, projection rates), Projection or Historique, beside the
  // accounts on a wide screen and above them on a narrow one. Quotes refresh once a day (the server says `stale`),
  // or with the refresh button.
  import { onDestroy } from 'svelte';
  import { request } from '../../lib/api.js';
  import { onChange } from '../../lib/events.js';
  import { prefs, setPref, showError, showSnack } from '../../lib/ui.js';
  import { LOSS, GAIN, changeColor, color, compactEur, eur, num, pct, rate as fmtRate, shares as fmtShares, signedEur } from '../../lib/finance.js';
  import Icon from '../../lib/components/Icon.svelte';
  import IconButton from '../../lib/components/IconButton.svelte';
  import AssetDialog from './AssetDialog.svelte';
  import Donut from './Donut.svelte';
  import HistoryChart from './HistoryChart.svelte';
  import HoldingsDialog from './HoldingsDialog.svelte';
  import ImportDialog from './ImportDialog.svelte';
  import LineChart from './LineChart.svelte';
  import RateDialog from './RateDialog.svelte';
  import { RANGES, VIEWS, api, groupByType, refreshText, slotText, stats } from './portfolio.js';

  /** @type {import('../../lib/router.js').Route} */
  export let route;
  $: void route;

  /** @type {import('./portfolio.js').State | null} */
  let state = null;
  let error = '';
  let refreshing = false;
  let refreshError = '';
  let autoRefreshed = false;
  let view = 'charts';
  /** @type {{ kind: 'asset', asset: import('./portfolio.js').Asset | null } | { kind: 'holdings', id: number }
   *   | { kind: 'rate', key: string, label: string, current: number | null, auto: number | null } | { kind: 'import' } | null} */
  let dialog = null;
  /** @type {Record<string, { donut: number | null }>} */
  let donuts = { type: { donut: null }, cat: { donut: null } };
  let pickYear = 11;

  $: hidden = !!$prefs['portfolio.confidential'];
  $: range = $prefs['portfolio.range'] || '1A';

  async function load() {
    try {
      state = await api.get((fresh) => (state = fresh));
      error = '';
      if (state.stale && !autoRefreshed) {
        autoRefreshed = true;
        refresh(false);
      }
    } catch (e) {
      if (/** @type {any} */ (e).status === 422) error = /** @type {Error} */ (e).message;
      else showError(e, 'Portfolio');
    }
  }

  /** @param {boolean} manual */
  async function refresh(manual) {
    if (refreshing) return;
    refreshing = true;
    refreshError = '';
    try {
      state = await api.refresh();
      histories = {};
    } catch (e) {
      refreshError = /** @type {Error} */ (e).message;
      if (manual) showError(e);
    } finally {
      refreshing = false;
    }
  }

  /** @param {() => Promise<any>} run @param {string} [undoText] */
  async function change(run, undoText) {
    try {
      const next = await run();
      state = next;
      histories = {};
      if (undoText && next.undo) {
        showSnack(undoText, { action: { label: 'Annuler', run: async () => {
          try {
            await request('POST', `/api/undo/${next.undo}`);
            await load();
          } catch (e) {
            showError(e);
          }
        } } });
      }
      return true;
    } catch (e) {
      showError(e);
      await load();
      return false;
    }
  }

  // ---- history ----
  /** @type {Record<string, import('./portfolio.js').History | 'loading' | { error: string }>} */
  let histories = {};
  let series = '__total__';
  /** @type {[number, number] | null} */
  let win = null;
  /** @type {number | null} */
  let histPick = null;

  /** @param {string} key @param {boolean} [retry] */
  async function showRange(key, retry = false) {
    if (key !== range) {
      win = null;
      histPick = null;
      setPref('portfolio.range', key);
    }
    const cur = histories[key];
    if (cur && !(retry && typeof cur === 'object' && 'error' in cur)) return;
    histories = { ...histories, [key]: 'loading' };
    try {
      histories = { ...histories, [key]: await api.history(key) };
    } catch (e) {
      histories = { ...histories, [key]: { error: /** @type {Error} */ (e).message } };
    }
  }
  $: if (view === 'history' && state?.has_stocks && !histories[range]) showRange(range);
  $: if (state && !state.has_stocks && view === 'history') view = 'charts';
  $: hist = histories[range];
  $: h = hist && hist !== 'loading' && !('error' in hist) ? hist : null;
  $: rows = h ? [{ key: '__total__', label: 'Total bourse', values: h.total, tickers: /** @type {string[]} */ ([]) },
    ...h.series.map((s) => ({ key: s.label, label: s.label, values: s.values, tickers: s.tickers }))] : [];
  $: row = rows.find((r) => r.key === series) ?? rows[0];
  $: lo = h ? Math.min(win?.[0] ?? 0, h.x.length - 2) : 0;
  $: hi = h ? Math.min(win?.[1] ?? h.x.length - 1, h.x.length - 1) : 0;
  $: head = row && h ? stats(row.values, lo, histPick ?? hi) : null;

  // ---- dialogs ----
  /** @param {CustomEvent<any>} e */
  async function saveAsset(e) {
    if (!state || !dialog || dialog.kind !== 'asset') return;
    const asset = dialog.asset;
    const version = state.version;
    const ok = await change(() => (asset ? api.updateAsset(version, asset.id, e.detail) : api.addAsset(version, e.detail)));
    if (!ok) return;
    if (!asset && state && state.ticker_types.includes(e.detail.type)) {
      const created = Math.max(...state.assets.map((a) => a.id));
      dialog = { kind: 'holdings', id: created };
    } else dialog = null;
  }

  async function deleteAsset() {
    if (!state || !dialog || dialog.kind !== 'asset' || !dialog.asset) return;
    const { id, name } = dialog.asset;
    const version = state.version;
    dialog = null;
    await change(() => api.deleteAsset(version, id), `« ${name} » supprimé`);
  }

  /** @param {CustomEvent<any>} e */
  function setHolding(e) {
    if (!state || !dialog || dialog.kind !== 'holdings') return;
    const id = dialog.id;
    const version = state.version;
    change(() => api.setHolding(version, id, e.detail));
  }

  /** @param {CustomEvent<number>} e */
  function deleteHolding(e) {
    if (!state || !dialog || dialog.kind !== 'holdings') return;
    const id = dialog.id;
    const version = state.version;
    const ticker = state.assets.find((a) => a.id === id)?.holdings[e.detail]?.ticker;
    change(() => api.deleteHolding(version, id, e.detail), `Position ${ticker} supprimée`);
  }

  /** @param {CustomEvent<number | null>} e */
  async function saveRate(e) {
    if (!state || !dialog || dialog.kind !== 'rate') return;
    const key = dialog.key;
    const version = state.version;
    dialog = null;
    await change(() => api.setRate(version, key, e.detail));
  }

  function imported() {
    dialog = null;
    showSnack('Données de PersonalDashboard importées');
    load();
  }

  $: byType = state ? state.by_type.filter((t) => t.value > 0) : [];
  $: byCat = state ? state.by_category.filter((c) => c.value > 0) : [];
  $: proj = state?.projection;
  $: projSeries = proj ? [...proj.assets.map((a, i) => ({ label: a.name, color: color(i), points: a.values, emphasized: false })),
    { label: 'Total', color: 'var(--primary)', points: proj.total, emphasized: true }] : [];
  $: typeLabel = (/** @type {string} */ key) => state?.types.find((t) => t.key === key)?.label ?? key;

  load();
  const stop = onChange((areas) => areas.includes('portfolio') && load());
  onDestroy(stop);
</script>

<div class="page">
  <header>
    <h1>Portfolio</h1>
    <span class="grow"></span>
    <IconButton icon={hidden ? 'visibilityOff' : 'visibility'} label={hidden ? 'Afficher les montants' : 'Masquer les montants'}
      on:click={() => setPref('portfolio.confidential', !hidden)} />
    <IconButton icon="refresh" label="Actualiser les cours" disabled={!state || refreshing} on:click={() => refresh(true)} />
    {#if state?.import_available}
      <button class="btn tonal import" on:click={() => (dialog = { kind: 'import' })}>Importer depuis PersonalDashboard…</button>
    {/if}
    <button class="btn primary" disabled={!state} on:click={() => (dialog = { kind: 'asset', asset: null })}>
      <span class="add-label">Ajouter un actif</span><span class="add-icon"><Icon name="add" /></span>
    </button>
  </header>

  {#if error}
    <p class="error">{error}</p>
  {:else if !state}
    <p class="muted center">Chargement…</p>
  {:else if !state.assets.length}
    <div class="empty">
      <Icon name="wallet" size={64} />
      <h2>Aucun actif</h2>
      <p class="muted">Ajoutez un livret, un compte titres, un bien immobilier ou un prêt pour suivre votre patrimoine.</p>
      {#if state.import_available}<button class="btn tonal" on:click={() => (dialog = { kind: 'import' })}>Importer depuis PersonalDashboard</button>{/if}
      <button class="btn primary" on:click={() => (dialog = { kind: 'asset', asset: null })}>Ajouter un actif</button>
    </div>
  {:else}
    <div class="body">
      <div class="main">
        <section class="hero">
          <span>Patrimoine net</span>
          <strong>{eur(state.total, hidden)}</strong>
          <span class="small">{refreshing ? 'Actualisation des cours…' : refreshText(state.last_refresh)}</span>
          {#if refreshError}<span class="small err">{refreshError}</span>{/if}
        </section>
        <div class="tabs" role="tablist">
          {#each VIEWS.filter(([k]) => k !== 'history' || state?.has_stocks) as [key, label]}
            <button role="tab" aria-selected={view === key} class:on={view === key} on:click={() => (view = key)}>{label}</button>
          {/each}
        </div>

        {#if view === 'charts'}
          <div class="donuts">
            {#each [['type', "Par type d'actif", byType.map((t) => ({ label: t.label, value: t.value })), 0], ['cat', 'Bourse par catégorie', byCat, 3]] as [id, title, slices, offset]}
              {#if slices.length || id === 'type'}
                {@const total = slices.reduce((a, s) => a + s.value, 0)}
                {@const sel = donuts[id].donut}
                <section class="card">
                  <h2>{title}</h2>
                  {#if !slices.length}
                    <p class="muted">Aucune valeur positive</p>
                  {:else}
                    <Donut values={slices.map((s) => s.value)} offset={Number(offset)} selected={sel}
                      top={sel === null ? 'Total' : slices[sel].label}
                      bottom={sel === null ? eur(total, hidden) : `${eur(slices[sel].value, hidden)} · ${pct((slices[sel].value / total) * 100, false)}`}
                      on:select={(e) => (donuts = { ...donuts, [id]: { donut: e.detail } })} />
                    <div class="legend">
                      {#each slices as s, i}
                        <button class="lrow" class:dim={sel !== null && sel !== i} class:bold={sel === i}
                          on:click={() => (donuts = { ...donuts, [id]: { donut: sel === i ? null : i } })}>
                          <i style="background: {color(i + Number(offset))}"></i>
                          <span class="lname">{s.label}</span>
                          <span class="muted small">{pct((s.value / total) * 100, false)}</span>
                          {#if !hidden}<span class="amount">{eur(s.value)}</span>{/if}
                        </button>
                      {/each}
                    </div>
                  {/if}
                </section>
              {/if}
            {/each}
          </div>
          {#if state.account_rates.length || state.category_rates.length}
            <section class="card">
              <h2>Taux de projection</h2>
              <p class="muted small">Touchez un taux pour le modifier.</p>
              {#each state.account_rates as r}
                <button class="rrow" on:click={() => (dialog = { kind: 'rate', key: r.key, label: r.name, current: r.rate, auto: null })}>
                  <span class="rtext"><span>{r.name}</span><span class="muted small">{typeLabel(r.type)}</span></span>
                  <span class="pill" class:set={r.rate !== null}>{r.rate !== null ? fmtRate(r.rate) : 'non défini'}</span>
                </button>
              {/each}
              {#each state.category_rates as r}
                <button class="rrow" on:click={() => (dialog = { kind: 'rate', key: r.key, label: r.label, current: r.override, auto: r.rate })}>
                  <span class="rtext"><span>{r.label}</span><span class="muted small">{r.override !== null ? `CAGR auto ${fmtRate(r.rate)}` : 'CAGR historique'}</span></span>
                  <span class="pill" class:set={r.override !== null}>{fmtRate(r.override ?? r.rate)}</span>
                </button>
              {/each}
            </section>
          {/if}
        {:else if view === 'projection' && proj}
          {@const year = proj.years[pickYear] ?? 20}
          {@const diff = proj.total[pickYear] - proj.total[0]}
          <section class="card">
            <h2>Projection du patrimoine</h2>
            <span class="muted small">{year === 0 ? "Aujourd'hui" : `Dans ${year} an${year > 1 ? 's' : ''}`}</span>
            <div class="big">{eur(proj.total[pickYear], hidden)}</div>
            {#if year > 0}<span class="small" style="color: {changeColor(diff)}">{signedEur(diff, hidden)} par rapport à aujourd'hui</span>{/if}
            <LineChart x={proj.years} series={projSeries} pick={pickYear} {hidden} yLabel={compactEur} on:pick={(e) => (pickYear = e.detail)} />
            <p class="muted small">Survolez ou glissez sur la courbe pour choisir l'année.</p>
          </section>
          <section class="card">
            <h2>Par actif</h2>
            <table>
              <thead><tr><th>Actif</th><th>Auj.</th><th class="mid">+5 ans</th><th>+10 ans</th><th>+20 ans</th><th class="mid">Taux</th></tr></thead>
              <tbody>
                {#each proj.assets as a, i}
                  <tr>
                    <td><i style="background: {color(i)}"></i>{a.name}<span class="muted small sub">{typeLabel(a.type)}</span></td>
                    {#each [0, 5, 10, 11] as k}<td class:mid={k === 5}>{eur(a.values[k], hidden)}</td>{/each}
                    <td class="mid muted small">{a.rate !== null ? fmtRate(a.rate) : a.type === 'dette' ? 'échéancier' : 'stable'}</td>
                  </tr>
                {/each}
              </tbody>
              <tfoot><tr><th>Total</th>{#each [0, 5, 10, 11] as k}<th class:mid={k === 5}>{eur(proj.total[k], hidden)}</th>{/each}<th class="mid"></th></tr></tfoot>
            </table>
          </section>
        {:else if view === 'history'}
          <section class="card">
            <h2>Historique boursier</h2>
            <div class="chips">
              {#each RANGES as [key, title]}
                <button class="chip" class:on={range === key} {title} on:click={() => showRange(key, true)}>{key}</button>
              {/each}
            </div>
            {#if !hist || hist === 'loading'}
              <p class="muted">Chargement des {RANGES.find(([k]) => k === range)?.[1]}…</p>
            {:else if 'error' in hist}
              <p class="err">{hist.error}</p>
              <button class="btn" on:click={() => showRange(range, true)}>Réessayer</button>
            {:else if h && h.x.length < 2}
              <p class="muted">Aucune position en bourse à retracer.</p>
            {:else if h && row && head}
              <span class="muted small">{row.label}</span>
              <div class="big">{eur(head.end, hidden)}</div>
              <span class="small" style="color: {head.diff < 0 ? LOSS : GAIN}">{signedEur(head.diff, hidden)} · {pct(head.pct)}</span>
              <span class="muted small block">{slotText(h.hourly, h.range, h.x[lo], true)} → {slotText(h.hourly, h.range, h.x[histPick ?? hi], true)}</span>
              <div class="chart">
                <HistoryChart values={row.values} {lo} {hi} pick={histPick} {hidden} yLabel={compactEur}
                  trend={row.values[hi] < row.values[lo] ? LOSS : GAIN} xLabel={(i) => slotText(h.hourly, h.range, h.x[i], false)}
                  on:pick={(e) => (histPick = e.detail)} on:window={(e) => (win = [e.detail.lo, e.detail.hi])} />
                {#if lo > 0 || hi < h.x.length - 1}
                  <button class="chip reset" on:click={() => { win = null; histPick = null; }}>Tout afficher</button>
                {/if}
              </div>
              <p class="muted small">Molette ou deux doigts pour zoomer, glisser pour lire une date. Valeur des positions actuelles aux cours passés.</p>
              {#if h.missing.length}<p class="err small">Sans historique Yahoo, non comptés : {h.missing.join(', ')}.</p>{/if}
              <div class="hrows">
                {#each rows as r}
                  {@const st = stats(r.values, lo, hi)}
                  <button class="lrow" class:selected={r.key === series} on:click={() => { series = r.key; histPick = null; }}>
                    <span class="rtext"><span class:bold={r.key === '__total__'}>{r.label}</span>
                      {#if r.tickers.length && !(r.tickers.length === 1 && r.tickers[0] === r.key)}<span class="muted small">{r.tickers.join(', ')}</span>{/if}</span>
                    <span class="small" style="color: {changeColor(st.pct)}">{pct(st.pct)}</span>
                    <span class="amount">{eur(st.end, hidden)}</span>
                  </button>
                {/each}
              </div>
            {/if}
          </section>
        {/if}
      </div>

      <div class="side">
        {#each groupByType(state.assets) as [type, assets]}
          {@const total = state.by_type.find((t) => t.key === type)?.value ?? 0}
          <div class="ghead"><span>{typeLabel(type)}</span><span style={type === 'dette' ? `color: ${LOSS}` : ''}>{eur(total, hidden)}</span></div>
          {#if state.ticker_types.includes(type)}
            {#each assets as a (a.id)}
              <section class="card account">
                <div class="ahead">
                  <button class="aname" on:click={() => (dialog = { kind: 'holdings', id: a.id })}>
                    <b>{a.name}</b><span class="muted small">{a.lines.length} position{a.lines.length > 1 ? 's' : ''}</span>
                  </button>
                  <b>{eur(a.value, hidden)}</b>
                  <IconButton icon="edit" label="Modifier le compte" size={20} on:click={() => (dialog = { kind: 'asset', asset: a })} />
                </div>
                {#if !a.lines.length}<p class="muted small pad">Aucune position : touchez le compte pour en ajouter.</p>{/if}
                {#each a.lines as l}
                  <button class="line" on:click={() => (dialog = { kind: 'holdings', id: a.id })}>
                    <span class="rtext"><b>{l.ticker}</b>
                      <span class="muted small">{fmtShares(l.shares, hidden)} × {l.price > 0 ? eur(l.price, hidden, 2) : '—'}{l.category ? ` · ${l.category}` : ''}</span></span>
                    <span class="right"><span>{eur(l.value, hidden)}</span><span class="small" style="color: {changeColor(l.day_change_pct)}">{pct(l.day_change_pct)}</span></span>
                  </button>
                {/each}
              </section>
            {/each}
          {:else}
            <section class="card list">
              {#each assets as a (a.id)}
                <button class="simple" on:click={() => (dialog = { kind: 'asset', asset: a })}>
                  <span class="rtext"><span>{a.name}</span>
                    {#if a.loan}<span class="muted small">{eur(a.loan_monthly, hidden)}/mois · {a.loan.duration_months} mois · {num(a.loan.taeg, 2)} % TAEG</span>{/if}</span>
                  <b style={a.value < 0 ? `color: ${LOSS}` : ''}>{eur(a.value, hidden)}</b>
                </button>
              {/each}
            </section>
          {/if}
        {/each}
      </div>
    </div>
  {/if}
</div>

{#if dialog?.kind === 'asset' && state}
  <AssetDialog {state} asset={dialog.asset} on:save={saveAsset} on:delete={deleteAsset} on:close={() => (dialog = null)} />
{:else if dialog?.kind === 'holdings' && state}
  <HoldingsDialog {state} assetId={dialog.id} {hidden} on:set={setHolding} on:delete={deleteHolding} on:close={() => (dialog = null)} />
{:else if dialog?.kind === 'rate'}
  <RateDialog label={dialog.label} current={dialog.current} auto={dialog.auto} on:save={saveRate} on:close={() => (dialog = null)} />
{:else if dialog?.kind === 'import'}
  <ImportDialog on:done={imported} on:close={() => (dialog = null)} />
{/if}

<style>
  .page { height: 100%; overflow-y: auto; padding: 12px 20px calc(24px + var(--bottom-bar)); }
  header { display: flex; align-items: center; gap: 6px; margin-bottom: 12px; }
  h1 { margin: 0; font-size: 24px; font-weight: 600; }
  .grow { flex: 1; }
  .add-icon { display: none; }
  .error, .err { color: var(--error); }
  .center { text-align: center; padding: 40px; }
  .empty { max-width: 420px; margin: 60px auto; display: flex; flex-direction: column; align-items: center; gap: 10px; text-align: center; color: var(--outline); }
  .empty h2 { margin: 0; color: var(--on-surface); }
  .empty p { margin: 0 0 8px; }
  .body { display: flex; gap: 20px; align-items: flex-start; }
  .main { flex: 3; min-width: 0; display: flex; flex-direction: column; gap: 14px; }
  .side { flex: 2; min-width: 0; display: flex; flex-direction: column; gap: 10px; }
  .card { background: var(--surface); border-radius: 22px; padding: 16px 18px; min-width: 0; }
  .card h2 { margin: 0 0 8px; font-size: 16px; font-weight: 650; }
  .hero { background: var(--primary-container); color: var(--on-primary-container); border-radius: 24px; padding: 18px 20px; display: flex; flex-direction: column; }
  .hero strong { font-size: 36px; font-weight: 650; line-height: 1.15; }
  .small { font-size: 12.5px; }
  .block { display: block; }
  .tabs { display: flex; background: var(--surface-high); border: 1px solid var(--outline-variant); border-radius: 22px; padding: 2px; }
  .tabs button { flex: 1; border: none; background: transparent; border-radius: 20px; padding: 7px 4px; cursor: pointer; font-weight: 600; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .tabs button.on { background: var(--primary); color: var(--on-primary); }
  .donuts { display: grid; grid-template-columns: repeat(auto-fit, minmax(280px, 1fr)); gap: 14px; }
  .legend, .hrows { display: flex; flex-direction: column; margin-top: 8px; }
  .lrow, .rrow, .line, .simple, .aname {
    display: flex; align-items: center; gap: 10px; border: none; background: transparent; text-align: left; cursor: pointer;
    border-radius: 10px; padding: 7px 6px; width: 100%; min-width: 0;
  }
  .lrow:hover, .rrow:hover, .line:hover, .simple:hover, .aname:hover { background: var(--surface-high); }
  .lrow.selected { background: var(--secondary-container); }
  .lrow.dim { opacity: 0.5; }
  .bold { font-weight: 700; }
  .lname { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .amount { min-width: 86px; text-align: right; }
  i { display: inline-block; width: 10px; height: 10px; border-radius: 50%; flex: none; margin-right: 6px; }
  .rtext { flex: 1; min-width: 0; display: flex; flex-direction: column; }
  .rtext > span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .pill { border-radius: 12px; padding: 3px 10px; font-size: 13px; background: var(--surface-high); color: var(--on-surface-variant); white-space: nowrap; }
  .pill.set { background: var(--secondary-container); color: var(--on-secondary-container); }
  .big { font-size: 26px; font-weight: 650; }
  table { width: 100%; border-collapse: collapse; font-size: 14px; }
  th, td { text-align: right; padding: 6px 4px; border-bottom: 1px solid color-mix(in srgb, var(--outline-variant) 45%, transparent); white-space: nowrap; }
  th:first-child, td:first-child { text-align: left; white-space: normal; }
  thead th { font-size: 12px; font-weight: 500; color: var(--on-surface-variant); }
  tfoot th { border-bottom: none; }
  .sub { display: block; margin-left: 16px; }
  .chips { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 10px; }
  .chart { position: relative; margin: 8px 0 4px; }
  .reset { position: absolute; top: 0; left: 0; background: var(--surface-high); }
  .ghead { display: flex; justify-content: space-between; color: var(--primary); font-weight: 700; font-size: 16px; padding: 8px 6px 0; }
  .ghead span:last-child { color: var(--on-surface); }
  .account { padding: 6px; }
  .ahead { display: flex; align-items: center; gap: 6px; padding-right: 4px; }
  .aname { flex: 1; flex-direction: column; align-items: flex-start; gap: 0; }
  .pad { padding: 0 8px 8px; margin: 0; }
  .line { padding: 6px 8px; }
  .right { display: flex; flex-direction: column; align-items: flex-end; }
  .list { padding: 6px; }
  .simple { padding: 12px 10px; }
  @media (max-width: 1099px) {
    .body { flex-direction: column; align-items: stretch; }
  }
  @media (max-width: 600px) {
    .page { padding: 10px 12px calc(20px + var(--bottom-bar)); }
    .import { display: none; }
    .add-label { display: none; }
    .add-icon { display: inline-flex; }
    header .btn.primary { padding: 8px 10px; }
    .hero strong { font-size: 30px; }
    .mid { display: none; }
    table { font-size: 13px; }
  }
</style>
