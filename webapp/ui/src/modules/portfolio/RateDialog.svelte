<script>
  // A projection rate typed by hand; for a stock category, empty goes back to the computed CAGR (`auto`).
  import { createEventDispatcher } from 'svelte';
  import Modal from '../../lib/components/Modal.svelte';
  import { inputText, parse, rate } from '../../lib/finance.js';

  export let label = '';
  /** @type {number | null} */
  export let current = null;
  /** @type {number | null} */
  export let auto = null;
  const dispatch = createEventDispatcher();
  let text = inputText(current);
  let problem = '';

  function save() {
    const v = text.trim() ? parse(text) : null;
    if (text.trim() && v === null) return (problem = 'Taux invalide.');
    dispatch('save', v);
  }
</script>

<Modal title="Taux de projection" on:close>
  <p class="name">{label}</p>
  <form on:submit|preventDefault={save}>
    <label>Taux (%/an)
      <input class="field" inputmode="decimal" bind:value={text} placeholder={auto !== null ? `Vide : CAGR auto (${rate(auto)})` : 'Vide : 0 %/an'} />
    </label>
    {#if problem}<p class="problem">{problem}</p>{/if}
  </form>
  <svelte:fragment slot="actions">
    <button class="btn" on:click={() => dispatch('close')}>Annuler</button>
    <button class="btn primary" on:click={save}>Enregistrer</button>
  </svelte:fragment>
</Modal>

<style>
  .name { margin: -4px 0 12px; font-weight: 600; }
  label { display: flex; flex-direction: column; gap: 4px; font-size: 13px; color: var(--on-surface-variant); }
  label :global(input) { color: var(--on-surface); font-size: 15px; }
  .problem { color: var(--error); margin: 8px 0 0; font-size: 14px; }
</style>
