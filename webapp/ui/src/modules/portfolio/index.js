// @ts-check
import { api } from './portfolio.js';

export default {
  key: 'portfolio', label: 'Portfolio', icon: 'wallet', hideable: true, load: () => import('./PortfolioPage.svelte'),
  prefetch: () => api.prefetch(),
};
