import { api } from './api';

/** Public sign-in options. Cached so the sign-in page can show the Google button on first paint. */
export interface AuthConfig { signup: string; google: boolean }

const KEY = 'pa_auth_config';
// Production has Google sign-in on, so assume it until the server says otherwise.
const DEFAULT: AuthConfig = { signup: 'open', google: true };

export function cachedAuthConfig(): AuthConfig {
  try {
    const v = JSON.parse(localStorage.getItem(KEY) || 'null');
    if (v && typeof v.signup === 'string' && typeof v.google === 'boolean') return v;
  } catch { /* storage unavailable */ }
  return DEFAULT;
}

let inflight: Promise<AuthConfig> | null = null;
export function loadAuthConfig(): Promise<AuthConfig> {
  inflight ??= api('/api/auth/config').then((c) => {
    const v: AuthConfig = { signup: String(c.signup), google: !!c.google };
    try { localStorage.setItem(KEY, JSON.stringify(v)); } catch { /* ignore */ }
    return v;
  }).finally(() => { window.setTimeout(() => { inflight = null; }, 30_000); });
  return inflight;
}
