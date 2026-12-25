/**
 * 栖忆 Android 应用内更新 · Cloudflare Worker 边缘代理（GitHub 私有库 Releases 后端）
 *
 * 路由契约：
 *   GET/HEAD /qiyi/standard/latest.json      -> GitHub Release (updates-standard) 公开访问，禁止缓存
 *   GET/HEAD /qiyi/standard/<name>.apk       -> GitHub Release (updates-standard) 公开流式下载，支持 Range 断点续传
 *   GET/HEAD /qiyi/vault/latest.json         -> 需校验请求头 X-QiYi-Update-Token，否则 403；禁止缓存
 *   GET/HEAD /qiyi/vault/<name>.apk          -> 需校验请求头 X-QiYi-Update-Token，否则 403；支持 Range 断点续传
 *   其他任意路径                              -> 404
 *
 * Cloudflare Worker 需配置的环境变量 / Secret：
 *   GITHUB_OWNER        (明文变量) 例如 "4586j"
 *   GITHUB_REPO         (明文变量) 例如 "qiyi-releases"（必须是 Private 仓库）
 *   GITHUB_TOKEN        (Secret)  GitHub Fine-grained PAT（仅授予该仓库 Contents: Read-only）
 *   VAULT_UPDATE_TOKEN  (Secret)  与 android/local.properties 中 QIYI_UPDATE_VAULT_TOKEN 一致
 *   STANDARD_TAG        (可选变量) 默认 "updates-standard"
 *   VAULT_TAG           (可选变量) 默认 "updates-vault"
 */

const GITHUB_API_BASE = 'https://api.github.com';
const TOKEN_HEADER = 'x-qiyi-update-token';
const SAFE_APK_NAME_RE = /^[a-zA-Z0-9._-]+\.apk$/;
const SAFE_RANGE_RE = /^bytes=\d*-\d*$/;

const BASE_SECURITY_HEADERS = {
  'X-Robots-Tag': 'noindex, nofollow, noarchive',
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
  'Referrer-Policy': 'no-referrer',
  'Strict-Transport-Security': 'max-age=31536000; includeSubDomains',
};

function makeTextResponse(status, body, extraHeaders = {}) {
  return new Response(body, {
    status,
    headers: {
      ...BASE_SECURITY_HEADERS,
      'Content-Type': 'text/plain; charset=utf-8',
      'Cache-Control': 'no-store',
      ...extraHeaders,
    },
  });
}

async function timingSafeTokenEqual(provided, expected) {
  if (typeof provided !== 'string' || typeof expected !== 'string') return false;
  const cleanProvided = provided.trim();
  const cleanExpected = expected.trim();
  if (!cleanProvided || !cleanExpected) return false;
  const enc = new TextEncoder();
  const [aBuf, bBuf] = await Promise.all([
    crypto.subtle.digest('SHA-256', enc.encode(cleanProvided)),
    crypto.subtle.digest('SHA-256', enc.encode(cleanExpected)),
  ]);
  const a = new Uint8Array(aBuf);
  const b = new Uint8Array(bBuf);
  let diff = 0;
  for (let i = 0; i < a.length; i += 1) {
    diff |= a[i] ^ b[i];
  }
  return diff === 0;
}

export function parseUpdateRoute(pathname) {
  const match = /^\/qiyi\/(standard|vault)\/([^/]+)$/.exec(pathname);
  if (!match) return null;
  const channel = match[1];
  const fileName = match[2];
  if (fileName === 'latest.json') {
    return { channel, fileName, kind: 'manifest' };
  }
  if (SAFE_APK_NAME_RE.test(fileName) && !fileName.startsWith('.')) {
    return { channel, fileName, kind: 'apk' };
  }
  return null;
}

function buildGithubApiHeaders(token, accept) {
  return {
    Authorization: `Bearer ${token}`,
    Accept: accept,
    'User-Agent': 'QiYi-Android-Update-Worker/1.0',
    'X-GitHub-Api-Version': '2022-11-28',
  };
}

export async function handleUpdateRequest(request, env, fetchImpl = fetch) {
  if (request.method !== 'GET' && request.method !== 'HEAD') {
    return makeTextResponse(405, 'Method Not Allowed', { Allow: 'GET, HEAD' });
  }

  const url = new URL(request.url);
  const route = parseUpdateRoute(url.pathname);
  if (!route) {
    return makeTextResponse(404, 'Not Found');
  }

  // Vault channel requires constant-time header token verification (fail-closed if token unconfigured)
  if (route.channel === 'vault') {
    const expectedToken = (env.VAULT_UPDATE_TOKEN || '').trim();
    const providedToken = request.headers.get(TOKEN_HEADER) || '';
    const authorized = await timingSafeTokenEqual(providedToken, expectedToken);
    if (!authorized) {
      return makeTextResponse(403, 'Forbidden');
    }
  }

  const owner = (env.GITHUB_OWNER || '').trim();
  const repo = (env.GITHUB_REPO || '').trim();
  const ghToken = (env.GITHUB_TOKEN || '').trim();
  if (!owner || !repo || !ghToken) {
    return makeTextResponse(503, 'Update backend is not configured');
  }

  const tag = route.channel === 'vault'
    ? (env.VAULT_TAG || 'updates-vault').trim()
    : (env.STANDARD_TAG || 'updates-standard').trim();

  // Step 1: Resolve Release metadata & target asset ID from GitHub API
  const releaseApiUrl = `${GITHUB_API_BASE}/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/releases/tags/${encodeURIComponent(tag)}`;
  let releaseRes;
  try {
    releaseRes = await fetchImpl(releaseApiUrl, {
      method: 'GET',
      headers: buildGithubApiHeaders(ghToken, 'application/vnd.github+json'),
    });
  } catch {
    return makeTextResponse(502, 'Upstream release lookup failed');
  }

  if (releaseRes.status === 404) {
    return makeTextResponse(404, 'Release channel not published yet');
  }
  if (!releaseRes.ok) {
    return makeTextResponse(502, `Upstream release API error (${releaseRes.status})`);
  }

  let releaseData;
  try {
    releaseData = await releaseRes.json();
  } catch {
    return makeTextResponse(502, 'Invalid upstream release payload');
  }

  const assets = Array.isArray(releaseData?.assets) ? releaseData.assets : [];
  const asset = assets.find((item) => item && item.name === route.fileName);
  if (!asset || !asset.id) {
    return makeTextResponse(404, 'Requested update file not found');
  }

  const contentType = route.kind === 'manifest'
    ? 'application/json; charset=utf-8'
    : 'application/vnd.android.package-archive';
  const cacheControl = route.kind === 'manifest'
    ? 'no-store, no-cache, must-revalidate'
    : route.channel === 'vault'
      ? 'private, max-age=31536000, immutable'
      : 'public, max-age=31536000, immutable';

  // Fast, S3-safe HEAD handling directly from verified Release asset metadata
  if (request.method === 'HEAD') {
    const headHeaders = {
      ...BASE_SECURITY_HEADERS,
      'Content-Type': contentType,
      'Cache-Control': cacheControl,
      'Accept-Ranges': 'bytes',
    };
    if (typeof asset.size === 'number' && asset.size >= 0) {
      headHeaders['Content-Length'] = String(asset.size);
    }
    if (route.channel === 'vault') {
      headHeaders.Vary = 'X-QiYi-Update-Token';
    }
    return new Response(null, { status: 200, headers: headHeaders });
  }

  // Step 2: Request private asset download URL without auto-forwarding GitHub Authorization to S3/Azure
  const assetApiUrl = `${GITHUB_API_BASE}/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/releases/assets/${encodeURIComponent(String(asset.id))}`;
  let assetRes;
  try {
    assetRes = await fetchImpl(assetApiUrl, {
      method: 'GET',
      headers: buildGithubApiHeaders(ghToken, 'application/octet-stream'),
      redirect: 'manual',
    });
  } catch {
    return makeTextResponse(502, 'Upstream asset lookup failed');
  }

  let upstream = assetRes;
  if (assetRes.status >= 300 && assetRes.status < 400) {
    const signedLocation = assetRes.headers.get('location');
    if (!signedLocation) {
      return makeTextResponse(502, 'Upstream asset redirect missing Location');
    }
    const downloadHeaders = {
      'User-Agent': 'QiYi-Android-Update-Worker/1.0',
    };
    const rawRange = (request.headers.get('range') || '').trim();
    if (rawRange && SAFE_RANGE_RE.test(rawRange)) {
      downloadHeaders.Range = rawRange;
    }
    try {
      // IMPORTANT: Never attach GitHub Authorization header to the pre-signed storage URL
      upstream = await fetchImpl(signedLocation, {
        method: 'GET',
        headers: downloadHeaders,
      });
    } catch {
      return makeTextResponse(502, 'Upstream binary download failed');
    }
  }

  if (!upstream.ok && upstream.status !== 206 && upstream.status !== 416) {
    return makeTextResponse(502, `Upstream binary fetch failed (${upstream.status})`);
  }

  const outHeaders = new Headers(BASE_SECURITY_HEADERS);
  outHeaders.set('Content-Type', contentType);
  outHeaders.set('Cache-Control', cacheControl);
  outHeaders.set('Accept-Ranges', 'bytes');
  if (route.channel === 'vault') {
    outHeaders.set('Vary', 'X-QiYi-Update-Token');
  }
  const passThroughHeaders = ['content-length', 'content-range', 'etag', 'last-modified'];
  for (const key of passThroughHeaders) {
    const val = upstream.headers.get(key);
    if (val) outHeaders.set(key, val);
  }
  if (!outHeaders.has('content-length') && upstream.status === 200 && typeof asset.size === 'number') {
    outHeaders.set('Content-Length', String(asset.size));
  }

  return new Response(upstream.body, {
    status: upstream.status,
    headers: outHeaders,
  });
}

export default {
  async fetch(request, env) {
    return handleUpdateRequest(request, env);
  },
};
