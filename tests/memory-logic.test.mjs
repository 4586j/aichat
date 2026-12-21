import test from 'node:test';
import assert from 'node:assert/strict';
import { createStore } from '../lib/store.mjs';
import { createService } from '../lib/service.mjs';
import {
  allowedReadScopes,
  canReadMemoryScope,
  deriveHornInferences,
  inferValidityInterval,
  isMemoryValidAt,
  memoriesContradict,
  MEMORY_SCOPES,
  parseRememberScopePrefix,
  resolveConsistentMemories,
  resolveWriteScope,
  selectDiverseMemories,
} from '../lib/memory-logic.mjs';

test('Theorem 1 (Security Lattice & No Write-Down): 穷举全部上下文与作用域组合证明严格隔离', () => {
  for (const isVault of [false, true]) {
    for (const mode of ['chat', 'agent']) {
      for (const isGroup of [false, true]) {
        const readScopes = allowedReadScopes({ isVault, conversationMode: mode, isGroup });
        if (isVault) {
          assert.deepEqual(readScopes, ['persona'], '密室读闭包必须严格为 {persona}');
          for (const req of [...MEMORY_SCOPES, null, 'global']) {
            assert.equal(resolveWriteScope({ isVault: true, conversationMode: mode, requestedScope: req }), 'persona', '密室禁止降密写入');
          }
          const parsed = parseRememberScopePrefix('共享：偷偷外泄', { isVault: true, conversationMode: mode });
          assert.equal(parsed.scope, 'persona');
          assert.equal(parsed.blockedVaultShared, true);
        } else if (!isGroup && mode === 'agent') {
          assert.equal(canReadMemoryScope('agent', { isVault, conversationMode: mode, isGroup }), true);
          assert.equal(canReadMemoryScope('shared', { isVault, conversationMode: mode, isGroup }), true);
          assert.equal(canReadMemoryScope('persona', { isVault, conversationMode: mode, isGroup }), false, '单聊 Agent 绝不读角色私密记忆');
        } else {
          assert.equal(canReadMemoryScope('persona', { isVault, conversationMode: mode, isGroup }), true);
          assert.equal(canReadMemoryScope('shared', { isVault, conversationMode: mode, isGroup }), true);
          assert.equal(canReadMemoryScope('agent', { isVault, conversationMode: mode, isGroup }), false, '陪伴/群聊绝不读 Agent 工作记忆');
        }
      }
    }
  }
});

test('Theorem 2 (Belief Revision): 单值谓词与互斥谓词矛盾必消解且输出集恒自洽', () => {
  const oldSugar = { id: 'm1', content: '我平时喝奶茶喜欢全糖', scope: 'shared', status: 'active', pinned: 0, reinforcedAt: '2026-01-01T00:00:00.000Z', confidence: 0.9, importance: 0.7 };
  const newSugar = { id: 'm2', content: '现在控糖，奶茶只喝三分糖', scope: 'shared', status: 'active', pinned: 0, reinforcedAt: '2026-12-20T00:00:00.000Z', confidence: 0.9, importance: 0.7 };
  assert.equal(memoriesContradict(oldSugar, newSugar).contradict, true);

  const likeCoriander = { id: 'm3', content: '我爱吃香菜', scope: 'shared', status: 'active', pinned: 0, reinforcedAt: '2026-01-01T00:00:00.000Z', confidence: 0.9, importance: 0.7 };
  const hateCoriander = { id: 'm4', content: '我忌口香菜', scope: 'persona', status: 'active', pinned: 0, reinforcedAt: '2026-01-01T00:00:00.000Z', confidence: 0.8, importance: 0.7 };
  assert.equal(memoriesContradict(likeCoriander, hateCoriander).contradict, true);

  // 专属作用域优先于共享；更新时间戳优先于旧时间戳；输出集任意两两不矛盾
  const resolved = resolveConsistentMemories([oldSugar, newSugar, likeCoriander, hateCoriander], { preferredScope: 'persona' });
  const ids = resolved.map(r => r.id);
  assert.ok(ids.includes('m2') && !ids.includes('m1'), '新三分糖应覆盖旧全糖');
  assert.ok(ids.includes('m4') && !ids.includes('m3'), '专属层忌口应覆盖共享层旧偏好');
  for (let i = 0; i < resolved.length; i++) {
    for (let j = i + 1; j < resolved.length; j++) {
      assert.equal(memoriesContradict(resolved[i], resolved[j]).contradict, false);
    }
  }

  // Pinned 最高优先级公理：即使旧记忆更早，只要被用户手动固定，就不被未固定新记忆推翻
  const pinnedOld = { ...oldSugar, pinned: 1 };
  const resolvedPinned = resolveConsistentMemories([pinnedOld, newSugar], { preferredScope: 'shared' });
  assert.equal(resolvedPinned.length, 1);
  assert.equal(resolvedPinned[0].id, 'm1');
});

test('Theorem 3 (Validity Interval Algebra): 临时情境记忆自动绑定有效期并到期确定性淘汰', () => {
  const t0 = Date.parse('2026-12-20T10:00:00.000Z');
  const temp = inferValidityInterval('最近感冒嗓子疼，不能喝冰的', t0);
  assert.ok(temp.validFrom && temp.validUntil);
  const mem = { id: 't1', content: '最近感冒嗓子疼', status: 'active', ...temp };
  assert.equal(isMemoryValidAt(mem, t0 + 3 * 86_400_000), true, '有效期内应召回');
  assert.equal(isMemoryValidAt(mem, t0 + 15 * 86_400_000), false, '过期后必须确定性过滤');

  const perm = inferValidityInterval('我习惯用 Windows PowerShell', t0);
  assert.equal(perm.validUntil, null, '长期事实不设过期时间');
});

test('Theorem 4 (2-Hop Horn Forward Chaining + TMS): 确定性多跳推导带证明链，删改前提自动级联失效', () => {
  const baseTriples = [
    { id: 't1', subject: '用户', predicate: '忌口', object: '辣' },
    { id: 't2', subject: '麻辣香锅', predicate: '口味', object: '辣' },
    { id: 't3', subject: '用户', predicate: '常用系统', object: 'Windows' },
    { id: 't4', subject: 'Windows', predicate: '默认终端', object: 'PowerShell' },
    { id: 't5', subject: '用户', predicate: '伴侣', object: '小凌云' },
  ];
  const derived = deriveHornInferences(baseTriples, { maxHops: 2 });
  assert.ok(derived.some(d => d.subject === '用户' && d.predicate === '应避开' && d.object === '麻辣香锅' && d.proof.includes('t1') && d.proof.includes('t2')));
  assert.ok(derived.some(d => d.subject === '用户' && d.predicate === '适用' && d.object === 'powershell' && d.proof.includes('t3') && d.proof.includes('t4')));
  assert.ok(derived.some(d => d.subject === '小凌云' && d.predicate === '伴侣' && d.object === '用户'));

  // TMS 级联失效证明：撤回前提 t1（不再忌口辣）后，推导结论「用户 应避开 麻辣香锅」自动消失
  const afterRetract = deriveHornInferences(baseTriples.filter(t => t.id !== 't1'), { maxHops: 2 });
  assert.equal(afterRetract.some(d => d.predicate === '应避开' && d.object === '麻辣香锅'), false);
});

test('Theorem 5 (MMR Coverage Pruning + End-to-End SQLite Scope/Superseded Integration)', () => {
  const ranked = [
    { id: '1', content: '我常用 Windows 和 PowerShell 做本地开发', rank: 1.0, pinned: 0 },
    { id: '2', content: '我常用 Windows 和 PowerShell 做本地开发', rank: 0.99, pinned: 0 }, // 精确重复必须丢弃
    { id: '3', content: '我平时喝奶茶固定三分糖去冰', rank: 0.85, pinned: 0 },
  ];
  const diverse = selectDiverseMemories(ranked, { limit: 3, charBudget: 500 });
  assert.deepEqual(diverse.map(d => d.id), ['1', '3']);

  // 端到端 SQLite 验证：三层作用域严格隔离 + 写入矛盾自动标记 supersededBy
  const store = createStore(':memory:');
  try {
    const api = createService(store, { fetchImpl: async () => new Response('{}', { status: 200 }) });
    const personaId = api.bootstrap().personas[0].id;
    api.saveMemory({ personaId, content: '我平时喝奶茶喜欢全糖', scope: 'shared', category: 'preference' });
    api.saveMemory({ personaId, content: '现在控糖，奶茶只喝三分糖', scope: 'shared', category: 'preference' });
    api.saveMemory({ personaId, content: 'Agent 项目统一用 ESM 不引入 Webpack', scope: 'agent', category: 'constraint' });
    api.saveMemory({ personaId, content: '晚上聊天时喜欢轻松随口的语气', scope: 'persona', category: 'preference' });

    const allRows = store.all('SELECT content, scope, supersededBy FROM memories');
    const oldRow = allRows.find(r => r.content.includes('全糖'));
    assert.ok(oldRow.supersededBy, '旧的全糖记忆在 DB 层应已被标记 supersededBy');

    const agentRecalled = api.memory.recall(personaId, '奶茶 ESM 晚上聊天', { conversationMode: 'agent' }).map(m => m.content);
    assert.ok(agentRecalled.some(c => c.includes('三分糖')));
    assert.ok(agentRecalled.some(c => c.includes('ESM')));
    assert.equal(agentRecalled.some(c => c.includes('全糖')), false);
    assert.equal(agentRecalled.some(c => c.includes('晚上聊天')), false, 'Agent 模式绝不能召回角色专属私聊记忆');

    const chatRecalled = api.memory.recall(personaId, '奶茶 ESM 晚上聊天', { conversationMode: 'chat' }).map(m => m.content);
    assert.ok(chatRecalled.some(c => c.includes('三分糖')));
    assert.ok(chatRecalled.some(c => c.includes('晚上聊天')));
    assert.equal(chatRecalled.some(c => c.includes('ESM')), false, '陪伴模式绝不能召回 Agent 工作记忆');
  } finally {
    store.close();
  }
});
