import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { startServer } from '../server.mjs';
import { writeStagedVaultFile } from '../lib/hidden-vault.mjs';

const TINY_PNG_B64 = Buffer.from(
  '89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000d49444154789c6360f8cf000002050102a71d3e3f0000000049454e44ae426082',
  'hex'
).toString('base64');

function extractCookie(res) {
  const raw = res.headers.get('set-cookie');
  if (!raw) return '';
  return raw.split(';')[0];
}

async function req(url, path, { method = 'GET', body, cookie = '' } = {}) {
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

function makeStagedPayload(slotId, name, docTitle, docBody, stickerId, stickerName) {
  const now = new Date().toISOString();
  const docId = `doc-${slotId}-1`;
  return {
    version: 1,
    slotId,
    persona: {
      id: `vault-persona-${slotId}`,
      name,
      description: `${name}的专属描述`,
      systemPrompt: `你是${name}，只知道自己的私密记忆。`,
      tone: '温柔自然',
      greeting: `嗨，我是${name}。`,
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
    stickers: [
      {
        id: stickerId,
        name: stickerName,
        description: `${name}的专属表情`,
        tags: '专属 开心',
        mime: 'image/png',
        dataBase64: TINY_PNG_B64,
        animated: false,
        builtin: false,
        enabled: true,
        scene: 'general',
        intensity: 2,
        createdAt: now,
      },
    ],
    conversations: [],
    messages: [],
    memories: [],
  };
}

test('hidden vault: AES-256-GCM sealing, dual independent passwords, strict isolation, persistence and zero SQLite leakage', async () => {
  const workDir = mkdtempSync(join(tmpdir(), 'qiyi-vault-test-'));
  const vaultDir = join(workDir, 'vaults');
  const stagingDir = join(workDir, 'staging');
  const seenPrompts = [];

  const mockFetch = async (_url, init) => {
    const payload = JSON.parse(init.body);
    seenPrompts.push(payload.messages);
    return new Response(JSON.stringify({
      choices: [{ message: { content: '收到啦，我记得我们的专属约定。' } }],
      usage: { prompt_tokens: 10, completion_tokens: 10, total_tokens: 20 },
    }), { status: 200, headers: { 'Content-Type': 'application/json' } });
  };

  try {
    const stagedA = writeStagedVaultFile(stagingDir, {
      slotId: 'xiaolingyun',
      vaultId: '小凌云',
      payload: makeStagedPayload(
        'xiaolingyun',
        '小凌云',
        '小凌云专属记忆.md',
        '秘密暗号A：六月海边烟花与草莓蛋糕。',
        'vault-stk-a1',
        '小凌云贴贴'
      ),
    });
    const stagedB = writeStagedVaultFile(stagingDir, {
      slotId: 'author-avatar',
      vaultId: '作者的分身',
      payload: makeStagedPayload(
        'author-avatar',
        '作者的分身',
        '作者分身记忆.md',
        '秘密暗号B：深夜写代码与热美式咖啡。',
        'vault-stk-b1',
        '分身比心'
      ),
    });
    assert.ok(existsSync(stagedA));
    assert.ok(existsSync(stagedB));

    const app = await startServer({
      port: 0,
      dbPath: join(workDir, 'agent.sqlite'),
      scheduler: false,
      modelOptions: { apiKey: 'test-key', fetchImpl: mockFetch },
      vaultOptions: { vaultDir, stagingDir },
    });

    try {
      app.store.saveSettings({ baseUrl: 'https://api.example.com/v1', model: 'mock-model', criticEnabled: false, agentMaxSteps: 0 });

      // Import a public document to verify zero cross-leakage
      const pubDocRes = await req(app.url, '/api/documents', {
        method: 'POST',
        body: { name: 'public-note.md', data: Buffer.from('公开文档内容：普通项目规划。', 'utf8').toString('base64') },
      });
      assert.equal(pubDocRes.status, 200);

      // 1. Before unlock: bootstrap, sticker, search, backup must show ZERO hidden items
      const boot0 = await req(app.url, '/api/bootstrap');
      assert.equal(boot0.status, 200);
      assert.equal(boot0.json.personas.some(p => p.name === '小凌云' || p.name === '作者的分身'), false);
      assert.equal(boot0.json.documents.some(d => d.name.includes('小凌云') || d.name.includes('作者分身')), false);
      assert.equal(boot0.json.vault.hasStaged, true);
      assert.equal(boot0.json.vault.unlocked.length, 0);

      const lockedImg = await fetch(`${app.url}/api/media/sticker-image?id=vault-stk-a1`);
      assert.equal(lockedImg.status, 404);

      // 2. Unlocking staged ID before sealing prompts needsSeal without leaking secrets
      const probeStaged = await req(app.url, '/api/vault/unlock', {
        method: 'POST',
        body: { vaultId: '小凌云', password: 'any-password' },
      });
      assert.equal(probeStaged.status, 200);
      assert.equal(probeStaged.json.needsSeal, true);

      // 3. Seal A and B with two distinct independent passwords
      const sealA = await req(app.url, '/api/vault/seal-staged', {
        method: 'POST',
        body: { vaultId: '小凌云', password: 'Pass-A-2026!', confirmPassword: 'Pass-A-2026!' },
      });
      assert.equal(sealA.status, 200);
      assert.equal(sealA.json.persona.name, '小凌云');
      assert.ok(sealA.cookie.startsWith('qiyi_vault='));
      // Staged plaintext file for A must be erased!
      assert.equal(existsSync(stagedA), false);
      assert.equal(existsSync(stagedB), true);

      // Verify disk ciphertext and manifest contain NO plaintext ID, NO password, NO secret keywords
      const manifestRaw = readFileSync(join(vaultDir, 'manifest.json'), 'utf8');
      assert.equal(manifestRaw.includes('小凌云'), false);
      assert.equal(manifestRaw.includes('Pass-A-2026!'), false);
      const encRaw = readFileSync(join(vaultDir, 'xiaolingyun.vault.enc'));
      assert.equal(encRaw.subarray(0, 4).toString('ascii'), 'QYV2');
      assert.equal(encRaw.toString('utf8').includes('草莓蛋糕'), false);
      assert.equal(encRaw.toString('utf8').includes('小凌云'), false);

      // Export encrypted QYV2 file for mobile works when unlocked, 403 when locked
      const exportOk = await fetch(`${app.url}/api/vault/export?slotId=xiaolingyun`, { headers: { Cookie: sealA.cookie } });
      assert.equal(exportOk.status, 200);
      const exportBytes = Buffer.from(await exportOk.arrayBuffer());
      assert.equal(exportBytes.subarray(0, 4).toString('ascii'), 'QYV2');
      const exportDenied = await fetch(`${app.url}/api/vault/export?slotId=xiaolingyun`);
      assert.equal(exportDenied.status, 403);

      // Seal B in a separate browser session (independent cookie)
      const sealB = await req(app.url, '/api/vault/seal-staged', {
        method: 'POST',
        body: { vaultId: '作者的分身', password: 'Pass-B-9999!', confirmPassword: 'Pass-B-9999!' },
      });
      assert.equal(sealB.status, 200);
      assert.equal(sealB.json.persona.name, '作者的分身');
      assert.equal(existsSync(stagedB), false);

      const cookieA = sealA.cookie;
      const cookieB = sealB.cookie;

      // 4. Session A sees ONLY A (not B); Session B sees ONLY B (not A)
      const bootA = await req(app.url, '/api/bootstrap', { cookie: cookieA });
      assert.equal(bootA.json.personas.some(p => p.name === '小凌云'), true);
      assert.equal(bootA.json.personas.some(p => p.name === '作者的分身'), false);
      assert.equal(bootA.json.documents.some(d => d.name === '小凌云专属记忆.md'), true);
      assert.equal(bootA.json.documents.some(d => d.name === '作者分身记忆.md'), false);

      const bootB = await req(app.url, '/api/bootstrap', { cookie: cookieB });
      assert.equal(bootB.json.personas.some(p => p.name === '作者的分身'), true);
      assert.equal(bootB.json.personas.some(p => p.name === '小凌云'), false);

      // Cross-slot knowledge search is forbidden
      const crossSearch = await req(app.url, '/api/knowledge/search', {
        method: 'POST',
        cookie: cookieA,
        body: { query: '美式咖啡', vaultSlotId: 'author-avatar' },
      });
      assert.equal(crossSearch.status, 403);

      // Public knowledge search never leaks hidden chunks
      const pubSearch = await req(app.url, '/api/knowledge/search', {
        method: 'POST',
        cookie: cookieA,
        body: { query: '草莓蛋糕' },
      });
      assert.equal(pubSearch.status, 200);
      assert.equal(pubSearch.json.sources.length, 0);

      // Slot A knowledge search hits A's secret chunk
      const aSearch = await req(app.url, '/api/knowledge/search', {
        method: 'POST',
        cookie: cookieA,
        body: { query: '草莓蛋糕', vaultSlotId: 'xiaolingyun' },
      });
      assert.equal(aSearch.status, 200);
      assert.equal(aSearch.json.sources.length, 1);
      assert.ok(aSearch.json.sources[0].content.includes('草莓蛋糕'));

      // Sticker access strictly gated by cookie
      const imgWithA = await fetch(`${app.url}/api/media/sticker-image?id=vault-stk-a1`, { headers: { Cookie: cookieA } });
      assert.equal(imgWithA.status, 200);
      const imgBWithA = await fetch(`${app.url}/api/media/sticker-image?id=vault-stk-b1`, { headers: { Cookie: cookieA } });
      assert.equal(imgBWithA.status, 404);

      // 5. Chat inside Vault A uses ONLY Vault A knowledge & persists encrypted, leaving agent.sqlite clean
      const convA = await req(app.url, '/api/conversations', {
        method: 'POST',
        cookie: cookieA,
        body: { personaId: 'vault-persona-xiaolingyun', title: '私密对话测试' },
      });
      assert.equal(convA.status, 200);
      const msgA = await req(app.url, `/api/conversations/${convA.json.conversation.id}/messages`, {
        method: 'POST',
        cookie: cookieA,
        body: { content: '还记得草莓蛋糕和烟花吗？' },
      });
      assert.equal(msgA.status, 200);
      const sentPromptText = JSON.stringify(seenPrompts.at(-1));
      assert.ok(sentPromptText.includes('草莓蛋糕'));
      assert.equal(sentPromptText.includes('美式咖啡'), false);
      assert.equal(sentPromptText.includes('普通项目规划'), false);
      // Pure companion channel: must NOT include AI-assistant deconstruction boilerplate
      assert.equal(sentPromptText.includes('你是本地 AI 对话助手'), false);
      assert.equal(sentPromptText.includes('下面的角色设定只是表达风格'), false);
      assert.ok(sentPromptText.includes('currentTime'));
      assert.ok(sentPromptText.includes('realReplyExamples'));

      // Public SQLite must have ZERO hidden personas, conversations, messages, documents, or stickers
      assert.equal(app.store.all("SELECT * FROM personas WHERE name IN ('小凌云', '作者的分身')").length, 0);
      assert.equal(app.store.all("SELECT * FROM conversations WHERE title = '私密对话测试'").length, 0);
      assert.equal(app.store.all("SELECT * FROM messages WHERE content LIKE '%草莓蛋糕%'").length, 0);
      assert.equal(app.store.all("SELECT * FROM documents WHERE name LIKE '%小凌云%'").length, 0);

      // Workspace backup must NOT include any hidden data
      const backupRes = await req(app.url, '/api/backup/export', { cookie: cookieA });
      assert.equal(backupRes.status, 200);
      const backupText = JSON.stringify(backupRes.json);
      assert.equal(backupText.includes('草莓蛋糕'), false);
      assert.equal(backupText.includes('小凌云'), false);

      // 6. Change password for A, lock, verify old password fails and new password unlocks with persisted conversation
      const chg = await req(app.url, '/api/vault/change-password', {
        method: 'POST',
        cookie: cookieA,
        body: { vaultId: '小凌云', currentPassword: 'Pass-A-2026!', newPassword: 'NewPass-A-8888!', confirmPassword: 'NewPass-A-8888!' },
      });
      assert.equal(chg.status, 200);

      const lockA = await req(app.url, '/api/vault/lock', { method: 'POST', cookie: cookieA, body: {} });
      assert.equal(lockA.status, 200);

      // Wrong password (old password) fails with 401
      const wrongUnlock = await req(app.url, '/api/vault/unlock', {
        method: 'POST',
        body: { vaultId: '小凌云', password: 'Pass-A-2026!' },
      });
      assert.equal(wrongUnlock.status, 401);

      // Cross password (B's password on A's ID) fails with 401
      const crossPwd = await req(app.url, '/api/vault/unlock', {
        method: 'POST',
        body: { vaultId: '小凌云', password: 'Pass-B-9999!' },
      });
      assert.equal(crossPwd.status, 401);

      // New password unlocks and restores persisted conversation & messages
      const reopenA = await req(app.url, '/api/vault/unlock', {
        method: 'POST',
        body: { vaultId: '小凌云', password: 'NewPass-A-8888!' },
      });
      assert.equal(reopenA.status, 200);
      const restoredConv = await req(app.url, `/api/conversations/${convA.json.conversation.id}`, { cookie: reopenA.cookie });
      assert.equal(restoredConv.status, 200);
      assert.equal(restoredConv.json.messages.length, 2);
      assert.ok(restoredConv.json.messages[0].content.includes('草莓蛋糕'));
    } finally {
      await app.close();
    }
  } finally {
    rmSync(workDir, { recursive: true, force: true });
  }
});

test('companion mode detects explicit meal slots and cleans stacked citations idempotently', async () => {
  const { detectLifestyleIntent, cleanCompanionReply } = await import('../lib/companion-mode.mjs');
  const morning = new Date(2026, 11, 20, 8, 5, 0);
  const evening = new Date(2026, 11, 20, 19, 30, 0);

  const dinnerAtMorning = detectLifestyleIntent('那赶紧多躺会儿，晚上想吃啥呀', morning);
  assert.equal(dinnerAtMorning?.targetSlot, '晚饭正餐');
  assert.ok(dinnerAtMorning?.domains.includes('food'));

  assert.equal(detectLifestyleIntent('明早想吃啥早饭', evening)?.targetSlot, '早餐');
  assert.equal(detectLifestyleIntent('量子纠缠公式怎么推导', evening), null);

  const cleaned = cleanCompanionReply('王者否 [1][表情:趴桌发呆]。 ||| 晚饭吃火锅 [1][2] ||| ');
  assert.equal(cleaned, '王者否。\n|||\n晚饭吃火锅');
  assert.equal(cleanCompanionReply(cleaned), cleaned);
});

test('dual modes: companion helper light tools + read-only sub-agent, 0-tool toggle, vault offline isolation, and full agent mode', async () => {
  const { createStore } = await import('../lib/store.mjs');
  const { createService } = await import('../lib/service.mjs');
  const { normalizeConversationMode } = await import('../lib/companion-mode.mjs');

  assert.equal(normalizeConversationMode('agent', 'vault-persona-xly'), 'chat');
  assert.equal(normalizeConversationMode('chat', 'normal-1'), 'chat');
  assert.equal(normalizeConversationMode('agent', 'normal-1'), 'agent');
  assert.equal(normalizeConversationMode(undefined, 'normal-1'), 'agent');

  const seenBodies = [];
  let scriptIdx = 0;
  const scriptedResponses = [
    // Turn 1a (Companion calls ask_agent_helper)
    {
      choices: [{
        message: {
          role: 'assistant',
          content: '',
          tool_calls: [{ id: 'tc-helper-1', type: 'function', function: { name: 'ask_agent_helper', arguments: JSON.stringify({ goal: '算一下 128 * 1.25 是多少' }) } }],
        },
        finish_reason: 'tool_calls',
      }],
    },
    // Turn 1b (Isolated read-only sub-agent executes calculator)
    {
      choices: [{
        message: {
          role: 'assistant',
          content: '',
          tool_calls: [{ id: 'tc-sub-1', type: 'function', function: { name: 'calculator', arguments: JSON.stringify({ expression: '128 * 1.25' }) } }],
        },
        finish_reason: 'tool_calls',
      }],
    },
    // Turn 1c (Sub-agent finishes factual brief)
    {
      choices: [{ message: { role: 'assistant', content: '计算核实结果：128 * 1.25 = 160。' } }],
    },
    // Turn 1d (Front-stage companion rephrases in warm WeChat bubble tone)
    {
      choices: [{ message: { role: 'assistant', content: '刚帮你算好啦 [1] ||| 128 乘 1.25 是 160 呀' } }],
    },
    // Turn 2 (companionHelperEnabled = false -> 0 tools)
    {
      choices: [{ message: { role: 'assistant', content: '那就先歇会儿 ||| 陪你随便聊聊' } }],
    },
    // Turn 3 (Agent mode -> full tools)
    {
      choices: [{ message: { role: 'assistant', content: '已完成数据分析准备。' } }],
    },
  ];
  const fakeFetch = async (_url, init) => {
    const body = JSON.parse(init.body);
    seenBodies.push(body);
    const payload = scriptedResponses[scriptIdx++] || { choices: [{ message: { role: 'assistant', content: '好的' } }] };
    return new Response(JSON.stringify(payload), { status: 200, headers: { 'content-type': 'application/json' } });
  };
  const store = createStore(':memory:');
  try {
    const api = createService(store, {
      fetchImpl: fakeFetch,
      apiKey: 'test-key',
      baseUrl: 'https://api.example.com/v1',
      model: 'mock-model',
    });
    api.updateSettings({ baseUrl: 'https://api.example.com/v1', model: 'mock-model', criticEnabled: false, companionHelperEnabled: true });
    const personaId = api.bootstrap().personas[0].id;

    // 1. Companion chat with companionHelperEnabled=true: curated light tools + ask_agent_helper sub-agent
    const { conversation: chatConv } = api.createConversation({ personaId, mode: 'chat', title: '日常聊天' });
    assert.equal(chatConv.mode, 'chat');
    const chatRes = await api.sendMessage(chatConv.id, { content: '帮我核对一下 128 乘 1.25 是多少呀' });
    const companionFirstTools = (seenBodies[0].tools || []).map(t => t.function.name).sort();
    assert.deepEqual(companionFirstTools, ['ask_agent_helper', 'calculator', 'date_calculator', 'get_system_time']);
    assert.ok(seenBodies[0].messages[0].content.includes('微信式私聊'));
    // Sub-agent ran in isolated context with read-only tools and returned brief to front-stage companion
    assert.ok(seenBodies[1].messages[0].content.includes('独立只读后台 Agent 子代理'));
    assert.equal(chatRes.message.content, '刚帮你算好啦\n|||\n128 乘 1.25 是 160 呀');
    assert.deepEqual(chatRes.sources, []);
    assert.equal(chatRes.message.responseBehavior?.agentTrace?.steps?.[0]?.tool, 'ask_agent_helper');

    // Branch preserves 'chat' mode
    const { conversation: chatBranch } = api.branchConversation(chatConv.id, { upToMessageId: chatRes.message.id });
    assert.equal(chatBranch.mode, 'chat');

    // 2. Disabling companionHelperEnabled drops back to strict 0 tools
    api.updateSettings({ companionHelperEnabled: false });
    await api.sendMessage(chatConv.id, { content: '今天好累呀' });
    assert.equal(seenBodies.at(-1).tools, undefined);

    // 3. Vault persona NEVER gets ask_agent_helper even when companionHelperEnabled=true
    api.updateSettings({ companionHelperEnabled: true });
    const { buildTurnContext } = await import('../lib/turn-pipeline.mjs');
    const vaultCtx = buildTurnContext({
      store,
      model: api.model,
      knowledge: api.knowledge,
      memory: api.memory,
      guides: api.guides,
      media: api.media,
      chatState: api.chatState,
      responsePolicy: api.responsePolicy,
      toolRegistry: api.toolRegistry,
      personaId: 'vault-persona-xiaolingyun',
      content: '现在几点啦',
      conversationMode: 'chat',
    });
    const vaultToolNames = (vaultCtx.tools || []).map(t => t.function.name).sort();
    assert.deepEqual(vaultToolNames, ['calculator', 'date_calculator', 'get_system_time']);
    assert.equal(vaultToolNames.includes('ask_agent_helper'), false);

    // 4. Agent conversation on the SAME persona: full tool definitions & decoupled helpful Agent prompt (no companion persona roleplay!)
    api.updateSettings({ agentSystemPrompt: '所有代码改动先给极简方案。' });
    const { conversation: agentConv } = api.createConversation({ personaId, mode: 'agent', title: '数据分析任务' });
    assert.equal(agentConv.mode, 'agent');
    await api.sendMessage(agentConv.id, { content: '帮我算一下数据' });
    const agentBody = seenBodies.at(-1);
    const agentToolNames = (agentBody.tools || []).map(t => t.function.name);
    assert.ok(agentToolNames.includes('data_stats'));
    assert.ok(agentToolNames.includes('knowledge_deep_search'));
    assert.ok(agentToolNames.includes('delegate_subagent'));
    assert.ok(agentBody.messages[0].content.includes('栖忆 Agent'));
    const allAgentSys = agentBody.messages.filter(m => m.role === 'system').map(m => m.content).join('\n');
    assert.ok(allAgentSys.includes('所有代码改动先给极简方案。'));
    assert.equal(allAgentSys.includes('角色设定：'), false, '单聊 Agent 模式不应混入陪伴人设设定');
  } finally {
    store.close();
  }
});
