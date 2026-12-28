#!/usr/bin/env node
import assert from 'node:assert/strict';
import { createHash, randomBytes } from 'node:crypto';
import http from 'node:http';
import https from 'node:https';
import { setTimeout as delay } from 'node:timers/promises';

const help = `Usage: node scripts/smoke-prod.mjs [options]
  --base-url <url>       HTTP(S) origin (SMOKE_BASE_URL or http://127.0.0.1:8088)
  --api-only             Skip Nginx static/PWA/cache checks
  --skip-static-headers  Skip the Nginx stage for a Vite dev proxy
  --json                Also print a JSON report as the final stdout line
  --help                Show this help
Requires Node.js 22+ with native fetch and WebSocket. Creates an isolated test
account and synthetic health_connect contract samples; never use as sensor data.
Deletes its schedule/planning/mood records and revokes both sessions on failure
as well as success. The account and biometric/energy history remain isolated
(the API has no delete-account or delete-biometric endpoint).`;

function options(args) {
  const out = { baseURL: process.env.SMOKE_BASE_URL || 'http://127.0.0.1:8088', json: false };
  for (let i = 0; i < args.length; i++) {
    switch (args[i]) {
      case '--base-url':
        assert.ok(args[i + 1] && !args[i + 1].startsWith('--'), '--base-url requires a URL');
        out.baseURL = args[++i];
        break;
      case '--api-only': out.apiOnly = true; break;
      case '--skip-static-headers': out.skipStatic = true; break;
      case '--json': out.json = true; break;
      default: throw new Error(`Unknown argument: ${args[i]} (use --help)`);
    }
  }
  const url = new URL(out.baseURL);
  assert.ok(['http:', 'https:'].includes(url.protocol) && !url.username && !url.password &&
    url.pathname === '/' && !url.search && !url.hash, '--base-url must be an HTTP(S) origin without credentials, path, query or fragment');
  out.baseURL = url.origin;
  return out;
}

// Node's native WebSocket uses the browser constructor and cannot set Origin.
// Check the actual upgrade/Origin allowlist with node:http(s), then use native
// WebSocket with a fresh one-use ticket for all realtime messages.
async function probeOrigin(baseURL, ticket, origin, expected) {
  const url = new URL(`/api/v1/ws?ticket=${encodeURIComponent(ticket)}`, baseURL);
  const key = randomBytes(16).toString('base64');
  await new Promise((resolve, reject) => {
    const req = (url.protocol === 'https:' ? https : http).request(url, {
      headers: { Origin: origin, Connection: 'Upgrade', Upgrade: 'websocket',
        'Sec-WebSocket-Version': '13', 'Sec-WebSocket-Key': key },
    });
    const timer = setTimeout(() => req.destroy(new Error('WebSocket Origin probe timed out (10s)')), 10_000);
    const done = (error) => { clearTimeout(timer); error ? reject(error) : resolve(); };
    req.once('upgrade', (res, socket) => {
      socket.destroy();
      try {
        assert.equal(res.statusCode, expected, 'WebSocket Origin upgrade status');
        assert.equal(res.headers['sec-websocket-accept'], createHash('sha1').update(`${key}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest('base64'), 'WebSocket accept key');
        done();
      } catch (error) { done(error); }
    });
    req.once('response', res => {
      res.resume();
      try { assert.equal(res.statusCode, expected, `WebSocket Origin ${origin} status (check CORS_ALLOWED_ORIGINS and proxy Upgrade headers)`); done(); }
      catch (error) { done(error); }
    });
    req.once('error', done);
    req.end();
  });
}

class Realtime {
  events = [];
  failure = null;
  closeTimedOut = false;
  constructor(url) {
    this.socket = new WebSocket(url);
    this.socket.addEventListener('message', ({ data }) => {
      try {
        const event = JSON.parse(data);
        assert.equal(event.version, 1, 'WS envelope version');
        assert.ok(event.eventId && event.payload, 'WS envelope eventId/payload');
        this.events.push(event);
      } catch (error) { this.failure = error; }
    });
    this.socket.addEventListener('error', () => { this.failure = new Error('WebSocket error: check ticket, proxy Upgrade headers and API logs'); });
    this.socket.addEventListener('close', ({ code }) => { this.failure ??= new Error(`WebSocket closed unexpectedly (code ${code})`); });
  }
  async open() {
    const deadline = Date.now() + 10_000;
    while (this.socket.readyState !== WebSocket.OPEN) {
      if (this.failure) throw this.failure;
      assert.ok(Date.now() < deadline, 'WebSocket handshake timed out (10s)');
      await delay(25);
    }
  }
  async wait(type, since, matches) {
    const deadline = Date.now() + 10_000;
    while (Date.now() < deadline) {
      if (this.failure) throw this.failure;
      const event = this.events.slice(since).find(event => event.type === type && matches(event.payload));
      if (event) return event.payload;
      await delay(25);
    }
    const observed = this.events.slice(since).map(event => `${event.type}:${event.payload.scope ?? ''}`).join(', ');
    throw new Error(`Timed out waiting for ${type} matching this user's mutation (10s); observed: ${observed || '(none)'}`);
  }
  async close() {
    if (this.socket.readyState === WebSocket.CLOSED) return;
    const closed = new Promise(resolve => this.socket.addEventListener('close', resolve, { once: true }));
    this.socket.close(1000, 'smoke complete');
    let timer;
    try { await Promise.race([closed, new Promise((_, reject) => { timer = setTimeout(() => {
      this.closeTimedOut = true;
      reject(new Error('WebSocket close timed out (3s)'));
    }, 3000); })]); }
    finally { clearTimeout(timer); }
  }
}

async function smoke(config) {
  const report = { ok: false, baseURL: config.baseURL, startedAt: new Date().toISOString(), checks: [], cleanupErrors: [] };
  const secrets = new Set();
  const redact = text => {
    for (const secret of secrets) if (secret) text = text.replaceAll(secret, '[redacted]');
    return text;
  };
  const app = {}, web = {};
  const records = new Set();
  let realtime;
  const interrupted = new AbortController();
  const onSignal = () => interrupted.abort(new Error('Smoke interrupted; cleaning up'));
  process.once('SIGINT', onSignal);
  process.once('SIGTERM', onSignal);

  async function check(name, action) {
    const start = Date.now();
    try {
      const detail = await action();
      report.checks.push({ name, status: 'pass', ms: Date.now() - start, ...(detail ? { detail } : {}) });
      console.log(`PASS ${name}${detail ? ` — ${detail}` : ''}`);
    } catch (error) {
      const message = redact(error.message);
      report.checks.push({ name, status: 'fail', ms: Date.now() - start, error: message });
      throw new Error(`${name}: ${message}`);
    }
  }
  async function request(route, { method = 'GET', body, session, cookie, status = 200, cleanup = false } = {}) {
    const headers = {};
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    if (session?.accessToken) headers.Authorization = `Bearer ${session.accessToken}`;
    if (cookie) headers.Cookie = cookie;
    let res;
    try {
      res = await fetch(`${config.baseURL}${route}`, { method, headers,
        body: body === undefined ? undefined : JSON.stringify(body), redirect: 'error',
        signal: cleanup ? AbortSignal.timeout(15_000) : AbortSignal.any([interrupted.signal, AbortSignal.timeout(15_000)]),
      });
    } catch (error) { throw new Error(`${method} ${route.split('?')[0]}: ${error.message} (${error.cause?.code ?? 'network/timeout/redirect'})`); }
    const text = await res.text();
    let data;
    if (res.headers.get('content-type')?.includes('json') && text) {
      try { data = JSON.parse(text); }
      catch { throw new Error(`${method} ${route.split('?')[0]} returned invalid JSON`); }
    }
    assert.equal(res.status, status, `${method} ${route.split('?')[0]}: expected ${status}, received ${res.status}; Content-Type=${res.headers.get('content-type')}; problem=${data?.code ?? data?.title ?? '(none)'}`);
    return { res, text, data };
  }
  function remember(session, result) {
    if (result.data?.accessToken) session.accessToken = result.data.accessToken;
    if (result.data?.refreshToken) session.refreshToken = result.data.refreshToken;
    for (const token of [session.accessToken, session.refreshToken]) if (token) secrets.add(token);
  }
  function cookie(result) {
    const cookies = result.res.headers.getSetCookie();
    const refresh = cookies.find(value => value.startsWith('rc_refresh_token='));
    assert.ok(refresh, 'Set-Cookie must contain rc_refresh_token=');
    assert.ok(/;\s*HttpOnly(?:;|$)/i.test(refresh), 'Refresh cookie must be HttpOnly');
    if (config.baseURL.startsWith('https:')) assert.ok(/;\s*Secure(?:;|$)/i.test(refresh), 'HTTPS refresh cookie must be Secure');
    assert.ok(refresh.split(';')[0] === `rc_refresh_token=${result.data.refreshToken}`, 'Cookie and JSON refresh token must agree');
    const attributes = new Map(refresh.split(';').slice(1).map(part => {
      const [key, ...value] = part.trim().split('=');
      return [key.toLowerCase(), value.join('=')];
    }));
    assert.ok(attributes.get('path') === '/api/v1/auth', 'Refresh cookie Path must be /api/v1/auth');
    if (attributes.has('max-age')) {
      const age = attributes.get('max-age');
      assert.ok(/^\d+$/.test(age) && Number(age) > 0, 'Refresh cookie Max-Age must be positive');
    } else if (attributes.has('expires')) {
      assert.ok(Date.parse(attributes.get('expires')) > Date.now(), 'Refresh cookie Expires must be in the future');
    }
    if (attributes.has('domain')) {
      const domain = attributes.get('domain').replace(/^\./, '').toLowerCase();
      const host = new URL(config.baseURL).hostname.toLowerCase();
      assert.ok(domain && (host === domain || host.endsWith(`.${domain}`)), 'Refresh cookie Domain must match the target host');
    }
    return refresh.split(';')[0];
  }
  function tokens(data) {
    assert.ok(typeof data?.accessToken === 'string' && data.accessToken.length > 0, 'Missing accessToken');
    assert.ok(typeof data?.refreshToken === 'string' && data.refreshToken.length > 0, 'Missing refreshToken');
  }
  async function logout(session, useCookie) {
    if (!session.refreshToken) return;
    await request('/api/v1/auth/logout', { method: 'POST', session, status: 204, cleanup: true,
      ...(useCookie ? { cookie: `rc_refresh_token=${session.refreshToken}` } : { body: { refreshToken: session.refreshToken } }) });
    delete session.refreshToken;
  }
  async function remove(route) {
    await request(route, { method: 'DELETE', session: app, status: 204, cleanup: true });
    records.delete(route);
  }
  const ticket = async () => {
    const { data } = await request('/api/v1/auth/ws-ticket', { method: 'POST', session: web });
    assert.ok(typeof data?.ticket === 'string' && data.ticket.length, 'Missing single-use WS ticket');
    secrets.add(data.ticket);
    return data.ticket;
  };

  try {
    if (!config.apiOnly && !config.skipStatic) {
      await check('1. Nginx /healthz + SPA fallback', async () => {
        assert.equal((await request('/healthz')).text.trim(), 'ok', '/healthz text');
        const page = await request('/focus');
        assert.match(page.text, /<div\s+id=["']root["'][^>]*>/, 'SPA fallback must contain #root');
      });
      await check('1. PWA manifest + immutable font', async () => {
        const manifest = await request('/manifest.webmanifest');
        assert.match(manifest.res.headers.get('cache-control') ?? '', /\bno-cache\b/i, 'Manifest cache must revalidate');
        const data = JSON.parse(manifest.text);
        for (const size of ['192x192', '512x512']) assert.ok(data.icons?.some(icon => icon.sizes?.split(/\s+/).includes(size)), `Manifest missing ${size} icon`);
        const font = await request('/fonts/11e1d80f42f9.woff2');
        assert.match(font.res.headers.get('cache-control') ?? '', /\bimmutable\b/i, 'WOFF2 cache must be immutable');
        // A SPA fallback with status 200 must not masquerade as a font.
        assert.ok(!font.res.headers.get('content-type')?.includes('text/html'), 'Font response is HTML');
      });
    } else report.checks.push({ name: '1. Nginx static/PWA/cache', status: 'skip', detail: config.apiOnly ? '--api-only' : '--skip-static-headers (Vite)' });

    await check('2. API + PostgreSQL health', async () => {
      const { data } = await request('/api/v1/health');
      assert.equal(data?.ok, true, 'health.ok');
      assert.equal(data.dbStatus, 'up', 'health.dbStatus');
    });
    await check('2. Unauthenticated review isolation', async () => {
      const { res } = await request('/api/v1/review/summary?from=2026-12-01&to=2026-12-05', { status: 401 });
      assert.match(res.headers.get('content-type') ?? '', /application\/problem\+json/i, '401 must be RFC 9457');
    });

    const id = `${Date.now()}-${randomBytes(4).toString('hex')}`;
    const verificationCode = process.env.SMOKE_REGISTRATION_CODE?.trim();
    if (verificationCode) secrets.add(verificationCode);
    const email = process.env.SMOKE_REGISTRATION_EMAIL?.trim() || `smoke-${id}@example.com`, password = `Smoke-${randomBytes(16).toString('hex')}!`;
    secrets.add(password);
    report.account = email;
    await check('3. Register isolated App account + HttpOnly cookie', async () => {
      const result = await request('/api/v1/auth/register', { method: 'POST', status: 201,
        body: { email, password, verificationCode, displayName: 'Production smoke test', timezone: 'Asia/Shanghai', deviceName: 'smoke-app' } });
      remember(app, result); // Retain the session for cleanup even if a later assertion fails.
      tokens(result.data);
      cookie(result);
      assert.ok(result.data.user?.id, 'Missing registered user ID');
      report.userId = result.data.user.id;
    });
    await check('3. App JSON-body refresh + token rotation', async () => {
      const previous = { ...app };
      // Access JWTs encode second-resolution expiry; cross a second boundary
      // so an otherwise identical refresh is required to produce a new JWT.
      // Client and API clocks may cross second boundaries at different times.
      await delay(1100);
      const result = await request('/api/v1/auth/refresh', { method: 'POST', body: { refreshToken: app.refreshToken } });
      remember(app, result);
      tokens(result.data);
      assert.notEqual(app.refreshToken, previous.refreshToken, 'Refresh token must rotate');
      assert.notEqual(app.accessToken, previous.accessToken, 'Access token must rotate');
      cookie(result);
    });
    await check('3. Independent Web login + empty-body Cookie refresh', async () => {
      const login = await request('/api/v1/auth/login', { method: 'POST', body: { email, password, deviceName: 'smoke-web' } });
      remember(web, login);
      tokens(login.data);
      const webCookie = cookie(login), previous = { ...web };
      assert.notEqual(web.refreshToken, app.refreshToken, 'Web login must create an independent session');
      await delay(1100);
      const refreshed = await request('/api/v1/auth/refresh', { method: 'POST', cookie: webCookie });
      remember(web, refreshed);
      tokens(refreshed.data);
      assert.notEqual(web.refreshToken, previous.refreshToken, 'Web refresh token must rotate');
      assert.notEqual(web.accessToken, previous.accessToken, 'Web access token must rotate');
      cookie(refreshed);
    });

    await check('4. WS Origin allowlist: allowed 101 / rejected 403', async () => {
      await probeOrigin(config.baseURL, await ticket(), config.baseURL, 101);
      // Origin rejection happens before consuming the ticket. Reuse it for
      // the allowed native connection so the rejected probe leaves no ticket.
      const reusable = await ticket();
      await probeOrigin(config.baseURL, reusable, 'https://smoke-origin.invalid', 403);
      const url = new URL('/api/v1/ws', config.baseURL);
      url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
      url.searchParams.set('ticket', reusable);
      realtime = new Realtime(url);
      await realtime.open();
    });

    const wearable = value => ['live_wearable', 'recent_wearable'].includes(value);
    await check('5. App wearable batch → energy.updated → Web energy query', async () => {
      const since = realtime.events.length;
      const recordedAt = new Date().toISOString();
      const samples = [['heart_rate', 72, 'bpm'], ['hrv_rmssd', 55, 'ms']].map(([metricType, numericValue, unit]) => ({
        sourceType: 'health_connect', metricType, numericValue, unit, recordedAt,
        externalId: `smoke:${id}:${metricType}:${recordedAt}`,
        metadata: { synthetic: true, purpose: 'deployment-smoke' },
      }));
      const { data } = await request('/api/v1/biometrics/samples/batch', { method: 'POST', session: app, body: { samples } });
      assert.equal(data?.acceptedCount, samples.length, 'All new biometric samples must be accepted');
      await realtime.wait('energy.updated', since, payload => payload.userId === report.userId && wearable(payload.dataFreshness));
      const energy = (await request('/api/v1/energy/today', { session: web })).data;
      assert.ok(wearable(energy?.dataFreshness), `Expected wearable freshness, got ${energy?.dataFreshness}`);
      report.dataFreshness = energy.dataFreshness;
      report.reviewDay = energy.localDay;
      return `${samples.length} synthetic contract samples, ${energy.dataFreshness}`;
    });
    await check('5. App schedule → schedule.updated → Web query → delete', async () => {
      const since = realtime.events.length, start = Date.now() + 3600_000;
      const { data } = await request('/api/v1/schedule/items', { method: 'POST', session: app, status: 201,
        body: { title: `Smoke schedule ${id}`, notes: 'Temporary deployment verification', category: 'routine',
          cognitiveLoad: 'low', flexibility: 'flexible', startAt: new Date(start).toISOString(), endAt: new Date(start + 900_000).toISOString() } });
      const itemId = data?.item?.id;
      assert.ok(itemId, 'Missing schedule item ID');
      const route = `/api/v1/schedule/items/${itemId}`;
      records.add(route);
      await realtime.wait('schedule.updated', since, payload => payload.userId === report.userId && payload.reason === 'item_created' && payload.itemIds?.includes(itemId));
      const range = new URLSearchParams({ from: new Date(start - 1000).toISOString(), to: new Date(start + 901_000).toISOString() });
      const queried = (await request(`/api/v1/schedule/items?${range}`, { session: web })).data;
      assert.ok(queried.items?.some(item => item.id === itemId), 'Web session cannot see App schedule');
      await remove(route);
    });
    for (const [scope, route, body] of [
      ['goals', '/api/v1/goals', { title: `Smoke goal ${id}` }],
      ['microtasks', '/api/v1/microtasks', { title: `Smoke microtask ${id}`, durationMinutes: 5 }],
      ['mood', '/api/v1/mood/entries', { emotion: 'Focused', note: `Deployment smoke ${id}`, kind: 'checkin' }],
    ]) await check(`5. App ${scope} → planning.updated → Web query → delete`, async () => {
      const since = realtime.events.length;
      const { data } = await request(route, { method: 'POST', session: app, body, status: 201 });
      assert.ok(data?.id, `Missing ${scope} ID`);
      const itemRoute = `${route}/${data.id}`;
      records.add(itemRoute);
      await realtime.wait('planning.updated', since, payload => payload.userId === report.userId && payload.scope === scope && payload.action === 'created' && payload.itemIds?.includes(data.id));
      const queried = (await request(route, { session: web })).data;
      assert.ok(queried.items?.some(item => item.id === data.id), `Web session cannot see App ${scope}`);
      await remove(itemRoute);
    });
    await check('5. Web period review aggregates wearable + daily energy', async () => {
      const day = report.reviewDay;
      assert.match(day ?? '', /^\d{4}-\d{2}-\d{2}$/, 'Energy localDay');
      const { data } = await request(`/api/v1/review/summary?from=${day}&to=${day}`, { session: web });
      assert.equal(data?.wearable?.primaryWearableSource, 'health_connect', 'Review wearable source');
      assert.ok(data.energy?.daily?.length >= 1, 'Review must include daily energy');
      report.energyDailyCount = data.energy.daily.length;
      return `source=health_connect, daily=${data.energy.daily.length}, day=${day}`;
    });
  } catch (error) {
    report.error = redact(error.message);
    console.error(`FAIL ${report.error}`);
  } finally {
    // Cleanup attempts are independent: a failed delete or close must not
    // prevent the remaining records and both device sessions being revoked.
    const cleanup = async (name, action) => {
      try { await check(name, action); }
      catch (error) { report.cleanupErrors.push(redact(error.message)); console.error(`CLEANUP FAIL ${redact(error.message)}`); }
    };
    if (realtime) await cleanup('6. Close WebSocket', () => realtime.close());
    for (const route of [...records].reverse()) await cleanup(`6. Delete leftover ${route}`, () => remove(route));
    if (app.refreshToken) await cleanup('6. Logout App session', () => logout(app, false));
    if (web.refreshToken) await cleanup('6. Logout Web Cookie session', () => logout(web, true));
    process.removeListener('SIGINT', onSignal);
    process.removeListener('SIGTERM', onSignal);
  }
  report.ok = !report.error && report.cleanupErrors.length === 0;
  report.finishedAt = new Date().toISOString();
  console.table(report.checks.map(({ name, status, ms }) => ({ check: name, status, ms: ms ?? 0 })));
  console.log(report.ok ? 'SMOKE PASS' : 'SMOKE FAILED');
  if (config.json) console.log(JSON.stringify(report));
  if (!report.ok) process.exitCode = 1;
  if (realtime?.closeTimedOut) {
    // The browser-compatible native API has no terminate(). An uncooperative
    // peer can retain TCP after close(); only exit after all cleanup and output.
    const deadline = setTimeout(() => process.exit(1), 1000);
    await Promise.allSettled([process.stdout, process.stderr].map(stream => new Promise(resolve => stream.write('', resolve))));
    clearTimeout(deadline);
    process.exit(1);
  }
}

if (process.argv.includes('--help')) console.log(help);
else {
  try {
    assert.ok(Number(process.versions.node.split('.')[0]) >= 22 && typeof fetch === 'function' && typeof WebSocket === 'function', 'Node.js 22+ with native fetch and WebSocket is required');
    await smoke(options(process.argv.slice(2)));
  } catch (error) {
    console.error(`FAIL ${error.message}`);
    if (process.argv.includes('--json')) console.log(JSON.stringify({ ok: false, error: error.message }));
    process.exitCode = 1;
  }
}
