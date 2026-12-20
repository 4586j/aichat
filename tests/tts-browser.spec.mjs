import { test, expect } from '@playwright/test';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startServer } from '../server.mjs';

const FAKE_MP3 = Buffer.from('4944330300000000000a54495432000000030000006869', 'hex');

test('Cloud TTS E2E: provider presets, normal play button, WeChat green voice bars, transcript toggle, night theme, and 390px mobile', async ({ page }) => {
  const workDir = mkdtempSync(join(tmpdir(), 'qiyi-tts-e2e-'));
  const ttsCalls = [];

  const mockFetch = async (endpoint, init = {}) => {
    const urlStr = String(endpoint);
    const body = JSON.parse(String(init.body || '{}'));
    if (urlStr.includes('/chat/completions')) {
      return new Response(JSON.stringify({
        choices: [{ message: { content: '在沙发上窝着呢 ||| 宝宝下班了吗' } }],
        usage: { prompt_tokens: 12, completion_tokens: 16, total_tokens: 28 },
      }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    }
    ttsCalls.push({ urlStr, headers: init.headers || {}, body });
    return new Response(FAKE_MP3, {
      status: 200,
      headers: { 'Content-Type': 'audio/mpeg' },
    });
  };

  const app = await startServer({
    port: 0,
    dbPath: join(workDir, 'agent.sqlite'),
    scheduler: false,
    modelOptions: { apiKey: 'test-chat-key', fetchImpl: mockFetch },
    vaultOptions: { vaultDir: join(workDir, 'vaults') },
  });

  const consoleErrors = [];
  page.on('pageerror', err => consoleErrors.push(err.message));

  try {
    app.store.saveSettings({
      baseUrl: 'https://api.example.com/v1',
      model: 'mock-model',
      criticEnabled: false,
      agentMaxSteps: 0,
    });

    await page.setViewportSize({ width: 1280, height: 800 });
    await page.goto(`${app.url}/#settings`);

    // 1. Verify provider preset switching & save TTS settings
    await expect(page.locator('#settings-tts-card')).toBeVisible();
    await page.selectOption('#tts-provider', 'minimax');
    await expect(page.locator('#tts-baseUrl')).toHaveValue('https://api.minimaxi.com/v1/t2a_v2');
    await expect(page.locator('#tts-model')).toHaveValue('speech-02-hd');

    await page.selectOption('#tts-provider', 'fish');
    await expect(page.locator('#tts-baseUrl')).toHaveValue('https://api.fish.audio/v1/tts');
    await expect(page.locator('#tts-model')).toHaveValue('s3-pro');

    await page.selectOption('#tts-provider', 'siliconflow');
    await expect(page.locator('#tts-baseUrl')).toHaveValue('https://api.siliconflow.cn/v1/audio/speech');
    await page.fill('#tts-defaultVoice', 'speech:test-voice-528');
    await page.fill('#tts-apiKey', 'sk-tts-e2e-secret');
    await page.click('[data-action="save-tts-settings"]');
    await expect(page.locator('#tts-apiKey')).toHaveValue('');

    // 2. Chat in Normal mode -> sends reply with |||, renders text + 听语音 button
    await page.goto(`${app.url}/#chat`);
    await page.fill('#chat-input', '老婆在干啥');
    await page.click('#chat-form button[type="submit"]');
    await expect(page.locator('.companion-bubble')).toHaveCount(2, { timeout: 10000 });
    await expect(page.locator('.tts-play-btn').first()).toBeVisible();
    await expect(page.locator('.tts-play-btn').first()).toContainText('听语音');

    // 3. Toggle to Pure Voice Mode (WeChat green voice bars) from chat toolbar
    await page.click('#toggle-voice-mode');
    await expect(page.locator('#toggle-voice-mode')).toContainText('纯语音');
    const voiceBars = page.locator('.wechat-voice-bar');
    await expect(voiceBars).toHaveCount(2);
    await expect(page.locator('.wechat-voice-transcript')).toHaveCount(0);

    // 4. Toggle 转文字 / 收起文字
    await page.locator('.wechat-voice-toggle').first().click();
    await expect(page.locator('.wechat-voice-transcript')).toHaveCount(1);
    await expect(page.locator('.wechat-voice-transcript').first()).toContainText('在沙发上窝着呢');
    await page.locator('.wechat-voice-toggle').first().click();
    await expect(page.locator('.wechat-voice-transcript')).toHaveCount(0);

    // 5. Click voice bar -> triggers POST /api/tts/synthesize -> hits SiliconFlow mock
    await voiceBars.first().click();
    await expect.poll(() => ttsCalls.length, { timeout: 5000 }).toBe(1);
    expect(ttsCalls[0].body.voice).toBe('speech:test-voice-528');
    expect(ttsCalls[0].body.input).toBe('在沙发上窝着呢');

    // 6. Verify 390px mobile viewport + night theme have zero horizontal overflow
    await page.setViewportSize({ width: 390, height: 844 });
    await page.evaluate(() => { document.documentElement.dataset.gardenTheme = 'night'; });
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    expect(overflow).toBeLessThanOrEqual(1);

    // 7. Toggle back to Normal mode -> text bubbles return
    await page.click('#toggle-voice-mode');
    await expect(page.locator('.companion-bubble')).toHaveCount(2);
    expect(consoleErrors).toEqual([]);
  } finally {
    await app.close();
    rmSync(workDir, { recursive: true, force: true });
  }
});
