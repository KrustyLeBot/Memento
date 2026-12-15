<script>
  // A donut of positive values; hovering or tapping a slice (or its legend row, in the parent) selects it and the hole
  // shows its amount and share.
  import { createEventDispatcher } from 'svelte';
  import { color } from '../../lib/finance.js';

  /** @type {number[]} */
  export let values;
  export let offset = 0;
  /** @type {number | null} */
  export let selected = null;
  export let top = '';
  export let bottom = '';
  const dispatch = createEventDispatcher();
  const R = 100;
  const W = 30;

  $: total = values.reduce((a, v) => a + Math.max(0, v), 0);
  $: arcs = (() => {
    let a0 = 0;
    const n = values.filter((v) => v > 0).length;
    return values.map((v, i) => {
      const sweep = total > 0 ? (Math.max(0, v) / total) * 2 * Math.PI : 0;
      const gap = n > 1 ? 0.012 : 0;
      const arc = { i, a: a0 + gap / 2, b: a0 + sweep - gap / 2, v };
      a0 += sweep;
      return arc;
    }).filter((x) => x.v > 0);
  })();

  /** @param {number} a @param {number} r */
  const pt = (a, r) => `${(110 + r * Math.sin(a)).toFixed(2)} ${(110 - r * Math.cos(a)).toFixed(2)}`;
  /** @param {{ a: number, b: number }} arc @param {number} grow */
  function path(arc, grow) {
    const ro = R + grow;
    const ri = R - W;
    const large = arc.b - arc.a > Math.PI ? 1 : 0;
    if (arc.b - arc.a >= 2 * Math.PI - 0.001) {
      return `M ${pt(0, ro)} A ${ro} ${ro} 0 1 1 ${pt(Math.PI, ro)} A ${ro} ${ro} 0 1 1 ${pt(0, ro)} Z ` +
        `M ${pt(0, ri)} A ${ri} ${ri} 0 1 0 ${pt(Math.PI, ri)} A ${ri} ${ri} 0 1 0 ${pt(0, ri)} Z`;
    }
    return `M ${pt(arc.a, ro)} A ${ro} ${ro} 0 ${large} 1 ${pt(arc.b, ro)} L ${pt(arc.b, ri)} A ${ri} ${ri} 0 ${large} 0 ${pt(arc.a, ri)} Z`;
  }
</script>

<svg viewBox="0 0 220 220" class="donut" role="img" aria-label={`${top} ${bottom}`}>
  {#each arcs as arc (arc.i)}
    <!-- svelte-ignore a11y-click-events-have-key-events a11y-no-static-element-interactions -->
    <path d={path(arc, selected === arc.i ? 6 : 0)} fill={color(arc.i + offset)} fill-rule="evenodd"
      opacity={selected === null || selected === arc.i ? 1 : 0.3}
      on:pointerenter={(e) => e.pointerType === 'mouse' && dispatch('select', arc.i)}
      on:pointerleave={(e) => e.pointerType === 'mouse' && dispatch('select', null)}
      on:click={() => dispatch('select', selected === arc.i ? null : arc.i)} />
  {/each}
  <text x="110" y="100" text-anchor="middle" class="top">{top.length > 22 ? `${top.slice(0, 21)}…` : top}</text>
  <text x="110" y="126" text-anchor="middle" class="bottom">{bottom}</text>
</svg>

<style>
  .donut { width: 100%; max-width: 250px; display: block; margin: 0 auto; }
  path { cursor: pointer; transition: opacity 0.15s; }
  .top { font-size: 11px; fill: var(--on-surface-variant); }
  .bottom { font-size: 16px; font-weight: 650; fill: var(--on-surface); }
</style>
