<script>
  // The one-time import of PersonalDashboard: its portfolio.json and telework.json (from Documents/PersonalDashboard
  // on the phone or the PC), sent to the server, which writes them only while neither Mémento file exists.
  import { createEventDispatcher } from 'svelte';
  import Modal from '../../lib/components/Modal.svelte';
  import { showError } from '../../lib/ui.js';
  import { api, pickImportFiles } from './portfolio.js';

  const dispatch = createEventDispatcher();
  /** @type {{ portfolio: string | null, telework: string | null }} */
  let picked = { portfolio: null, telework: null };
  let busy = false;

  /** @param {Event} e */
  async function choose(e) {
    const input = /** @type {HTMLInputElement} */ (e.target);
    const files = await Promise.all([...(input.files || [])].map(async (f) => ({ name: f.name, text: await f.text() })));
    picked = pickImportFiles(files);
  }

  async function run() {
    busy = true;
    try {
      const done = await api.importPd(picked.portfolio, picked.telework);
      dispatch('done', done);
    } catch (error) {
      showError(error, 'Import');
    } finally {
      busy = false;
    }
  }
</script>

<Modal title="Importer depuis PersonalDashboard" on:close>
  <p>Choisissez <b>portfolio.json</b> et <b>telework.json</b> dans le dossier <b>Documents/PersonalDashboard</b>.
    L'import n'est possible qu'une fois, tant que Portfolio et Télétravail sont vides.</p>
  <input type="file" accept=".json,application/json" multiple on:change={choose} />
  <ul class="muted">
    <li>Portfolio : {picked.portfolio ? 'trouvé' : 'non choisi'}</li>
    <li>Télétravail : {picked.telework ? 'trouvé' : 'non choisi'}</li>
  </ul>
  <svelte:fragment slot="actions">
    <button class="btn" on:click={() => dispatch('close')}>Annuler</button>
    <button class="btn primary" disabled={busy || (!picked.portfolio && !picked.telework)} on:click={run}>Importer</button>
  </svelte:fragment>
</Modal>

<style>
  p { margin: 0 0 14px; }
  ul { margin: 12px 0 0; padding-left: 20px; font-size: 14px; }
</style>
