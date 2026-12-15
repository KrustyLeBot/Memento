<script>
  // The module switcher: a left rail on a wide screen (like the Windows app), a bottom bar on a phone. Pointing at
  // an entry (hover, focus, the start of a touch) fetches its page and its list ahead of the click. On a phone, when
  // the modules do not all fit, the last entry ("Plus") opens a sheet with the others and Réglages (lib/bar.js).
  import Icon from './Icon.svelte';
  import { href } from '../router.js';
  import { barModules } from '../bar.js';
  /** @type {{ key: string, label: string, icon: any, load?: () => Promise<any>, prefetch?: () => Promise<any> }[]} */
  export let modules;
  export let current = '';

  let sheet = false;
  $: bar = barModules(modules, current);
  $: overflow = bar.more.length > 0;
  $: if (current) sheet = false;

  /** @param {(typeof modules)[number]} m */
  function approach(m) {
    if (m.key === current) return;
    m.load?.().catch(() => {}); // a failed chunk is reported when the module is actually opened
    m.prefetch?.();
  }
</script>

<nav class="rail" class:overflow aria-label="Modules">
  {#each modules as m (m.key)}
    <a class="item" class:on={current === m.key} class:extra={!bar.shown.includes(m)} href={href([m.key])}
      aria-current={current === m.key ? 'page' : undefined}
      on:pointerenter={() => approach(m)} on:focus={() => approach(m)} on:touchstart|passive={() => approach(m)}>
      <span class="pill"><Icon name={m.icon} /></span>
      <span class="label">{m.label}</span>
    </a>
  {/each}
  <span class="spacer"></span>
  <a class="item settings" class:on={current === 'settings'} href={href(['settings'])} aria-current={current === 'settings' ? 'page' : undefined}>
    <span class="pill"><Icon name="settings" /></span>
    <span class="label">Réglages</span>
  </a>
  {#if overflow}
    <button type="button" class="item plus" class:on={current === 'settings' || bar.more.some((m) => m.key === current)}
      aria-expanded={sheet} on:click={() => (sheet = !sheet)}>
      <span class="pill"><Icon name="apps" /></span>
      <span class="label">Plus</span>
    </button>
  {/if}
</nav>

{#if sheet}
  <!-- svelte-ignore a11y-click-events-have-key-events a11y-no-static-element-interactions -->
  <div class="scrim" on:click|self={() => (sheet = false)}>
    <div class="sheet" role="menu">
      {#each bar.more as m (m.key)}
        <a class="entry" role="menuitem" href={href([m.key])} on:click={() => (sheet = false)}
          on:touchstart|passive={() => approach(m)}>
          <Icon name={m.icon} /> {m.label}
        </a>
      {/each}
      <a class="entry" role="menuitem" href={href(['settings'])} on:click={() => (sheet = false)}>
        <Icon name="settings" /> Réglages
      </a>
    </div>
  </div>
{/if}

<svelte:window on:keydown={(e) => e.key === 'Escape' && (sheet = false)} />

<style>
  .rail {
    width: 84px; flex: none; background: var(--surface); display: flex; flex-direction: column; align-items: center;
    gap: 6px; padding: 12px 6px; overflow-y: auto;
  }
  .spacer { flex: 1; }
  .item {
    display: flex; flex-direction: column; align-items: center; gap: 4px; text-decoration: none; color: var(--on-surface);
    width: 72px; padding: 4px 0; border-radius: 16px; font-size: 12px; font-weight: 500; flex: none;
  }
  button.item { border: none; background: transparent; cursor: pointer; font: inherit; font-size: 12px; font-weight: 500; }
  .plus { display: none; }
  .pill { width: 56px; height: 32px; border-radius: 16px; display: flex; align-items: center; justify-content: center; }
  .item:hover .pill { background: var(--surface-high); }
  .item.on .pill { background: var(--primary-container); color: var(--on-primary-container); }
  .item.on .label { font-weight: 700; }
  .scrim { display: none; }
  @media (max-width: 719px) {
    .rail {
      position: fixed; left: 0; right: 0; bottom: 0; width: auto; height: calc(68px + env(safe-area-inset-bottom));
      flex-direction: row; justify-content: space-around; padding: 6px 4px env(safe-area-inset-bottom); z-index: 30;
      box-shadow: 0 -1px 0 var(--outline-variant); overflow: visible;
    }
    .spacer { display: none; }
    .item { width: auto; flex: 1; min-width: 0; }
    .label { max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 11px; }
    .overflow .extra, .overflow .settings { display: none; }
    .overflow .plus { display: flex; }
    .scrim { display: block; position: fixed; inset: 0; z-index: 29; background: rgba(20, 10, 12, 0.3); }
    .sheet {
      position: absolute; left: 8px; right: 8px; bottom: calc(76px + env(safe-area-inset-bottom));
      background: var(--surface-high); border-radius: 20px; padding: 8px; box-shadow: var(--shadow);
      display: flex; flex-direction: column; animation: up 0.14s ease-out;
    }
    .entry {
      display: flex; align-items: center; gap: 14px; padding: 12px 14px; border-radius: 14px; color: var(--on-surface);
      text-decoration: none; font-weight: 500;
    }
    .entry:hover { background: var(--surface); }
  }
  @keyframes up { from { transform: translateY(12px); opacity: 0; } }
</style>
