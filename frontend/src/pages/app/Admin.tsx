import { useState } from 'react';
import { useFeedback } from '../../components/Feedback';
import { Alert, Badge, Button, Card, CardHeader, EmptyState, PageHeader, Select, SkeletonRows } from '../../components/ui';
import { api } from '../../lib/api';
import { ago } from '../../lib/format';
import { useApi, useDocumentTitle } from '../../lib/hooks';

/** For the operator of this PulseAgent server: confirm UPI payments and manage workspace plans. */
export default function Admin() {
  useDocumentTitle('Admin');
  return (
    <div className="page fade-in">
      <PageHeader title="Admin" description="Confirm UPI payments against your bank app, and manage every workspace's plan. Only platform admins see this page." />
      <Payments />
      <Workspaces />
    </div>
  );
}

function Payments() {
  const { toast, confirm } = useFeedback();
  const [status, setStatus] = useState('PENDING');
  const { data, loading, error, reload } = useApi<any[]>(`/api/platform/upgrades?status=${status}`);
  const [busy, setBusy] = useState('');

  async function decide(r: any, approve: boolean) {
    const ok = await confirm({
      title: approve ? `Approve ₹${r.amount_inr} for ${r.workspace_name}?` : `Reject this payment?`,
      body: approve ? `Only approve after you see UTR ${r.utr} for ₹${r.amount_inr} in your bank or UPI app. The workspace moves to ${r.plan} for 30 days.`
        : `The workspace stays on its current plan. UTR ${r.utr}.`,
      confirmLabel: approve ? 'Approve' : 'Reject', danger: !approve,
    });
    if (!ok) return;
    setBusy(r.id);
    try {
      await api(`/api/platform/upgrades/${r.id}/${approve ? 'approve' : 'reject'}`, 'POST', {});
      toast(approve ? 'Approved: plan is active' : 'Rejected');
      reload();
    } catch (e: any) { toast(e.message, 'bad'); } finally { setBusy(''); }
  }

  return (
    <Card>
      <CardHeader title="UPI payments" icon="shield">
        <Select aria-label="Filter" value={status} onChange={(e) => setStatus(e.target.value)}
                options={[{ value: 'PENDING', label: 'Waiting' }, { value: 'APPROVED', label: 'Approved' }, { value: 'REJECTED', label: 'Rejected' }, { value: 'ALL', label: 'All' }]} />
      </CardHeader>
      {loading ? <SkeletonRows rows={3} /> : error ? <div className="card-body"><Alert tone="bad">{error}</Alert></div>
        : !data?.length ? <EmptyState icon="inbox" title={status === 'PENDING' ? 'No payments waiting' : 'Nothing here'}>New UPI payments appear here for you to confirm.</EmptyState> : (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>Workspace</th><th>Plan</th><th>Amount</th><th>UTR</th><th>Paid by</th><th>When</th><th /></tr></thead>
            <tbody>
              {data.map((r) => (
                <tr key={r.id}>
                  <td><b>{r.workspace_name}</b><div className="tiny muted">{r.workspace_id}</div></td>
                  <td>{r.plan}</td>
                  <td>₹{Number(r.amount_inr).toLocaleString('en-IN')}</td>
                  <td><code>{r.utr}</code></td>
                  <td className="small">{r.requested_by}</td>
                  <td className="small muted">{ago(r.created_at)}</td>
                  <td className="actions-cell">
                    {r.status === 'PENDING' ? (
                      <div className="row">
                        <Button size="sm" variant="primary" loading={busy === r.id} onClick={() => decide(r, true)}>Approve</Button>
                        <Button size="sm" variant="ghost" onClick={() => decide(r, false)}>Reject</Button>
                      </div>
                    ) : <Badge tone={r.status === 'APPROVED' ? 'ok' : 'bad'}>{r.status.toLowerCase()}</Badge>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  );
}

function Workspaces() {
  const { toast } = useFeedback();
  const { data, loading, error, reload } = useApi<any[]>('/api/platform/workspaces');
  const [edit, setEdit] = useState<Record<string, { plan: string; days: string }>>({});

  async function apply(id: string) {
    const e = edit[id];
    if (!e) return;
    try {
      await api(`/api/platform/workspaces/${id}/plan`, 'POST', { plan: e.plan, days: Number(e.days) });
      toast('Plan updated');
      setEdit((x) => { const n = { ...x }; delete n[id]; return n; });
      reload();
    } catch (err: any) { toast(err.message, 'bad'); }
  }

  const paid = (data || []).filter((w) => w.plan !== 'free' && w.plan_expires_at && new Date(w.plan_expires_at) > new Date()).length;
  return (
    <Card>
      <CardHeader title="Workspaces" icon="layers" subtitle={data ? `${data.length} workspaces · ${paid} on a paid plan` : undefined} />
      {loading ? <SkeletonRows rows={4} /> : error ? <div className="card-body"><Alert tone="bad">{error}</Alert></div> : (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>Workspace</th><th>Owner</th><th>Plan</th><th>This month</th><th>Change plan</th></tr></thead>
            <tbody>
              {(data || []).map((w) => {
                const e = edit[w.id] || { plan: w.plan, days: '30' };
                const expired = w.plan !== 'free' && w.plan_expires_at && new Date(w.plan_expires_at) < new Date();
                return (
                  <tr key={w.id}>
                    <td><b>{w.name}</b><div className="tiny muted">{w.members} member{w.members === 1 ? '' : 's'} · joined {ago(w.created_at)}</div></td>
                    <td className="small">{w.owner_email || '—'}</td>
                    <td>
                      <Badge tone={w.plan === 'free' || expired ? 'neutral' : 'ok'}>{expired ? `${w.plan} (expired)` : w.plan}</Badge>
                      {w.plan_expires_at && <div className="tiny muted">until {new Date(w.plan_expires_at).toLocaleDateString()}</div>}
                    </td>
                    <td className="small">{w.investigations} investigations<div className="tiny muted">{Math.round(Number(w.ai_tokens) / 1000)}k AI tokens</div></td>
                    <td>
                      <div className="row">
                        <select className="select select-sm" aria-label="Plan" value={e.plan} onChange={(ev) => setEdit((x) => ({ ...x, [w.id]: { ...e, plan: ev.target.value } }))}>
                          <option value="free">Free</option><option value="pro">Pro</option><option value="team">Team</option>
                        </select>
                        {e.plan !== 'free' && (
                          <select className="select select-sm" aria-label="Duration" value={e.days} onChange={(ev) => setEdit((x) => ({ ...x, [w.id]: { ...e, days: ev.target.value } }))}>
                            <option value="30">30 days</option><option value="365">1 year</option><option value="3650">10 years</option>
                          </select>
                        )}
                        <Button size="sm" disabled={!edit[w.id]} onClick={() => apply(w.id)}>Apply</Button>
                      </div>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  );
}
