<script>
  // Evenly spaced trading slots; the window lo..hi is shown. Mouse: wheel zooms around the pointer, a drag pans,
  // hovering reads a point. Touch: one finger reads a point, two fingers zoom and pan. Events: `pick` (index or
  // null), `window` ({ lo, hi }).
  import { createEventDispatcher } from 'svelte';
  import { niceTicks } from '../../lib/finance.js';

  /** @type {number[]} */
  export let values;
  export let lo = 0;
  export let hi = 0;
  /** @type {number | null} */
  export let pick = null;
  export let trend = '#2E9E6A';
  export let hidden = false;
  /** @type {(v: number) => string} */
  export let yLabel = (v) => String(v);
  /** @type {(i: number) => string} */
  export let xLabel = (i) => String(i);
  const dispatch = createEventDispatcher();
  const H = 250;
  let width = 600;

  $: right = width - (hidden ? 8 : 66);
  const top = 6;
  const bottom = H - 24;
  $: shown = values.slice(lo, hi + 1);
  $: rawMin = Math.min(...shown);
  $: rawMax = Math.max(...shown);
  $: pad = Math.max((rawMax - rawMin) * 0.08, Math.max(Math.abs(rawMax) * 0.002, 1));
  $: yMin = rawMin - pad;
  $: yMax = rawMax + pad;
  $: px = (/** @type {number} */ i) => ((i - lo) / Math.max(1, hi - lo)) * right;
  $: py = (/** @type {number} */ v) => bottom - ((v - yMin) / (yMax - yMin)) * (bottom - top);
  $: line = shown.map((v, k) => `${k ? 'L' : 'M'}${px(lo + k).toFixed(1)} ${py(v).toFixed(1)}`).join(' ');
  $: area = `${line} L${px(hi)} ${bottom} L${px(lo)} ${bottom} Z`;
  $: xTicks = [0, 1, 2, 3, 4].map((k) => lo + Math.round(((hi - lo) * k) / 4));

  /** @param {number} clientX @param {Element} el */
  function indexAt(clientX, el) {
    const f = Math.min(1, Math.max(0, (clientX - el.getBoundingClientRect().left) / Math.max(1, right)));
    return Math.max(lo, Math.min(hi, Math.round(lo + f * (hi - lo))));
  }

  /** @param {number} a @param {number} b */
  function setWindow(a, b) {
    const n = values.length;
    const span = Math.max(Math.min(4, n - 1), Math.min(n - 1, b - a));
    const start = Math.max(0, Math.min(n - 1 - span, a));
    const nlo = Math.round(start);
    const nhi = Math.round(start + span);
    if (nlo !== lo || nhi !== hi) dispatch('window', { lo: nlo, hi: nhi });
  }

  /** @param {WheelEvent} e */
  function wheel(e) {
    if (values.length < 3) return;
    e.preventDefault();
    const zoom = e.deltaY < 0 ? 0.85 : 1 / 0.85;
    const f = Math.min(1, Math.max(0, (e.clientX - /** @type {Element} */ (e.currentTarget).getBoundingClientRect().left) / Math.max(1, right)));
    const anchor = lo + f * (hi - lo);
    const a = anchor - (anchor - lo) * zoom;
    setWindow(a, a + (hi - lo) * zoom);
  }

  /** @type {Map<number, number>} pointer id -> clientX */
  const pointers = new Map();
  /** @type {{ x: number, lo: number, hi: number } | null} */
  let drag = null;
  /** @type {{ dist: number, mid: number, lo: number, hi: number } | null} */
  let pinch = null;

  /** @param {PointerEvent} e */
  function down(e) {
    const el = /** @type {Element} */ (e.currentTarget);
    el.setPointerCapture?.(e.pointerId);
    pointers.set(e.pointerId, e.clientX);
    if (e.pointerType === 'mouse') drag = { x: e.clientX, lo, hi };
    else if (pointers.size === 2) {
      const [a, b] = [...pointers.values()];
      pinch = { dist: Math.max(10, Math.abs(a - b)), mid: (a + b) / 2, lo, hi };
      dispatch('pick', null);
    } else dispatch('pick', indexAt(e.clientX, el));
  }

  /** @param {PointerEvent} e */
  function move(e) {
    const el = /** @type {Element} */ (e.currentTarget);
    if (pointers.has(e.pointerId)) pointers.set(e.pointerId, e.clientX);
    if (pinch && pointers.size === 2) {
      const [a, b] = [...pointers.values()];
      const span = (pinch.hi - pinch.lo) * (pinch.dist / Math.max(10, Math.abs(a - b)));
      const left = el.getBoundingClientRect().left;
      const anchor = pinch.lo + ((pinch.mid - left) / Math.max(1, right)) * (pinch.hi - pinch.lo);
      const shift = (((a + b) / 2 - pinch.mid) / Math.max(1, right)) * (pinch.hi - pinch.lo);
      const start = anchor - ((anchor - pinch.lo) / (pinch.hi - pinch.lo)) * span - shift;
      setWindow(start, start + span);
      return;
    }
    if (drag && e.buttons) {
      const shift = (-(e.clientX - drag.x) / Math.max(1, right)) * (drag.hi - drag.lo);
      setWindow(drag.lo + shift, drag.hi + shift);
      return;
    }
    if (e.pointerType === 'mouse' || pointers.size === 1) {
      const i = indexAt(e.clientX, el);
      if (i !== pick) dispatch('pick', i);
    }
  }

  /** @param {PointerEvent} e */
  function up(e) {
    pointers.delete(e.pointerId);
    drag = null;
    if (pointers.size < 2) pinch = null;
  }
</script>

<div class="wrap" bind:clientWidth={width}>
  <svg {width} height={H} on:wheel={wheel} on:pointerdown={down} on:pointermove={move} on:pointerup={up}
    on:pointercancel={up} on:pointerleave={(e) => e.pointerType === 'mouse' && dispatch('pick', null)}
    role="img" aria-label="Historique">
    <defs>
      <linearGradient id="hist-fill" x1="0" y1="0" x2="0" y2="1">
        <stop offset="0" stop-color={trend} stop-opacity="0.3" /><stop offset="1" stop-color={trend} stop-opacity="0" />
      </linearGradient>
    </defs>
    {#if !hidden}
      {#each niceTicks(yMin, yMax, 4) as t}
        <line x1="0" x2={right} y1={py(t)} y2={py(t)} class="grid" />
        <text x={right + 6} y={py(t) + 4} class="axis">{yLabel(t)}</text>
      {/each}
    {/if}
    {#each xTicks as i, k}
      <text x={Math.min(Math.max(px(i), 40), right - 40)} y={H - 6} text-anchor="middle" class="axis">{k % 2 === 0 || width > 520 ? xLabel(i) : ''}</text>
    {/each}
    <path d={area} fill="url(#hist-fill)" />
    <path d={line} fill="none" stroke={trend} stroke-width="2.2" stroke-linejoin="round" stroke-linecap="round" />
    {#if pick !== null && pick >= lo && pick <= hi}
      <line x1={px(pick)} x2={px(pick)} y1={top} y2={bottom} class="cursor" />
      <circle cx={px(pick)} cy={py(values[pick])} r="5" fill={trend} />
      <circle cx={px(pick)} cy={py(values[pick])} r="2" fill="white" />
    {/if}
  </svg>
</div>

<style>
  .wrap { width: 100%; }
  svg { display: block; cursor: crosshair; touch-action: pan-y; user-select: none; }
  .grid { stroke: var(--outline-variant); stroke-opacity: 0.5; }
  .axis { font-size: 11px; fill: var(--on-surface-variant); }
  .cursor { stroke: var(--on-surface-variant); stroke-dasharray: 4 4; }
</style>
