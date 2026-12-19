import { useEffect, useState } from 'react';
import { useFeedback } from '../../components/Feedback';
import { Icon } from '../../components/Icon';
import { Alert, Badge, Button, Card, CardHeader, CopyButton, Tabs, TextInput } from '../../components/ui';
import { api } from '../../lib/api';
import { rupees } from '../../lib/format';
import { useApi } from '../../lib/hooks';
import type { Investigation, Me } from '../../lib/types';

interface ImpactInfo { failedRequests: number; avgOrderValueInr: number | null; valueAtRiskInr: number | null; needsSetting: boolean; basis: string; note: string }

/** What the incident cost: failed requests and, once an average order value is set, the rupees at risk. */
export function Impact({ inv, me }: { inv: Investigation; me: Me }) {
  const { toast } = useFeedback();
  const { data, reload } = useApi<ImpactInfo>(`/api/investigations/${inv.id}/impact`);
  const [editing, setEditing] = useState(false);
  const [value, setValue] = useState('');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState('');
  const owner = me.role === 'OWNER' && !me.demo;
  if (!data || data.failedRequests <= 0) return null;

  async function save() {
    if (!/^\d{1,9}(\.\d{1,2})?$/.test(value.trim()) || Number(value) <= 0) { setErr('Enter an amount in rupees, like 1450'); return; }
    setBusy(true); setErr('');
    try {
      await api('/api/admin/settings', 'PUT', { values: { 'business.avgOrderValueInr': value.trim() } });
      toast('Saved');
      setEditing(false);
      reload();
    } catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  const showForm = owner && (data.needsSetting || editing);
  return (
    <div className="impact-bar" title={data.basis}>
      <span className="impact-icon"><Icon name="alert" /></span>
      <div className="impact-main">
        <div className="impact-line">
          <b>{data.failedRequests.toLocaleString('en-IN')}</b> failed requests
          {data.valueAtRiskInr != null && <> · about <b className="impact-value">{rupees(data.valueAtRiskInr)}</b> of orders at risk</>}
        </div>
        <div className="muted small">
          {data.valueAtRiskInr != null
            ? <>An upper bound: customers who retry are not lost. Based on an average order of {rupees(data.avgOrderValueInr || 0)}.{owner && !editing && <> <button type="button" className="link-btn" onClick={() => { setValue(String(data.avgOrderValueInr ?? '')); setEditing(true); }}>Change</button></>}</>
            : owner ? 'Tell Linecause your average order value to see what this cost in rupees.' : 'An owner can set the average order value to see what this cost in rupees.'}
        </div>
        {showForm && (
          <div className="impact-form">
            <TextInput label="Average order value (₹)" inputMode="decimal" placeholder="e.g. 1450" value={value} error={err}
                       onChange={(e) => { setValue(e.target.value); setErr(''); }} />
            <Button variant="primary" loading={busy} onClick={save}>Save</Button>
            {editing && <Button variant="ghost" onClick={() => { setEditing(false); setErr(''); }}>Cancel</Button>}
          </div>
        )}
      </div>
    </div>
  );
}

type Kind = 'engineer' | 'manager' | 'ceo' | 'customer' | 'postmortem' | 'repro';
type Lang = 'en' | 'hi' | 'hinglish';

const KINDS: { id: Kind; label: string; icon: 'code' | 'users' | 'eye' | 'message' | 'file' | 'terminal'; hint: string; cta: string }[] = [
  { id: 'engineer', label: 'Engineer', icon: 'code', hint: 'Precise and technical, for whoever is on call.', cta: 'Write the engineer summary' },
  { id: 'manager', label: 'Manager', icon: 'users', hint: 'Impact, status and what happens next, without code.', cta: 'Write the manager summary' },
  { id: 'ceo', label: 'CEO', icon: 'eye', hint: 'Plain business language, with the impact in rupees.', cta: 'Write the CEO summary' },
  { id: 'customer', label: 'Customers', icon: 'message', hint: 'A calm status-page update with no internal details.', cta: 'Write the customer update' },
  { id: 'postmortem', label: 'Postmortem', icon: 'file', hint: 'A blameless write-up. Anything unknown is marked for the team to fill in.', cta: 'Write the postmortem' },
  { id: 'repro', label: 'Reproduce it', icon: 'terminal', hint: 'A test that fails on the buggy code and passes once it is fixed.', cta: 'Write the reproduction test' },
];
const LANGS: { id: Lang; label: string }[] = [{ id: 'en', label: 'English' }, { id: 'hi', label: 'हिंदी' }, { id: 'hinglish', label: 'Hinglish' }];

function download(text: string, name: string) {
  const url = URL.createObjectURL(new Blob([text], { type: 'text/markdown;charset=utf-8' }));
  const a = document.createElement('a');
  a.href = url; a.download = name; a.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** Audience summaries (English, Hindi, Hinglish), a postmortem and a reproduction test, saved with the investigation. */
export function Writeups({ inv, me, onUpdate }: { inv: Investigation; me: Me; onUpdate: (i: Investigation) => void }) {
  const [kind, setKind] = useState<Kind>('manager');
  const [lang, setLang] = useState<Lang>('en');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [note, setNote] = useState('');
  const saved = inv.writeups || {};
  const effLang: Lang = kind === 'postmortem' || kind === 'repro' ? 'en' : lang;
  const current = saved[`${kind}:${effLang}`];
  useEffect(() => { setError(''); setNote(''); }, [kind, lang]);
  const meta = KINDS.find((k) => k.id === kind)!;

  async function write() {
    setBusy(true); setError(''); setNote('');
    try {
      const r = await api<{ kind: Kind; lang: Lang; text: string; source: string; note: string }>(`/api/investigations/${inv.id}/writeups`, 'POST', { kind, lang: effLang });
      onUpdate({ ...inv, writeups: { ...saved, [`${r.kind}:${r.lang}`]: { text: r.text, source: r.source, at: new Date().toISOString() } } });
      if (r.lang !== effLang) setLang(r.lang);
      setNote(r.note);
    } catch (e: any) { setError(e.message); } finally { setBusy(false); }
  }

  return (
    <Card>
      <CardHeader title="Share this incident" icon="send" subtitle="Ready to send: for engineers, managers, the CEO, customers or a postmortem" />
      <div className="card-body stack">
        <div className="writeup-tabs"><Tabs tabs={KINDS.map((k) => ({ id: k.id, label: k.label, icon: k.icon }))} value={kind} onChange={setKind} /></div>
        <p className="muted small">{meta.hint}</p>
        {kind !== 'postmortem' && kind !== 'repro' && (
          <div className="segmented" role="group" aria-label="Language">
            {LANGS.map((l) => <button key={l.id} aria-pressed={lang === l.id} onClick={() => setLang(l.id)}>{l.label}</button>)}
          </div>
        )}
        {error && <Alert tone="bad">{error}</Alert>}
        {note && <Alert tone="info">{note}</Alert>}
        {current ? (
          <div className="writeup">
            {kind === 'repro'
              ? <div className="code-block"><pre><code>{current.text}</code></pre></div>
              : <pre className={`writeup-text ${kind === 'postmortem' ? 'md' : ''}`} lang={effLang === 'en' ? 'en' : 'hi'}>{current.text}</pre>}
            <div className="row-wrap writeup-actions">
              <Badge tone={current.source === 'ai' ? 'info' : 'neutral'} icon={current.source === 'ai' ? 'sparkles' : undefined}>{current.source === 'ai' ? 'Written by AI from the evidence' : 'From a template'}</Badge>
              <span className="spacer" />
              <CopyButton text={current.text} />
              {kind === 'postmortem' && <Button size="sm" icon="file" onClick={() => download(current.text, `postmortem-${inv.id}.md`)}>Download .md</Button>}
              {!me.demo && <Button size="sm" variant="ghost" icon="refresh" loading={busy} onClick={write}>Rewrite</Button>}
            </div>
          </div>
        ) : me.demo ? (
          <Alert tone="info">This one is not pre-written in the demo. <a href="#/signup">Create a free workspace</a> to generate it for your own incidents.</Alert>
        ) : (
          <div><Button variant="primary" icon="sparkles" loading={busy} onClick={write}>{meta.cta}</Button></div>
        )}
      </div>
    </Card>
  );
}
