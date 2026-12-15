<script>
  // Create or edit an asset: its type (at creation), name, and as the type needs a value, a loan or a projection rate.
  // Events: `save` (fields for the API), `delete`, `close`.
  import { createEventDispatcher } from 'svelte';
  import Modal from '../../lib/components/Modal.svelte';
  import { confirm } from '../../lib/ui.js';
  import { eur, inputText, parse } from '../../lib/finance.js';

  /** @type {import('./portfolio.js').State} */
  export let state;
  /** @type {import('./portfolio.js').Asset | null} */
  export let asset = null;
  const dispatch = createEventDispatcher();

  let type = asset?.type ?? 'livret';
  let name = asset?.name ?? '';
  let value = asset ? inputText(asset.input_value) : '';
  let rateText = inputText(asset?.rate);
  let start = asset?.loan?.start_date ?? new Date().toISOString().slice(0, 10);
  let months = asset?.loan ? String(asset.loan.duration_months) : '';
  let taeg = inputText(asset?.loan?.taeg);
  let borrowed = inputText(asset?.loan?.amount_borrowed);
  let problem = '';

  $: ticker = state.ticker_types.includes(type);
  $: debt = type === 'dette';
  $: rated = state.rated_types.includes(type);
  $: loan = (() => {
    const m = parse(months);
    const t = parse(taeg);
    const b = parse(borrowed);
    if (!/^\d{4}-\d{2}-\d{2}$/.test(start) || m === null || m <= 0 || !Number.isInteger(m) || t === null || b === null) return null;
    return { start_date: start, duration_months: m, taeg: t, amount_borrowed: b };
  })();
  $: monthly = loan ? payment(loan.amount_borrowed, loan.taeg, loan.duration_months) : null;

  /** Same formula as core finance.monthly_payment. @param {number} amount @param {number} taegPct @param {number} n */
  function payment(amount, taegPct, n) {
    const r = taegPct / 100 / 12;
    return r === 0 ? amount / n : (amount * r) / (1 - (1 + r) ** -n);
  }

  function save() {
    problem = '';
    if (!name.trim()) return (problem = 'Le nom est obligatoire.');
    const v = value.trim() ? parse(value) : 0;
    if (!ticker && !debt && v === null) return (problem = 'Valeur invalide.');
    if (debt && !loan) return (problem = 'Prêt incomplet : date de début (AAAA-MM-JJ), durée en mois, TAEG et montant.');
    const r = rateText.trim() ? parse(rateText) : null;
    if (rated && rateText.trim() && r === null) return (problem = 'Rendement invalide.');
    dispatch('save', { type, name: name.trim(), value: v ?? 0, loan: debt ? loan : null, rate: rated ? r : null });
  }

  async function remove() {
    if (asset && (await confirm('Supprimer', `Supprimer « ${asset.name} » ?`, { confirm: 'Supprimer', danger: true }))) {
      dispatch('delete');
    }
  }
</script>

<Modal title={asset ? "Modifier l'actif" : 'Ajouter un actif'} on:close>
  {#if !asset}
    <div class="chips">
      {#each state.types as t}
        <button class="chip" class:on={type === t.key} on:click={() => (type = t.key)}>{t.label}</button>
      {/each}
    </div>
  {:else}
    <p class="muted kind">{state.types.find((t) => t.key === asset?.type)?.label}</p>
  {/if}
  <form on:submit|preventDefault={save}>
    <label>Nom<input class="field" bind:value={name} /></label>
    {#if debt}
      <label>Début<input class="field" type="date" bind:value={start} /></label>
      <div class="row">
        <label>Durée (mois)<input class="field" inputmode="numeric" bind:value={months} /></label>
        <label>TAEG (%)<input class="field" inputmode="decimal" bind:value={taeg} /></label>
      </div>
      <label>Montant emprunté (€)<input class="field" inputmode="decimal" bind:value={borrowed} /></label>
      {#if monthly !== null}<p class="muted note">Mensualité : {eur(monthly, false, 2)}</p>{/if}
    {:else if ticker}
      <p class="muted note">La valeur vient des positions (ticker × parts) au cours du jour.</p>
    {:else}
      <label>Valeur (€)<input class="field" inputmode="decimal" bind:value={value} placeholder="0" /></label>
    {/if}
    {#if rated}
      <label>Rendement (%/an)<input class="field" inputmode="decimal" bind:value={rateText} placeholder="Vide : 0 %/an" /></label>
      <p class="muted note">Pour la projection.</p>
    {/if}
    {#if problem}<p class="problem">{problem}</p>{/if}
    <button type="submit" hidden></button>
  </form>
  <svelte:fragment slot="actions">
    {#if asset}<button class="btn remove" on:click={remove}>Supprimer</button>{/if}
    <button class="btn" on:click={() => dispatch('close')}>Annuler</button>
    <button class="btn primary" on:click={save}>Enregistrer</button>
  </svelte:fragment>
</Modal>

<style>
  .chips { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 14px; }
  .kind { margin: -6px 0 10px; }
  form { display: flex; flex-direction: column; gap: 10px; }
  label { display: flex; flex-direction: column; gap: 4px; font-size: 13px; color: var(--on-surface-variant); flex: 1; }
  label :global(input) { color: var(--on-surface); font-size: 15px; }
  .row { display: flex; gap: 10px; }
  .note { margin: -4px 0 0; font-size: 13px; }
  .problem { color: var(--error); margin: 0; font-size: 14px; }
  .remove { color: var(--error); margin-right: auto; }
</style>
