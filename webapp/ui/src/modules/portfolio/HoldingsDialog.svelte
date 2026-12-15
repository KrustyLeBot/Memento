<script>
  // The positions of a stock or crypto account: list, add, edit (ticker, shares, category), delete. Every change goes
  // to the server at once through the page (events `set`, `delete`), which hands back the new state.
  import { createEventDispatcher } from 'svelte';
  import Modal from '../../lib/components/Modal.svelte';
  import IconButton from '../../lib/components/IconButton.svelte';
  import { eur, inputText, parse, shares as fmtShares } from '../../lib/finance.js';

  /** @type {import('./portfolio.js').State} */
  export let state;
  export let assetId = 0;
  export let hidden = false;
  const dispatch = createEventDispatcher();

  $: asset = state.assets.find((a) => a.id === assetId);
  $: if (!asset) dispatch('close');
  /** @type {number | null} -1 = a new position */
  let editing = null;
  let ticker = '';
  let count = '';
  let category = '';
  let problem = '';
  let started = false;
  $: if (asset && !started) {
    started = true;
    if (!asset.holdings.length) edit(-1);
  }

  /** @param {number} i */
  function edit(i) {
    editing = i;
    problem = '';
    const h = i >= 0 ? asset?.holdings[i] : null;
    ticker = h?.ticker ?? '';
    count = inputText(h?.shares);
    category = h ? state.ticker_categories[h.ticker] ?? '' : '';
  }

  function submit() {
    const t = ticker.trim().toUpperCase();
    const n = parse(count);
    if (!t || n === null || n < 0) return (problem = 'Indiquez un ticker et un nombre de parts.');
    dispatch('set', { index: editing !== null && editing >= 0 ? editing : null, ticker: t, shares: n, category: category.trim() });
    editing = null;
  }
</script>

<Modal title={asset ? `Positions · ${asset.name}` : 'Positions'} wide on:close>
  {#if asset}
    {#if !asset.holdings.length}<p class="muted">Aucune position pour ce compte.</p>{/if}
    <ul>
      {#each asset.holdings as h, i}
        <li>
          <span class="what">
            <b>{h.ticker}</b>
            <span class="muted">{fmtShares(h.shares, hidden)} × {h.price !== null ? eur(h.price, hidden, 2) : '—'}{state.ticker_categories[h.ticker] ? ` · ${state.ticker_categories[h.ticker]}` : ''}</span>
          </span>
          <span>{h.price !== null ? eur(h.price * h.shares, hidden) : '—'}</span>
          <IconButton icon="edit" label="Modifier" size={20} on:click={() => edit(i)} />
          <IconButton icon="delete" label="Supprimer" size={20} on:click={() => dispatch('delete', i)} />
        </li>
      {/each}
    </ul>
    {#if editing !== null}
      <form class="form" on:submit|preventDefault={submit}>
        <b>{editing >= 0 ? 'Modifier la position' : 'Nouvelle position'}</b>
        <div class="row">
          <input class="field" placeholder="Ticker (CW8.PA)" bind:value={ticker} on:input={() => (ticker = ticker.toUpperCase())} autocapitalize="characters" />
          <input class="field" placeholder="Parts" inputmode="decimal" bind:value={count} />
        </div>
        <input class="field" placeholder="Catégorie (regroupe les graphiques), ex. MSCI World" bind:value={category} list="pf-categories" />
        <datalist id="pf-categories">{#each state.categories as c}<option value={c}></option>{/each}</datalist>
        {#if state.categories.length}
          <div class="chips">{#each state.categories as c}<button type="button" class="chip" class:on={category === c} on:click={() => (category = c)}>{c}</button>{/each}</div>
        {/if}
        {#if problem}<p class="problem">{problem}</p>{/if}
        <div class="buttons">
          <button type="button" class="btn" on:click={() => (editing = null)}>Annuler</button>
          <button type="submit" class="btn primary">{editing >= 0 ? 'Enregistrer' : 'Ajouter'}</button>
        </div>
      </form>
    {/if}
  {/if}
  <svelte:fragment slot="actions">
    {#if editing === null}<button class="btn tonal" on:click={() => edit(-1)}>Ajouter une position</button>{/if}
    <button class="btn" on:click={() => dispatch('close')}>Fermer</button>
  </svelte:fragment>
</Modal>

<style>
  ul { list-style: none; margin: 0; padding: 0; }
  li { display: flex; align-items: center; gap: 6px; padding: 6px 0; border-bottom: 1px solid color-mix(in srgb, var(--outline-variant) 50%, transparent); }
  .what { flex: 1; min-width: 0; display: flex; flex-direction: column; }
  .what .muted { font-size: 13px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .form { margin-top: 14px; background: var(--surface); border-radius: 16px; padding: 14px; display: flex; flex-direction: column; gap: 10px; }
  .row { display: flex; gap: 8px; }
  .chips { display: flex; flex-wrap: wrap; gap: 6px; }
  .problem { color: var(--error); margin: 0; font-size: 14px; }
  .buttons { display: flex; justify-content: flex-end; gap: 8px; }
</style>
