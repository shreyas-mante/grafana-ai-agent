'use strict';
/**
 * Linecause error reporting for Node.js 18+. One file, no dependencies.
 *
 *   const linecause = require('./linecause');
 *   linecause.init({ service: 'payment-service' });   // reads LINECAUSE_ENDPOINT and LINECAUSE_INGEST_KEY
 *
 *   linecause.captureException(err, { method: 'POST', path: '/api/pay' });   // anywhere you catch an error
 *
 * Frameworks:
 *   app.use(linecause.expressErrorHandler());          // Express: after your routes
 *   app.addHook('onError', linecause.fastifyHook());   // Fastify
 *   app.use(linecause.koaMiddleware());                // Koa: before your routes
 *   exports.handler = linecause.wrap(handler);         // AWS Lambda, cron jobs, queue workers
 *   export const onRequestError = linecause.nextOnRequestError;   // Next.js instrumentation.js
 *
 * Reporting never blocks or throws into your application: reports are sent in the background,
 * rate limited, de-duplicated and dropped under pressure. For exact line numbers in TypeScript or
 * bundled code run Node with --enable-source-maps.
 */

const VERSION = '0.1.0';
const MAX_PER_SECOND = 20;
const MAX_IN_FLIGHT = 50;
const MAX_FRAMES = 60;
const COMMIT_VARS = ['LINECAUSE_COMMIT_SHA', 'GIT_COMMIT', 'GIT_COMMIT_SHA', 'SOURCE_VERSION', 'RENDER_GIT_COMMIT',
  'VERCEL_GIT_COMMIT_SHA', 'HEROKU_SLUG_COMMIT', 'GITHUB_SHA', 'CI_COMMIT_SHA', 'COMMIT_SHA'];

let cfg = null;
const recent = new Map();
const inFlight = new Set();
let windowSecond = 0;
let windowCount = 0;

function init(options = {}) {
  const env = process.env;
  const endpoint = String(options.endpoint || env.LINECAUSE_ENDPOINT || '').trim().replace(/\/+$/, '');
  const ingestKey = options.ingestKey || env.LINECAUSE_INGEST_KEY || '';
  let service = options.service || env.LINECAUSE_SERVICE || '';
  if (!endpoint) throw new Error('Linecause: set endpoint or LINECAUSE_ENDPOINT, e.g. https://your-linecause-host');
  if (!ingestKey) throw new Error('Linecause: set ingestKey or LINECAUSE_INGEST_KEY (create an ingest key in Linecause under Settings > API keys)');
  if (!/^https:\/\//.test(endpoint) && !/^http:\/\/(localhost|127\.0\.0\.1|\[::1\])(:\d+)?$/.test(endpoint)) {
    throw new Error('Linecause: the endpoint must use https (http is allowed only for localhost)');
  }
  service = String(service).replace(/[^A-Za-z0-9._-]/g, '-').replace(/^-+|-+$/g, '').slice(0, 100);
  if (!service) throw new Error('Linecause: set service or LINECAUSE_SERVICE, e.g. payment-service');
  const sha = String(options.commitSha || COMMIT_VARS.map((v) => env[v]).find(Boolean) || '');
  cfg = {
    url: endpoint + '/api/v1/errors',
    key: ingestKey,
    service,
    environment: String(options.environment || env.LINECAUSE_ENVIRONMENT || env.NODE_ENV || '').replace(/[^A-Za-z0-9._-]/g, '-').slice(0, 50),
    sha: /^[0-9a-fA-F]{7,40}$/.test(sha) ? sha.toLowerCase() : '',
    root: toPosix(options.appRoot || process.cwd()).replace(/\/+$/, ''),
  };
  if (options.captureUncaught !== false && !init.hooked) {
    init.hooked = true;
    // "Monitor" observes crashes without changing Node's default behaviour (the process still exits).
    process.on('uncaughtExceptionMonitor', (err) => captureException(err));
  }
  if (options.captureRejections && !init.rejectionHooked) {
    init.rejectionHooked = true;
    process.on('unhandledRejection', (reason) => {
      captureException(reason);
      // Keep Node's default (crash) when nobody else handles rejections.
      if (process.listenerCount('unhandledRejection') <= 1) throw reason;
    });
  }
}

function captureException(err, context = {}) {
  try {
    if (!cfg) return;
    const e = err instanceof Error ? err : new Error(String(err));
    if (!allow(e)) return;
    if (inFlight.size >= MAX_IN_FLIGHT) return;
    const p = fetch(cfg.url, {
      method: 'POST',
      headers: { 'content-type': 'application/json', 'x-api-key': cfg.key, 'user-agent': 'linecause-node/' + VERSION },
      body: JSON.stringify(build(e, context)),
      signal: AbortSignal.timeout(5000),
    }).then((r) => r.arrayBuffer()).catch(() => {}).finally(() => inFlight.delete(p));
    inFlight.add(p);
  } catch (_) {
    // never affect the host application
  }
}

/** Resolves when queued reports were sent (or after timeoutMs). Use before a short-lived process exits. */
function flush(timeoutMs = 2000) {
  return Promise.race([Promise.allSettled([...inFlight]), new Promise((r) => setTimeout(r, timeoutMs).unref())]);
}

// ---------------------------------------------------------------- building the event

function toPosix(p) {
  return String(p).replace(/\\/g, '/');
}

function cleanFile(raw) {
  let f = toPosix(raw).replace(/^file:\/\/\/?/, '/').replace(/[?#].*$/, '');
  try { f = decodeURIComponent(f); } catch (_) { /* keep as is */ }
  if (cfg && cfg.root && f.startsWith(cfg.root + '/')) f = f.slice(cfg.root.length + 1);
  return f.replace(/[^\w ./\\@+~$:()[\]-]/g, '_').slice(0, 300);
}

function cleanFn(name) {
  return String(name || '').replace(/^async /, '').replace(/ \[as [^\]]+\]$/, '').replace(/^new /, '')
    .replace(/[^\w$<>.@*:+/()#,[\]& -]/g, '_').slice(0, 300);
}

function parseFrame(line) {
  let s = line.trim();
  if (!s.startsWith('at ')) return null;
  s = s.slice(3);
  let fn = '';
  let loc = s;
  if (s.endsWith(')')) {
    const i = s.lastIndexOf(' (');
    if (i > 0) { fn = s.slice(0, i); loc = s.slice(i + 2, -1); }
  }
  const m = /^(.*):(\d+):(\d+)$/.exec(loc);
  if (!m) return null;
  return { methodName: cleanFn(fn), fileName: cleanFile(m[1]), lineNumber: Number(m[2]) };
}

function typeName(e) {
  const n = e && e.name && e.name !== 'Error' ? e.name : (e && e.constructor && e.constructor.name) || 'Error';
  return String(n).replace(/[^\w.$:*<>/@+-]/g, '_').slice(0, 300) || 'Error';
}

function build(e, context) {
  const frames = [];
  for (const line of String(e.stack || '').split('\n')) {
    const f = parseFrame(line);
    if (f) frames.push(f);
    if (frames.length >= MAX_FRAMES) break;
  }
  const causes = [];
  for (let c = e.cause, n = 0; c && n < 5; c = c.cause, n++) {
    causes.push({ exceptionClass: typeName(c), message: String(c.message !== undefined ? c.message : c).slice(0, 1000) });
  }
  const body = { service: cfg.service, language: 'node', exceptionClass: typeName(e), message: String(e.message || '').slice(0, 2000), frames, causes };
  if (cfg.environment) body.environment = cfg.environment;
  if (cfg.sha) body.commitSha = cfg.sha;
  if (context.method && /^[A-Z]{1,10}$/.test(context.method)) body.httpMethod = context.method;
  if (context.path) body.path = String(context.path).split('?')[0].slice(0, 300);
  return body;
}

function allow(e) {
  const top = String(e.stack || '').split('\n').find((l) => l.trim().startsWith('at ')) || '';
  const key = typeName(e) + '@' + top.trim();
  const sec = Math.floor(Date.now() / 1000);
  if (recent.get(key) === sec) return false;
  recent.set(key, sec);
  if (recent.size > 1000) recent.clear();
  if (windowSecond !== sec) { windowSecond = sec; windowCount = 0; }
  return ++windowCount <= MAX_PER_SECOND;
}

// ---------------------------------------------------------------- frameworks

function routePath(req) {
  return req.route && req.route.path ? String((req.baseUrl || '') + req.route.path) : req.path || req.url;
}

function expressErrorHandler() {
  return function linecauseErrorHandler(err, req, res, next) {
    captureException(err, { method: req.method, path: routePath(req) });
    next(err);
  };
}

function fastifyHook() {
  return function linecauseFastifyHook(request, reply, error, done) {
    const route = (request.routeOptions && request.routeOptions.url) || request.routerPath || request.url;
    captureException(error, { method: request.method, path: route });
    done();
  };
}

function koaMiddleware() {
  return async function linecauseKoa(ctx, next) {
    try {
      await next();
    } catch (e) {
      captureException(e, { method: ctx.method, path: ctx._matchedRoute || ctx.path });
      throw e;
    }
  };
}

function wrap(fn) {
  return async function linecauseWrapped(...args) {
    try {
      return await fn.apply(this, args);
    } catch (e) {
      captureException(e);
      await flush(1500);
      throw e;
    }
  };
}

function nextOnRequestError(err, request) {
  captureException(err, { method: request && request.method, path: request && request.path });
}

exports.init = init;
exports.captureException = captureException;
exports.flush = flush;
exports.expressErrorHandler = expressErrorHandler;
exports.fastifyHook = fastifyHook;
exports.koaMiddleware = koaMiddleware;
exports.wrap = wrap;
exports.nextOnRequestError = nextOnRequestError;
exports._parseFrame = parseFrame;   // exported for tests
exports._reset = () => { recent.clear(); windowSecond = 0; windowCount = 0; };
exports.version = VERSION;
