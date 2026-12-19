import { Icon } from '../../components/Icon';
import { Alert, Badge, Card, CardHeader, CodeBlock, EmptyState, PageHeader, SkeletonRows } from '../../components/ui';
import { ago } from '../../lib/format';
import { useApi, useDocumentTitle } from '../../lib/hooks';
import { href, routes } from '../../lib/router';

interface Signal { name: string; before: number; after: number; bad: boolean }
interface Deploy {
  id: string; service: string; commitSha: string | null; version: string | null; environment: string | null; deployedAt: string;
  status: 'WATCHING' | 'HEALTHY' | 'WORSE' | 'UNKNOWN'; checks: number; nextCheckAt: string | null; investigationId: string | null;
  verdict?: { signals?: Signal[]; reasons?: string[]; note?: string };
}

const fmt = (v: number) => (Math.abs(v) >= 100 ? String(Math.round(v)) : Math.abs(v) >= 10 ? v.toFixed(1) : Number(v.toPrecision(3)).toString());

function Verdict({ d }: { d: Deploy }) {
  if (d.status === 'WATCHING') {
    return <div className="stack-sm"><Badge tone="info"><span className="preview-spin sm" />Watching</Badge><span className="muted small">{d.checks === 0 ? 'First check about 4 minutes after the deploy' : `${d.checks} of 3 checks done, all fine so far`}</span></div>;
  }
  const signals = d.verdict?.signals || [];
  return (
    <div className="stack-sm">
      {d.status === 'WORSE' && <Badge tone="bad" icon="alert">Worse than before</Badge>}
      {d.status === 'HEALTHY' && <Badge tone="ok" icon="checkCircle">Healthy</Badge>}
      {d.status === 'UNKNOWN' && <Badge tone="neutral">Couldn’t tell</Badge>}
      {signals.length > 0 && (
        <div className="row-wrap">
          {signals.map((s) => <span key={s.name} className={`tag deploy-signal ${s.bad ? 'bad' : ''}`}>{s.name.replace(' (%)', '').replace(' (s)', '')} {fmt(s.before)} → {fmt(s.after)}</span>)}
        </div>
      )}
      {d.status === 'WORSE' && (d.verdict?.reasons || []).filter((r) => r.startsWith('New error')).map((r) => <div key={r} className="small" style={{ color: 'var(--bad)' }}>{r}</div>)}
      {d.status === 'UNKNOWN' && d.verdict?.note && <span className="muted small">{d.verdict.note}</span>}
    </div>
  );
}

/** Deploy Guard: every deploy reported by CI, watched for 15 minutes, judged healthy or worse. */
export default function Deploys() {
  useDocumentTitle('Deploys');
  const { data, error, loading } = useApi<Deploy[]>('/api/deploys', { poll: (d) => (d?.some((x) => x.status === 'WATCHING') ? 15000 : false) });
  const origin = window.location.origin;

  return (
    <div className="page fade-in">
      <PageHeader title="Deploys" description="Linecause watches every deploy for 15 minutes. If errors or latency get clearly worse than before it, you hear about it right away, with an investigation already running." />
      {error && <Alert tone="bad">{error}</Alert>}
      <Card>
        <CardHeader title="Recent deploys" icon="zap" subtitle="Reported by your CI, newest first" />
        {loading ? <SkeletonRows rows={4} /> : !data?.length ? (
          <EmptyState icon="zap" title="No deploys yet">Add one step to your deploy pipeline (below). The next deploy shows up here and is checked automatically.</EmptyState>
        ) : (
          <ul className="deploy-list">
            {data.map((d) => (
              <li key={d.id} className={`deploy-row ${d.status.toLowerCase()}`}>
                <div className="deploy-what">
                  <div className="row-wrap"><span className="strong">{d.service}</span>{d.environment && <span className="tag">{d.environment}</span>}{d.version && <span className="tag">{d.version}</span>}</div>
                  <div className="muted small row-wrap">
                    {d.commitSha && <span className="mono">{d.commitSha.slice(0, 7)}</span>}
                    <span>deployed {ago(d.deployedAt)}</span>
                  </div>
                </div>
                <div className="deploy-verdict"><Verdict d={d} /></div>
                <div className="deploy-link">
                  {d.investigationId && <a className="btn btn-sm" href={href(routes.investigation(d.investigationId))}>See the investigation<Icon name="arrowRight" size={14} /></a>}
                </div>
              </li>
            ))}
          </ul>
        )}
      </Card>

      <Card>
        <CardHeader title="Send deploys from your pipeline" icon="terminal" subtitle="One step at the end of your deploy. Use an ingest key." />
        <div className="card-body stack">
          <p className="text-2">Create an <b>ingest</b> key under Settings → API keys, save it as a secret named <code>LINECAUSE_INGEST_KEY</code>, then add this step after your deploy succeeds:</p>
          <CodeBlock code={`# GitHub Actions\n- name: Tell Linecause about this deploy\n  run: |\n    curl -fsS -X POST ${origin}/api/v1/deploys \\\n      -H "X-API-Key: \${{ secrets.LINECAUSE_INGEST_KEY }}" -H "Content-Type: application/json" \\\n      -d '{"service":"payment-service","commitSha":"\${{ github.sha }}","environment":"production"}'`} />
          <CodeBlock code={`# Any other CI, or by hand\ncurl -X POST ${origin}/api/v1/deploys \\\n  -H "X-API-Key: $LINECAUSE_INGEST_KEY" -H "Content-Type: application/json" \\\n  -d '{"service":"payment-service","commitSha":"489bb41","version":"v2.7.3","environment":"production"}'`} />
          <p className="muted small">The service name should match the <code>job</code> label of your metrics and the service name your SDK reports. Metrics come from your Prometheus (Spring, OpenTelemetry, Node, Python or Go naming); new errors reported by an SDK count too. A deploy is only called worse when a signal clearly moves (for example 5xx errors above 5% and triple the usual level), so normal noise does not alert you.</p>
        </div>
      </Card>
    </div>
  );
}
