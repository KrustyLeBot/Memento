// @ts-check
import { api } from './telework.js';

export default {
  key: 'telework', label: 'Télétravail', icon: 'homeWork', hideable: true, load: () => import('./TeleworkPage.svelte'),
  prefetch: () => api.prefetch(),
};
