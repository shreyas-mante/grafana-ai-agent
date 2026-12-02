import { useEffect, useState, type FormEvent } from 'react';
import { Icon } from '../components/Icon';
import { Alert, Button, TextInput } from '../components/ui';
import { api } from '../lib/api';
import { useDocumentTitle } from '../lib/hooks';
import { href, navigate, routes } from '../lib/router';
import Ambient from '../marketing/Ambient';
import { cachedAuthConfig, loadAuthConfig } from '../lib/authConfig';

type Mode = 'login' | 'signup' | 'join';

const GOOGLE_ERRORS: Record<string, string> = {
  denied: 'Google sign-in was cancelled.',
  expired: 'The Google sign-in took too long or was interrupted. Please try again.',
  invalid: 'Google sign-in could not be verified. Please try again.',
  unverified: 'Your Google email address is not verified.',
  invite: 'There is no PulseAgent account for that Google email. Ask a workspace owner for an invite link, then continue with Google from it.',
  conflict: 'That email is already linked to a different Google account.',
  noworkspace: "Your account isn't in any workspace. Ask an owner for an invite.",
  unavailable: 'Google sign-in is unavailable right now. Use your email and password instead.',
};

function GoogleMark() {
  return (
    <svg width="18" height="18" viewBox="0 0 48 48" aria-hidden="true">
      <path fill="#FFC107" d="M43.6 20.5H42V20H24v8h11.3C33.7 32.7 29.2 36 24 36c-6.6 0-12-5.4-12-12s5.4-12 12-12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 12.9 4 4 12.9 4 24s8.9 20 20 20 20-8.9 20-20c0-1.3-.1-2.4-.4-3.5z" />
      <path fill="#FF3D00" d="M6.3 14.7l6.6 4.8C14.7 15.1 19 12 24 12c3.1 0 5.8 1.2 7.9 3.1l5.7-5.7C34 6.1 29.3 4 24 4 16.3 4 9.7 8.3 6.3 14.7z" />
      <path fill="#4CAF50" d="M24 44c5.2 0 9.9-2 13.4-5.2l-6.2-5.2C29.2 35.1 26.7 36 24 36c-5.2 0-9.6-3.3-11.3-8l-6.5 5C9.5 39.6 16.2 44 24 44z" />
      <path fill="#1976D2" d="M43.6 20.5H42V20H24v8h11.3c-.8 2.2-2.2 4.2-4.1 5.6l6.2 5.2C37 39.2 44 34 44 24c0-1.3-.1-2.4-.4-3.5z" />
    </svg>
  );
}

const POINTS = [
  { icon: 'fileCode' as const, text: 'Exact file, line and commit behind each failure' },
  { icon: 'chart' as const, text: 'Evidence from metrics, logs, traces and runbooks' },
  { icon: 'shield' as const, text: 'Read-only investigations; you approve every fix' },
];

export default function Auth({ mode, invite, onDone }: { mode: Mode; invite?: string; onDone: () => void }) {
  useDocumentTitle(mode === 'login' ? 'Sign in' : mode === 'join' ? 'Join workspace' : 'Create account');
  const [useKey, setUseKey] = useState(false);
  const [signupMode, setSignupMode] = useState<string | null>(() => cachedAuthConfig().signup);
  const [googleOn, setGoogleOn] = useState(() => cachedAuthConfig().google);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [workspace, setWorkspace] = useState('');
  const [key, setKey] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    loadAuthConfig().then((c) => { setSignupMode(c.signup); setGoogleOn(c.google); }).catch(() => { /* keep the cached options */ });
    // Errors from the Google flow come back as ?auth_error=… ; show them once, then clean the address bar.
    const reason = new URLSearchParams(window.location.search).get('auth_error');
    if (reason) {
      setFormError(GOOGLE_ERRORS[reason] || GOOGLE_ERRORS.invalid);
      window.history.replaceState(null, '', window.location.pathname + window.location.hash);
    }
  }, []);
  const googleHref = '/api/auth/google/start' + (invite ? '?invite=' + encodeURIComponent(invite) : '');

  const creating = mode === 'signup' || mode === 'join';

  function validate() {
    const e: Record<string, string> = {};
    if (useKey && !creating) {
      if (!key.trim()) e.key = 'Enter your admin key.';
    } else {
      if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email.trim())) e.email = 'Enter a valid email address.';
      if (!password) e.password = 'Enter your password.';
      else if (creating && password.length < 12) e.password = 'Use at least 12 characters.';
    }
    setErrors(e);
    return Object.keys(e).length === 0;
  }

  async function submit(ev: FormEvent) {
    ev.preventDefault();
    setFormError('');
    if (!validate()) return;
    setBusy(true);
    try {
      if (!creating && useKey) await api('/api/auth/login', 'POST', { apiKey: key.trim() });
      else if (!creating) await api('/api/auth/login', 'POST', { email: email.trim(), password });
      else await api('/api/auth/signup', 'POST', { email: email.trim(), password, workspaceName: workspace.trim() || null, inviteToken: invite || null });
      setKey('');
      setPassword('');
      navigate(routes.app, true);
      onDone();
    } catch (err: any) {
      setFormError(err.message);
    } finally {
      setBusy(false);
    }
  }

  const signupClosed = mode === 'signup' && signupMode !== null && signupMode !== 'open';

  return (
    <div className="auth">
      <aside className="auth-side">
        <a className="brand brand-light" href={href(routes.home)}><span className="brand-mark"><Icon name="logo" size={18} /></span>PulseAgent</a>
        <div className="auth-side-copy">
          <h2>Investigate incidents in minutes, not hours.</h2>
          <ul>{POINTS.map((p) => <li key={p.text}><Icon name={p.icon} />{p.text}</li>)}</ul>
        </div>
        <p className="auth-side-foot">Sessions use secure, HttpOnly cookies. Keys and passwords are never stored in your browser.</p>
      </aside>

      <main className="auth-main l-has-ambient">
        <Ambient variant="b" />
        <a className="auth-back" href={href(routes.home)}><Icon name="arrowLeft" size={14} />Back to home</a>
        <div className="auth-card fade-in">
          <h1>{mode === 'login' ? 'Welcome back' : mode === 'join' ? 'Join your team' : 'Create your workspace'}</h1>
          <p className="muted">
            {mode === 'login' ? 'Sign in to your PulseAgent workspace.'
              : mode === 'join' ? 'You’ve been invited to a workspace. Create an account to accept.'
              : 'Free to start. Bring your own AI key later, or run in offline mode.'}
          </p>

          {signupClosed ? (
            <div className="stack" style={{ marginTop: 22 }}>
              <Alert tone="info">This server is invite-only. Ask a workspace owner for an invite link, or sign in if you already have an account.</Alert>
              <a className="btn btn-primary btn-block" href={href(routes.login)}>Go to sign in</a>
            </div>
          ) : (
            <form className="form-grid" style={{ marginTop: 22 }} onSubmit={submit} noValidate>
              {formError && <Alert tone="bad" onClose={() => setFormError('')}>{formError}</Alert>}
              {googleOn && !useKey && (
                <>
                  <a className="btn btn-lg btn-block btn-google" href={googleHref}>
                    <GoogleMark />{mode === 'join' ? 'Accept invite with Google' : 'Continue with Google'}
                  </a>
                  <div className="auth-divider"><span>or use email</span></div>
                </>
              )}
              {!creating && useKey ? (
                <TextInput label="Admin API key" type="password" autoComplete="off" spellCheck={false} icon="key" value={key}
                           placeholder="pa_admin_…" error={errors.key} onChange={(e) => { setKey(e.target.value); setErrors({}); }} autoFocus />
              ) : (
                <>
                  <TextInput label="Work email" type="email" autoComplete="email" icon="user" value={email} maxLength={254}
                             placeholder="you@company.com" error={errors.email} onChange={(e) => { setEmail(e.target.value); setErrors({}); }} autoFocus />
                  <TextInput label="Password" type="password" autoComplete={creating ? 'new-password' : 'current-password'} icon="lock" value={password} maxLength={128}
                             placeholder={creating ? 'At least 12 characters' : ''} error={errors.password}
                             hint={creating ? 'Use 12 or more characters. A passphrase works well.' : undefined}
                             onChange={(e) => { setPassword(e.target.value); setErrors({}); }} />
                  {mode === 'signup' && (
                    <TextInput label="Workspace name" value={workspace} maxLength={100} placeholder="Acme platform team" icon="layers"
                               hint="You can rename or invite teammates later." onChange={(e) => setWorkspace(e.target.value)} />
                  )}
                </>
              )}
              <Button type="submit" variant="primary" size="lg" block loading={busy}>
                {mode === 'login' ? 'Sign in' : mode === 'join' ? 'Accept invite' : 'Create workspace'}
              </Button>
              {!creating && (
                <button type="button" className="btn btn-ghost btn-sm" onClick={() => { setUseKey(!useKey); setErrors({}); setFormError(''); }}>
                  <Icon name={useKey ? 'user' : 'key'} />{useKey ? 'Sign in with email instead' : 'Sign in with an admin API key'}
                </button>
              )}
            </form>
          )}

          <p className="auth-legal muted tiny">By continuing you agree to the <a href="/terms.html">Terms</a> and <a href="/privacy.html">Privacy Policy</a>.</p>
          <div className="auth-switch muted small">
            {mode === 'login'
              ? (signupMode === 'open' ? <>New here? <a href={href(routes.signup)}>Create a workspace</a></> : <>Need access? Ask a workspace owner for an invite link.</>)
              : <>Already have an account? <a href={href(routes.login)}>Sign in</a></>}
          </div>
        </div>
      </main>
    </div>
  );
}
