import { useEffect, useRef, useState } from 'react';
import { Icon } from '../components/Icon';

const CODE = [
  [16, '/** Runs authorization and the receipt write… */', 'changed'],
  [17, 'public String charge(long amountCents) {', ''],
  [18, '    pool.acquire();', 'hot'],
  [19, '    try {', ''],
  [20, '        String id = gateway.authorize(amountCents);', 'changed'],
  [21, '        saveReceipt(id, amountCents);', ''],
] as const;
const TOOLS = ['get_recent_errors', 'query_prometheus ×4', 'get_code_context', 'search_knowledge_base', 'get_recent_commits'];
const CAUSE = 'Commit 5aef153 moved the gateway call inside the pooled section, so each request holds a DB connection for ~1.5 s.';

// Timeline of one replay, in milliseconds.
const T = { tools: 500, toolGap: 380, stats: 900, statsFor: 1100, code: 2500, hot: 3500, cause: 3900, causeFor: 1600, done: 5700, fade: 12600, loop: 13200 };
const clamp = (x: number) => Math.min(1, Math.max(0, x));
const ease = (x: number) => 1 - Math.pow(1 - x, 3);

/**
 * An illustrative investigation (sample data) that plays itself: tools run, metrics count up,
 * the failing line is found and the cause is written out, then it replays. Runs only while visible;
 * with reduced motion it shows the finished result.
 */
export default function ProductPreview() {
  const ref = useRef<HTMLDivElement>(null);
  const [t, setT] = useState(T.done + 1000);

  useEffect(() => {
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const el = ref.current;
    let start = performance.now();
    let timer = 0;
    let visible = true;
    const tick = () => {
      const now = performance.now();
      let e = now - start;
      if (e >= T.loop) { start = now; e = 0; }
      setT(e);
    };
    const run = () => { window.clearInterval(timer); if (visible && !document.hidden) timer = window.setInterval(tick, 50); };
    setT(0);
    run();
    const io = typeof IntersectionObserver !== 'undefined' && el
      ? new IntersectionObserver(([x]) => { visible = x.isIntersecting; run(); }) : null;
    if (io && el) io.observe(el);
    document.addEventListener('visibilitychange', run);
    return () => { window.clearInterval(timer); io?.disconnect(); document.removeEventListener('visibilitychange', run); };
  }, []);

  const tools = Math.min(TOOLS.length, Math.max(0, Math.floor((t - T.tools) / T.toolGap) + 1));
  const statP = ease(clamp((t - T.stats) / T.statsFor));
  const codeOn = t >= T.code;
  const hotOn = t >= T.hot;
  const causeP = clamp((t - T.cause) / T.causeFor);
  const done = t >= T.done;
  const fading = t >= T.fade;
  const stat = (v: number, base: number, digits: number) => statP === 0 ? '—' : (base + (v - base) * statP).toFixed(digits);

  return (
    <div ref={ref} className={`preview ${codeOn ? 'code-on' : ''} ${hotOn ? 'hot-on' : ''} ${fading ? 'fading' : ''}`}
         aria-label="Example investigation (sample data): connection pool exhausted by slow gateway calls, caused by commit 5aef153 at PaymentService.java line 18" role="img">
      <div className="preview-bar"><span /><span /><span /><div className="preview-url"><Icon name="lock" size={11} />your-workspace / investigations / inv_7f3a</div></div>
      <div className="preview-body">
        <div className="preview-title">
          <div>
            <div className="preview-eyebrow">payment-service · last 15 min</div>
            <div className="preview-h">{done ? 'Connection pool exhausted by slow gateway calls' : 'Investigating checkout errors…'}</div>
          </div>
          {done
            ? <span key="ok" className="badge badge-ok preview-badge-pop"><Icon name="checkCircle" />High confidence</span>
            : <span key="run" className="badge badge-info preview-running"><span className="preview-spin" />Analyzing</span>}
        </div>
        <div className="preview-stats">
          <div><span>5xx rate</span><b className="bad">{stat(69.8, 0.4, 1)}{statP ? '%' : ''}</b><i>was 0.4%</i></div>
          <div><span>p95 latency</span><b className="bad">{statP ? `${stat(1.76, 0.04, 2)} s` : '—'}</b><i>was 42 ms</i></div>
          <div><span>DB pool</span><b className="bad">{stat(100, 35, 0)}{statP ? '%' : ''}</b><i>was 35%</i></div>
        </div>
        <div className="preview-code">
          <div className="preview-code-head"><Icon name="fileCode" size={13} />PaymentService.java:18<span>@ 5aef153</span></div>
          {CODE.map(([n, text, cls], k) => (
            <div key={n} className={`pl ${cls}`} style={{ '--k': k } as React.CSSProperties}><span className="pn">{n}</span>{text}</div>
          ))}
        </div>
        <div className={`preview-cause ${t >= T.cause ? 'on' : ''}`}>
          <Icon name="sparkles" size={15} />
          <div><b>Likely cause.</b> {causeP >= 1 ? <>Commit <code>5aef153</code>{CAUSE.slice('Commit 5aef153'.length)}</> : <>{CAUSE.slice(0, Math.floor(CAUSE.length * causeP))}<span className="preview-caret" /></>}</div>
        </div>
        <div className="preview-steps">
          {TOOLS.map((s, i) => (
            <span key={s} className={i < tools ? (i === tools - 1 && !done && t < T.code ? 'run' : 'ok') : ''}>
              {i === tools - 1 && !done && t < T.code ? <span className="preview-spin sm" /> : <Icon name="check" size={12} />}{s}
            </span>
          ))}
        </div>
      </div>
    </div>
  );
}
