'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const path = require('node:path');
const linecause = require('./linecause');

let server, url;
const events = [];
const keys = [];

test.before(async () => {
  server = http.createServer((req, res) => {
    let body = '';
    req.on('data', (c) => (body += c));
    req.on('end', () => { events.push(JSON.parse(body)); keys.push(req.headers['x-api-key']); res.writeHead(202); res.end('{}'); });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  url = 'http://127.0.0.1:' + server.address().port;
});
test.after(() => server.close());
test.beforeEach(() => {
  events.length = 0; keys.length = 0;
  linecause._reset();
  linecause.init({ endpoint: url, ingestKey: 'pa_ingest_test', service: 'web app', environment: 'production',
    commitSha: '489BB416076EDAE4C3FF3BFE3CADB76BBF5FC2DC', appRoot: __dirname, captureUncaught: false });
});

function level2() { throw new TypeError('Cannot read properties of undefined'); }
function level1() { try { level2(); } catch (e) { throw new Error('checkout failed', { cause: e }); } }
const capture = async (fn) => { try { fn(); } catch (e) { return e; } };

test('sends an event in the Linecause format', async () => {
  const err = await capture(level1);
  linecause.captureException(err, { method: 'POST', path: '/api/checkout?card=4111' });
  await linecause.flush(3000);
  assert.equal(events.length, 1);
  const ev = events[0];
  assert.equal(ev.service, 'web-app');
  assert.equal(ev.language, 'node');
  assert.equal(ev.exceptionClass, 'Error');
  assert.equal(ev.httpMethod, 'POST');
  assert.equal(ev.path, '/api/checkout');                       // query strings never leave the app
  assert.equal(ev.commitSha, '489bb416076edae4c3ff3bfe3cadb76bbf5fc2dc');
  assert.deepEqual(ev.causes, [{ exceptionClass: 'TypeError', message: 'Cannot read properties of undefined' }]);
  assert.deepEqual(keys, ['pa_ingest_test']);
});

test('frames are innermost first with project-relative paths', async () => {
  linecause.captureException(await capture(level1));
  await linecause.flush(3000);
  const top = events[0].frames[0];
  assert.equal(top.methodName, 'level1');
  assert.equal(top.fileName, 'test.js');
  assert.ok(top.lineNumber > 0);
});

test('parses the stack frame shapes V8 produces', () => {
  const p = linecause._parseFrame;
  assert.deepEqual(p('    at Object.handler (/app/src/cart.ts:9:15)'), { methodName: 'Object.handler', fileName: '/app/src/cart.ts', lineNumber: 9 });
  assert.deepEqual(p('    at async Promise.all (/app/src/a.js:3:4)'), { methodName: 'Promise.all', fileName: '/app/src/a.js', lineNumber: 3 });
  assert.deepEqual(p('    at /app/src/index.ts:40:3'), { methodName: '', fileName: '/app/src/index.ts', lineNumber: 40 });
  assert.deepEqual(p('    at new Foo (file:///app/src/foo.mjs:3:9)'), { methodName: 'Foo', fileName: '/app/src/foo.mjs', lineNumber: 3 });
  assert.deepEqual(p('    at Layer.handle [as handle_request] (/app/node_modules/express/lib/router/layer.js:95:5)'),
    { methodName: 'Layer.handle', fileName: '/app/node_modules/express/lib/router/layer.js', lineNumber: 95 });
  assert.deepEqual(p('    at process.processTicksAndRejections (node:internal/process/task_queues:95:5)'),
    { methodName: 'process.processTicksAndRejections', fileName: 'node:internal/process/task_queues', lineNumber: 95 });
  assert.deepEqual(p('    at handler (C:\\proj\\src\\cart.ts:7:1)').fileName, 'C:/proj/src/cart.ts');
  assert.equal(p('    at Promise.all (index 0)'), null);
  assert.equal(p('TypeError: nope'), null);
});

test('duplicates in the same second are dropped and the rate is limited', async () => {
  const e = new Error('same');
  linecause.captureException(e); linecause.captureException(e); linecause.captureException(e);
  await linecause.flush(3000);
  assert.equal(events.length, 1);
  events.length = 0;
  for (let i = 0; i < 60; i++) { const x = new Error('x'); x.name = 'E' + i; linecause.captureException(x); }
  await linecause.flush(3000);
  assert.ok(events.length <= 20, 'sent ' + events.length);
});

test('unsafe or missing settings fail loudly at startup', () => {
  assert.throws(() => linecause.init({ endpoint: 'http://example.com', ingestKey: 'k', service: 's' }), /https/);
  assert.throws(() => linecause.init({ endpoint: 'https://x.example.com', ingestKey: '', service: 's' }), /ingest/i);
  assert.throws(() => linecause.init({ endpoint: 'https://x.example.com', ingestKey: 'k', service: '' }), /service/i);
});

test('express handler reports and passes the error on', async () => {
  let passed;
  const route = { path: '/orders/:id' };
  linecause.expressErrorHandler()(await capture(level1), { method: 'GET', route, baseUrl: '/api', path: '/orders/42' }, {}, (e) => { passed = e; });
  await linecause.flush(3000);
  assert.ok(passed instanceof Error);
  assert.equal(events[0].path, '/api/orders/:id');            // the route pattern, not the customer's id
  assert.equal(events[0].httpMethod, 'GET');
});

test('wrap reports and re-throws', async () => {
  const fn = linecause.wrap(async () => { level2(); });
  await assert.rejects(fn, TypeError);
  assert.equal(events.length, 1);
});

test('koa middleware and the Next.js hook report too', async () => {
  await assert.rejects(linecause.koaMiddleware()({ method: 'POST', path: '/pay' }, async () => { level2(); }), TypeError);
  linecause.nextOnRequestError(new RangeError('boom'), { method: 'GET', path: '/dashboard?tab=1' });
  await linecause.flush(3000);
  assert.deepEqual(events.map((e) => [e.exceptionClass, e.httpMethod, e.path]), [['TypeError', 'POST', '/pay'], ['RangeError', 'GET', '/dashboard']]);
});

test('reporting survives an unreachable server and non-Error values', async () => {
  linecause.init({ endpoint: 'http://127.0.0.1:9', ingestKey: 'k', service: 's', captureUncaught: false });
  linecause.captureException('a plain string');
  linecause.captureException(undefined);
  await linecause.flush(2000);
});
