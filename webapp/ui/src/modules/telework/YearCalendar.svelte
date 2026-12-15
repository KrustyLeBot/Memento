<script>
  // The year's twelve months, as many per row as the width allows. A click (tap) edits a day; with a mouse, a drag
  // selects a range (months included); on a touch screen, a long press starts a range and a tap on its last day ends
  // it. Only workable days are picked (weekends and holidays are not counted).
  import { createEventDispatcher, onDestroy } from 'svelte';
  import { HOLIDAY, MONTHS, STATES, between, monthGrids } from './telework.js';

  /** @type {import('./telework.js').Day[]} */
  export let days;
  export let today = '';
  const dispatch = createEventDispatcher();

  $: months = monthGrids(days);
  /** @type {string | null} */
  let anchor = null;
  /** @type {string | null} */
  let hover = null;
  let dragging = false;
  /** a long press started a range on a touch screen: the next tap ends it */
  let touchRange = false;
  /** @type {any} */
  let pressTimer = null;
  let start = { x: 0, y: 0 };
  $: selected = new Set(anchor && hover ? between(days, anchor, hover) : []);

  /** @param {EventTarget | null} el */
  function dateOf(el) {
    const cell = el instanceof Element ? el.closest('[data-date]') : null;
    return cell instanceof HTMLElement ? cell.dataset.date || null : null;
  }

  /** @param {PointerEvent} e */
  function down(e) {
    const d = dateOf(e.target);
    if (!d || e.button > 0) return;
    start = { x: e.clientX, y: e.clientY };
    if (e.pointerType === 'mouse') {
      anchor = hover = d;
      dragging = true;
      return;
    }
    if (touchRange) return;
    clearTimeout(pressTimer);
    pressTimer = setTimeout(() => {
      anchor = hover = d;
      touchRange = true;
      navigator.vibrate?.(20);
    }, 450);
  }

  /** @param {PointerEvent} e */
  function move(e) {
    if (pressTimer && Math.hypot(e.clientX - start.x, e.clientY - start.y) > 8) {
      clearTimeout(pressTimer);
      pressTimer = null;
    }
    if (!dragging) return;
    const d = dateOf(document.elementFromPoint(e.clientX, e.clientY));
    if (d) hover = d;
  }

  /** @param {PointerEvent} e */
  function up(e) {
    clearTimeout(pressTimer);
    const wasTimer = pressTimer !== null;
    pressTimer = null;
    if (dragging) {
      dragging = false;
      finish();
      return;
    }
    if (e.pointerType === 'mouse') return;
    const d = dateOf(e.target);
    if (touchRange) {
      if (d && d !== anchor) {
        hover = d;
        finish();
      } else if (!d) cancel();
      return;
    }
    if (wasTimer && d && Math.hypot(e.clientX - start.x, e.clientY - start.y) <= 8) {
      anchor = hover = d;
      finish();
    }
  }

  function finish() {
    const picked = [...selected].sort();
    touchRange = false;
    if (picked.length) dispatch('pick', picked);
    anchor = hover = null;
  }

  function cancel() {
    touchRange = false;
    anchor = hover = null;
  }

  /** @param {import('./telework.js').Day} d */
  function title(d) {
    if (d.holiday) return d.holiday;
    if (d.weekend) return '';
    const am = STATES[/** @type {keyof typeof STATES} */ (d.am || 'office')].label;
    const pm = STATES[/** @type {keyof typeof STATES} */ (d.pm || 'office')].label;
    return am === pm ? am : `Matin : ${am} · Après-midi : ${pm}`;
  }
  const half = (/** @type {string} */ s) => STATES[/** @type {keyof typeof STATES} */ (s || 'office')].color;

  onDestroy(() => clearTimeout(pressTimer));
</script>

<svelte:window on:pointerup={(e) => dragging && up(e)} on:keydown={(e) => e.key === 'Escape' && cancel()} />

{#if touchRange}
  <div class="hint" role="status">
    Touchez le dernier jour de la plage
    <button class="btn" on:click={cancel}>Annuler</button>
  </div>
{/if}
<!-- svelte-ignore a11y-no-static-element-interactions -->
<div class="year" on:pointerdown={down} on:pointermove={move} on:pointerup={up} on:pointercancel={() => { clearTimeout(pressTimer); pressTimer = null; dragging = false; }}>
  {#each months as weeks, m}
    <section class="month">
      <h3>{MONTHS[m]}</h3>
      <div class="grid">
        {#each ['L', 'M', 'M', 'J', 'V', 'S', 'D'] as letter}<span class="wd">{letter}</span>{/each}
        {#each weeks as week}
          {#each week as d}
            {#if d}
              <button type="button" class="day" data-date={d.date} title={title(d)} class:weekend={d.weekend}
                class:today={d.date === today} class:sel={selected.has(d.date)} aria-pressed={selected.has(d.date)}
                style={d.holiday ? `--h: ${HOLIDAY}` : d.weekend ? '' : `--am: ${half(d.am)}; --pm: ${half(d.pm)}`}
                class:holiday={!!d.holiday}>
                <span class="n">{Number(d.date.slice(8))}</span>
                {#if d.overridden}<span class="mark"></span>{/if}
              </button>
            {:else}
              <span></span>
            {/if}
          {/each}
        {/each}
      </div>
    </section>
  {/each}
</div>

<style>
  .year {
    display: grid; grid-template-columns: repeat(auto-fill, minmax(232px, 1fr)); gap: 18px 22px; user-select: none;
    -webkit-user-select: none; -webkit-touch-callout: none;
  }
  h3 { margin: 0 0 6px 4px; font-size: 15px; font-weight: 700; }
  .grid { display: grid; grid-template-columns: repeat(7, 1fr); gap: 3px; }
  .wd { text-align: center; font-size: 11px; color: var(--on-surface-variant); padding-bottom: 2px; }
  .day {
    position: relative; aspect-ratio: 1; border: none; border-radius: 9px; padding: 0; cursor: pointer; overflow: hidden;
    background: linear-gradient(to bottom, color-mix(in srgb, var(--am) 42%, transparent) 0 calc(50% - 0.5px),
      transparent calc(50% - 0.5px) calc(50% + 0.5px), color-mix(in srgb, var(--pm) 42%, transparent) calc(50% + 0.5px));
    color: var(--on-surface); font-size: 13px; font-weight: 500; touch-action: manipulation;
  }
  .day.weekend { background: transparent; color: color-mix(in srgb, var(--on-surface-variant) 60%, transparent); cursor: default; }
  .day.holiday { background: color-mix(in srgb, var(--h) 30%, transparent); cursor: default; }
  .day.today { box-shadow: inset 0 0 0 2px var(--primary); font-weight: 800; }
  .day.sel { box-shadow: inset 0 0 0 3px var(--on-surface); }
  .n { position: relative; }
  .mark { position: absolute; top: 4px; right: 4px; width: 5px; height: 5px; border-radius: 50%; background: var(--on-surface); }
  .hint {
    position: sticky; top: 0; z-index: 2; display: flex; align-items: center; justify-content: space-between; gap: 8px;
    background: var(--secondary-container); color: var(--on-secondary-container); border-radius: 14px; padding: 4px 4px 4px 14px;
    margin-bottom: 10px; font-size: 14px;
  }
  @media (max-width: 400px) { .year { grid-template-columns: 1fr; } }
</style>
