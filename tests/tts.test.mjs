import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startServer } from '../server.mjs';
import { writeStagedVaultFile } from '../lib/hidden-vault.mjs';
import { sanitizeTextForSpeech } from '../lib/tts.mjs';

function extractCookie(res) {
  const raw = res.headers.get('set-cookie');
  return raw ? raw.split(';')[0] : '';
}

async function jsonReq(url, path, { method = 'GET', body, cookie = '' } = {}) {
  const headers = { Accept: 'application/json' };
  if (cookie) headers.Cookie = cookie;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const res = await fetch(`${url}${path}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch {}
  return { status: res.status, headers: res.headers, json, text, cookie: extractCookie(res) };
}

test('sanitizeTextForSpeech strips stickers, citations, code blocks, URLs, and normalizes |||', () => {
  const raw = '宝宝早安 [1] ||| 快去吃饭啦 [表情:贴贴] ```js\nconsole.log(1)\n``` https://example.com/a';
  const cleaned = sanitizeTextForSpeech(raw);
  assert.equal(cleaned, '宝宝早安，快去吃饭啦');
});

test('Cloud TTS presets (SiliconFlow, MiniMax hex, Fish Audio), zero-SQLite key isolation, and vault persona voiceId', async () => {
  const tempRoot = mkdtempSync(join(tmpdir(), 'qiyi-tts-test-'));
  const dbPath = join(tempRoot, 'agent.sqlite');
  const vaultDir = join(tempRoot, 'vaults');
  const stagingDir = join(tempRoot, 'staging');
  const fakeMp3 = Buffer.from('4944330300000000000a54495432000000030000006869', 'hex');
  const calls = [];

  const mockFetch = async (endpoint, init = {}) => {
    const reqBody = JSON.parse(String(init.body || '{}'));
    calls.push({ endpoint: String(endpoint), headers: init.headers || {}, body: reqBody });

    if (String(endpoint).includes('minimaxi.com')) {
      if (reqBody.text.includes('触发错误')) {
        return new Response(JSON.stringify({
          base_resp: { status_code: 1004, status_msg: 'invalid voice_id' },
        }), { status: 200, headers: { 'Content-Type': 'application/json' } });
      }
      return new Response(JSON.stringify({
        base_resp: { status_code: 0, status_msg: 'success' },
        data: { audio: fakeMp3.toString('hex') },
      }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    return new Response(fakeMp3, {
      status: 200,
      headers: { 'Content-Type': 'audio/mpeg' },
    });
  };

  // Pre-seed a staged vault slot with a hidden persona
  const now = new Date().toISOString();
  writeStagedVaultFile(stagingDir, {
    slotId: 'secret-voice',
    vaultId: '小凌云语音测试',
    payload: {
      version: 1,
      slotId: 'secret-voice',
      persona: {
        id: 'vault-persona-secret-voice',
        name: '小凌云',
        description: '测试密室人设',
        systemPrompt: '你是小凌云。',
        tone: '软萌',
        greeting: '宝宝来啦',
        voiceId: 'speech:xly-initial-voice',
        createdAt: now,
        updatedAt: now,
      },
      documents: [],
      chunks: [],
      memories: [],
      stickers: [],
      conversations: [],
      messages: [],
    },
  });

  const app = await startServer({
    port: 0,
    dbPath,
    scheduler: false,
    modelOptions: { fetchImpl: mockFetch },
    vaultOptions: { vaultDir, stagingDir },
  });

  try {
    // Seal staged vault first
    const seal = await jsonReq(app.url, '/api/vault/seal-staged', {
      method: 'POST',
      body: { vaultId: '小凌云语音测试', password: 'SecretPass#123', confirmPassword: 'SecretPass#123' },
    });
    assert.equal(seal.status, 200);
    // Lock immediately so we test locked state first
    await jsonReq(app.url, '/api/vault/lock', { method: 'POST', cookie: seal.cookie, body: {} });
    // 1. Default bootstrap exposes TTS config without any key
    const boot0 = await jsonReq(app.url, '/api/bootstrap');
    assert.equal(boot0.status, 200);
    assert.equal(boot0.json.tts.provider, 'siliconflow');
    assert.equal(boot0.json.tts.voiceMode, 'normal');
    assert.equal(boot0.json.tts.hasApiKey, false);
    assert.equal('apiKey' in boot0.json.tts, false);

    // 2. Save SiliconFlow TTS key + voice_only mode -> key stays out of SQLite
    const secretKey = 'sk-tts-super-secret-999';
    const put1 = await jsonReq(app.url, '/api/tts/settings', {
      method: 'PUT',
      body: {
        provider: 'siliconflow',
        apiKey: secretKey,
        defaultVoice: 'speech:global-default',
        voiceMode: 'voice_only',
        autoPlay: true,
        speed: 1.1,
      },
    });
    assert.equal(put1.status, 200);
    assert.equal(put1.json.tts.hasApiKey, true);
    assert.equal(put1.json.tts.voiceMode, 'voice_only');
    assert.equal(put1.json.tts.autoPlay, true);
    assert.equal(put1.json.tts.speed, 1.1);
    assert.equal(existsSync(join(tempRoot, 'tts-key.local')), true);

    // Verify zero API key leakage into agent.sqlite
    const dbRaw = readFileSync(dbPath);
    assert.equal(dbRaw.includes(Buffer.from(secretKey, 'utf8')), false);

    // 3. Locked vault persona cannot be synthesized (403)
    const lockedRes = await fetch(`${app.url}/api/tts/synthesize`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ text: '宝宝在干嘛', personaId: 'vault-persona-secret-voice' }),
    });
    assert.equal(lockedRes.status, 403);

    // 4. Unlock vault -> synthesize resolves vault persona's encrypted voiceId!
    const unlock = await jsonReq(app.url, '/api/vault/unlock', {
      method: 'POST',
      body: { vaultId: '小凌云语音测试', password: 'SecretPass#123' },
    });
    assert.equal(unlock.status, 200);
    const cookie = unlock.cookie;
    assert.ok(cookie);

    const synthSf = await fetch(`${app.url}/api/tts/synthesize`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Cookie: cookie },
      body: JSON.stringify({ text: '宝宝早安 [表情:抱抱]', personaId: 'vault-persona-secret-voice' }),
    });
    assert.equal(synthSf.status, 200);
    assert.equal(synthSf.headers.get('content-type'), 'audio/mpeg');
    const sfBytes = Buffer.from(await synthSf.arrayBuffer());
    assert.deepEqual(sfBytes, fakeMp3);
    assert.equal(calls.at(-1).endpoint, 'https://api.siliconflow.cn/v1/audio/speech');
    assert.equal(calls.at(-1).headers.Authorization, `Bearer ${secretKey}`);
    assert.equal(calls.at(-1).body.voice, 'speech:xly-initial-voice');
    assert.equal(calls.at(-1).body.input, '宝宝早安');

    // 5. Update unlocked vault persona's voiceId -> persists into .vault.enc and NOT into agent.sqlite
    const updPersona = await jsonReq(app.url, '/api/personas/vault-persona-secret-voice', {
      method: 'PUT',
      cookie,
      body: {
        name: '小凌云',
        description: '测试密室人设',
        systemPrompt: '你是小凌云。',
        tone: '软萌',
        greeting: '宝宝来啦',
        voiceId: 'minimax-cloned-xly-01',
      },
    });
    assert.equal(updPersona.status, 200);
    assert.equal(updPersona.json.persona.voiceId, 'minimax-cloned-xly-01');
    assert.equal(readFileSync(dbPath).includes(Buffer.from('minimax-cloned-xly-01', 'utf8')), false);

    // 6. Switch provider to MiniMax -> verifies hex decode + voice_setting.voice_id + error guard
    const putMm = await jsonReq(app.url, '/api/tts/settings', {
      method: 'PUT',
      body: { provider: 'minimax' },
    });
    assert.equal(putMm.status, 200);
    assert.equal(putMm.json.tts.baseUrl, 'https://api.minimaxi.com/v1/t2a_v2');

    const synthMm = await fetch(`${app.url}/api/tts/synthesize`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Cookie: cookie },
      body: JSON.stringify({ text: '想你啦', personaId: 'vault-persona-secret-voice' }),
    });
    assert.equal(synthMm.status, 200);
    assert.deepEqual(Buffer.from(await synthMm.arrayBuffer()), fakeMp3);
    assert.equal(calls.at(-1).body.voice_setting.voice_id, 'minimax-cloned-xly-01');

    const synthMmErr = await fetch(`${app.url}/api/tts/synthesize`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Cookie: cookie },
      body: JSON.stringify({ text: '触发错误', personaId: 'vault-persona-secret-voice' }),
    });
    assert.equal(synthMmErr.status, 502);

    // 7. Switch provider to Fish Audio -> verifies model header + reference_id
    const putFish = await jsonReq(app.url, '/api/tts/settings', {
      method: 'PUT',
      body: { provider: 'fish', model: 's3-pro' },
    });
    assert.equal(putFish.status, 200);
    const synthFish = await fetch(`${app.url}/api/tts/synthesize`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Cookie: cookie },
      body: JSON.stringify({ text: '晚安呀', personaId: 'vault-persona-secret-voice' }),
    });
    assert.equal(synthFish.status, 200);
    assert.equal(calls.at(-1).headers.model, 's3-pro');
    assert.equal(calls.at(-1).body.reference_id, 'minimax-cloned-xly-01');

    // 8. Lock & re-unlock vault -> updated voiceId persisted across encryption cycle!
    await jsonReq(app.url, '/api/vault/lock', { method: 'POST', cookie, body: {} });
    const reUnlock = await jsonReq(app.url, '/api/vault/unlock', {
      method: 'POST',
      cookie,
      body: { vaultId: '小凌云语音测试', password: 'SecretPass#123' },
    });
    assert.equal(reUnlock.status, 200);
    const bootAfter = await jsonReq(app.url, '/api/bootstrap', { cookie: reUnlock.cookie || cookie });
    const reloaded = bootAfter.json.personas.find(p => p.id === 'vault-persona-secret-voice');
    assert.equal(reloaded?.voiceId, 'minimax-cloned-xly-01');

    // 9. Clear TTS key -> synthesize fails cleanly with 400
    const cleared = await jsonReq(app.url, '/api/tts/settings', {
      method: 'PUT',
      body: { clearApiKey: true },
    });
    assert.equal(cleared.json.tts.hasApiKey, false);
    const noKeyRes = await fetch(`${app.url}/api/tts/synthesize`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ text: '测试' }),
    });
    assert.equal(noKeyRes.status, 400);
  } finally {
    await app.close();
    rmSync(tempRoot, { recursive: true, force: true });
  }
});
