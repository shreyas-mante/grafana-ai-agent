import { useEffect, useState, type ReactNode } from 'react';
import { api } from '../lib/api';
import { initials } from '../lib/format';
import { href, navigate, routes } from '../lib/router';
import type { Me, Meta } from '../lib/types';
import { SECTIONS, sectionFor } from '../lib/nav';
import { Icon, type IconName } from './Icon';


export default function AppShell({ me, meta, active, pendingActions, children, onSignOut, onSwitch }: {
  me: Me; meta: Meta | null; active: string; pendingActions: number; children: ReactNode; onSignOut: () => void; onSwitch: (id: string) => void;
}) {
  const [open, setOpen] = useState(false);
  useEffect(() => setOpen(false), [active]);

  const current = sectionFor(active)?.id;
  const items = [
    ...SECTIONS.map((x) => ({ id: x.id, path: x.path, label: x.label, icon: x.icon, badge: x.id === 'incidents' ? pendingActions : 0 })),
    ...(me.platformAdmin ? [{ id: 'admin', path: routes.admin, label: 'Admin', icon: 'shield' as IconName, badge: 0 }] : []),
  ];

  const health: { label: string; on: boolean; detail: string }[] = me.demo ? [
    { label: 'AI', on: true, detail: 'Gemini (sample)' },
    { label: 'Metrics', on: true, detail: 'Prometheus (sample)' },
    { label: 'Code', on: true, detail: 'GitHub (sample)' },
    { label: 'Logs', on: false, detail: 'Off' },
    { label: 'Traces', on: false, detail: 'Off' },
  ] : meta ? [
    { label: 'AI', on: meta.aiMode === 'ai', detail: meta.aiMode !== 'ai' ? 'Offline mode' : (meta.model || '').startsWith('built-in') ? 'Built-in AI' : (meta.model || 'connected') },
    { label: 'Metrics', on: !!meta.prometheusHost, detail: meta.prometheusHost || 'Not connected' },
    { label: 'Code', on: meta.codeProvider !== 'none', detail: meta.codeProvider === 'none' ? 'Not connected' : meta.codeProvider },
    { label: 'Logs', on: meta.loki, detail: meta.loki ? 'Loki' : 'Off' },
    { label: 'Traces', on: meta.tempo, detail: meta.tempo ? 'Tempo' : 'Off' },
  ] : [];

  return (
    <div className="shell">
      <a className="skip-link" href="#app-main" onClick={(e) => { e.preventDefault(); document.getElementById('app-main')?.focus(); }}>Skip to content</a>
      <header className="topbar">
        <button className="btn btn-ghost btn-icon" aria-label="Open navigation" aria-expanded={open} onClick={() => setOpen(true)}><Icon name="menu" /></button>
        <a className="brand" href={href(routes.app)}><span className="brand-mark"><Icon name="logo" size={16} /></span>PulseAgent</a>
      </header>
      {open && <div className="scrim" onClick={() => setOpen(false)} aria-hidden="true" />}
      <aside className={`sidebar ${open ? 'open' : ''}`} aria-label="Navigation">
        <div className="sidebar-head">
          <a className="brand" href={href(routes.app)}><span className="brand-mark"><Icon name="logo" size={16} /></span>PulseAgent</a>
          <button className="btn btn-ghost btn-icon btn-sm sidebar-close" aria-label="Close navigation" onClick={() => setOpen(false)}><Icon name="x" /></button>
        </div>

        <div className="ws">
          <label className="sr-only" htmlFor="ws-select">Workspace</label>
          {me.workspaces.length > 1 ? (
            <select id="ws-select" className="select ws-select" value={me.workspaceId} onChange={(e) => onSwitch(e.target.value)}>
              {me.workspaces.map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}
            </select>
          ) : (
            <div className="ws-single"><span className="ws-icon">{initials(me.workspaceName)}</span><span className="truncate">{me.workspaceName}</span></div>
          )}
        </div>

        <nav className="nav" aria-label="Main">
          {items.map((i) => {
            const on = i.id === 'admin' ? active === routes.admin : current === i.id;
            return (
              <a key={i.id} href={href(i.path)} className={`nav-item ${on ? 'active' : ''}`} aria-current={on ? 'page' : undefined}>
                <Icon name={i.icon} />{i.label}
                {!!i.badge && <span className="nav-badge" aria-label={`${i.badge} waiting for approval`}>{i.badge}</span>}
              </a>
            );
          })}
        </nav>

        <div className="sidebar-foot">
          {meta && (
            <a className="health" href={href(routes.connect)} title="Connections">
              <div className="health-title">Connections</div>
              {health.map((h) => (
                <div key={h.label} className="health-row">
                  <span className={`dot ${h.on ? 'dot-ok' : ''}`} />
                  <span className="health-label">{h.label}</span>
                  <span className="health-detail truncate">{h.detail}</span>
                </div>
              ))}
              {meta.problems.length > 0 && <div className="health-problem"><Icon name="alert" size={13} />{meta.problems[0]}</div>}
            </a>
          )}
          <div className="me">
            <span className="avatar" aria-hidden="true">{initials(me.name)}</span>
            <div className="me-text">
              <div className="truncate strong small">{me.name}</div>
              <div className="tiny muted">{me.role === 'OWNER' ? 'Owner' : 'Member'}</div>
            </div>
            <button className="btn btn-ghost btn-icon btn-sm" aria-label="Sign out" title="Sign out" onClick={onSignOut}><Icon name="logout" /></button>
          </div>
        </div>
      </aside>
      <main id="app-main" className="main" tabIndex={-1}>
        {me.demo && (
          <div className="demo-banner" role="status">
            <Icon name="eye" size={16} />
            <span><b>You’re exploring a read-only demo</b> with sample data from a real incident. Nothing you click here changes anything.</span>
            <a className="btn btn-sm btn-primary" href={href(routes.signup)} onClick={(e) => { e.preventDefault(); onSignOut(); window.setTimeout(() => { window.location.hash = routes.signup; }, 50); }}>Create your free workspace</a>
          </div>
        )}
        {children}
      </main>
    </div>
  );
}

export async function signOut() {
  await api('/api/auth/logout', 'POST').catch(() => {});
  navigate(routes.home, true);
}
