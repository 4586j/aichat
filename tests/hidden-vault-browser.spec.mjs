import { test, expect } from '@playwright/test';
import { existsSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startServer } from '../server.mjs';
import { writeStagedVaultFile } from '../lib/hidden-vault.mjs';

function makePayload(slotId, name, docTitle, docBody) {
  const now = new Date().toISOString();
  const docId = `doc-${slotId}-1`;
  return {
    version: 1,
    slotId,
    persona: {
      id: `vault-persona-${slotId}`,
      name,
      description: `${name}专属隐藏人设`,
      systemPrompt: `你是${name}。`,
      tone: '亲切自然',
      greeting: `你好，我是${name}。`,
      avatar: '',
      model: '',
      createdAt: now,
    },
    documents: [
      { id: docId, name: docTitle, format: 'md', charCount: docBody.length, chunkCount: 1, createdAt: now },
    ],
    chunks: [
      { id: `chunk-${slotId}-1`, documentId: docId, chunkIndex: 1, content: docBody, headingPath: docTitle },
    ],
    stickers: [],
    conversations: [],
    messages: [],
    memories: [],
  };
}

test('hidden vault E2E: seal, dual independent unlock, isolated knowledge, zero localStorage leak, night theme, mobile 390px, and lock', async ({ page }) => {
  const workDir = mkdtempSync(join(tmpdir(), 'qiyi-vault-e2e-'));
  const vaultDir = join(workDir, 'vaults');
  const stagingDir = join(workDir, 'staging');
  const stagedA = writeStagedVaultFile(stagingDir, {
    slotId: 'xiaolingyun',
    vaultId: '小凌云',
    payload: makePayload('xiaolingyun', '小凌云', '小凌云的专属日记.md', '暗号一：桂花拿铁与晚霞。'),
  });
  const stagedB = writeStagedVaultFile(stagingDir, {
    slotId: 'author-avatar',
    vaultId: '作者的分身',
    payload: makePayload('author-avatar', '作者的分身', '分身专属笔记.md', '暗号二：凌晨两点重构代码。'),
  });

  const app = await startServer({
    port: 0,
    dbPath: join(workDir, 'agent.sqlite'),
    scheduler: false,
    vaultOptions: { vaultDir, stagingDir },
  });

  try {
    await page.setViewportSize({ width: 1366, height: 768 });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.goto(`${app.url}/#chat`);
    await expect(page.locator('#vault-entry-btn')).toBeVisible();
    await expect(page.locator('#vault-quick-lock-btn')).toBeHidden();

    // Hidden personas must NOT appear before unlock
    await expect(page.locator('#chat-persona')).not.toContainText('小凌云');
    await expect(page.locator('#chat-persona')).not.toContainText('作者的分身');

    // Open vault dialog via subtle topbar seal button
    await page.locator('#vault-entry-btn').click();
    await expect(page.locator('#editor-dialog')).toBeVisible();

    // Entering staged ID triggers first-time sealing flow
    await page.locator('#vault-id').fill('小凌云');
    await page.locator('#vault-password').fill('temp-probe');
    await page.locator('#dialog-submit').click();

    await expect(page.locator('#dialog-title')).toContainText('首次加密封存');
    await expect(page.locator('#vault-id')).toHaveValue('小凌云');
    await page.locator('#vault-password').fill('LingYun#2026');
    await page.locator('#vault-password-confirm').fill('LingYun#2026');
    await page.locator('#dialog-submit').click();

    // Dialog closes, persona activates, staging file erased, quick lock appears
    await expect(page.locator('#editor-dialog')).toBeHidden();
    await expect(page.locator('#vault-quick-lock-btn')).toBeVisible();
    await expect(page.locator('#chat-persona')).toContainText('小凌云');
    await expect(page.locator('#chat-persona')).not.toContainText('作者的分身');
    expect(existsSync(stagedA)).toBe(false);
    expect(existsSync(stagedB)).toBe(true);

    // localStorage must NOT contain hidden persona ID
    const lsDump = await page.evaluate(() => JSON.stringify(localStorage));
    expect(lsDump).not.toContain('vault-persona-xiaolingyun');
    expect(lsDump).not.toContain('小凌云');

    // Switch to Knowledge page: isolated vault knowledge works and never leaks to public scope
    await page.goto(`${app.url}/#knowledge`);
    await expect(page.locator('.vault-scope-bar')).toBeVisible();
    await expect(page.locator('.document-list')).toContainText('小凌云的专属日记.md');
    await page.locator('#knowledge-query').fill('桂花拿铁');
    await page.locator('#knowledge-form button[type="submit"]').click();
    await expect(page.locator('.search-result')).toContainText('桂花拿铁与晚霞');

    // Switch to Public scope: hidden doc disappears and search returns 0
    await page.getByRole('button', { name: '公共知识库', exact: true }).click();
    await expect(page.locator('.document-list')).not.toContainText('小凌云的专属日记.md');
    await page.locator('#knowledge-query').fill('桂花拿铁');
    await page.locator('#knowledge-form button[type="submit"]').click();
    await expect(page.locator('.search-result')).toContainText('暂未找到相关片段');

    // Verify Night theme has no hardcoded #ffffff white leaks on vault dialog/scope bar
    await page.goto(`${app.url}/#settings`);
    await page.getByRole('button', { name: '夜雨', exact: true }).click();
    await page.locator('#vault-entry-btn').click();
    const dialogBg = await page.evaluate(() => getComputedStyle(document.querySelector('.vault-slot-card')).backgroundColor);
    expect(dialogBg).not.toBe('rgb(255, 255, 255)');

    // Lock all vaults from dialog
    await page.getByRole('button', { name: '一键全部锁定', exact: true }).click();
    await expect(page.locator('#vault-quick-lock-btn')).toBeHidden();
    await page.goto(`${app.url}/#chat`);
    await expect(page.locator('#chat-persona')).not.toContainText('小凌云');

    // Mobile 390px viewport: no horizontal overflow and vault entry accessible on Personas page
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(`${app.url}/#personas`);
    await expect(page.getByRole('button', { name: '私园密室', exact: true })).toBeVisible();
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
    expect(overflow).toBeLessThanOrEqual(1);
    const closedDialogDisplay = await page.evaluate(() => getComputedStyle(document.querySelector('#editor-dialog')).display);
    expect(closedDialogDisplay).toBe('none');
  } finally {
    await app.close();
    rmSync(workDir, { recursive: true, force: true });
  }
});
