import assert from 'node:assert/strict';
import { cp, mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { verifyDeployConfig } from './verify-deploy-config.mjs';

const repo = fileURLToPath(new URL('../', import.meta.url));

async function fixture(t) {
  const root = await mkdtemp(path.join(tmpdir(), 'shixu-config-test-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  for (const name of ['services/server/go.mod', 'services/server/Dockerfile',
    'services/server/migrations', 'docker-compose.prod.yml', '.env.prod.example',
    'apps/web/nginx.conf', 'apps/web/public']) {
    await mkdir(path.dirname(path.join(root, name)), { recursive: true });
    await cp(path.join(repo, name), path.join(root, name), { recursive: true });
  }
  await mkdir(path.join(root, 'deploy'));
  await cp(path.join(repo, 'apps/web/nginx.conf'), path.join(root, 'deploy/nginx-host.conf.example'));
  return root;
}

async function replace(root, name, from, to) {
  const target = path.join(root, name);
  const original = await readFile(target, 'utf8');
  assert.ok(original.includes(from), `fixture replacement missing: ${from}`);
  await writeFile(target, original.replace(from, to));
}

test('accepts the current deployment contracts', async (t) => {
  assert.deepEqual(await verifyDeployConfig(await fixture(t)), []);
});

test('production capture proxy permits same-origin microphone and buffers no media to disk', async () => {
  for (const name of ['apps/web/nginx.conf', 'deploy/nginx-host.conf.example']) {
    const text = await readFile(path.join(repo, name), 'utf8');
    assert.match(text, /client_max_body_size\s+2m\s*;/);
    const capture = /location\s+=\s+\/api\/v1\/schedule\/capture\/parse\s*\{([^{}]*)\}/m.exec(text)?.[1] ?? '';
    assert.ok(capture, `${name}: exact capture location required`);
    assert.match(capture, /client_max_body_size\s+6m\s*;/);
    assert.match(capture, /proxy_request_buffering\s+off\s*;/);
    assert.match(capture, /client_body_buffer_size\s+6m\s*;/);
    assert.match(capture, /proxy_http_version\s+1\.1\s*;/);
  }
  const web = await readFile(path.join(repo, 'apps/web/nginx.conf'), 'utf8');
  assert.equal((web.match(/microphone=\(self\)/g) ?? []).length, 2);
  assert.doesNotMatch(web, /microphone=\(\)/);
  assert.equal((web.match(/media-src 'self' blob:/g) ?? []).length, 2, 'audio previews must be allowed by both CSP headers');
  const compose = await readFile(path.join(repo, 'docker-compose.prod.yml'), 'utf8');
  assert.match(compose, /AI_PROVIDER:\s*\$\{AI_PROVIDER:-disabled\}/);
  assert.match(compose, /AI_CAPTURE_MAX_BODY_BYTES:\s*\$\{AI_CAPTURE_MAX_BODY_BYTES:-6291456\}/);
});

test('requires the focus sessions and preferences migration 0005', async (t) => {
  const root = await fixture(t);
  await rm(path.join(root, 'services/server/migrations/0005_focus_sessions_and_preferences.sql'), { force: true });
  assert.match((await verifyDeployConfig(root)).join('\n'), /0005/);
});

test('requires the assistant migration 0006', async (t) => {
  const root = await fixture(t);
  await rm(path.join(root, 'services/server/migrations/0006_ai_assistant_and_provider_configs.sql'), { force: true });
  assert.match((await verifyDeployConfig(root)).join('\n'), /0006/);
});

test('requires the assistant preferences migration 0007', async (t) => {
  const root = await fixture(t);
  await rm(path.join(root, 'services/server/migrations/0007_assistant_preferences.sql'), { force: true });
  assert.match((await verifyDeployConfig(root)).join('\n'), /0007/);
});

test('assistant messages alone receive a scoped media limit at both proxies', async () => {
  for (const name of ['apps/web/nginx.conf', 'deploy/nginx-host.conf.example']) {
    const text = await readFile(path.join(repo, name), 'utf8');
    const assistant = text.split('location ~ ^/api/v1/assistant/sessions/')[1]?.split('\n    }')[0] ?? '';
    assert.ok(assistant.includes('/messages$'), `${name}: assistant message path required`);
    assert.match(assistant, /client_max_body_size\s+6m\s*;/);
    assert.match(assistant, /proxy_request_buffering\s+off\s*;/);
    assert.match(assistant, /client_body_buffer_size\s+6m\s*;/);
    assert.match(assistant, /proxy_http_version\s+1\.1\s*;/);
  }
  const compose = await readFile(path.join(repo, 'docker-compose.prod.yml'), 'utf8');
  assert.match(compose, /AI_CONFIG_ENCRYPTION_KEY:\s*\$\{AI_CONFIG_ENCRYPTION_KEY:\?/);
  assert.match(compose, /AI_ALLOW_PRIVATE_URLS:\s*["']?false["']?/);
});

test('assistant SSE has an exact scoped path and streams without response buffering at both proxies', async () => {
  for (const name of ['apps/web/nginx.conf', 'deploy/nginx-host.conf.example']) {
    const text = await readFile(path.join(repo, name), 'utf8');
    const stream = text.split('location ~ ^/api/v1/assistant/sessions/')[2]?.split('\n    }')[0] ?? '';
    assert.ok(stream.includes('/messages/stream$'), `${name}: exact SSE message path required`);
    assert.match(stream, /client_max_body_size\s+6m\s*;/);
    assert.match(stream, /client_body_buffer_size\s+6m\s*;/);
    assert.match(stream, /proxy_request_buffering\s+off\s*;/);
    assert.match(stream, /proxy_buffering\s+off\s*;/);
    assert.match(stream, /proxy_cache\s+off\s*;/);
    assert.match(stream, /proxy_http_version\s+1\.1\s*;/);
    assert.match(stream, /proxy_read_timeout\s+130s\s*;/);
  }
});

for (const [label, name, from, to, diagnostic] of [
  ['Go version drift', 'services/server/Dockerfile', 'golang:1.24-', 'golang:1.25-', /Go/],
  ['production mode drift', 'docker-compose.prod.yml', 'APP_ENV: production', 'APP_ENV: development', /APP_ENV/],
  ['migration ordering drift', 'docker-compose.prod.yml', 'condition: service_completed_successfully', 'condition: service_started', /migrate/],
  ['missing required env', '.env.prod.example', 'JWT_SECRET=', '# JWT_SECRET=', /JWT_SECRET/],
  ['missing optional security env', '.env.prod.example', 'COOKIE_SECURE=true', '# COOKIE_SECURE=true', /COOKIE_SECURE/],
  ['body size mismatch', '.env.prod.example', 'MAX_REQUEST_BODY_BYTES=2097152', 'MAX_REQUEST_BODY_BYTES=1048576', /MAX_REQUEST_BODY_BYTES/],
  ['commented WebSocket upgrade', 'apps/web/nginx.conf', 'proxy_set_header Upgrade $http_upgrade;', '# proxy_set_header Upgrade $http_upgrade;', /Upgrade/],
  ['upgrade header outside WS location', 'deploy/nginx-host.conf.example', 'proxy_set_header Connection $connection_upgrade;', '# proxy_set_header Connection $connection_upgrade;', /Connection/],
  ['missing migration rollback', 'services/server/migrations/0004_personal_planning_and_mood.sql', '-- +goose Down', '-- rollback removed', /0004/],
]) {
  test(`rejects ${label}`, async (t) => {
    const root = await fixture(t);
    await replace(root, name, from, to);
    assert.match((await verifyDeployConfig(root)).join('\n'), diagnostic);
  });
}

test('requires each actual service, not a mention in a comment', async (t) => {
  const root = await fixture(t);
  await replace(root, 'docker-compose.prod.yml', '  web:', '  renamed_web: # web:');
  assert.match((await verifyDeployConfig(root)).join('\n'), /web/);
});

test('requires unbraced Compose environment references too', async (t) => {
  const root = await fixture(t);
  await replace(root, 'docker-compose.prod.yml', '${JWT_SECRET:?JWT_SECRET must be set (>= 32 bytes)}', '$UNDECLARED_SECRET');
  assert.match((await verifyDeployConfig(root)).join('\n'), /UNDECLARED_SECRET/);
});

test('rejects missing and escaping manifest icons', async (t) => {
  const root = await fixture(t);
  await rm(path.join(root, 'apps/web/public/icon-192.png'));
  await replace(root, 'apps/web/public/manifest.webmanifest', '/icon-512.png', '/../package.json');
  const errors = (await verifyDeployConfig(root)).join('\n');
  assert.match(errors, /icon-192/);
  assert.match(errors, /package.json/);
});
