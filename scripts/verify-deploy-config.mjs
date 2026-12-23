#!/usr/bin/env node
import { readFile, readdir, realpath, stat } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const repo = fileURLToPath(new URL('../', import.meta.url));

// Only inspect this repository's block-style YAML. Indentation is significant:
// a word in a comment, another service or another location cannot satisfy a check.
function uncomment(line) {
  let quote = '';
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (quote) {
      if (c === quote && line[i - 1] !== '\\') quote = '';
    } else if (c === '"' || c === "'") quote = c;
    else if (c === '#' && (i === 0 || /\s/.test(line[i - 1]))) return line.slice(0, i);
  }
  return line;
}

function active(text) {
  return text.split(/\r?\n/).map(uncomment).filter(line => line.trim()).join('\n');
}

function block(text, key, indent) {
  const lines = text.split('\n');
  const start = lines.findIndex(line => line === `${' '.repeat(indent)}${key}:`);
  if (start < 0) return '';
  let end = start + 1;
  while (end < lines.length && lines[end].search(/\S/) > indent) end++;
  return lines.slice(start + 1, end).join('\n');
}

function scalar(value) {
  return value?.trim().replace(/^(['"])(.*)\1$/, '$2');
}

export async function verifyDeployConfig(root = repo) {
  const errors = [];
  const check = (condition, message) => { if (!condition) errors.push(message); };
  async function read(name) {
    try { return await readFile(path.join(root, name), 'utf8'); }
    catch (error) { errors.push(`${name}: ${error.code ?? error.message}`); return ''; }
  }

  const goMod = await read('services/server/go.mod');
  const dockerfile = active(await read('services/server/Dockerfile'));
  const goVersion = /^go\s+(\d+\.\d+)(?:\.\d+)?\s*$/m.exec(goMod)?.[1];
  const imageVersions = [...dockerfile.matchAll(/^FROM\s+(?:--platform=\S+\s+)?golang:(\d+\.\d+)(?:[.\w-]*)\b/gim)];
  check(goVersion && imageVersions.length > 0 && imageVersions.every(match => match[1] === goVersion),
    'Go major.minor in services/server/go.mod must match every golang: build image in services/server/Dockerfile');

  let migrations = [];
  try { migrations = await readdir(path.join(root, 'services/server/migrations')); }
  catch (error) { errors.push(`services/server/migrations: ${error.code ?? error.message}`); }
  for (const prefix of ['0001', '0002', '0003', '0004', '0005', '0006', '0007']) {
    check(migrations.filter(name => name.startsWith(`${prefix}_`) && name.endsWith('.sql')).length === 1,
      `migrations must contain exactly one ${prefix}_*.sql`);
  }
  for (const name of migrations.filter(name => name.endsWith('.sql'))) {
    const sql = await read(`services/server/migrations/${name}`);
    const up = /^-- \+goose Up\s*$/m.exec(sql);
    const down = /^-- \+goose Down\s*$/m.exec(sql);
    check(up && down && up.index < down.index, `${name}: ordered -- +goose Up and -- +goose Down are required`);
  }

  const compose = active(await read('docker-compose.prod.yml'));
  const services = block(compose, 'services', 0);
  const serviceBlocks = Object.fromEntries(['postgres', 'migrate', 'api', 'web'].map(name => [name, block(services, name, 2)]));
  for (const [name, content] of Object.entries(serviceBlocks)) check(content, `docker-compose.prod.yml: missing ${name} service`);
  const env = block(serviceBlocks.api, 'environment', 4);
  check(scalar(/^\s+APP_ENV:\s*(.+)$/m.exec(env)?.[1]) === 'production', 'api environment must force APP_ENV: production');
  const dependencies = block(serviceBlocks.api, 'depends_on', 4);
  const migrate = block(dependencies, 'migrate', 6);
  check(scalar(/^\s+condition:\s*(.+)$/m.exec(migrate)?.[1]) === 'service_completed_successfully',
    'api must depend on migrate with condition: service_completed_successfully');

  for (const name of ['apps/web/nginx.conf', 'deploy/nginx-host.conf.example']) {
    const nginx = active(await read(name));
    check(/\bclient_max_body_size\s+2m\s*;/i.test(nginx), `${name}: client_max_body_size 2m is required`);
    const ws = /location\s+(?:=\s+)?\/api\/v1\/ws\s*\{([^{}]*)\}/m.exec(nginx)?.[1] ?? '';
    check(ws, `${name}: missing /api/v1/ws location`);
    for (const [directive, pattern] of [
      ['HTTP/1.1', /\bproxy_http_version\s+1\.1\s*;/],
      ['Upgrade', /\bproxy_set_header\s+Upgrade\s+\$http_upgrade\s*;/i],
      ['Connection', /\bproxy_set_header\s+Connection\s+(?:\$\w+|["']?upgrade["']?)\s*;/i],
      ['read timeout', /\bproxy_read_timeout\s+3600s\s*;/],
      ['send timeout', /\bproxy_send_timeout\s+3600s\s*;/],
    ]) check(pattern.test(ws), `${name}: WebSocket ${directive} must be configured inside /api/v1/ws`);
  }

  const example = active(await read('.env.prod.example'));
  const values = new Map([...example.matchAll(/^([A-Za-z_][A-Za-z0-9_]*)=(.*)$/gm)].map(([, key, value]) => [key, scalar(value)]));
  // Both $VAR and ${VAR:-default} are Compose interpolation. Do not treat
  // $$DATABASE_URL (expanded later by the migration shell) as a host variable.
  const references = new Set([...compose.matchAll(/(?<!\$)\$(?:\{([A-Za-z_][A-Za-z0-9_]*)(?=[:}?+\-])|([A-Za-z_][A-Za-z0-9_]*))/g)].map(match => match[1] ?? match[2]));
  const optionalProviderKeys = new Set(['AI_GEMINI_API_KEY', 'AI_OPENAI_API_KEY', 'AI_ASR_API_KEY', 'SMTP_HOST', 'SMTP_FROM', 'SMTP_USER', 'SMTP_PASSWORD']);
  for (const key of references) {
    if (optionalProviderKeys.has(key)) check(values.has(key), `.env.prod.example must define optional ${key} (empty disables the provider)`);
    else check(values.get(key), `.env.prod.example must define a nonempty ${key} (referenced by Compose)`);
  }
  for (const key of ['POSTGRES_PASSWORD', 'JWT_SECRET', 'COOKIE_SECURE', 'CORS_ALLOWED_ORIGINS']) {
    check(values.get(key), `.env.prod.example must define ${key}`);
  }
  check(values.get('MAX_REQUEST_BODY_BYTES') === '2097152', '.env.prod.example: MAX_REQUEST_BODY_BYTES must equal 2097152 (2 MiB)');

  const publicDir = path.resolve(root, 'apps/web/public');
  try {
    const manifest = JSON.parse(await read('apps/web/public/manifest.webmanifest'));
    check(Array.isArray(manifest.icons) && manifest.icons.length > 0, 'manifest.webmanifest must contain icons');
    const publicReal = await realpath(publicDir);
    for (const icon of manifest.icons ?? []) {
      const src = icon.src;
      try {
        if (typeof src !== 'string' || !src || /[?#\\]|^[a-z][a-z\d+.-]*:|^\/\//i.test(src)) throw new Error('must reference a local public file');
        const decoded = decodeURIComponent(src);
        if (decoded.split('/').includes('..')) throw new Error('must stay inside public/');
        const resolved = await realpath(path.resolve(publicDir, `.${decoded.startsWith('/') ? '' : '/'}${decoded}`));
        const relative = path.relative(publicReal, resolved);
        if (relative.startsWith('..') || path.isAbsolute(relative) || !(await stat(resolved)).isFile()) throw new Error('must be a file inside public/');
      } catch (error) { errors.push(`manifest icon ${String(src)}: ${error.code ?? error.message}`); }
    }
  } catch (error) { errors.push(`manifest.webmanifest: ${error.message}`); }
  return errors;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const errors = await verifyDeployConfig();
  if (errors.length) {
    console.error(`Deployment configuration FAILED (${errors.length}):\n${errors.map(error => `  - ${error}`).join('\n')}`);
    process.exitCode = 1;
  } else console.log('Deployment configuration PASS: Go, migrations 0001–0007, Compose, Nginx, environment and PWA icons.');
}
