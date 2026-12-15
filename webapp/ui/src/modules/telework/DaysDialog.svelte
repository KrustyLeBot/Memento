<script>
  // Sets the morning and afternoon of some days: whole-day buttons, or a choice per half ("Inchangé" for several
  // days keeps each day's own half).
  import { createEventDispatcher } from 'svelte';
  import Modal from '../../lib/components/Modal.svelte';
  import { STATES, dayText, parseDay } from './telework.js';

  /** @type {string[]} */
  export let dates;
  /** @type {{ am: string, pm: string } | undefined} the single day's override */
  export let current = undefined;
  const dispatch = createEventDispatcher();
  const single = dates.length === 1;
  const short = (/** @type {string} */ iso) => {
    const t = parseDay(iso);
    return `${String(t.getUTCDate()).padStart(2, '0')}/${String(t.getUTCMonth() + 1).padStart(2, '0')}`;
  };
  const title = single ? dayText(dates[0]) : `${dates.length} jours, du ${short(dates[0])} au ${short(dates[dates.length - 1])}`;
  /** @type {[string | null, string][]} value: null = keep, '' = default, else a state */
  const choices = [...(single ? [] : [[null, 'Inchangé']]), ['', 'Défaut'],
    ...Object.entries(STATES).map(([k, s]) => [k, s.label])];
  /** @type {string | null} */
  let am = single ? current?.am || '' : null;
  /** @type {string | null} */
  let pm = single ? current?.pm || '' : null;

  /** @param {string | null} a @param {string | null} p */
  const done = (a, p) => dispatch('apply', { am: a, pm: p });
</script>

<Modal {title} on:close>
  <div class="quick">
    {#each Object.entries(STATES) as [key, s]}
      <button class="chip" style="border-color: {s.color}" on:click={() => done(key, key)}>
        <span class="dot" style="background: {s.color}"></span>{s.label}
      </button>
    {/each}
    <button class="chip" on:click={() => done('', '')}>Par défaut</button>
  </div>
  {#each [['Matin', 'am'], ['Après-midi', 'pm']] as [label, half]}
    <div class="half">
      <span class="muted">{label}</span>
      <div class="chips">
        {#each choices as [value, text]}
          {#if half === 'am'}
            <button class="chip" class:on={am === value} on:click={() => (am = value)}>{text}</button>
          {:else}
            <button class="chip" class:on={pm === value} on:click={() => (pm = value)}>{text}</button>
          {/if}
        {/each}
      </div>
    </div>
  {/each}
  <svelte:fragment slot="actions">
    <button class="btn" on:click={() => dispatch('close')}>Annuler</button>
    <button class="btn primary" on:click={() => done(am, pm)}>Appliquer</button>
  </svelte:fragment>
</Modal>

<style>
  .quick { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 16px; }
  .dot { width: 9px; height: 9px; border-radius: 50%; margin-right: 4px; }
  .half { margin-top: 10px; }
  .half > span { display: block; font-size: 13px; margin-bottom: 6px; }
  .chips { display: flex; flex-wrap: wrap; gap: 6px; }
</style>
