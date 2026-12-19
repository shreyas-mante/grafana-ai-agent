import { useEffect, useState } from 'react';
import { Icon, type IconName } from '../components/Icon';
import { LinkButton } from '../components/ui';
import { useDocumentTitle } from '../lib/hooks';
import { href, routes } from '../lib/router';
import ProductPreview from './ProductPreview';
import DevCode, { type Snippet } from './DevCode';
import Faq from './Faq';
import DemoVideo from './DemoVideo';
import Tour from './Tour';
import { startDemo } from '../lib/demo';
import Pricing from './Pricing';
import Ambient from './Ambient';
import { useReveal } from '../lib/reveal';
import { useScramble, useSpotlight, useTilt } from './effects';
import { loadAuthConfig } from '../lib/authConfig';

const FEATURES: { icon: IconName; title: string; body: string }[] = [
  { icon: 'fileCode', title: 'Exact line, author and commit', body: 'Stack traces are mapped to the file and line at the deployed commit, with git blame, the linked pull request, and the newest change near the failure.' },
  { icon: 'chart', title: 'Evidence from your telemetry', body: 'Queries Prometheus, Loki and Tempo, compares the incident window with the baseline, and never sends raw samples to the model.' },
  { icon: 'book', title: 'Learns from your runbooks', body: 'Retrieval over runbooks and past postmortems. Every finished investigation becomes a searchable incident for next time.' },
  { icon: 'sparkles', title: 'Grounded fix suggestions', body: 'A likely cause, confidence, a suggested diff and next steps, with every claim tied to a tool result you can inspect.' },
  { icon: 'shield', title: 'Approve before anything runs', body: 'The agent is read-only. Rollbacks and restarts are proposals that an owner approves, sent to your automation with a signed webhook.' },
  { icon: 'bell', title: 'Starts on its own', body: 'Grafana alerts, app exceptions and scheduled health checks start investigations automatically, with results posted to Slack.' },
  { icon: 'message', title: 'Ask follow-up questions', body: 'Chat with the investigation: “Should we roll back?”, “What changed in the last deploy?”, “Is checkout affected too?”' },
  { icon: 'globe', title: 'Embed it anywhere', body: 'A REST API, SDKs for Java, Node.js and Python, and a one-line chat widget for your internal tools, each with its own least-privilege key.' },
];

type Line = [tone: 'bad' | 'ok' | 'accent' | 'muted', text: string];
const STEPS: { icon: IconName; title: string; body: string; back: string; lines: Line[] }[] = [
  { icon: 'bell', title: 'Something breaks', body: 'An alert fires, an exception is reported, or someone asks “why is checkout slow?”',
    back: 'Trigger received', lines: [['bad', '▲ ALERT checkout p95 > 1.5s'], ['bad', '✕ PaymentTimeoutException ×212'], ['muted', '→ investigation inv_7f3a started']] },
  { icon: 'search', title: 'Evidence is gathered', body: 'Metrics, logs, traces, recent commits, the service map and your runbooks, in parallel and read-only.',
    back: 'Tools running in parallel', lines: [['ok', '✓ query_prometheus|240ms'], ['ok', '✓ query_loki|310ms'], ['ok', '✓ get_recent_commits|180ms'], ['ok', '✓ search_runbooks|95ms']] },
  { icon: 'target', title: 'The cause is pinpointed', body: 'Signals are correlated against the baseline and the failing code path is traced to the commit that changed it.',
    back: 'Root cause', lines: [['accent', 'PaymentService.java:18'], ['muted', 'pool held during gateway call'], ['ok', 'commit 5aef153 · 92% confident']] },
  { icon: 'checkCircle', title: 'You decide what to do', body: 'Review the report, ask follow-ups, and approve a fix. Nothing changes without a human.',
    back: 'Waiting for you', lines: [['accent', 'Proposed: roll back 5aef153'], ['ok', '[ Approve ]   [ Reject ]'], ['muted', 'signed webhook → your CI']] },
];

const INTEGRATIONS = ['Prometheus', 'Grafana', 'OpenTelemetry', 'Loki', 'Tempo', 'GitHub', 'Slack', 'Java', 'Spring Boot', 'Node.js', 'Express', 'Python', 'FastAPI', 'Django', 'Flask', 'Go', 'Ruby', 'Gemini', 'Claude', 'OpenAI', 'Groq', 'Ollama', 'PostgreSQL'];

const SECURITY: { icon: IconName; title: string; body: string }[] = [
  { icon: 'users', title: 'Isolated workspaces', body: 'Every query is scoped to the caller’s verified workspace, with owner and member roles.' },
  { icon: 'lock', title: 'Encrypted secrets', body: 'Integration tokens are AES-256-GCM encrypted at rest and never returned to the browser.' },
  { icon: 'key', title: 'Hashed, scoped keys', body: 'Only key hashes are stored. Ingest and widget keys can’t read your data.' },
  { icon: 'network', title: 'SSRF protection', body: 'Outbound URLs must be https and can’t reach private networks or cloud metadata.' },
  { icon: 'eye', title: 'Redaction', body: 'Tokens, passwords and emails are stripped from logs, traces and documents before the model sees them.' },
  { icon: 'list', title: 'Audit log', body: 'Logins, key changes, settings and every approval decision are recorded.' },
];

const SNIPPET_CODE: Record<string, string> = {
  'Node.js': `# download one file, no dependencies
curl -O https://your-linecause-host/sdk/linecause.js

const linecause = require('./linecause');
linecause.init({ service: 'payment-service' });   // reads LINECAUSE_ENDPOINT and LINECAUSE_INGEST_KEY

app.use(linecause.expressErrorHandler());         // Express: after your routes
app.addHook('onError', linecause.fastifyHook());  // Fastify
exports.handler = linecause.wrap(handler);        // Lambda, cron jobs, workers`,
  'Python': `# download one file, no dependencies
curl -O https://your-linecause-host/sdk/linecause.py

import linecause
linecause.init(service="payment-service")   # reads LINECAUSE_ENDPOINT and LINECAUSE_INGEST_KEY

app.add_middleware(linecause.ASGIMiddleware)    # FastAPI, Starlette
linecause.init_flask(app)                       # Flask
MIDDLEWARE += ["linecause.DjangoMiddleware"]    # Django`,
  'Java': `<!-- pom.xml: add the JitPack repository, then the starter -->
<repository>
  <id>jitpack.io</id>
  <url>https://jitpack.io</url>
</repository>

<dependency>
  <groupId>com.github.shreyas-mante</groupId>
  <artifactId>pulseagent-java-sdk</artifactId>
  <version>v0.1.1</version>
</dependency>

# application.yml
pulseagent:
  enabled: true
  endpoint: https://your-linecause-host
  ingest-key: \${PULSEAGENT_INGEST_KEY}
  service: payment-service
  commit-sha: \${GIT_COMMIT}`,
  'Any language': `# Go, Ruby, PHP, .NET, Rust ...: send the error as JSON from your error handler
curl -X POST https://your-linecause-host/api/v1/errors \\
  -H "X-API-Key: $LINECAUSE_INGEST_KEY" -H "Content-Type: application/json" \\
  -d '{"service":"checkout","language":"go","exceptionClass":"*errors.errorString",
       "message":"gateway timeout","frames":[{"methodName":"(*Service).Charge",
       "fileName":"internal/pay/service.go","lineNumber":55}]}'`,
  'Chat widget': `<script src="https://your-linecause-host/widget.js"
        data-key="pa_widget_…"
        data-service="payment-service"
        async></script>`,
  'Grafana alerts': `Contact point → Webhook
URL:            https://your-linecause-host/api/v1/webhooks/grafana
Authorization:  Bearer <ingest key>`,
};

const SNIPPETS: Snippet[] = [
  { label: 'Node.js', file: 'app.js', code: SNIPPET_CODE['Node.js'] },
  { label: 'Python', file: 'main.py', code: SNIPPET_CODE['Python'] },
  { label: 'Java', file: 'pom.xml + application.yml', code: SNIPPET_CODE['Java'] },
  { label: 'Any language', file: 'terminal', code: SNIPPET_CODE['Any language'] },
  { label: 'Chat widget', file: 'index.html', code: SNIPPET_CODE['Chat widget'] },
  { label: 'Grafana alerts', file: 'Grafana contact point', code: SNIPPET_CODE['Grafana alerts'] },
];

const FAQ: { q: string; a: string }[] = [
  { q: 'Does it change anything in my systems?', a: 'No. Every investigation tool is read-only. The only way to act is a remediation proposal that a workspace owner approves; it’s then sent to your own automation with an HMAC signature, or opened as a GitHub issue.' },
  { q: 'Which AI models can I use?', a: 'Bring your own key: Gemini or Groq (both have free tiers), Claude, OpenAI, or a local model through Ollama. Without a key, Linecause still runs a deterministic offline investigation.' },
  { q: 'Is my source code sent to the AI?', a: 'Only about 25 lines around the failing frame, after secrets are redacted. Free AI tiers may use prompts to improve their products, so use a paid key or offline mode for confidential code.' },
  { q: 'Can it run for free?', a: 'Yes. It deploys on Render’s free plan with a free Neon Postgres database and Grafana Cloud’s free tier. The deploy guide walks through it in about 30 minutes.' },
  { q: 'Does it work with my language and framework?', a: 'Yes. There are one-file SDKs for Node.js (Express, Fastify, Koa, Next.js, Lambda) and Python (FastAPI, Flask, Django, Celery), plus a Spring Boot starter for Java. Any other language, such as Go, Ruby, PHP, .NET or Rust, sends the same JSON over HTTP from its error handler. For code-level answers, connect the GitHub repository.' },
  { q: 'What do I need to instrument?', a: 'Nothing new for metrics: Linecause reads the Prometheus you already have, whether it uses Spring/Micrometer, OpenTelemetry, Node, Python or Go metric names. For the exact line and commit, add an SDK (one file or one dependency) or send errors to the REST API.' },
  { q: 'How much does it cost?', a: 'Free forever for one person, with built-in AI for about five investigations a month. Pro is ₹899 a month for five members and every feature; Team is ₹2,499 for up to 50 members. Bring your own AI key on any plan for unlimited AI.' },
  { q: 'How do I pay?', a: 'Scan the UPI QR code on the Plan page with GPay, PhonePe, Paytm or BHIM, then paste the 12-digit UTR from your receipt. Your plan is activated as soon as the payment is confirmed, usually within a few hours.' },
  { q: 'Can I self-host it?', a: 'Yes. It’s a single Docker image with PostgreSQL. All configuration comes from environment variables and the Settings page.' },
];

export default function Landing({ signedIn }: { signedIn: boolean }) {
  useDocumentTitle('');
  const [menuOpen, setMenuOpen] = useState(false);
  const [flipped, setFlipped] = useState<number | null>(null);
  const [showVideo, setShowVideo] = useState(false);
  const [demoBusy, setDemoBusy] = useState(false);
  const liveDemo = async () => {
    setDemoBusy(true);
    try { await startDemo(); } catch { setDemoBusy(false); }
  };
  useTilt('.l-price, .l-sec-item, .l-contact-card');
  useTilt('.l-preview-tilt', 4);
  useSpotlight('.l-features');
  useScramble('.l-kicker');
  const nav = [['#demo', 'Demo'], ['#features', 'Features'], ['#how', 'How it works'], ['#developers', 'Developers'], ['#pricing', 'Pricing'], ['#security', 'Security'], ['#faq', 'FAQ'], ['#contact', 'Contact']];
  useReveal('.l-video, .l-price, .l-section-head, .l-step, .l-feature, .l-sec-item, .l-faq-item, .l-dev-code, .l-contact-card, .l-cta-inner, .l-strip p, .l-marquee');

  // Warm the sign-in options so the sign-in page shows Google immediately.
  useEffect(() => { if (!signedIn) loadAuthConfig().catch(() => {}); }, [signedIn]);

  // Deep links such as /#contact scroll to that section.
  useEffect(() => {
    const toSection = () => {
      const id = window.location.hash.slice(1);
      if (!/^[a-z-]+$/.test(id)) return;
      window.setTimeout(() => document.getElementById(id)?.scrollIntoView({ behavior: 'smooth' }), 60);
    };
    toSection();
    window.addEventListener('hashchange', toSection);
    return () => window.removeEventListener('hashchange', toSection);
  }, []);

  const go = (id: string) => (e: React.MouseEvent) => {
    e.preventDefault();
    setMenuOpen(false);
    document.querySelector(id)?.scrollIntoView({ behavior: 'smooth' });
  };

  return (
    <div className="landing">
      <Ambient fixed />
      <a className="skip-link" href="#main" onClick={go('#main')}>Skip to content</a>
      <header className="l-nav">
        <div className="l-container l-nav-inner">
          <a className="brand" href={href(routes.home)} aria-label="Linecause home"><span className="brand-mark"><Icon name="logo" size={18} /></span>Linecause</a>
          <nav className={`l-links ${menuOpen ? 'open' : ''}`} aria-label="Main">
            {nav.map(([id, label]) => <a key={id} href={id} onClick={go(id)}>{label}</a>)}
            <div className="l-links-cta">
              {signedIn ? <LinkButton href={href(routes.app)} variant="primary" iconRight="arrowRight">Open app</LinkButton> : <>
                <LinkButton href={href(routes.login)} variant="ghost">Sign in</LinkButton>
                <LinkButton href={href(routes.signup)} variant="primary">Get started</LinkButton>
              </>}
            </div>
          </nav>
          <button className="btn btn-ghost btn-icon l-menu" aria-label={menuOpen ? 'Close menu' : 'Open menu'} aria-expanded={menuOpen} onClick={() => setMenuOpen(!menuOpen)}>
            <Icon name={menuOpen ? 'x' : 'menu'} />
          </button>
        </div>
        {menuOpen && <div className="l-scrim" aria-hidden="true" onClick={() => setMenuOpen(false)} />}
      </header>

      <main id="main">
        <section className="l-hero">
          <div className="l-glow" aria-hidden="true" />
          <div className="l-container l-hero-grid">
            <div className="l-hero-copy">
              <div className="l-eyebrow"><Icon name="sparkles" size={14} />AI incident investigator for Prometheus and Grafana</div>
              <h1>Find the line of code behind <span className="grad-text">every incident.</span></h1>
              <p className="l-lead">Linecause investigates alerts and failing APIs like a senior SRE: it reads your metrics, logs, traces, code and runbooks, then shows the exact commit that caused it and how to fix it.</p>
              <div className="row-wrap l-hero-cta">
                <LinkButton href={href(signedIn ? routes.app : routes.signup)} variant="primary" size="lg" iconRight="arrowRight">{signedIn ? 'Open your workspace' : 'Get started free'}</LinkButton>
                {signedIn
                  ? <a className="btn btn-lg" href="#demo" onClick={go('#demo')}><Icon name="play" />Take the tour</a>
                  : <button className="btn btn-lg" onClick={liveDemo} disabled={demoBusy}><Icon name="play" />{demoBusy ? 'Opening demo…' : 'Try the live demo'}</button>}
              </div>
              <ul className="l-checks">
                <li><Icon name="check" size={15} />Read-only by design</li>
                <li><Icon name="check" size={15} />Bring your own AI, or run offline</li>
                <li><Icon name="check" size={15} />Java, Node.js, Python, Go and more</li>
                <li><Icon name="check" size={15} />Deploys on free tiers</li>
              </ul>
            </div>
            <div className="l-hero-visual">
              <div className="l-preview-tilt"><ProductPreview /></div>
              <p className="l-caption">Example investigation with sample data</p>
            </div>
          </div>
        </section>


        <section id="demo" className="l-section l-demo">
          <div className="l-container">
            <div className="l-section-head">
              <span className="l-kicker">Interactive tour</span>
              <h2>Click through a real incident, from first error to approved fix</h2>
              <p>Six screens, one minute. Click the pulsing dot on each screen to follow what Linecause does.</p>
            </div>
            <Tour signedIn={signedIn} onLiveDemo={liveDemo} />
            <div className="l-tour-more">
              {!signedIn && <button className="btn btn-primary" onClick={liveDemo} disabled={demoBusy}><Icon name="arrowRight" size={15} />{demoBusy ? 'Opening demo…' : 'Open the live demo app'}</button>}
              <span>No signup needed. Prefer a narrated video?</span>
              <button className="btn btn-ghost btn-sm" onClick={() => setShowVideo((v) => !v)} aria-expanded={showVideo}><Icon name="play" size={13} />{showVideo ? 'Hide video' : 'Watch the 90-second video'}</button>
            </div>
            {showVideo && <div className="l-tour-video"><DemoVideo /></div>}
          </div>
        </section>

        <section className="l-strip" aria-label="Works with">
          <div className="l-container">
            <p>Works with the tools you already run</p>
            <div className="l-marquee">
              <ul>{INTEGRATIONS.map((i) => <li key={i}>{i}</li>)}</ul>
              <ul aria-hidden="true">{INTEGRATIONS.map((i) => <li key={i}>{i}</li>)}</ul>
            </div>
          </div>
        </section>

        <section id="how" className="l-section">
          <div className="l-container">
            <div className="l-section-head">
              <span className="l-kicker">How it works</span>
              <h2>From alert to root cause, without the tab-hopping</h2>
              <p>Dashboards show symptoms. Linecause follows the evidence from the symptom to the change that caused it.</p>
            </div>
            <p className="l-swipe-note" aria-hidden="true">Swipe to see more<Icon name="arrowRight" size={13} /></p>
            <ol className="l-steps">
              {STEPS.map((s, i) => (
                <li key={s.title} className={`l-step ${flipped === i ? 'flipped' : ''}`}>
                  <div className="l-flip" role="button" tabIndex={0} aria-pressed={flipped === i}
                       aria-label={`${s.title}. Show what Linecause does at this step`}
                       onClick={() => setFlipped(flipped === i ? null : i)}
                       onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); setFlipped(flipped === i ? null : i); } }}>
                    <div className="l-face l-front">
                      <div className="l-step-num">{i + 1}</div>
                      <div className="l-step-icon"><Icon name={s.icon} /></div>
                      <h3>{s.title}</h3>
                      <p>{s.body}</p>
                      <span className="l-flip-hint"><Icon name="refresh" size={13} />See it run</span>
                    </div>
                    <div className="l-face l-back" aria-hidden={flipped !== i}>
                      <div className="l-back-head"><span className="l-back-dot" />{s.back}<span className="l-step-num">{i + 1}</span></div>
                      <div className="l-term">
                        {s.lines.map(([tone, text], j) => <div key={j} className={`l-term-line ${tone}`} style={{ '--j': j } as React.CSSProperties}>{text.split('|').map((t, k) => <span key={k}>{t}</span>)}</div>)}
                      </div>
                    </div>
                  </div>
                </li>
              ))}
            </ol>
          </div>
        </section>

        <section id="features" className="l-section l-alt">
          <div className="l-container">
            <div className="l-section-head">
              <span className="l-kicker">Features</span>
              <h2>Everything an on-call engineer does in the first 20 minutes</h2>
            </div>
            <p className="l-swipe-note" aria-hidden="true">Swipe to see more<Icon name="arrowRight" size={13} /></p>
            <div className="l-features">
              {FEATURES.map((f) => (
                <article key={f.title} className="l-feature">
                  <div className="l-feature-icon"><Icon name={f.icon} /></div>
                  <h3>{f.title}</h3>
                  <p>{f.body}</p>
                </article>
              ))}
            </div>
          </div>
        </section>

        <section id="developers" className="l-section">
          <div className="l-container l-dev">
            <div className="l-section-head left">
              <span className="l-kicker">Developers</span>
              <h2>Any language, with a key for each job</h2>
              <p>Report errors from Java, Node.js, Python or any language that can send an HTTP request, start investigations from CI, embed the chat in internal tools, or let Grafana alerts trigger it.</p>
              <ul className="l-dev-list">
                <li><Icon name="key" size={16} /><span><b>Ingest keys</b> can only send errors and alerts.</span></li>
                <li><Icon name="globe" size={16} /><span><b>Widget keys</b> only work on the sites you allow.</span></li>
                <li><Icon name="code" size={16} /><span><b>Admin keys</b> unlock the full REST API for your scripts.</span></li>
              </ul>
            </div>
            <div className="l-dev-code">
              <DevCode snippets={SNIPPETS} />
            </div>
          </div>
        </section>

        <Pricing signedIn={signedIn} />

        <section id="security" className="l-section l-alt">
          <div className="l-container">
            <div className="l-section-head">
              <span className="l-kicker">Security</span>
              <h2>Built for production data from day one</h2>
              <p>Linecause reads sensitive telemetry and source code, so it’s built to fail closed.</p>
            </div>
            <p className="l-swipe-note" aria-hidden="true">Swipe to see more<Icon name="arrowRight" size={13} /></p>
            <div className="l-security">
              {SECURITY.map((s) => (
                <div key={s.title} className="l-sec-item">
                  <Icon name={s.icon} />
                  <div><h3>{s.title}</h3><p>{s.body}</p></div>
                </div>
              ))}
            </div>
          </div>
        </section>

        <Faq items={FAQ} />

        <section id="contact" className="l-section l-contact-section">
          <div className="l-container l-contact">
            <div className="l-section-head left">
              <span className="l-kicker">Contact</span>
              <h2>Talk to the team behind Linecause</h2>
              <p>Questions, feedback, partnership or enterprise setup: write in and you will hear back directly from the person who builds it.</p>
            </div>
            <div className="l-contact-card">
              <div className="l-contact-person">
                <div className="l-contact-avatar" aria-hidden="true">SM</div>
                <div>
                  <h3>Shreyas Mante</h3>
                  <p>Founder &amp; Lead Developer</p>
                </div>
              </div>
              <ul className="l-contact-roles">
                <li><Icon name="sparkles" size={15} />Product, architecture and roadmap</li>
                <li><Icon name="fileCode" size={15} />Engineering, integrations and security</li>
                <li><Icon name="users" size={15} />Support, onboarding and partnerships</li>
              </ul>
              <a className="btn btn-primary btn-lg l-contact-mail" href="mailto:shreyas.mante@gmail.com?subject=Linecause">
                <Icon name="mail" />shreyas.mante@gmail.com
              </a>
            </div>
          </div>
        </section>

        <section className="l-cta">
          <div className="l-container l-cta-inner">
            <h2>Spend the next incident fixing, not searching.</h2>
            <p>Connect Prometheus and your repo in a few minutes. No credit card, no agents to install.</p>
            <div className="row-wrap" style={{ justifyContent: 'center' }}>
              <LinkButton href={href(signedIn ? routes.app : routes.signup)} variant="primary" size="lg" iconRight="arrowRight">{signedIn ? 'Open your workspace' : 'Get started free'}</LinkButton>
              {!signedIn && <LinkButton href={href(routes.login)} size="lg">Sign in</LinkButton>}
            </div>
          </div>
        </section>
      </main>

      <footer className="l-footer">
        <div className="l-container l-footer-inner">
          <div className="stack-sm">
            <a className="brand" href={href(routes.home)}><span className="brand-mark"><Icon name="logo" size={18} /></span>Linecause</a>
            <p className="muted small">AI incident investigation for teams running Prometheus and Grafana.</p>
          </div>
          <nav className="l-footer-links" aria-label="Footer">
            <div><h4>Product</h4><a href="#features" onClick={go('#features')}>Features</a><a href="#how" onClick={go('#how')}>How it works</a><a href="#security" onClick={go('#security')}>Security</a></div>
            <div><h4>Developers</h4><a href="#developers" onClick={go('#developers')}>Integrations</a><a href="#faq" onClick={go('#faq')}>FAQ</a></div>
            <div><h4>Company</h4><a href="#contact" onClick={go('#contact')}>Contact</a><a href="mailto:shreyas.mante@gmail.com?subject=Linecause">Email us</a></div>
            <div><h4>Legal</h4><a href="/privacy.html">Privacy Policy</a><a href="/terms.html">Terms of Service</a></div>
            <div><h4>Account</h4><a href={href(routes.login)}>Sign in</a><a href={href(routes.signup)}>Create account</a></div>
          </nav>
        </div>
        <div className="l-container l-footer-bottom muted small">
          <span>© {new Date().getFullYear()} Linecause · Built by Shreyas Mante</span>
          <span>Grafana, Prometheus, Loki and Tempo are trademarks of their respective owners. Linecause is not affiliated with Grafana Labs.</span>
        </div>
      </footer>
    </div>
  );
}
