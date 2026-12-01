import qrcode from 'qrcode-generator';
import { useMemo, useState } from 'react';
import { useFeedback } from '../../components/Feedback';
import { Icon } from '../../components/Icon';
import { Alert, Badge, Button, Card, CardHeader, CopyButton, PageHeader, SkeletonRows, TextInput } from '../../components/ui';
import { api } from '../../lib/api';
import { useApi, useDocumentTitle } from '../../lib/hooks';
import type { Me } from '../../lib/types';

interface PlanInfo { id: 'free' | 'pro' | 'team'; name: string; priceInr: number; aiTokens: number; investigations: number; members: number; expiresAt?: string | null }
interface Billing {
  plan: PlanInfo; period: string; plans: PlanInfo[];
  usage: { aiTokens: number; investigations: number; members: number };
  aiSource: 'builtin' | 'own' | 'none';
  upi: { id: string; name: string } | null;
  pending: { id: string; plan: string; amount_inr: number; utr: string; created_at: string } | null;
}

export const FEATURES = [
  'AI root cause with exact line, author and commit',
  'Metrics, logs, traces and code in one report',
  'Runbooks and past incidents (RAG)',
  'Spring Boot SDK, REST API, chat widget, Grafana alerts',
  'Slack notifications and scheduled checks',
];

const inr = (n: number) => '₹' + n.toLocaleString('en-IN');
const approxInvestigations = (tokens: number) => Math.max(1, Math.round(tokens / 30_000));

export default function Plan({ me }: { me: Me }) {
  useDocumentTitle('Plan & usage');
  const { data, loading, error, reload } = useApi<Billing>('/api/billing');
  const [upgrade, setUpgrade] = useState<PlanInfo | null>(null);
  const owner = me.role === 'OWNER';

  if (loading) return <div className="page"><Card><SkeletonRows rows={6} /></Card></div>;
  if (error || !data) return <div className="page"><Alert tone="bad">{error || 'Could not load your plan'}</Alert></div>;
  const p = data.plan;
  const expires = p.expiresAt ? new Date(p.expiresAt).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' }) : null;

  return (
    <div className="page fade-in">
      <PageHeader title="Plan & usage" description="Every plan includes every feature. Plans differ in how much AI, how many investigations and how many teammates you get." />

      {data.pending && (
        <Alert tone="info">Your payment for the <b>{data.pending.plan}</b> plan ({inr(data.pending.amount_inr)}, UTR ending {data.pending.utr.slice(-4)}) is being confirmed. This usually takes a few hours.</Alert>
      )}

      <Card>
        <CardHeader title={<>You're on <b>{p.name}</b></>} icon="star">
          {p.id === 'free' ? <Badge tone="neutral">Free forever</Badge> : <Badge tone="ok" icon="checkCircle">{expires ? `Active until ${expires}` : 'Active'}</Badge>}
        </CardHeader>
        <div className="card-body usage-grid">
          <Meter label="AI this month" used={data.usage.aiTokens} limit={p.aiTokens}
                 note={data.aiSource === 'own' ? 'You use your own AI key, so this limit does not apply.' : `About ${approxInvestigations(p.aiTokens)} AI investigations a month.`} />
          <Meter label="Investigations this month" used={data.usage.investigations} limit={p.investigations} />
          <Meter label="Team members" used={data.usage.members} limit={p.members} />
        </div>
      </Card>

      <div className="plans-grid">
        {data.plans.map((x) => (
          <PlanCard key={x.id} plan={x} current={x.id === p.id} popular={x.id === 'pro'}
                    action={x.id === 'free' ? null : !owner ? <p className="muted small">Ask a workspace owner to upgrade.</p>
                      : <Button variant={x.id === 'pro' ? 'primary' : 'secondary'} block disabled={!!data.pending}
                                onClick={() => setUpgrade(x)}>{x.id === p.id ? `Renew ${x.name}` : `Upgrade to ${x.name}`}</Button>} />
        ))}
      </div>

      {upgrade && <UpgradeDialog plan={upgrade} upi={data.upi} workspace={me.workspaceName} onClose={() => setUpgrade(null)} onDone={() => { setUpgrade(null); reload(); }} />}
    </div>
  );
}

function Meter({ label, used, limit, note }: { label: string; used: number; limit: number; note?: string }) {
  const pct = Math.min(100, Math.round((used / Math.max(1, limit)) * 100));
  const tokens = limit >= 100_000;
  const fmt = (n: number) => tokens ? (n >= 1_000_000 ? (n / 1_000_000).toFixed(1) + 'M' : Math.round(n / 1000) + 'k') : n.toLocaleString('en-IN');
  return (
    <div className="meter-block">
      <div className="row"><span className="strong small">{label}</span><span className="spacer" /><span className="small muted">{tokens ? `${pct}% used` : `${fmt(used)} of ${fmt(limit)}`}</span></div>
      <div className={`meter ${pct >= 90 ? 'bad' : pct >= 70 ? 'warn' : ''}`} role="progressbar" aria-label={label} aria-valuenow={pct} aria-valuemin={0} aria-valuemax={100}><span style={{ width: `${pct}%` }} /></div>
      {note && <p className="tiny muted">{note}</p>}
    </div>
  );
}

export function PlanCard({ plan, current, popular, action }: { plan: PlanInfo; current?: boolean; popular?: boolean; action?: React.ReactNode }) {
  return (
    <div className={`plan-card ${popular ? 'popular' : ''} ${current ? 'current' : ''}`}>
      {popular && <span className="plan-ribbon">Most popular</span>}
      <h3>{plan.name}</h3>
      <div className="plan-price"><b>{plan.priceInr ? inr(plan.priceInr) : '₹0'}</b><span>/month</span></div>
      <ul className="plan-list">
        <li><Icon name="sparkles" size={15} />About {approxInvestigations(plan.aiTokens)} AI investigations a month</li>
        <li><Icon name="search" size={15} />{plan.investigations.toLocaleString('en-IN')} investigations a month</li>
        <li><Icon name="users" size={15} />{plan.members === 1 ? '1 member' : `Up to ${plan.members} members`}</li>
        <li><Icon name="check" size={15} />{plan.id === 'free' ? 'Core features' : 'Every feature'}</li>
        {plan.id === 'team' && <li><Icon name="check" size={15} />Priority email support</li>}
      </ul>
      {current ? <Badge tone="info">Current plan</Badge> : action}
    </div>
  );
}

function UpgradeDialog({ plan, upi, workspace, onClose, onDone }: {
  plan: PlanInfo; upi: Billing['upi']; workspace: string; onClose: () => void; onDone: () => void;
}) {
  const { toast } = useFeedback();
  const [utr, setUtr] = useState('');
  const [err, setErr] = useState('');
  const [busy, setBusy] = useState(false);
  const link = useMemo(() => upi
    ? `upi://pay?pa=${encodeURIComponent(upi.id)}&pn=${encodeURIComponent(upi.name)}&am=${plan.priceInr}.00&cu=INR&tn=${encodeURIComponent(`PulseAgent ${plan.name} - ${workspace}`.slice(0, 50))}`
    : '', [upi, plan, workspace]);
  const qr = useMemo(() => {
    if (!link) return '';
    const q = qrcode(0, 'M');
    q.addData(link);
    q.make();
    return q.createDataURL(6, 2);
  }, [link]);

  async function submit() {
    const clean = utr.replace(/\s/g, '');
    if (!/^\d{12}$/.test(clean)) { setErr('Enter the 12-digit UPI transaction ID (UTR / UPI Ref No.)'); return; }
    setBusy(true); setErr('');
    try {
      await api('/api/billing/upgrade', 'POST', { plan: plan.id, utr: clean });
      toast('Payment submitted. We will confirm it shortly.');
      onDone();
    } catch (e: any) { setErr(e.message); } finally { setBusy(false); }
  }

  return (
    <div className="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="upgrade-title" onClick={(e) => { if (e.target === e.currentTarget) onClose(); }}>
      <div className="modal upgrade-modal">
        <div className="modal-body upgrade-body">
          <div className="stack">
            <h2 id="upgrade-title">Upgrade to {plan.name}</h2>
            {!upi ? (
              <Alert tone="info">Online payment is being set up. Email <a href="mailto:shreyas.mante@gmail.com?subject=PulseAgent upgrade">shreyas.mante@gmail.com</a> to upgrade now.</Alert>
            ) : (
              <>
                <div className="upgrade-amount"><b>₹{plan.priceInr.toLocaleString('en-IN')}</b> for 30 days</div>
                <ol className="connect-steps">
                  <li>Scan the QR code with any UPI app (GPay, PhonePe, Paytm, BHIM), or tap <b>Pay with UPI app</b> on your phone.</li>
                  <li>Pay exactly ₹{plan.priceInr.toLocaleString('en-IN')} to <b>{upi.name}</b>.</li>
                  <li>Copy the <b>UTR / UPI Ref No.</b> (12 digits) from the payment receipt and paste it below.</li>
                </ol>
                <div className="upgrade-qr">
                  <img src={qr} alt={`UPI QR code to pay ₹${plan.priceInr} to ${upi.name}`} width={200} height={200} />
                  <div className="stack-sm">
                    <span className="small muted">UPI ID</span>
                    <div className="row"><code>{upi.id}</code><CopyButton text={upi.id} /></div>
                    <a className="btn btn-sm btn-primary upi-app-btn" href={link}><Icon name="arrowRight" />Pay with UPI app</a>
                  </div>
                </div>
                <TextInput label="UPI transaction ID (UTR)" inputMode="numeric" maxLength={16} placeholder="12-digit number, e.g. 412345678901"
                           value={utr} error={err} onChange={(e) => { setUtr(e.target.value); setErr(''); }} />
                <p className="tiny muted">Your plan activates as soon as we confirm the payment, usually within a few hours. It runs for 30 days; renew the same way.</p>
              </>
            )}
          </div>
        </div>
        <div className="modal-actions">
          <Button variant="ghost" onClick={onClose}>Close</Button>
          {upi && <Button variant="primary" loading={busy} onClick={submit}>I've paid, submit</Button>}
        </div>
      </div>
    </div>
  );
}
