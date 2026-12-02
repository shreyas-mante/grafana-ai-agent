import { api } from './api';
import { navigate } from './router';

export const DEMO_INVESTIGATION = 'inv_de30c0ffee000001';

/** Opens the public read-only demo workspace on the sample incident. No account needed. */
export async function startDemo() {
  await api('/api/auth/demo', 'POST', {});
  navigate(`/app/inv/${DEMO_INVESTIGATION}`);
  window.dispatchEvent(new Event('pa-session-changed'));
}
