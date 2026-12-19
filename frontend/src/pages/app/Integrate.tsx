import { useState } from 'react';
import { Icon, type IconName } from '../../components/Icon';
import { Alert, Card, CardHeader, CodeBlock, LinkButton, PageHeader } from '../../components/ui';
import { useDocumentTitle } from '../../lib/hooks';
import { href, routes } from '../../lib/router';

type Id = 'node' | 'python' | 'sdk' | 'api' | 'widget' | 'grafana';

export default function Integrate() {
  useDocumentTitle('Integrate');
  const origin = window.location.origin;
  const [tab, setTab] = useState<Id>('node');

  const guides: Record<Id, { icon: IconName; title: string; key: string; desc: string; steps: { title: string; body?: string; code?: string }[] }> = {
    node: {
      icon: 'terminal', title: 'Node.js', key: 'ingest',
      desc: 'One file, no dependencies, Node 18+. Reports errors from Express, Fastify, Koa, Next.js, Lambda and plain scripts, with TypeScript types. Reporting is asynchronous and never blocks or breaks your app.',
      steps: [
        { title: 'Add the file to your project', body: 'It is a single readable file. Copy it next to your code.', code: `curl -O ${origin}/sdk/linecause.js\ncurl -O ${origin}/sdk/linecause.d.ts   # optional, for TypeScript` },
        { title: 'Start it when your app starts', body: 'Keep the key in an environment variable. Never commit it. The deployed commit is detected from GIT_COMMIT, RENDER_GIT_COMMIT, VERCEL_GIT_COMMIT_SHA, GITHUB_SHA and similar.', code: `# environment\nLINECAUSE_ENDPOINT=${origin}\nLINECAUSE_INGEST_KEY=<your ingest key>\n\n// first lines of your app\nconst linecause = require('./linecause');\nlinecause.init({ service: 'payment-service' });` },
        { title: 'Report errors from your framework', code: `app.use(linecause.expressErrorHandler());          // Express: after your routes\napp.addHook('onError', linecause.fastifyHook());   // Fastify\napp.use(linecause.koaMiddleware());                // Koa: before your routes\nexports.handler = linecause.wrap(handler);         // AWS Lambda, cron jobs, queue workers\nexport const onRequestError = linecause.nextOnRequestError;   // Next.js instrumentation.js\n\n// or anywhere you catch an error\nlinecause.captureException(err, { method: 'POST', path: '/api/pay' });` },
        { title: 'TypeScript or bundled code', body: 'Run Node with --enable-source-maps so stack traces point at your .ts files with exact line numbers. Without it Linecause still maps dist/foo.js to src/foo.ts, but the line can be approximate.' },
      ],
    },
    python: {
      icon: 'terminal', title: 'Python', key: 'ingest',
      desc: 'One file, no dependencies, Python 3.8+. Reports errors from FastAPI, Flask, Django, any WSGI/ASGI app, Celery jobs and scripts. Reporting runs on a background thread and never blocks or breaks your app.',
      steps: [
        { title: 'Add the file to your project', body: 'It is a single readable file. Copy it next to your code.', code: `curl -O ${origin}/sdk/linecause.py` },
        { title: 'Start it when your app starts', body: 'Keep the key in an environment variable. Never commit it. The deployed commit is detected from GIT_COMMIT, RENDER_GIT_COMMIT, GITHUB_SHA, HEROKU_SLUG_COMMIT and similar. Uncaught exceptions are reported automatically.', code: `# environment\nLINECAUSE_ENDPOINT=${origin}\nLINECAUSE_INGEST_KEY=<your ingest key>\n\n# first lines of your app\nimport linecause\nlinecause.init(service="payment-service")` },
        { title: 'Report errors from your framework', code: `app.add_middleware(linecause.ASGIMiddleware)            # FastAPI, Starlette\nlinecause.init_flask(app)                               # Flask\nMIDDLEWARE += ["linecause.DjangoMiddleware"]            # Django\napp.wsgi_app = linecause.WSGIMiddleware(app.wsgi_app)   # any WSGI app\n\n@linecause.capture                                      # jobs, Celery tasks, scripts\ndef nightly_job(): ...\n\n# or anywhere you catch an error\nlinecause.capture_exception(exc, method="POST", path="/api/pay")` },
      ],
    },
    sdk: {
      icon: 'code', title: 'Java (Spring Boot)', key: 'ingest',
      desc: 'Reports unhandled exceptions with stack frames and the deployed commit, so investigations can point at the exact line. Reporting is asynchronous and never blocks or breaks your app.',
      steps: [
        { title: 'Add the dependency', body: 'Published on JitPack. Gradle: implementation \'com.github.shreyas-mante:pulseagent-java-sdk:v0.1.1\' with maven { url \'https://jitpack.io\' }. Full guide: github.com/shreyas-mante/pulseagent-java-sdk', code: `<!-- pom.xml -->\n<repositories>\n  <repository>\n    <id>jitpack.io</id>\n    <url>https://jitpack.io</url>\n  </repository>\n</repositories>\n\n<dependency>\n  <groupId>com.github.shreyas-mante</groupId>\n  <artifactId>pulseagent-java-sdk</artifactId>\n  <version>v0.1.1</version>\n</dependency>` },
        { title: 'Configure it', body: 'Keep the key in an environment variable. Never commit it.', code: `# application.yml\npulseagent:\n  enabled: true\n  endpoint: ${origin}\n  ingest-key: \${PULSEAGENT_INGEST_KEY}\n  service: payment-service\n  environment: production\n  commit-sha: \${GIT_COMMIT}   # lets Linecause find the exact line, author and commit` },
        { title: 'Deploy and check', body: 'Exceptions appear on the Errors page within seconds.' },
      ],
    },
    api: {
      icon: 'globe', title: 'Any language (REST)', key: 'ingest',
      desc: 'Go, Ruby, PHP, .NET, Rust, Elixir or anything else: send the same JSON over HTTPS from your error handler. Linecause finds the file in your repository from the path, wherever your app is deployed (/app/..., a container, Windows).',
      steps: [
        { title: 'Send an error', body: 'frames go innermost first. fileName is the file path (relative to your repository root is best). className is optional outside the JVM. The commit lets Linecause show the code that was actually running.', code: `curl -X POST ${origin}/api/v1/errors \\\n  -H "X-API-Key: $LINECAUSE_INGEST_KEY" -H "Content-Type: application/json" \\\n  -d '{"service":"checkout","language":"go","environment":"production","commitSha":"489bb41",\n       "exceptionClass":"*errors.errorString","message":"payment gateway timeout",\n       "httpMethod":"POST","path":"/api/pay",\n       "frames":[{"methodName":"(*Service).Charge","fileName":"internal/pay/service.go","lineNumber":55},\n                 {"methodName":"main.handler","fileName":"cmd/server/main.go","lineNumber":31}]}'\n\n# 202 → {"errorId":"err_…","count":1,"investigationId":"inv_…"}` },
        { title: 'Example: Ruby', body: 'Call it from a rescue block or your framework\'s error hook. It never raises, so reporting cannot break your app.', code: `require "net/http"\nrequire "json"\n\ndef report_to_linecause(error, http_method: nil, path: nil)\n  frames = (error.backtrace_locations || []).first(60).map do |l|\n    { methodName: l.label.to_s, fileName: l.path.sub("#{Dir.pwd}/", ""), lineNumber: l.lineno }\n  end\n  body = { service: "shop-api", language: "ruby", exceptionClass: error.class.name, message: error.message[0, 2000],\n           httpMethod: http_method, path: path&.split("?")&.first, frames: frames }.compact\n  Net::HTTP.post(URI("#{ENV['LINECAUSE_ENDPOINT']}/api/v1/errors"), body.to_json,\n                 "Content-Type" => "application/json", "X-API-Key" => ENV["LINECAUSE_INGEST_KEY"])\nrescue StandardError\n  nil\nend` },
        { title: 'Start an investigation yourself', body: 'From CI, chatops bots or your own tools. Use an admin key, then poll for the report.', code: `curl -X POST ${origin}/api/v1/investigations \\\n  -H "X-API-Key: $LINECAUSE_ADMIN_KEY" -H "Content-Type: application/json" \\\n  -d '{"question":"Why did p95 latency rise?","service":"payment-service","lookbackMinutes":30}'\n\n# 202 → {"id":"inv_…","status":"QUEUED","statusUrl":"/api/v1/investigations/inv_…"}\ncurl ${origin}/api/v1/investigations/inv_… -H "X-API-Key: $LINECAUSE_ADMIN_KEY"` },
      ],
    },
    widget: {
      icon: 'globe', title: 'Chat widget', key: 'widget',
      desc: 'Adds an “Ask about your system” button to internal tools. Widget keys only work from the sites you allow, and can only ask questions and read short answers.',
      steps: [
        { title: 'Create a widget key', body: 'In Settings → API keys, choose the widget scope and list the exact origins, e.g. https://admin.acme.com.' },
        { title: 'Add the script tag', code: `<script src="${origin}/widget.js"\n        data-key="pa_widget_…"\n        data-service="payment-service"\n        data-title="Ask about payments"\n        async></script>` },
      ],
    },
    grafana: {
      icon: 'bell', title: 'Grafana alerts', key: 'ingest',
      desc: 'Every firing alert starts an investigation automatically. Repeats of the same alert within 10 minutes are ignored.',
      steps: [
        { title: 'Create a contact point', body: 'In Grafana: Alerting → Contact points → Add contact point → Webhook.' },
        { title: 'Fill in the webhook', code: `URL:                   ${origin}/api/v1/webhooks/grafana\nHTTP method:           POST\nAuthorization header:  Bearer <your ingest key>` },
        { title: 'Route alerts to it', body: 'Add the contact point to a notification policy. Include a "service" label on alerts so investigations focus on the right service.' },
      ],
    },
  };

  const g = guides[tab];
  return (
    <div className="page fade-in">
      <PageHeader title="Integrate" description="Connect your apps to Linecause. Each integration uses its own least-privilege key."
                  actions={<LinkButton href={href(routes.settings)} icon="key">Manage API keys</LinkButton>} />
      <div className="integration-grid">
        {(Object.keys(guides) as Id[]).map((id) => (
          <button key={id} className={`card card-pad`} style={{ textAlign: 'left', cursor: 'pointer', borderColor: tab === id ? 'var(--accent)' : undefined, boxShadow: tab === id ? 'var(--ring)' : undefined }}
                  aria-pressed={tab === id} onClick={() => setTab(id)}>
            <div className="integration-head"><span className="integration-icon"><Icon name={guides[id].icon} /></span><div><div className="strong">{guides[id].title}</div><div className="muted small">{guides[id].key} key</div></div></div>
          </button>
        ))}
      </div>
      <Card>
        <CardHeader title={g.title} icon={g.icon} subtitle={g.desc} />
        <div className="card-body">
          <ol className="stack" style={{ listStyle: 'none', padding: 0, margin: 0 }}>
            {g.steps.map((s, i) => (
              <li key={i} className="row" style={{ alignItems: 'flex-start', gap: 14 }}>
                <span className="avatar" style={{ background: 'var(--accent-bg)', color: 'var(--accent-text)' }}>{i + 1}</span>
                <div className="stack-sm" style={{ flex: 1, minWidth: 0 }}>
                  <h4 style={{ fontSize: 14, paddingTop: 5 }}>{s.title}</h4>
                  {s.body && <p className="text-2">{s.body}</p>}
                  {s.code && <CodeBlock code={s.code} />}
                </div>
              </li>
            ))}
          </ol>
        </div>
      </Card>
      <Alert tone="info">Metrics come from the Prometheus you already have, in Spring, OpenTelemetry, Node, Python and Go naming. Use an <b>ingest</b> key for apps and Grafana. It can only send errors and alerts, so a leaked key can’t read your data. Keep <b>admin</b> keys for your own scripts.</Alert>
    </div>
  );
}
