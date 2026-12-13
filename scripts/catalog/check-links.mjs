#!/usr/bin/env node
// Verifies that external download, update-index, mirror and font URLs in Screenlate's catalogs stay reachable.
//
//   node scripts/catalog/check-links.mjs                     fast HEAD / 1-byte GET reachability check
//   node scripts/catalog/check-links.mjs --verify-sha256     also download pinned files and verify SHA-256 checksums
//   node scripts/catalog/check-links.mjs --only-originals    check only upstream/original URLs and fonts
//   node scripts/catalog/check-links.mjs --only-mirrors      check only Screenlate mirror URLs

import { createHash } from 'node:crypto';
import { appendFile, readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const DICTIONARIES_CATALOG = path.join(ROOT, 'dictionary/api/src/main/assets/catalog/dictionaries-v2.json');
const FONTS_CATALOG = path.join(ROOT, 'overlay/src/main/assets/fonts/catalog.json');
const ASSET_PREFIX = 'asset://';
const USER_AGENT = 'Screenlate-LinkCheck/1.0';

/** Collects deduplicated external HTTP(S) endpoints to verify from both catalogs. */
export function collectCatalogTargets(dictionariesDoc, fontsDoc, options = {}) {
  const { onlyOriginals = false, onlyMirrors = false, dictionariesOnly = false } = options;
  const byUrl = new Map();

  function add(url, ref, kind, sha256 = null) {
    if (!url || typeof url !== 'string' || url.startsWith(ASSET_PREFIX)) return;
    let entry = byUrl.get(url);
    if (!entry) {
      entry = { url, kind, refs: new Set(), expectedSha256: null };
      byUrl.set(url, entry);
    }
    entry.refs.add(ref);
    if (sha256 && !entry.expectedSha256) entry.expectedSha256 = sha256.toLowerCase();
  }

  for (const item of dictionariesDoc?.dictionaries ?? []) {
    const id = item.id ?? item.title ?? 'unknown';
    if (!onlyMirrors) {
      const originSha = item.resolveLatest ? null : (item.sha256 ?? null);
      add(item.downloadUrl, `${id} (download)`, 'original', originSha);
      add(item.indexUrl, `${id} (index)`, 'original-index', null);
    }
    if (!onlyOriginals) {
      const mirrorSha = item.mirrorIndexUrl ? null : (item.mirrorSha256 ?? item.sha256 ?? null);
      add(item.mirrorUrl, `${id} (mirror)`, 'mirror', mirrorSha);
      add(item.mirrorIndexUrl, `${id} (mirror-index)`, 'mirror-index', null);
    }
  }

  if (!onlyMirrors && !dictionariesOnly) {
    for (const font of fontsDoc?.fonts ?? []) {
      const id = font.id ?? font.family ?? 'font';
      for (const file of font.files ?? []) {
        add(file.url, `${id} (font)`, 'font', null);
      }
    }
  }

  return Array.from(byUrl.values(), (target) => ({ ...target, refs: Array.from(target.refs) }));
}

function parseRetryAfterMs(header) {
  if (!header) return null;
  const seconds = Number(header);
  if (Number.isFinite(seconds) && seconds >= 0) return Math.min(seconds * 1000, 60_000);
  const when = Date.parse(header);
  if (!Number.isNaN(when)) return Math.min(Math.max(0, when - Date.now()), 60_000);
  return null;
}

function delay(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function fetchWithRetry(url, init, { fetchImpl = fetch, timeoutMs = 20_000, maxRetries = 3, readBody = null } = {}) {
  let attempt = 0;
  while (true) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    let response;
    try {
      response = await fetchImpl(url, {
        ...init,
        redirect: 'follow',
        signal: controller.signal,
        headers: { 'user-agent': USER_AGENT, ...(init.headers ?? {}) },
      });
      if ((response.status === 429 || response.status >= 500) && attempt < maxRetries) {
        const waitMs = parseRetryAfterMs(response.headers.get('retry-after')) ?? 1000 * (attempt + 1);
        await response.body?.cancel?.().catch(() => {});
        attempt++;
        await delay(waitMs);
        continue;
      }
      if (readBody) {
        return await readBody(response);
      }
      return response;
    } catch (error) {
      await response?.body?.cancel?.().catch(() => {});
      if (attempt < maxRetries) {
        attempt++;
        await delay(1000 * attempt);
        continue;
      }
      throw error;
    } finally {
      clearTimeout(timer);
    }
  }
}

/** Checks a single endpoint via HEAD (falling back to Range GET) or full streamed SHA-256 verification. */
export async function checkEndpoint(target, options = {}) {
  const { verifySha256 = false, timeoutMs = 20_000, maxRetries = 3, fetchImpl = fetch } = options;
  const shouldHash = verifySha256 && Boolean(target.expectedSha256);

  try {
    if (shouldHash) {
      return await fetchWithRetry(
        target.url,
        { method: 'GET' },
        {
          fetchImpl,
          timeoutMs: Math.max(timeoutMs, 120_000),
          maxRetries,
          readBody: async (response) => {
            if (!response.ok) {
              await response.body?.cancel?.().catch(() => {});
              return { ...target, ok: false, status: response.status, error: `HTTP ${response.status}` };
            }
            const hasher = createHash('sha256');
            if (response.body) {
              for await (const chunk of response.body) hasher.update(chunk);
            } else {
              hasher.update(Buffer.from(await response.arrayBuffer()));
            }
            const actual = hasher.digest('hex');
            if (actual !== target.expectedSha256) {
              return {
                ...target,
                ok: false,
                status: response.status,
                error: `SHA-256 mismatch (expected ${target.expectedSha256}, got ${actual})`,
              };
            }
            return { ...target, ok: true, status: response.status, sha256Verified: true };
          },
        },
      );
    }

    const head = await fetchWithRetry(target.url, { method: 'HEAD' }, { fetchImpl, timeoutMs, maxRetries });
    await head.body?.cancel?.().catch(() => {});
    if (head.ok) return { ...target, ok: true, status: head.status };

    // Some static hosts/CDNs forbid or mis-answer HEAD; probe byte 0 with GET before failing.
    const rangeGet = await fetchWithRetry(
      target.url,
      { method: 'GET', headers: { range: 'bytes=0-0' } },
      { fetchImpl, timeoutMs, maxRetries },
    );
    await rangeGet.body?.cancel?.().catch(() => {});
    if (rangeGet.ok || rangeGet.status === 206) return { ...target, ok: true, status: rangeGet.status };

    return { ...target, ok: false, status: rangeGet.status, error: `HTTP ${rangeGet.status}` };
  } catch (error) {
    return { ...target, ok: false, status: null, error: error?.message || String(error) };
  }
}

/** Runs reachability checks across [targets] with bounded concurrency. */
export async function runLinkCheck(targets, options = {}) {
  const { concurrency = 6, verifySha256 = false, timeoutMs = 20_000, maxRetries = 3, fetchImpl = fetch } = options;
  const results = new Array(targets.length);
  let cursor = 0;

  async function worker() {
    while (true) {
      const index = cursor++;
      if (index >= targets.length) break;
      results[index] = await checkEndpoint(targets[index], { verifySha256, timeoutMs, maxRetries, fetchImpl });
    }
  }

  const workers = Array.from({ length: Math.min(concurrency, Math.max(targets.length, 1)) }, () => worker());
  await Promise.all(workers);
  return {
    total: results.length,
    passed: results.filter((r) => r.ok),
    failed: results.filter((r) => !r.ok),
    results,
  };
}

export function parseArgs(argv) {
  const opts = { verifySha256: false, onlyOriginals: false, onlyMirrors: false, dictionariesOnly: false, concurrency: 6 };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--verify-sha256') opts.verifySha256 = true;
    else if (arg === '--only-originals') opts.onlyOriginals = true;
    else if (arg === '--only-mirrors') opts.onlyMirrors = true;
    else if (arg === '--dictionaries-only') opts.dictionariesOnly = true;
    else if (arg === '--concurrency') {
      const next = argv[++i];
      const parsed = Number(next);
      if (!next || !Number.isInteger(parsed) || parsed < 1) {
        throw new Error(`Invalid --concurrency value: ${next ?? '(missing)'}`);
      }
      opts.concurrency = parsed;
    } else {
      throw new Error(`Unknown option: ${arg}`);
    }
  }
  if (opts.onlyOriginals && opts.onlyMirrors) {
    throw new Error('--only-originals and --only-mirrors cannot be used together');
  }
  return opts;
}

async function main() {
  let opts;
  try {
    opts = parseArgs(process.argv.slice(2));
  } catch (error) {
    console.error(error.message);
    process.exitCode = 2;
    return;
  }
  const [dictRaw, fontsRaw] = await Promise.all([
    readFile(DICTIONARIES_CATALOG, 'utf8'),
    readFile(FONTS_CATALOG, 'utf8'),
  ]);
  const targets = collectCatalogTargets(JSON.parse(dictRaw), JSON.parse(fontsRaw), opts);
  console.log(`Checking ${targets.length} unique URLs (concurrency=${opts.concurrency}, verifySha256=${opts.verifySha256})...`);
  const report = await runLinkCheck(targets, opts);
  console.log(`Passed: ${report.passed.length}/${report.total}, Failed: ${report.failed.length}`);
  for (const item of report.failed) {
    console.error(`FAIL [${item.error}] ${item.url} (${item.refs.join(', ')})`);
  }
  if (process.env.GITHUB_STEP_SUMMARY) {
    const lines = [
      '## Catalog link check',
      `- Checked: **${report.total}** URLs`,
      `- Passed: **${report.passed.length}**`,
      `- Failed: **${report.failed.length}**`,
      '',
    ];
    if (report.failed.length > 0) {
      lines.push('### Broken URLs', ...report.failed.map((f) => `- \`${f.error}\` ${f.url} (${f.refs.join(', ')})`));
    }
    await appendFile(process.env.GITHUB_STEP_SUMMARY, lines.join('\n') + '\n');
  }
  if (report.failed.length > 0) process.exitCode = 1;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  await main();
}
