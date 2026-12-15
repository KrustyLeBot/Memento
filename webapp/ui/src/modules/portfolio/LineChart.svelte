<script>
  // The projection: years placed proportionally (0 = today), a line per asset, the total thicker and filled. Hovering
  // or dragging picks the nearest year (`pick`).
  import { createEventDispatcher } from 'svelte';
  import { niceTicks } from '../../lib/finance.js';

  /** @type {number[]} */
  export let x;
  /** @type {{ label: string, color: string, points: number[], emphasized: boolean }[]} */
  export let series;
  /** @type {number | null} */
  export let pick = null;
  export let hidden = false;
  /** @type {(v: number) => string} */
  export let yLabel = (v) => String(v);
  const dispatch = createEventDispatcher();
  const H = 260;
  let width = 600;

  $: left = hidden ? 10 : 62;
  $: right = width - 12;
  const top = 10;
  const bottom = H - 26;
  $: all = series.flatMap((s) => s.points);
  $: lo = Math.min(0, ...all);
  $: hi = Math.max(lo + 1, ...all);
  $: ticks = niceTicks(lo, hi);
  $: yLo = Math.min(lo, ticks[0]);
  $: yHi = Math.max(hi, ticks[ticks.length - 1]);
  $: px = (/** @type {number} */ v) => left + (v / x[x.length - 1]) * (right - left);
  $: py = (/** @type {number} */ v) => bottom - ((v - yLo) / (yHi - yLo)) * (bottom - top);
  $: roomy = x.length < 2 || px(x[1]) - px(x[0]) >= 28; // else only today, +5, +10 and +20
  $: ordered = [...series].sort((a, b) => Number(a.emphasized) - Number(b.emphasized));
  $: line = (/** @type {number[]} */ pts) => pts.map((v, i) => `${i ? 'L' : 'M'}${px(x[i]).toFixed(1)} ${py(v).toFixed(1)}`).join(' ');

  /** @param {PointerEvent} e */
  function move(e) {
    if (e.pointerType !== 'mouse' && e.type === 'pointermove' && !e.buttons) return;
    const rect = /** @type {Element} */ (e.currentTarget).getBoundingClientRect();
    const v = ((e.clientX - rect.left - left) / Math.max(1, right - left)) * x[x.length - 1];
    let best = 0;
    x.forEach((xv, i) => { if (Math.abs(xv - v) < Math.abs(x[best] - v)) best = i; });
    if (best !== pick) dispatch('pick', best);
  }
</script>

<div class="wrap" bind:clientWidth={width}>
  <svg {width} height={H} on:pointermove={move} on:pointerdown={move} role="img" aria-label="Projection">
    <defs>
      {#each series.filter((s) => s.emphasized) as s, i}
        <linearGradient id="proj-fill-{i}" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stop-color={s.color} stop-opacity="0.22" /><stop offset="1" stop-color={s.color} stop-opacity="0" />
        </linearGradient>
      {/each}
    </defs>
    {#each ticks as t}
      <line x1={left} x2={right} y1={py(t)} y2={py(t)} class="grid" />
      {#if !hidden}<text x={left - 6} y={py(t) + 4} text-anchor="end" class="axis">{yLabel(t)}</text>{/if}
    {/each}
    {#each x as v}
      {#if roomy || v % 5 === 0}
        <text x={px(v)} y={H - 8} text-anchor="middle" class="axis">{v === 0 ? 'Auj.' : `+${v}`}</text>
      {/if}
    {/each}
    {#each series.filter((s) => s.emphasized) as s, i}
      <path d={`${line(s.points)} L${px(x[x.length - 1])} ${bottom} L${px(x[0])} ${bottom} Z`} fill="url(#proj-fill-{i})" />
    {/each}
    {#each ordered as s}
      <path d={line(s.points)} fill="none" stroke={s.color} stroke-width={s.emphasized ? 3 : 1.6} stroke-linecap="round" stroke-linejoin="round" />
    {/each}
    {#if pick !== null && pick < x.length}
      <line x1={px(x[pick])} x2={px(x[pick])} y1={top} y2={bottom} class="cursor" />
      {#each series as s}
        <circle cx={px(x[pick])} cy={py(s.points[pick])} r={s.emphasized ? 5 : 3.5} fill={s.color} />
      {/each}
    {/if}
  </svg>
</div>

<style>
  .wrap { width: 100%; touch-action: pan-y; }
  svg { display: block; cursor: crosshair; }
  .grid { stroke: var(--outline-variant); stroke-opacity: 0.5; }
  .axis { font-size: 11px; fill: var(--on-surface-variant); }
  .cursor { stroke: var(--on-surface-variant); stroke-dasharray: 4 4; }
</style>
