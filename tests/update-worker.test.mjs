import assert from 'node:assert/strict';
import test from 'node:test';
import { handleUpdateRequest, parseUpdateRoute } from '../cloudflare/update-worker/worker.mjs';

const BASE_ENV = {
  GITHUB_OWNER: '4586j',
  GITHUB_REPO: 'qiyi-releases',
  GITHUB_TOKEN: 'ghp_test_secret_token_never_leak',
  VAULT_UPDATE_TOKEN: 'vault-secret-token-123456',
  STANDARD_TAG: 'updates-standard',
  VAULT_TAG: 'updates-vault',
};

test('parseUpdateRoute accepts valid standard/vault manifest and apk paths only', () => {
  assert.deepEqual(parseUpdateRoute('/qiyi/standard/latest.json'), {
    channel: 'standard',
    fileName: 'latest.json',
    kind: 'manifest',
  });
  assert.deepEqual(parseUpdateRoute('/qiyi/vault/qiyi-companionvault-1.9.0-vault-vc28.apk'), {
    channel: 'vault',
    fileName: 'qiyi-companionvault-1.9.0-vault-vc28.apk',
    kind: 'apk',
  });

  // Negative & traversal inputs rejected
  assert.equal(parseUpdateRoute('/'), null);
  assert.equal(parseUpdateRoute('/qiyi/standard/'), null);
  assert.equal(parseUpdateRoute('/qiyi/standard/../vault/latest.json'), null);
  assert.equal(parseUpdateRoute('/qiyi/standard/.hidden.apk'), null);
  assert.equal(parseUpdateRoute('/qiyi/standard/readme.txt'), null);
  assert.equal(parseUpdateRoute('/qiyi/other/latest.json'), null);
});

test('vault channel enforces X-QiYi-Update-Token and fails closed when unconfigured', async () => {
  let upstreamCalls = 0;
  const mockFetch = async () => {
    upstreamCalls += 1;
    return new Response('{}', { status: 200 });
  };

  // Missing token -> 403
  const r1 = await handleUpdateRequest(
    new Request('https://qiyi-dl.yueheni.top/qiyi/vault/latest.json'),
    BASE_ENV,
    mockFetch
  );
  assert.equal(r1.status, 403);
  assert.equal(upstreamCalls, 0);

  // Wrong token -> 403
  const r2 = await handleUpdateRequest(
    new Request('https://qiyi-dl.yueheni.top/qiyi/vault/latest.json', {
      headers: { 'X-QiYi-Update-Token': 'wrong-token' },
    }),
    BASE_ENV,
    mockFetch
  );
  assert.equal(r2.status, 403);
  assert.equal(upstreamCalls, 0);

  // Unconfigured server VAULT_UPDATE_TOKEN -> fail closed (403)
  const r3 = await handleUpdateRequest(
    new Request('https://qiyi-dl.yueheni.top/qiyi/vault/latest.json', {
      headers: { 'X-QiYi-Update-Token': '' },
    }),
    { ...BASE_ENV, VAULT_UPDATE_TOKEN: '' },
    mockFetch
  );
  assert.equal(r3.status, 403);
  assert.equal(upstreamCalls, 0);
});

test('standard APK streams via pre-signed redirect, forwards Range, and strips GitHub Authorization', async () => {
  const apkPayload = new Uint8Array([0x50, 0x4b, 0x03, 0x04, 1, 2, 3, 4, 5, 6]);
  const seenRequests = [];

  const mockFetch = async (url, init = {}) => {
    seenRequests.push({ url, headers: init.headers || {}, redirect: init.redirect });
    if (url.endsWith('/releases/tags/updates-standard')) {
      return new Response(
        JSON.stringify({
          assets: [
            {
              id: 777,
              name: 'qiyi-standard-1.10.0-vc29.apk',
              size: apkPayload.byteLength,
            },
          ],
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    }
    if (url.endsWith('/releases/assets/777')) {
      assert.equal(init.redirect, 'manual');
      return new Response(null, {
        status: 302,
        headers: {
          Location: 'https://objects.githubusercontent.com/signed-apk?sig=abc',
        },
      });
    }
    if (url.startsWith('https://objects.githubusercontent.com/')) {
      // Security assertion: GitHub Bearer token must NEVER be forwarded to pre-signed storage URL
      assert.equal(init.headers?.Authorization, undefined);
      assert.equal(init.headers?.Range, 'bytes=4-9');
      return new Response(apkPayload.slice(4), {
        status: 206,
        headers: {
          'Content-Length': '6',
          'Content-Range': 'bytes 4-9/10',
        },
      });
    }
    return new Response('not found', { status: 404 });
  };

  const res = await handleUpdateRequest(
    new Request('https://qiyi-dl.yueheni.top/qiyi/standard/qiyi-standard-1.10.0-vc29.apk', {
      headers: { Range: 'bytes=4-9' },
    }),
    BASE_ENV,
    mockFetch
  );

  assert.equal(res.status, 206);
  assert.equal(res.headers.get('content-type'), 'application/vnd.android.package-archive');
  assert.equal(res.headers.get('content-range'), 'bytes 4-9/10');
  assert.equal(res.headers.get('cache-control'), 'public, max-age=31536000, immutable');
  const body = new Uint8Array(await res.arrayBuffer());
  assert.deepEqual(body, apkPayload.slice(4));
  assert.equal(seenRequests.length, 3);
});

test('HEAD returns exact asset size without calling pre-signed GET-only S3 redirect', async () => {
  const seenUrls = [];
  const mockFetch = async (url) => {
    seenUrls.push(url);
    return new Response(
      JSON.stringify({
        assets: [{ id: 901, name: 'qiyi-companionvault-1.9.0-vault-vc28.apk', size: 28451920 }],
      }),
      { status: 200 }
    );
  };

  const res = await handleUpdateRequest(
    new Request('https://qiyi-dl.yueheni.top/qiyi/vault/qiyi-companionvault-1.9.0-vault-vc28.apk', {
      method: 'HEAD',
      headers: { 'X-QiYi-Update-Token': BASE_ENV.VAULT_UPDATE_TOKEN },
    }),
    BASE_ENV,
    mockFetch
  );

  assert.equal(res.status, 200);
  assert.equal(res.headers.get('content-length'), '28451920');
  assert.equal(res.headers.get('cache-control'), 'private, max-age=31536000, immutable');
  assert.equal(res.headers.get('vary'), 'X-QiYi-Update-Token');
  assert.equal(seenUrls.length, 1);
});

test('manifest response disables caching and rejects unsupported methods', async () => {
  const postRes = await handleUpdateRequest(
    new Request('https://qiyi-dl.yueheni.top/qiyi/standard/latest.json', { method: 'POST' }),
    BASE_ENV,
    async () => new Response('should not call')
  );
  assert.equal(postRes.status, 405);

  const mockFetch = async (url) => {
    if (url.endsWith('/releases/tags/updates-standard')) {
      return new Response(JSON.stringify({ assets: [{ id: 12, name: 'latest.json', size: 14 }] }), { status: 200 });
    }
    return new Response('{"version":29}', { status: 200 });
  };

  const getRes = await handleUpdateRequest(
    new Request('https://qiyi-dl.yueheni.top/qiyi/standard/latest.json'),
    BASE_ENV,
    mockFetch
  );
  assert.equal(getRes.status, 200);
  assert.equal(getRes.headers.get('content-type'), 'application/json; charset=utf-8');
  assert.equal(getRes.headers.get('cache-control'), 'no-store, no-cache, must-revalidate');
  assert.equal(await getRes.text(), '{"version":29}');
});
