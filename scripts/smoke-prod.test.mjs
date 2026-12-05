import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createHash } from 'node:crypto';
import { createServer } from 'node:http';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';

const script = fileURLToPath(new URL('./smoke-prod.mjs', import.meta.url));
const secret = 'fixture-refresh-secret';

async function run(args) {
  const child = spawn(process.execPath, [script, ...args], {
    stdio: ['ignore', 'pipe', 'pipe'], timeout: 12_000, killSignal: 'SIGKILL',
  });
  let stdout = '', stderr = '';
  child.stdout.on('data', chunk => { stdout += chunk; });
  child.stderr.on('data', chunk => { stderr += chunk; });
  const code = await new Promise((resolve, reject) => {
    child.on('error', reject);
    child.on('close', resolve);
  });
  return { code, stdout, stderr };
}

async function serve(t, overrides = {}) {
  const calls = [];
  const sockets = new Set();
  const server = createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    const raw = Buffer.concat(chunks).toString();
    calls.push({ path: req.url, method: req.method, cookie: req.headers.cookie, body: raw && JSON.parse(raw) });
    res.setHeader('Content-Type', 'application/json');
    const tokens = { accessToken: 'fixture-access', refreshToken: secret, user: { id: 'fixture-user' } };
    if (overrides[req.url]) return overrides[req.url](req, res, tokens);
    if (req.url === '/api/v1/health') return res.end(JSON.stringify({ ok: true, dbStatus: 'up' }));
    if (req.url.startsWith('/api/v1/review/summary')) {
      res.writeHead(401, { 'Content-Type': 'application/problem+json' });
      return res.end('{}');
    }
    if (req.url === '/api/v1/auth/register') {
      res.statusCode = 201;
      return res.end(JSON.stringify(tokens));
    }
    if (req.url === '/api/v1/auth/refresh') return res.end(JSON.stringify(tokens));
    if (req.url === '/api/v1/auth/logout') { res.statusCode = 204; return res.end(); }
    res.statusCode = 404;
    res.end('{}');
  });
  server.on('connection', socket => {
    sockets.add(socket);
    socket.once('close', () => sockets.delete(socket));
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => new Promise(resolve => { for (const socket of sockets) socket.destroy(); server.close(resolve); }));
  return { url: `http://127.0.0.1:${server.address().port}`, calls, server };
}

test('help explains all supported modes', async () => {
  const result = await run(['--help']);
  assert.equal(result.code, 0);
  for (const flag of ['--base-url', '--api-only', '--skip-static-headers', '--json']) assert.ok(result.stdout.includes(flag));
});

test('rejects unknown arguments and non-origin URLs before writing data', async () => {
  for (const args of [['--typo'], ['--base-url'], ['--base-url', 'ftp://example.com'], ['--base-url', 'https://example.com/path']]) {
    assert.notEqual((await run(args)).code, 0);
  }
});

test('health failures stop before registration and produce JSON diagnostics', async (t) => {
  const { url, calls } = await serve(t, {
    '/api/v1/health': (_req, res) => res.end(JSON.stringify({ ok: true, dbStatus: 'down' })),
  });
  const result = await run(['--base-url', `${url}/`, '--api-only', '--json']);
  assert.notEqual(result.code, 0);
  assert.ok(!calls.some(call => call.path.includes('/auth/')));
  assert.equal(JSON.parse(result.stdout.trim().split('\n').at(-1)).ok, false);
  assert.match(result.stderr, /dbStatus/);
});

test('default mode checks Nginx health, SPA, manifest and immutable font before any registration', async (t) => {
  const { url, calls } = await serve(t, {
    '/healthz': (_req, res) => { res.setHeader('Content-Type', 'text/plain'); res.end('ok\n'); },
    '/focus': (_req, res) => { res.setHeader('Content-Type', 'text/html'); res.end('<div id="root"></div>'); },
    '/manifest.webmanifest': (_req, res) => {
      res.setHeader('Cache-Control', 'no-cache');
      res.end(JSON.stringify({ icons: [{ sizes: '192x192' }, { sizes: '512x512' }] }));
    },
    '/fonts/11e1d80f42f9.woff2': (_req, res) => {
      res.setHeader('Content-Type', 'font/woff2');
      res.setHeader('Cache-Control', 'max-age=3600');
      res.end('wOF2');
    },
  });
  const result = await run(['--base-url', url]);
  assert.notEqual(result.code, 0);
  assert.deepEqual(calls.map(call => call.path), ['/healthz', '/focus', '/manifest.webmanifest', '/fonts/11e1d80f42f9.woff2']);
  assert.match(result.stderr, /immutable/i);
});

test('missing HttpOnly cookie still logs out the newly created session without leaking tokens', async (t) => {
  const { url, calls } = await serve(t);
  const result = await run(['--base-url', url, '--skip-static-headers', '--json']);
  assert.notEqual(result.code, 0);
  assert.ok(calls.some(call => call.path === '/api/v1/auth/logout' && call.body.refreshToken === secret));
  assert.ok(!calls.some(call => !call.path.startsWith('/api/')));
  assert.ok(!`${result.stdout}${result.stderr}`.includes(secret));
});

test('a mismatching server cookie never leaks its value in diagnostics', async (t) => {
  const unknownCookie = 'server-cookie-value-must-not-leak';
  const { url } = await serve(t, {
    '/api/v1/auth/register': (_req, res, tokens) => {
      res.writeHead(201, { 'Set-Cookie': `rc_refresh_token=${unknownCookie}; HttpOnly` });
      res.end(JSON.stringify(tokens));
    },
  });
  const result = await run(['--base-url', url, '--api-only', '--json']);
  assert.notEqual(result.code, 0);
  assert.ok(!`${result.stdout}${result.stderr}`.includes(unknownCookie));
});

for (const attributes of ['Path=/wrong; Max-Age=3600', 'Path=/api/v1/auth; Max-Age=0',
  'Path=/api/v1/auth; Expires=Thu, 01 Jan 1970 00:00:00 GMT',
  'Path=/api/v1/auth; Domain=other.example.com']) {
  test(`rejects a cookie a browser cannot send back: ${attributes}`, async (t) => {
    const { url, calls } = await serve(t, {
      '/api/v1/auth/register': (_req, res, tokens) => {
        res.writeHead(201, { 'Set-Cookie': `rc_refresh_token=${secret}; HttpOnly; ${attributes}` });
        res.end(JSON.stringify(tokens));
      },
    });
    const result = await run(['--base-url', url, '--api-only', '--json']);
    const report = JSON.parse(result.stdout.trim().split('\n').at(-1));
    assert.equal(report.checks.find(check => check.name.includes('Register')).status, 'fail');
    assert.ok(!calls.some(call => call.path === '/api/v1/auth/refresh'));
    assert.ok(calls.some(call => call.path === '/api/v1/auth/logout'));
  });
}

test('rejects a refresh token that did not rotate and cleans up the App session', async (t) => {
  const { url, calls } = await serve(t, {
    '/api/v1/auth/register': (_req, res, tokens) => {
      res.writeHead(201, { 'Set-Cookie': `rc_refresh_token=${secret}; HttpOnly; Path=/api/v1/auth` });
      res.end(JSON.stringify(tokens));
    },
  });
  const result = await run(['--base-url', url, '--api-only']);
  assert.notEqual(result.code, 0);
  const refresh = calls.find(call => call.path === '/api/v1/auth/refresh');
  assert.equal(refresh.cookie, undefined);
  assert.equal(refresh.body.refreshToken, secret);
  assert.ok(calls.some(call => call.path === '/api/v1/auth/logout'));
  assert.match(result.stderr, /rotat/i);
});

test('WS close timeout still logs out both sessions and exits', async t => {
  let generation = 0;
  const auth = status => (_req, res) => {
    const n = ++generation;
    res.writeHead(status, { 'Set-Cookie': `rc_refresh_token=refresh-${n}; HttpOnly; Path=/api/v1/auth; SameSite=Lax; Max-Age=3600` });
    res.end(JSON.stringify({ accessToken: `access-${n}`, refreshToken: `refresh-${n}`, user: { id: 'fixture-user' } }));
  };
  const { url, calls, server } = await serve(t, {
    '/api/v1/auth/register': auth(201),
    '/api/v1/auth/login': auth(200),
    '/api/v1/auth/refresh': auth(200),
    '/api/v1/auth/ws-ticket': (_req, res) => res.end(JSON.stringify({ ticket: `ticket-${++generation}` })),
    '/api/v1/biometrics/samples/batch': (_req, res) => { res.statusCode = 500; res.end('{}'); },
  });
  server.on('upgrade', (req, socket) => {
    socket.on('error', () => {});
    socket.on('end', () => socket.destroy());
    if (req.headers.origin === 'https://smoke-origin.invalid') {
      socket.end('HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n');
      return;
    }
    const accept = createHash('sha1').update(req.headers['sec-websocket-key'] + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
    socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`);
    socket.on('data', () => {}); // Deliberately ignore close frames and hold TCP open.
  });
  const result = await run(['--base-url', url, '--api-only', '--json']);
  assert.equal(result.code, 1); // A process killed by the 12s test guard has code null.
  const report = JSON.parse(result.stdout.trim().split('\n').at(-1));
  assert.ok(report.cleanupErrors.some(error => error.includes('WebSocket close timed out (3s)')));
  const logouts = calls.filter(call => call.path === '/api/v1/auth/logout');
  assert.equal(logouts.length, 2);
  assert.ok(logouts.some(call => call.body?.refreshToken));
  assert.ok(logouts.some(call => call.cookie?.startsWith('rc_refresh_token=')));
});
