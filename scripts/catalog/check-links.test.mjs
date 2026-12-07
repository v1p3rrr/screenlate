import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import http from 'node:http';
import { after, before, test } from 'node:test';
import { collectCatalogTargets, parseArgs, runLinkCheck } from './check-links.mjs';

let server;
let baseUrl;
const payload = Buffer.from('screenlate-catalog-archive-bytes');
const payloadSha256 = createHash('sha256').update(payload).digest('hex');
let streamAttempts = 0;

before(async () => {
  server = http.createServer((req, res) => {
    if (req.url === '/ok-head') {
      res.writeHead(200);
      res.end();
      return;
    }
    if (req.url === '/no-head') {
      if (req.method === 'HEAD') {
        res.writeHead(405);
        res.end();
        return;
      }
      if (req.headers.range === 'bytes=0-0') {
        res.writeHead(206, { 'Content-Range': `bytes 0-0/${payload.length}` });
        res.end(payload.subarray(0, 1));
        return;
      }
      res.writeHead(200);
      res.end(payload);
      return;
    }
    if (req.url === '/verified') {
      res.writeHead(200);
      res.end(req.method === 'HEAD' ? undefined : payload);
      return;
    }
    if (req.url === '/flaky-stream') {
      streamAttempts++;
      if (streamAttempts === 1) {
        res.writeHead(200, { 'Content-Length': String(payload.length) });
        res.write(payload.subarray(0, 6));
        res.destroy(new Error('reset'));
        return;
      }
      res.writeHead(200, { 'Content-Length': String(payload.length) });
      res.end(payload);
      return;
    }
    res.writeHead(404);
    res.end('not found');
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const addr = server.address();
  baseUrl = `http://127.0.0.1:${addr.port}`;
});

after(async () => {
  await new Promise((resolve) => server.close(resolve));
});

test('collectCatalogTargets deduplicates URLs, skips assets and respects filters', () => {
  const dicts = {
    dictionaries: [
      { id: 'bundled', downloadUrl: 'asset://dicts/a.zip' },
      {
        id: 'mirrored',
        downloadUrl: 'https://origin.test/a.zip',
        indexUrl: 'https://origin.test/index.json',
        mirrorUrl: 'https://mirror.test/a.zip',
        mirrorIndexUrl: 'https://mirror.test/index.json',
        sha256: 'abc',
        mirrorSha256: 'def',
      },
      { id: 'dup', downloadUrl: 'https://origin.test/a.zip' },
    ],
  };
  const fonts = {
    fonts: [{ id: 'noto', files: [{ url: 'https://fonts.test/noto.ttf' }] }],
  };

  const all = collectCatalogTargets(dicts, fonts);
  assert.deepEqual(
    all.map((t) => t.url),
    [
      'https://origin.test/a.zip',
      'https://origin.test/index.json',
      'https://mirror.test/a.zip',
      'https://mirror.test/index.json',
      'https://fonts.test/noto.ttf',
    ],
  );
  assert.deepEqual(all[0].refs, ['mirrored (download)', 'dup (download)']);

  const mirrorsOnly = collectCatalogTargets(dicts, fonts, { onlyMirrors: true });
  assert.deepEqual(mirrorsOnly.map((t) => t.url), ['https://mirror.test/a.zip', 'https://mirror.test/index.json']);

  const originalsOnly = collectCatalogTargets(dicts, fonts, { onlyOriginals: true });
  assert.deepEqual(originalsOnly.map((t) => t.url), [
    'https://origin.test/a.zip',
    'https://origin.test/index.json',
    'https://fonts.test/noto.ttf',
  ]);
});

test('runLinkCheck passes HEAD 200, Range 206 fallback, mid-stream retry, and flags 404 or SHA-256 mismatch', async () => {
  streamAttempts = 0;
  const report = await runLinkCheck([
    { url: `${baseUrl}/ok-head`, kind: 'original', refs: ['ok'], expectedSha256: null },
    { url: `${baseUrl}/no-head`, kind: 'original', refs: ['fallback'], expectedSha256: null },
    { url: `${baseUrl}/missing`, kind: 'original', refs: ['gone'], expectedSha256: null },
  ], { maxRetries: 0 });

  assert.equal(report.total, 3);
  assert.equal(report.passed.length, 2);
  assert.equal(report.failed.length, 1);
  assert.equal(report.failed[0].url, `${baseUrl}/missing`);

  const hashPass = await runLinkCheck([
    { url: `${baseUrl}/verified`, kind: 'mirror', refs: ['ok-hash'], expectedSha256: payloadSha256 },
    { url: `${baseUrl}/verified`, kind: 'mirror', refs: ['bad-hash'], expectedSha256: '0'.repeat(64) },
    { url: `${baseUrl}/flaky-stream`, kind: 'mirror', refs: ['retry-stream'], expectedSha256: payloadSha256 },
  ], { verifySha256: true, maxRetries: 1 });
  assert.equal(hashPass.passed.length, 2);
  assert.equal(hashPass.passed[1].sha256Verified, true);
  assert.equal(streamAttempts, 2);
  assert.equal(hashPass.failed.length, 1);
  assert.match(hashPass.failed[0].error, /SHA-256 mismatch/);
});

test('parseArgs rejects unknown flags, conflicting route filters, and invalid concurrency', () => {
  assert.throws(() => parseArgs(['--bogus']), /Unknown option/);
  assert.throws(() => parseArgs(['--only-originals', '--only-mirrors']), /cannot be used together/);
  assert.throws(() => parseArgs(['--concurrency', '0']), /Invalid --concurrency/);
});
