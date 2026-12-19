import { useEffect, useState, type ReactNode } from 'react';
import { useFeedback } from '../../components/Feedback';
import { Icon, type IconName } from '../../components/Icon';
import { Alert, Badge, Button, Card, CopyButton, PageHeader, Select, SkeletonRows, TextInput } from '../../components/ui';
import { api } from '../../lib/api';
import { useApi, useDocumentTitle } from '../../lib/hooks';
import { href, routes } from '../../lib/router';
import type { Me, Meta } from '../../lib/types';

interface SettingDef { name: string; group: string; label: string; secret: boolean; value?: string; set?: boolean }
interface FieldSpec { name: string; label: string; placeholder?: string; hint?: ReactNode; optional?: boolean }

/** Connections in plain language: AI, metrics, code and alerts. Everything else lives in Settings → Advanced. */
export default function Connect({ me, meta, onChange }: { me: Me; meta: Meta | null; onChange: () => void }) {
  useDocumentTitle('Connect');
  const owner = me.role === 'OWNER';
  return (
    <div className="page fade-in">
      <PageHeader title="Connect" description="Hook Linecause up to your tools. Each takes about a minute, and everything is read-only." />
      {owner ? <OwnerConnect me={me} onChange={onChange} /> : <MemberConnect meta={meta} />}
    </div>
  );
}

function MemberConnect({ meta }: { meta: Meta | null }) {
  const rows: [string, boolean, string][] = meta ? [
    ['AI', meta.aiMode === 'ai', meta.aiMode === 'ai' ? (meta.model || '').startsWith('built-in') ? 'Built-in AI' : meta.model || 'Connected' : 'Offline mode'],
    ['Metrics', !!meta.prometheusHost, meta.prometheusHost || 'Not connected'],
    ['Code', meta.codeProvider !== 'none', meta.codeProvider === 'none' ? 'Not connected' : meta.codeProvider],
  ] : [];
  return (
    <Card pad>
      <div className="stack">
        {rows.map(([label, on, detail]) => (
          <div key={label} className="row"><span className={`dot ${on ? 'dot-ok' : ''}`} /><b>{label}</b><span className="muted">{detail}</span></div>
        ))}
        <p className="muted small">Only workspace owners can change connections.</p>
      </div>
    </Card>
  );
}

function OwnerConnect({ me, onChange }: { me: Me; onChange: () => void }) {
  const { data: defs, setData, error, loading } = useApi<SettingDef[]>('/api/admin/settings');
  const { data: billing, reload: reloadBilling } = useApi<any>('/api/billing');
  if (loading) return <Card><SkeletonRows rows={6} /></Card>;
  if (error || !defs) return <Alert tone="bad">{error || 'Could not load connections'}</Alert>;
  const refresh = (d: SettingDef[]) => { setData(d); onChange(); reloadBilling(); };
  const byName = (n: string) => defs.find((d) => d.name === n);
  const isSet = (n: string) => { const d = byName(n); return !!d && (d.secret ? !!d.set : !!d.value && d.value !== 'none'); };

  return (
    <div className="connect-grid">
      <AiCard defs={defs} billing={billing} onSaved={refresh} />
      <ConnectCard
        icon="chart" title="Metrics" subtitle="Prometheus or Grafana Cloud"
        connected={isSet('prometheus.url')} test="prometheus" onSaved={refresh} defs={defs}
        why="Lets Linecause see error rates, latency and saturation during an incident."
        fields={[
          { name: 'prometheus.url', label: 'Prometheus URL', placeholder: 'https://prometheus-prod-…grafana.net/api/prom' },
          { name: 'prometheus.username', label: 'Username', placeholder: 'Grafana Cloud instance ID, e.g. 123456', optional: true },
          { name: 'prometheus.token', label: 'Token', placeholder: 'glc_… (read-only)', optional: true },
        ]}
        help={<ol className="connect-steps">
          <li>Grafana Cloud: open <a href="https://grafana.com/profile/org" target="_blank" rel="noreferrer noopener">your stack</a> → <b>Prometheus</b> → <b>Details</b>.</li>
          <li>Copy the <b>URL</b> (add <code>/api/prom</code>) and the <b>Username</b>.</li>
          <li>Create a token with only <b>metrics:read</b> under <b>Access Policies</b>, and paste it here.</li>
          <li>Self-hosted Prometheus: just the URL is enough.</li>
        </ol>}
      />
      <ConnectCard
        icon="github" title="Code" subtitle="GitHub repository"
        connected={isSet('github.repo') && isSet('github.token')} test="code" onSaved={refresh} defs={defs}
        why="Lets Linecause show the exact line, who changed it and in which commit."
        fields={[
          { name: 'github.repo', label: 'Repository', placeholder: 'your-org/payment-service' },
          { name: 'github.token', label: 'Read-only token', placeholder: 'github_pat_…' },
          { name: 'code.packages', label: 'Your code folders or packages', placeholder: 'com.acme or src/ (optional)', optional: true, hint: 'Helps skip library lines in stack traces. Java: a package like com.acme. Node, Python, Go: a folder like src/ or app/.' },
        ]}
        help={<ol className="connect-steps">
          <li>Open <a href="https://github.com/settings/personal-access-tokens/new" target="_blank" rel="noreferrer noopener">GitHub → new fine-grained token</a>.</li>
          <li>Pick only this repository. Permissions: <b>Contents: Read</b> (and <b>Metadata: Read</b>).</li>
          <li>Generate, copy and paste it here. This token can only read. Writing (fix pull requests) uses a separate token in the card below, and only when you click.</li>
        </ol>}
      />
      <ConnectCard
        icon="pr" title="Fix pull requests" subtitle="One click from a fix to a GitHub pull request"
        connected={isSet('github.repo') && isSet('github.writeToken')} test="fixpr" onSaved={refresh} defs={defs}
        why="Lets an owner open a pull request with the AI's suggested fix, on a new branch. Linecause never merges and never changes CI files or secrets."
        fields={[{ name: 'github.writeToken', label: 'GitHub write token', placeholder: 'github_pat_…', hint: isSet('github.repo') ? undefined : 'Set the repository in the Code card above first.' }]}
        help={<ol className="connect-steps">
          <li>Open <a href="https://github.com/settings/personal-access-tokens/new" target="_blank" rel="noreferrer noopener">GitHub → new fine-grained token</a>.</li>
          <li>Pick only your repository. Permissions: <b>Contents: Read and write</b>, <b>Pull requests: Read and write</b> (and <b>Metadata: Read</b>).</li>
          <li>Paste it here and press <b>Save and test</b>. It is stored encrypted and never shown again.</li>
        </ol>}
      />
      <ConnectCard
        icon="bell" title="Alerts" subtitle="Slack notifications"
        connected={isSet('slack.webhookUrl')} test="slack" onSaved={refresh} defs={defs}
        why="Posts every finished investigation to a Slack channel."
        fields={[{ name: 'slack.webhookUrl', label: 'Slack webhook URL', placeholder: 'https://hooks.slack.com/services/…' }]}
        help={<ol className="connect-steps">
          <li>In Slack: <a href="https://api.slack.com/apps?new_app=1" target="_blank" rel="noreferrer noopener">create an app</a> → <b>Incoming Webhooks</b> → on.</li>
          <li><b>Add New Webhook</b>, pick a channel, copy the URL and paste it here.</li>
          <li>Want Grafana alerts to start investigations? See <a href={href(routes.integrate)}>Add to your app</a>.</li>
        </ol>}
      />
      <SlackCommandCard workspaceId={me.workspaceId} connected={isSet('slack.signingSecret')} onSaved={refresh} />
      <Card pad className="connect-more">
        <div className="row-wrap">
          <span className="connect-icon"><Icon name="layers" /></span>
          <div className="spacer">
            <h3>More integrations</h3>
            <p className="muted small">Loki logs, Tempo traces, Grafana dashboards and a remediation webhook.</p>
          </div>
          <a className="btn" href={href(routes.settings)}>Open advanced settings<Icon name="arrowRight" /></a>
        </div>
      </Card>
    </div>
  );
}

function useSaveAndTest(onSaved: (d: SettingDef[]) => void) {
  const { toast } = useFeedback();
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null);
  async function run(values: Record<string, string>, test?: string) {
    setBusy(true); setResult(null);
    try {
      if (Object.keys(values).length) onSaved(await api<SettingDef[]>('/api/admin/settings', 'PUT', { values }));
      if (test) {
        const r = await api(`/api/admin/settings/test/${test}`, 'POST');
        setResult({ ok: r.ok, text: r.detail });
        if (r.ok) toast('Connected');
      } else toast('Saved');
    } catch (e: any) {
      setResult({ ok: false, text: e.message });
    } finally { setBusy(false); }
  }
  return { busy, result, run, setResult };
}

function ConnectCard({ icon, title, subtitle, why, fields, help, connected, test, defs, onSaved }: {
  icon: IconName; title: string; subtitle: string; why: string; fields: FieldSpec[]; help: ReactNode;
  connected: boolean; test: string; defs: SettingDef[]; onSaved: (d: SettingDef[]) => void;
}) {
  const [edits, setEdits] = useState<Record<string, string>>({});
  const [open, setOpen] = useState(!connected);
  const [showHelp, setShowHelp] = useState(false);
  const { busy, result, run } = useSaveAndTest(onSaved);
  useEffect(() => { if (connected) setOpen(false); }, [connected]);
  const def = (n: string) => defs.find((d) => d.name === n);
  const value = (n: string) => (n in edits ? edits[n] : def(n)?.secret ? '' : def(n)?.value || '');
  const save = async () => { await run(edits, test); setEdits({}); };

  return (
    <Card className="connect-card">
      <div className="connect-head">
        <span className="connect-icon"><Icon name={icon} /></span>
        <div className="spacer">
          <h3>{title}</h3>
          <p className="muted small">{subtitle}</p>
        </div>
        {connected ? <Badge tone="ok" icon="checkCircle">Connected</Badge> : <Badge tone="neutral">Not connected</Badge>}
      </div>
      <p className="connect-why">{why}</p>
      {open ? (
        <div className="form-grid">
          {fields.map((f) => {
            const d = def(f.name);
            return (
              <TextInput key={f.name} label={<>{f.label}{f.optional && <span className="muted"> (optional)</span>}</>}
                         type={d?.secret ? 'password' : 'text'} autoComplete="off" spellCheck={false} hint={f.hint}
                         placeholder={d?.secret && d.set ? '•••••••• saved. Type to replace' : f.placeholder}
                         value={value(f.name)} onChange={(e) => setEdits((x) => ({ ...x, [f.name]: e.target.value }))} />
            );
          })}
          <button type="button" className="link-btn small" onClick={() => setShowHelp(!showHelp)}>
            <Icon name={showHelp ? 'chevronDown' : 'chevronRight'} size={14} />Where do I find these?
          </button>
          {showHelp && <div className="connect-help">{help}</div>}
          <div className="row">
            <Button variant="primary" loading={busy} onClick={save}>{Object.keys(edits).length ? 'Save and test' : 'Test connection'}</Button>
            {connected && <Button variant="ghost" onClick={() => setOpen(false)}>Cancel</Button>}
          </div>
        </div>
      ) : (
        <div className="row">
          <Button size="sm" icon="settings" onClick={() => setOpen(true)}>Change</Button>
          <Button size="sm" variant="ghost" icon="zap" loading={busy} onClick={() => run({}, test)}>Test</Button>
        </div>
      )}
      {result && <Alert tone={result.ok ? 'ok' : 'bad'}>{result.text}</Alert>}
    </Card>
  );
}

function AiCard({ defs, billing, onSaved }: { defs: SettingDef[]; billing: any; onSaved: (d: SettingDef[]) => void }) {
  const [own, setOwn] = useState(false);
  const [provider, setProvider] = useState('gemini');
  const [key, setKey] = useState('');
  const { busy, result, run } = useSaveAndTest(onSaved);
  const source: 'builtin' | 'own' | 'none' = billing?.aiSource || 'none';
  const used = billing ? Math.min(100, Math.round((billing.usage.aiTokens / Math.max(1, billing.plan.aiTokens)) * 100)) : 0;
  const ownProvider = defs.find((d) => d.name === 'llm.provider')?.value;

  return (
    <Card className="connect-card">
      <div className="connect-head">
        <span className="connect-icon"><Icon name="sparkles" /></span>
        <div className="spacer">
          <h3>AI</h3>
          <p className="muted small">{source === 'own' ? `Your own ${ownProvider} key` : source === 'builtin' ? 'Built-in AI, ready to use' : 'Not available'}</p>
        </div>
        {source === 'none' ? <Badge tone="neutral">Offline</Badge> : <Badge tone="ok" icon="checkCircle">On</Badge>}
      </div>
      {source === 'builtin' && (
        <>
          <p className="connect-why">Included in your plan, no setup needed. {used}% of this month's AI is used.</p>
          <div className="meter" role="progressbar" aria-valuenow={used} aria-valuemin={0} aria-valuemax={100}><span style={{ width: `${used}%` }} /></div>
          <div className="row-wrap">
            <a className="btn btn-sm" href={href(routes.plan)}>See plan and usage</a>
            {!own && <Button size="sm" variant="ghost" onClick={() => setOwn(true)}>Use my own key instead</Button>}
          </div>
        </>
      )}
      {source === 'own' && (
        <>
          <p className="connect-why">Investigations use your key, with no monthly limit from Linecause.</p>
          <div className="row-wrap">
            <Button size="sm" variant="ghost" icon="zap" loading={busy} onClick={() => run({}, 'ai')}>Test</Button>
            <Button size="sm" variant="ghost" onClick={() => run({ 'llm.provider': 'none', 'llm.apiKey': '', 'llm.model': '' })}>Switch to built-in AI</Button>
          </div>
        </>
      )}
      {source === 'none' && <p className="connect-why">Investigations run in offline mode. Add an AI key to get full AI reports.</p>}
      {(own || source === 'none') && (
        <div className="form-grid">
          <Select label="Provider" value={provider} onChange={(e) => setProvider(e.target.value)}
                  options={[{ value: 'gemini', label: 'Google Gemini (free tier available)' }, { value: 'anthropic', label: 'Anthropic Claude' }, { value: 'openai', label: 'OpenAI or Groq' }]} />
          <TextInput label="API key" type="password" autoComplete="off" spellCheck={false} value={key} onChange={(e) => setKey(e.target.value)}
                     hint={provider === 'gemini' ? <>Get one free at <a href="https://aistudio.google.com/apikey" target="_blank" rel="noreferrer noopener">Google AI Studio</a>.</> : undefined} />
          <div className="row">
            <Button variant="primary" loading={busy} disabled={!key.trim()} onClick={async () => { await run({ 'llm.provider': provider, 'llm.apiKey': key.trim(), 'llm.model': '' }, 'ai'); setKey(''); setOwn(false); }}>Save and test</Button>
            {own && <Button variant="ghost" onClick={() => setOwn(false)}>Cancel</Button>}
          </div>
        </div>
      )}
      {result && <Alert tone={result.ok ? 'ok' : 'bad'}>{result.text}</Alert>}
    </Card>
  );
}

/** /pulse in Slack: a one-click Slack app (pre-filled manifest) authenticated by its signing secret. */
function SlackCommandCard({ workspaceId, connected, onSaved }: { workspaceId: string; connected: boolean; onSaved: (d: SettingDef[]) => void }) {
  const [secret, setSecret] = useState('');
  const [err, setErr] = useState('');
  const [open, setOpen] = useState(!connected);
  const { busy, run } = useSaveAndTest(onSaved);
  useEffect(() => { if (connected) setOpen(false); }, [connected]);
  const commandUrl = `${window.location.origin}/api/v1/slack/${workspaceId}/command`;
  const manifest = JSON.stringify({
    display_information: { name: 'Linecause', description: 'AI incident investigator: find the root cause from Slack', background_color: '#4f46e5' },
    features: {
      bot_user: { display_name: 'Linecause', always_online: true },
      slash_commands: [{ command: '/pulse', url: commandUrl, description: 'Find the root cause of an incident', usage_hint: '[service:] why is checkout slow?', should_escape: false }],
    },
    oauth_config: { scopes: { bot: ['commands'] } },
    settings: { org_deploy_enabled: false, socket_mode_enabled: false, token_rotation_enabled: false },
  }, null, 2);
  const createUrl = 'https://api.slack.com/apps?new_app=1&manifest_json=' + encodeURIComponent(manifest);

  async function save() {
    const v = secret.trim();
    if (!/^[0-9a-f]{32}$/.test(v)) { setErr('Paste the Signing Secret: 32 characters from Basic Information → App Credentials.'); return; }
    setErr('');
    await run({ 'slack.signingSecret': v });
    setSecret('');
  }

  return (
    <Card className="connect-card connect-wide">
      <div className="connect-head">
        <span className="connect-icon"><Icon name="message" /></span>
        <div className="spacer">
          <h3>Slack command</h3>
          <p className="muted small">Ask <code>/pulse</code> from any Slack channel</p>
        </div>
        {connected ? <Badge tone="ok" icon="checkCircle">Connected</Badge> : <Badge tone="neutral">Not connected</Badge>}
      </div>
      <p className="connect-why">Type <code>/pulse why is checkout slow?</code> in Slack. Linecause investigates and posts the root cause, the exact line and a link to the full report in the channel.</p>
      <div className="slack-preview" aria-hidden="true">
        <div className="slack-msg"><span className="slack-avatar">You</span><div><b>you</b><p><code>/pulse payment-service: why are payments failing?</code></p></div></div>
        <div className="slack-msg"><span className="slack-avatar bot"><Icon name="logo" size={14} /></span><div><b>Linecause</b> <span className="slack-app">APP</span>
          <p><b>Connection pool exhausted by slow gateway calls</b><br />Confidence: high · <b>Likely cause:</b> commit 5aef153 holds a DB connection during the gateway call.<br /><b>Code:</b> <code>PaymentService.java:18</code> · <span className="slack-link">Open the investigation</span></p></div></div>
      </div>
      {open ? (
        <div className="form-grid">
          <ol className="connect-steps">
            <li><a className="btn btn-sm btn-primary" href={createUrl} target="_blank" rel="noreferrer noopener"><Icon name="external" size={13} />Create the Slack app</a> Slack opens with everything filled in. Pick your Slack workspace, then <b>Create</b>.</li>
            <li>Click <b>Install to Workspace</b> and <b>Allow</b>.</li>
            <li>Open <b>Basic Information → App Credentials</b>, show the <b>Signing Secret</b>, copy it and paste it below.</li>
          </ol>
          <TextInput label="Signing Secret" type="password" autoComplete="off" spellCheck={false} placeholder="32 characters, e.g. 8f14e45f…" value={secret}
                     error={err} onChange={(e) => { setSecret(e.target.value); setErr(''); }} />
          <details className="disclosure small">
            <summary><Icon name="chevronRight" />Set it up by hand instead</summary>
            <div className="stack-sm" style={{ marginTop: 8 }}>
              <span className="muted">Slash command URL</span>
              <div className="row"><code className="slack-url">{commandUrl}</code><CopyButton text={commandUrl} /></div>
              <span className="muted">Or paste this app manifest in Slack → Create New App → From a manifest:</span>
              <div className="row"><CopyButton text={manifest} /></div>
            </div>
          </details>
          <div className="row">
            <Button variant="primary" loading={busy} onClick={save}>Save</Button>
            {connected && <Button variant="ghost" onClick={() => setOpen(false)}>Cancel</Button>}
          </div>
        </div>
      ) : (
        <div className="row">
          <Button size="sm" icon="settings" onClick={() => setOpen(true)}>Change</Button>
          <span className="muted small">Try <code>/pulse status</code> in Slack.</span>
        </div>
      )}
    </Card>
  );
}
