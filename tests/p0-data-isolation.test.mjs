import test from 'node:test';
import assert from 'node:assert/strict';
import { createStore, now } from '../lib/store.mjs';
import { exportWorkspaceBackup, importWorkspaceBackup } from '../lib/backup.mjs';
import { createKnowledge } from '../lib/knowledge.mjs';
import { createMemory } from '../lib/memory.mjs';
import { createService } from '../lib/service.mjs';
import { buildTurnContext } from '../lib/turn-pipeline.mjs';
import { semanticAnswer } from '../lib/semantic-answer.mjs';
import { fixture, addConversation } from './helpers.mjs';

function seedPersona(store, id = 'p1', name = '测试角色') {
  const stamp = now();
  store.run(
    'INSERT OR IGNORE INTO personas (id,name,description,systemPrompt,tone,greeting,createdAt) VALUES (?,?,?,?,?,?,?)',
    id, name, 'desc', 'system prompt', 'calm', 'hi', stamp
  );
  return store.get('SELECT * FROM personas WHERE id=?', id);
}

test('A01: workspace backup roundtrip preserves conversation mode, memory scope/validity/supersededBy, and graph tables', () => {
  const src = createStore(':memory:');
  const dst = createStore(':memory:');
  try {
    seedPersona(src, 'p1', '林黛玉');
    const stamp = now();
    src.run(
      'INSERT INTO conversations (id,personaId,title,kind,mode,scenePrompt,maxAutoTurns,summaryCursor,summarizedAt,createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?)',
      'c-chat', 'p1', '陪伴对话', 'direct', 'chat', '', 3, 0, stamp, stamp, stamp
    );
    src.run(
      'INSERT INTO memories (id,personaId,content,category,importance,confidence,source,mentions,accessCount,pinned,status,scope,supersededBy,validFrom,validUntil,createdAt,reinforcedAt,lastAccessedAt,confirmedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
      'm-exp', 'p1', '临时工作任务', 'fact', 0.8, 0.9, 'manual', 1, 0, 0, 'active', 'agent', 'm-new',
      '2020-01-01T00:00:00.000Z', '2020-02-02T00:00:00.000Z', stamp, stamp, null, stamp
    );
    src.run(
      'INSERT INTO memories (id,personaId,content,category,importance,confidence,source,mentions,accessCount,pinned,status,scope,supersededBy,validFrom,validUntil,createdAt,reinforcedAt,lastAccessedAt,confirmedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
      'm-new', 'p1', '新工作规则', 'preference', 0.9, 0.9, 'manual', 1, 0, 0, 'active', 'agent', null,
      null, null, stamp, stamp, null, stamp
    );
    src.run('INSERT INTO graph_entities (id,personaId,name,normalizedName,type) VALUES (?,?,?,?,?)', 'e1', 'p1', '用户', '用户', 'person');
    src.run('INSERT INTO graph_entities (id,personaId,name,normalizedName,type) VALUES (?,?,?,?,?)', 'e2', 'p1', '茶', '茶', 'concept');
    src.run('INSERT INTO graph_relations (id,personaId,subjectId,predicate,normalizedPredicate,objectId) VALUES (?,?,?,?,?,?)', 'r1', 'p1', 'e1', '喜欢', '喜欢', 'e2');
    src.run('INSERT INTO graph_evidence (memoryId,relationId) VALUES (?,?)', 'm-new', 'r1');
    src.run('INSERT INTO memory_graph_state (memoryId,contentHash,revision,extractedAt) VALUES (?,?,?,?)', 'm-new', 'abc', 1, stamp);

    const backup = exportWorkspaceBackup(src);
    importWorkspaceBackup(dst, { ...backup, mode: 'replace', confirmReplace: true });

    const conv = dst.get('SELECT mode FROM conversations WHERE id=?', 'c-chat');
    assert.equal(conv?.mode, 'chat');

    const mem = dst.get('SELECT scope, supersededBy, validFrom, validUntil FROM memories WHERE id=?', 'm-exp');
    assert.deepEqual(mem, {
      scope: 'agent',
      supersededBy: 'm-new',
      validFrom: '2020-01-01T00:00:00.000Z',
      validUntil: '2020-02-02T00:00:00.000Z',
    });

    assert.equal(dst.all('SELECT id FROM graph_entities').length, 2);
    assert.equal(dst.all('SELECT id FROM graph_relations').length, 1);
    assert.equal(dst.all('SELECT relationId FROM graph_evidence').length, 1);
    assert.equal(dst.all('SELECT memoryId FROM memory_graph_state').length, 1);
  } finally {
    src.close();
    dst.close();
  }
});

test('A02: knowledge search cache is invalidated after replace backup with same chunk count and max rowid', async () => {
  const srcStore = createStore(':memory:');
  const dstStore = createStore(':memory:');
  try {
    const srcKnowledge = createKnowledge(srcStore);
    await srcKnowledge.importDocument('orchid.md', Buffer.from('orchid garden blooming in spring').toString('base64'));
    const backup = exportWorkspaceBackup(srcStore);

    const dstService = createService(dstStore);
    await dstService.importDocument({ name: 'willow.md', data: Buffer.from('willow tree beside the river').toString('base64') });

    const before = dstService.searchKnowledge({ query: 'willow' }).sources;
    assert.ok(before.some(item => item.name === 'willow.md'));

    dstService.importBackup({ ...backup, mode: 'replace', confirmReplace: true });

    const afterWillow = dstService.searchKnowledge({ query: 'willow' }).sources;
    const afterOrchid = dstService.searchKnowledge({ query: 'orchid' }).sources;
    assert.equal(afterWillow.length, 0);
    assert.ok(afterOrchid.some(item => item.name === 'orchid.md'));
  } finally {
    srcStore.close();
    dstStore.close();
  }
});

test('A03: agent mode excludes persona-scoped and expired preferences in both legacy and semantic pipelines', async () => {
  const store = createStore(':memory:');
  try {
    const role = seedPersona(store, 'p1', '助手');
    const stamp = now();
    store.run(
      'INSERT INTO conversations (id,personaId,title,kind,mode,scenePrompt,maxAutoTurns,summaryCursor,summarizedAt,createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?)',
      'c-agent', 'p1', '工作台', 'direct', 'agent', '', 3, 0, stamp, stamp, stamp
    );
    store.run(
      'INSERT INTO memories (id,personaId,content,category,importance,confidence,source,mentions,accessCount,pinned,status,scope,supersededBy,validFrom,validUntil,createdAt,reinforcedAt,lastAccessedAt,confirmedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
      'm-persona', 'p1', 'SECRET_PERSONA_PREF_TAG', 'preference', 0.9, 0.95, 'manual', 1, 0, 1, 'active', 'persona', null, null, null, stamp, stamp, null, stamp
    );
    store.run(
      'INSERT INTO memories (id,personaId,content,category,importance,confidence,source,mentions,accessCount,pinned,status,scope,supersededBy,validFrom,validUntil,createdAt,reinforcedAt,lastAccessedAt,confirmedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
      'm-expired', 'p1', 'EXPIRED_AGENT_PREF_TAG', 'preference', 0.9, 0.95, 'manual', 1, 0, 1, 'active', 'agent', null, '2020-01-01T00:00:00.000Z', '2020-01-02T00:00:00.000Z', stamp, stamp, null, stamp
    );
    store.run(
      'INSERT INTO memories (id,personaId,content,category,importance,confidence,source,mentions,accessCount,pinned,status,scope,supersededBy,validFrom,validUntil,createdAt,reinforcedAt,lastAccessedAt,confirmedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
      'm-agent', 'p1', 'VISIBLE_AGENT_WORK_TAG', 'preference', 0.9, 0.95, 'manual', 1, 0, 1, 'active', 'agent', null, null, null, stamp, stamp, null, stamp
    );

    const knowledge = createKnowledge(store);
    const memory = createMemory(store, null);
    const guides = { search: () => [] };
    const media = {
      settings: () => ({ musicEnabled: false, stickersEnabled: false, stickerOnlineEnabled: false, musicBaseUrl: '', musicSource: '' }),
      resolve: async () => ({ content: 'ok', behavior: {} }),
    };
    const chatState = {
      forModel: () => ({ mode: 'off' }),
      view: () => ({}),
      evidenceMessages: () => [],
    };
    const responsePolicy = {
      plan: () => ({ label: 'default', stickerAllowed: false, musicAllowed: false, musicConditional: false, completedReplies: 0 }),
      settings: () => ({ musicLinked: false, stickerLinked: false }),
      muted: () => false,
    };

    const captured = [];
    const mockModel = {
      settings: () => ({ intentMode: 'legacy', musicToolMode: 'tags' }),
      async chat(messages) {
        captured.push(JSON.stringify(messages));
        return { content: JSON.stringify({ answer: 'ok', citations: [], statePatch: null }) };
      },
      async complete(messages) {
        captured.push(JSON.stringify(messages));
        return JSON.stringify({ answer: 'ok', citations: [], statePatch: null });
      },
    };

    const ctx = buildTurnContext({
      store,
      model: mockModel,
      knowledge,
      memory,
      guides,
      media,
      chatState,
      responsePolicy,
      toolRegistry: null,
      personaId: 'p1',
      content: '查看偏好',
      queryText: '查看偏好',
      history: [],
      withMedia: false,
      conversationId: 'c-agent',
      conversationMode: 'agent',
      isGroup: false,
    });
    assert.ok(!ctx.contextJson.includes('SECRET_PERSONA_PREF_TAG'), 'legacy context must not leak persona preference');
    assert.ok(!ctx.contextJson.includes('EXPIRED_AGENT_PREF_TAG'), 'legacy context must not leak expired preference');
    assert.ok(ctx.contextJson.includes('VISIBLE_AGENT_WORK_TAG'), 'legacy context should include valid agent preference');

    await semanticAnswer({
      store,
      model: { ...mockModel, settings: () => ({ intentMode: 'semantic', musicToolMode: 'tags' }) },
      knowledge,
      memory,
      guides,
      media,
      mail: {},
      chatState,
      responsePolicy,
      personaId: 'p1',
      role,
      content: '查看偏好',
      history: [],
      recentStickerIds: [],
      conversationId: 'c-agent',
      conversationMode: 'agent',
      isGroup: false,
      stream: null,
      signal: undefined,
    });
    const combinedPrompt = captured.join('\n');
    assert.ok(!combinedPrompt.includes('SECRET_PERSONA_PREF_TAG'), 'semantic prompt must not leak persona preference');
    assert.ok(!combinedPrompt.includes('EXPIRED_AGENT_PREF_TAG'), 'semantic prompt must not leak expired preference');
    assert.ok(combinedPrompt.includes('VISIBLE_AGENT_WORK_TAG'), 'semantic prompt should include valid agent preference');
  } finally {
    store.close();
  }
});

test('A06: image attachments are preserved without 2M truncation and reject >11.2M with 413', async t => {
  const { api, personaId } = fixture(t, ['收到图片']);
  const convId = addConversation(api, personaId);

  const bigImgData = 'data:image/png;base64,' + 'A'.repeat(2_800_000);
  await api.sendMessage(convId, {
    content: '看大图',
    attachments: [{ id: 'img-big', name: 'big.png', format: 'png', type: 'image', size: 2_100_000, content: bigImgData }],
  });
  const detail = api.getConversation(convId);
  const savedImg = detail.messages[0]?.attachments?.[0];
  assert.equal(savedImg?.content?.length, bigImgData.length);

  const tooBig = 'data:image/png;base64,' + 'B'.repeat(11_250_000);
  await assert.rejects(
    () => api.sendMessage(convId, {
      content: '超大',
      attachments: [{ id: 'img-huge', name: 'huge.png', format: 'png', type: 'image', size: 8_500_000, content: tooBig }],
    }),
    err => err?.status === 413
  );
});

test('B02/B07: semantic mode preserves attachment content and routes /calc locally with 0 model calls', async t => {
  const { api, personaId, calls } = fixture(t, [
    JSON.stringify({ intent: 'chat', responseNeeds: 'chat', retrieval: { question: '总结附件', variants: [] }, music: { action: 'none', confidence: 'low', origin: 'none' }, sticker: { action: 'none', confidence: 'low', origin: 'none' }, help: { requested: false, topics: [] }, contexts: [], clarification: [] }),
    '附件内容已收到。',
  ]);
  api.updateSettings({ intentMode: 'semantic' });
  const convId = addConversation(api, personaId);

  const calcRes = await api.sendMessage(convId, { content: '/calc 2+3' });
  assert.match(calcRes.message.content, /5/);
  assert.equal(calls.length, 0);

  await api.sendMessage(convId, {
    content: '总结附件',
    attachments: [{ id: 'txt-1', name: 'note.txt', format: 'txt', type: 'text', size: 32, lineCount: 1, charCount: 22, content: 'ATTACHMENT_MARKER_7890' }],
  });
  const answerCall = calls[calls.length - 1];
  assert.ok(JSON.stringify(answerCall.body.messages).includes('ATTACHMENT_MARKER_7890'));
});

test('B07: subagent parallel branches are counted in turn_traces.modelCalls and token_usage_logs', async t => {
  const { api, store, personaId, calls } = fixture(t, [
    '分支A结论',
    '分支B结论',
    '最终汇总回答',
  ]);
  api.updateSettings({ criticEnabled: false });
  const convId = addConversation(api, personaId);

  await api.sendMessage(convId, { content: '/subagent 方案A | 方案B' });
  assert.equal(calls.length, 3);
  const trace = store.get('SELECT modelCalls FROM turn_traces WHERE conversationId=? ORDER BY createdAt DESC LIMIT 1', convId);
  assert.equal(trace?.modelCalls, 3);
  const usageCount = store.get('SELECT COUNT(*) AS n FROM token_usage_logs WHERE conversationId=?', convId)?.n;
  assert.equal(usageCount, 3);
});

test('C02: getConversation supports cursor pagination (limit + beforeId) with backward compatibility', t => {
  const { api, store, personaId } = fixture(t, []);
  const convId = addConversation(api, personaId);
  const stamp = now();
  for (let i = 1; i <= 120; i++) {
    store.run(
      'INSERT INTO messages (conversationId,role,content,sources,recalledMemories,createdAt) VALUES (?,?,?,?,?,?)',
      convId, i % 2 === 1 ? 'user' : 'assistant', `msg-${i}`, '[]', '[]', stamp
    );
  }

  const full = api.getConversation(convId);
  assert.equal(full.messages.length, 120);
  assert.equal(full.hasMore, false);

  const page1 = api.getConversation(convId, { limit: 50 });
  assert.equal(page1.messages.length, 50);
  assert.equal(page1.hasMore, true);
  assert.equal(page1.messages[0].content, 'msg-71');
  assert.equal(page1.messages[49].content, 'msg-120');

  const page2 = api.getConversation(convId, { limit: 50, beforeId: page1.oldestMessageId });
  assert.equal(page2.messages.length, 50);
  assert.equal(page2.hasMore, true);
  assert.equal(page2.messages[0].content, 'msg-21');
  assert.equal(page2.messages[49].content, 'msg-70');

  const page3 = api.getConversation(convId, { limit: 50, beforeId: page2.oldestMessageId });
  assert.equal(page3.messages.length, 20);
  assert.equal(page3.hasMore, false);
  assert.equal(page3.messages[0].content, 'msg-1');
  assert.equal(page3.messages[19].content, 'msg-20');
});

test('C01: incremental knowledge import and delete update cached index consistently', async t => {
  const { api } = fixture(t, []);
  const docA = (await api.importDocument({ name: 'alpha.md', data: Buffer.from('alpha lotus pond', 'utf8').toString('base64') })).document;
  assert.ok(api.searchKnowledge({ query: 'alpha' }).sources.some(s => s.name === 'alpha.md'));

  await api.importDocument({ name: 'beta.md', data: Buffer.from('beta bamboo grove', 'utf8').toString('base64') });
  assert.ok(api.searchKnowledge({ query: 'alpha' }).sources.some(s => s.name === 'alpha.md'));
  assert.ok(api.searchKnowledge({ query: 'beta' }).sources.some(s => s.name === 'beta.md'));

  api.deleteDocument(docA.id);
  assert.equal(api.searchKnowledge({ query: 'alpha' }).sources.length, 0);
  assert.ok(api.searchKnowledge({ query: 'beta' }).sources.some(s => s.name === 'beta.md'));
});
