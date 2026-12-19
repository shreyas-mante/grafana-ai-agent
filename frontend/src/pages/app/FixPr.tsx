import { useState } from 'react';
import { useFeedback } from '../../components/Feedback';
import { Icon } from '../../components/Icon';
import { Alert, Badge, Button, Card, CardHeader, CopyButton } from '../../components/ui';
import { api } from '../../lib/api';
import { useApi } from '../../lib/hooks';
import { href, routes } from '../../lib/router';
import type { Investigation, Me } from '../../lib/types';

interface Preview {
  available: boolean; reason: string | null; title: string | null; body: string | null; branch: string | null;
  files: { path: string; additions: number; deletions: number }[]; diff: string | null; configured: boolean;
  fixPr: { url: string; number: number; branch: string } | null;
}

/** Turns the suggested fix into a GitHub pull request when an owner clicks. Never merges. */
export default function FixPr({ inv, me, onUpdate }: { inv: Investigation; me: Me; onUpdate: (i: Investigation) => void }) {
  const { toast, confirm } = useFeedback();
  const { data, error, reload } = useApi<Preview>(`/api/investigations/${inv.id}/fix-pr`);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState('');
  const hasDiff = !!inv.report?.suggestedFix?.diff;
  if (!hasDiff || error || !data) return null;
  const owner = me.role === 'OWNER' && !me.demo;
  const pr = inv.fixPr || data.fixPr;

  if (pr) {
    return (
      <Card>
        <CardHeader title="Fix pull request" icon="pr"><Badge tone="ok" icon="checkCircle">Opened</Badge></CardHeader>
        <div className="card-body stack">
          <p>Pull request <b>#{pr.number}</b> is open on branch <code>{pr.branch}</code>.</p>
          <div className="row-wrap">
            <a className="btn btn-primary" href={pr.url} target="_blank" rel="noreferrer noopener"><Icon name="github" size={15} />Review it on GitHub</a>
          </div>
          <p className="muted small">Linecause never merges. Read the change, run your tests, then merge it yourself.</p>
        </div>
      </Card>
    );
  }

  if (!data.available) {
    return (
      <Card>
        <CardHeader title="Fix pull request" icon="pr" />
        <div className="card-body"><p className="muted small">Linecause can’t turn this fix into a pull request automatically. {data.reason} The diff above can still be applied by hand.</p></div>
      </Card>
    );
  }

  async function open() {
    const ok = await confirm({
      title: 'Open a fix pull request?',
      body: `Linecause will create the branch ${data!.branch}, commit the change to ${data!.files.length} file${data!.files.length === 1 ? '' : 's'} and open a pull request on GitHub. Nothing is merged.`,
      confirmLabel: 'Open pull request',
    });
    if (!ok) return;
    setBusy(true); setProblem('');
    try {
      const r = await api<{ url: string; number: number; branch: string }>(`/api/investigations/${inv.id}/fix-pr`, 'POST', {});
      onUpdate({ ...inv, fixPr: { ...r, by: me.name, at: new Date().toISOString() } });
      toast(`Pull request #${r.number} opened`);
      reload();
    } catch (e: any) { setProblem(e.message); } finally { setBusy(false); }
  }

  return (
    <Card>
      <CardHeader title="Fix pull request" icon="pr" subtitle="The suggested fix, ready to review on GitHub" />
      <div className="card-body stack">
        <ul className="fixpr-files">
          {data.files.map((f) => (
            <li key={f.path}><Icon name="fileCode" size={14} /><span className="mono truncate" title={f.path}>{f.path}</span><span className="fixpr-add">+{f.additions}</span><span className="fixpr-del">−{f.deletions}</span></li>
          ))}
        </ul>
        <details className="disclosure small">
          <summary><Icon name="chevronRight" />See the pull request text</summary>
          <div className="stack-sm" style={{ marginTop: 10 }}>
            <div className="row"><b>{data.title}</b><span className="spacer" /><CopyButton text={`${data.title}\n\n${data.body}`} /></div>
            <pre className="writeup-text">{data.body}</pre>
          </div>
        </details>
        {problem && <Alert tone="bad">{problem}</Alert>}
        {owner && data.configured && (
          <div className="row-wrap"><Button variant="primary" icon="pr" loading={busy} onClick={open}>Open fix pull request</Button><span className="muted small">Branch <code>{data.branch}</code>. Never merged by Linecause.</span></div>
        )}
        {owner && !data.configured && (
          <Alert tone="info">To open this on GitHub with one click, add a GitHub write token. <a href={href(routes.connect)}>Connect GitHub</a></Alert>
        )}
        {!owner && !me.demo && <p className="muted small">An owner of this workspace can open it as a pull request.</p>}
        {me.demo && (
          <Alert tone="info">In your own workspace this opens a real pull request, with exactly this text, on a new branch. <a href={href(routes.signup)} onClick={(e) => { e.preventDefault(); api('/api/auth/logout', 'POST', {}).catch(() => {}).finally(() => { window.dispatchEvent(new Event('pa-unauthorized')); window.location.hash = routes.signup; }); }}>Create a free workspace</a></Alert>
        )}
      </div>
    </Card>
  );
}
