import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { Icon, type IconName } from '../components/Icon';

/**
 * Interactive product tour: six real screens of an incident, each with a hotspot to click.
 * Visitors move at their own pace; every screen has one clear thing to look at.
 */
interface Step {
  id: string; title: string; icon: IconName; url: string;
  caption: string; cta: string;
  screen: (p: { approved: boolean }) => ReactNode;
}

const STEPS: Step[] = [
  { id: 'error', title: 'Errors arrive', icon: 'alert', url: 'errors', cta: 'Investigate',
    caption: 'Your app reports exceptions through the SDK. A spike in payment-service starts an investigation on its own.',
    screen: () => <ErrorsScreen /> },
  { id: 'agent', title: 'Agent gathers evidence', icon: 'bot', url: 'investigations / inv_7f3a', cta: 'See the evidence',
    caption: 'In parallel and read-only: errors, metrics, the code at the deployed commit, runbooks and recent commits.',
    screen: () => <AgentScreen /> },
  { id: 'metrics', title: 'Metrics show the change', icon: 'chart', url: 'investigations / inv_7f3a / evidence', cta: 'Find the code',
    caption: 'Errors and latency jump at 14:02 while traffic stays flat. It is not load: something changed.',
    screen: () => <MetricsScreen /> },
  { id: 'code', title: 'Exact line and commit', icon: 'fileCode', url: 'investigations / inv_7f3a / code', cta: 'See the cause',
    caption: 'Stack traces map to line 18 at the deployed commit. Git blame shows who changed it, when and why.',
    screen: () => <CodeScreen /> },
  { id: 'cause', title: 'Root cause and fix', icon: 'sparkles', url: 'investigations / inv_7f3a / report', cta: 'Review the action',
    caption: 'A root cause you can check, high confidence, with a suggested diff. Every claim links to its evidence.',
    screen: () => <CauseScreen /> },
  { id: 'approve', title: 'You approve the fix', icon: 'checkCircle', url: 'approvals', cta: 'Approve',
    caption: 'Nothing changes without a human. Approve the rollback and it goes to your CI with a signed webhook.',
    screen: ({ approved }) => <ApproveScreen approved={approved} /> },
];

export default function Tour({ onLiveDemo, signedIn }: { onLiveDemo?: () => void; signedIn: boolean }) {
  const [i, setI] = useState(0);
  const [approved, setApproved] = useState(false);
  const [done, setDone] = useState(false);
  const stage = useRef<HTMLDivElement>(null);
  const viewport = useRef<HTMLDivElement>(null);
  const step = STEPS[i];
  const [hot, setHot] = useState<{ x: number; y: number; w: number; h: number }>({ x: 0, y: 0, w: 1, h: 1 });

  // Put the hotspot on the element the screen marks with data-hot (layout position, so the
  // entrance animation does not skew it), and keep it there when the tour is resized.
  useLayoutEffect(() => {
    const vp = viewport.current;
    if (!vp) return;
    const place = () => {
      const target = vp.querySelector<HTMLElement>('[data-hot]');
      if (!target) return;
      let x = target.offsetWidth / 2, y = target.offsetHeight / 2;
      for (let el: HTMLElement | null = target; el && el !== vp; el = el.offsetParent as HTMLElement | null) { x += el.offsetLeft; y += el.offsetTop; }
      setHot({ x, y, w: vp.clientWidth, h: vp.clientHeight });
    };
    place();
    const ro = typeof ResizeObserver !== 'undefined' ? new ResizeObserver(place) : null;
    ro?.observe(vp);
    return () => ro?.disconnect();
  }, [i]);
  const tipBelow = hot.y < hot.h * 0.55;
  const tipLeft = Math.min(Math.max(hot.x, 150), Math.max(150, hot.w - 150));

  const go = (n: number) => { setDone(false); setApproved(false); setI(Math.max(0, Math.min(STEPS.length - 1, n))); };
  const next = () => {
    if (i < STEPS.length - 1) return go(i + 1);
    if (!approved) { setApproved(true); window.setTimeout(() => setDone(true), 1600); return; }
    setDone(true);
  };

  // Arrow keys move through the tour while it has focus.
  useEffect(() => {
    const el = stage.current;
    if (!el) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'ArrowRight') { e.preventDefault(); next(); }
      if (e.key === 'ArrowLeft') { e.preventDefault(); go(i - 1); }
    };
    el.addEventListener('keydown', onKey);
    return () => el.removeEventListener('keydown', onKey);
  });

  return (
    <div className="tour">
      <ol className="tour-rail" aria-label="Tour steps">
        {STEPS.map((s, k) => (
          <li key={s.id}>
            <button className={`tour-rail-item ${k === i ? 'active' : ''} ${k < i || (k === i && done) ? 'seen' : ''}`} aria-current={k === i ? 'step' : undefined} onClick={() => go(k)}>
              <span className="tour-rail-num">{k < i || (k === i && done) ? <Icon name="check" size={13} /> : k + 1}</span>
              <span className="tour-rail-text"><b>{s.title}</b>{k === i && <em>{s.caption}</em>}</span>
            </button>
          </li>
        ))}
      </ol>

      <div className="tour-main">
        <div ref={stage} className="tour-stage" tabIndex={0} aria-label={`Product tour, step ${i + 1} of ${STEPS.length}: ${step.title}. ${step.caption}`}>
          <div className="tour-bar"><span /><span /><span />
            <div className="tour-url"><Icon name="lock" size={11} /><span key={step.url} className="tour-url-text">pulseagent / {step.url}</span></div>
          </div>
          <div ref={viewport} className="tour-viewport">
            <div key={step.id} className="tour-screen" style={{ transformOrigin: `${hot.x}px ${hot.y}px` }}>
              {step.screen({ approved })}
            </div>
            {!done && !approved && (
              <>
                <button key={`hot-${step.id}`} className="tour-hot" style={{ left: hot.x, top: hot.y }} onClick={next}
                        aria-label={`${step.cta}: go to the next step`}><span /></button>
                <div key={`tip-${step.id}`} className={`tour-tip ${tipBelow ? 'tip-bottom' : 'tip-top'}`} style={{ left: tipLeft, top: hot.y }} role="note">
                  <span className="tour-tip-step">Step {i + 1} of {STEPS.length}</span>
                  <p>{step.caption}</p>
                  <button className="btn btn-sm btn-primary" onClick={next}>{i === STEPS.length - 1 && !approved ? 'Approve' : step.cta}<Icon name="arrowRight" size={14} /></button>
                </div>
              </>
            )}
            {done && (
              <div className="tour-done" role="status">
                <div className="tour-done-card">
                  <span className="tour-done-icon"><Icon name="checkCircle" size={26} /></span>
                  <h3>That’s the whole loop</h3>
                  <p>From the first error to an approved fix in about a minute, with every step backed by evidence.</p>
                  <div className="row-wrap tour-done-actions">
                    {!signedIn && onLiveDemo && <button className="btn btn-primary" onClick={onLiveDemo}><Icon name="play" size={14} />Explore the live demo</button>}
                    <button className="btn" onClick={() => go(0)}><Icon name="refresh" size={14} />Replay</button>
                  </div>
                </div>
              </div>
            )}
          </div>
        </div>
        <div className="tour-controls">
          <button className="btn btn-sm btn-ghost" onClick={() => go(i - 1)} disabled={i === 0}><Icon name="arrowLeft" size={14} />Back</button>
          <div className="tour-progress" aria-hidden="true"><span style={{ width: `${((i + (done ? 1 : 0)) / STEPS.length) * 100}%` }} /></div>
          <button className="btn btn-sm" onClick={next} disabled={done}>Next<Icon name="arrowRight" size={14} /></button>
        </div>
        <p className="tour-mobile-caption"><b>{i + 1}. {step.title}.</b> {step.caption}</p>
      </div>
    </div>
  );
}

/* ---------- Screens (sample data) ---------- */

function Spark({ d, tone = 'bad' }: { d: string; tone?: 'bad' | 'ok' | 'muted' }) {
  return <svg className={`tour-spark ${tone}`} viewBox="0 0 100 30" preserveAspectRatio="none" aria-hidden="true"><path d={d} /></svg>;
}
const SPIKE = 'M0 27 L20 26 L35 27 L50 26 L58 26 L62 5 L70 4 L80 5 L90 4 L100 5';
const FLAT = 'M0 15 L10 14 L20 16 L30 15 L40 14 L50 15 L60 16 L70 14 L80 15 L90 14 L100 15';
const RECOVER = 'M0 5 L20 4 L40 5 L55 5 L60 24 L70 26 L80 27 L90 26 L100 27';

function ErrorsScreen() {
  return (
    <div className="ts">
      <div className="ts-head"><h4>Errors</h4><span className="ts-chip">Last hour</span><span className="ts-chip">All services</span></div>
      <div className="ts-table">
        <div className="ts-row ts-row-hot ts-in" style={{ '--d': 1 } as React.CSSProperties}>
          <span className="ts-dot bad" /><div className="ts-grow"><b data-hot>ConnectionPool$PoolExhaustedException</b><small>POST /api/payments · payment-service</small></div>
          <Spark d={SPIKE} /><span className="ts-count">3,455</span><span className="ts-badge bad">New · 38 min</span>
        </div>
        <div className="ts-row ts-in" style={{ '--d': 2 } as React.CSSProperties}>
          <span className="ts-dot warn" /><div className="ts-grow"><b>SocketTimeoutException</b><small>GET /api/stock · inventory-service</small></div>
          <Spark d={FLAT} tone="muted" /><span className="ts-count">12</span><span className="ts-badge">2 days</span>
        </div>
        <div className="ts-row ts-in" style={{ '--d': 3 } as React.CSSProperties}>
          <span className="ts-dot warn" /><div className="ts-grow"><b>IllegalStateException</b><small>POST /api/cart · cart-service</small></div>
          <Spark d={FLAT} tone="muted" /><span className="ts-count">4</span><span className="ts-badge">5 days</span>
        </div>
      </div>
      <div className="ts-toast ts-in" style={{ '--d': 5 } as React.CSSProperties}><Icon name="bot" size={14} />Investigation started automatically for payment-service</div>
    </div>
  );
}

function AgentScreen() {
  const tools: [string, string, string][] = [
    ['get_recent_errors', '1 error group, 3,455 events', '12ms'],
    ['query_prometheus', '5xx rate: 0.4% → 72.9%', '240ms'],
    ['query_prometheus', 'p95 latency: 42ms → 1.76s', '231ms'],
    ['query_prometheus', 'DB pool: 35% → 100%', '198ms'],
    ['get_code_context', 'PaymentService.java:18 @ 489bb41', '114ms'],
    ['search_knowledge_base', 'Runbook: connection pool saturation', '95ms'],
    ['get_recent_commits', '5aef153 touched PaymentService.java', '180ms'],
  ];
  return (
    <div className="ts">
      <div className="ts-head"><h4>Why is POST /api/payments failing?</h4><span className="ts-badge info"><span className="preview-spin sm" />Investigating</span></div>
      <p className="ts-sub">Triggered by error spike · payment-service · last 30 min</p>
      <div className="ts-steps">
        {tools.map(([t, s, ms], k) => (
          <div key={k} className="ts-step ts-in" data-hot={k === tools.length - 1 ? '' : undefined} style={{ '--d': k * 1.4 + 1 } as React.CSSProperties}>
            <span className="ts-step-ic"><Icon name="check" size={12} /></span><code>{t}</code><span className="ts-grow">{s}</span><small>{ms}</small>
          </div>
        ))}
      </div>
    </div>
  );
}

function MetricsScreen() {
  const charts: [string, string, string, string, 'bad' | 'muted'][] = [
    ['5xx error rate', '0.4%', '72.9%', SPIKE, 'bad'],
    ['p95 latency', '42 ms', '1.76 s', SPIKE, 'bad'],
    ['DB connection pool', '35%', '100%', SPIKE, 'bad'],
    ['Request rate', '19.4/s', '20.2/s', FLAT, 'muted'],
  ];
  return (
    <div className="ts">
      <div className="ts-head"><h4>Evidence</h4><span className="ts-chip">Baseline vs. incident</span></div>
      <div className="ts-charts">
        {charts.map(([t, a, b, d, tone], k) => (
          <div key={t} className="ts-chart ts-in" style={{ '--d': k + 1 } as React.CSSProperties}>
            <div className="ts-chart-top"><span>{t}</span><b className={tone}>{b}</b></div>
            <div data-hot={k === 0 ? '' : undefined}><Spark d={d} tone={tone} /></div>
            <small>was {a}{tone === 'muted' ? ' · traffic is flat' : ' · changed at 14:02'}</small>
          </div>
        ))}
      </div>
    </div>
  );
}

function CodeScreen() {
  const lines: [number, string, string][] = [
    [16, '/** Runs authorization and the receipt write. */', ''],
    [17, 'public String charge(long amountCents) {', ''],
    [18, '    pool.acquire();', 'hot'],
    [19, '    try {', ''],
    [20, '        String id = gateway.authorize(amountCents);', 'chg'],
    [21, '        saveReceipt(id, amountCents);', ''],
    [22, '        return id;', ''],
    [23, '    } finally { pool.release(); }', ''],
  ];
  return (
    <div className="ts">
      <div className="ts-head"><h4><Icon name="fileCode" size={15} /> PaymentService.java</h4><span className="ts-chip">@ 489bb41 (deployed)</span></div>
      <div className="ts-code">
        {lines.map(([n, t, c], k) => <div key={n} data-hot={c === 'hot' ? '' : undefined} className={`ts-cl ${c} ts-in`} style={{ '--d': k * 0.5 + 1 } as React.CSSProperties}><span>{n}</span>{t}</div>)}
      </div>
      <div className="ts-blame ts-in" style={{ '--d': 6 } as React.CSSProperties}>
        <Icon name="commit" size={16} />
        <div><b>5aef153</b> · shreyas-mante · 26 Nov, 19:24<small>“Run gateway authorization inside the pooled unit of work” · changed line 20</small></div>
      </div>
    </div>
  );
}

function CauseScreen() {
  return (
    <div className="ts">
      <div className="ts-head"><h4>Connection pool exhausted by slow gateway calls</h4><span className="ts-badge ok"><Icon name="checkCircle" size={12} />High confidence</span></div>
      <div className="ts-cause ts-in" style={{ '--d': 1 } as React.CSSProperties}>
        <Icon name="sparkles" size={15} />
        <p><b>Likely cause.</b> Commit <code>5aef153</code> takes a DB connection before the ~1.5 s gateway call, so each request holds it 40× longer and the pool of 10 runs dry.</p>
      </div>
      <div className="ts-diff ts-in" data-hot style={{ '--d': 3 } as React.CSSProperties}>
        <div className="ts-diff-head">Suggested fix · PaymentService.java</div>
        <div className="add">+   String id = gateway.authorize(amountCents);</div>
        <div>    pool.acquire();</div>
        <div>    try {'{'}</div>
        <div className="del">-       String id = gateway.authorize(amountCents);</div>
        <div>        saveReceipt(id, amountCents);</div>
      </div>
      <div className="ts-links ts-in" style={{ '--d': 5 } as React.CSSProperties}>
        <span><Icon name="chart" size={12} />4 metrics</span><span><Icon name="fileCode" size={12} />2 code locations</span><span><Icon name="book" size={12} />1 runbook</span><span><Icon name="commit" size={12} />6 commits</span>
      </div>
    </div>
  );
}

function ApproveScreen({ approved }: { approved: boolean }) {
  return (
    <div className="ts">
      <div className="ts-head"><h4>Approvals</h4><span className="ts-chip">{approved ? '0 waiting' : '1 waiting'}</span></div>
      <div className={`ts-action ts-in ${approved ? 'approved' : ''}`} style={{ '--d': 1 } as React.CSSProperties}>
        <div className="ts-action-top">
          <span className="ts-action-ic"><Icon name="webhook" size={16} /></span>
          <div className="ts-grow"><b>Roll back commit 5aef153 in payment-service</b><small>Proposed by the agent from inv_7f3a · rollback via your CI webhook</small></div>
        </div>
        <p className="ts-sub">5xx rate rose from 0.4% to 72.9% and the DB pool hit 100% right after 5aef153 deployed; traffic is flat.</p>
        {approved ? (
          <div className="ts-approved"><Icon name="checkCircle" size={16} />Approved by you · sent to your CI with a signed webhook</div>
        ) : (
          <div className="ts-action-btns"><span className="ts-btn">Reject</span><span className="ts-btn primary" data-hot>Approve</span></div>
        )}
      </div>
      {approved && (
        <div className="ts-recover ts-in" style={{ '--d': 1 } as React.CSSProperties}>
          <div className="ts-chart-top"><span>5xx error rate after rollback</span><b className="ok">0.3%</b></div>
          <Spark d={RECOVER} tone="ok" />
        </div>
      )}
    </div>
  );
}
