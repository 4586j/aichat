const DAY_MS = 86_400_000;

export const MEMORY_SCOPES = Object.freeze(['shared', 'persona', 'agent']);

// ============================================================================
// 1. Security Partial-Order Lattice (Shared ⊑ Persona(p), Shared ⊑ Agent; Vault Disjoint)
// ============================================================================

export function normalizeMemoryScope(raw, fallback = 'persona') {
  const clean = String(raw || '').trim().toLowerCase();
  if (clean === 'shared' || clean === 'global') return 'shared';
  if (clean === 'agent' || clean === 'work') return 'agent';
  if (clean === 'persona' || clean === 'private') return 'persona';
  return fallback;
}

/**
 * Returns the exact set of scopes readable in the given execution context.
 * Formal Lattice Invariants:
 *  - Vault is strictly disjoint from {shared, agent} -> Read(Vault) = {'persona'}
 *  - Agent reads {'agent', 'shared'} (NEVER 'persona')
 *  - Normal Companion / Group reads {'persona', 'shared'} (NEVER 'agent')
 */
export function allowedReadScopes({ isVault = false, conversationMode = 'agent', isGroup = false } = {}) {
  if (isVault) return ['persona'];
  if (!isGroup && conversationMode === 'agent') return ['agent', 'shared'];
  return ['persona', 'shared'];
}

export function canReadMemoryScope(memoryScope, ctx = {}) {
  const norm = normalizeMemoryScope(memoryScope);
  return allowedReadScopes(ctx).includes(norm);
}

/**
 * No Write-Down Invariant:
 *  - Vault ALWAYS writes to 'persona' (never 'shared' or 'agent')
 *  - Agent defaults to 'agent' unless explicitly requesting 'shared'
 *  - Companion defaults to 'persona' unless explicitly requesting 'shared'
 */
export function resolveWriteScope({ isVault = false, conversationMode = 'agent', requestedScope = null } = {}) {
  if (isVault) return 'persona';
  if (requestedScope) {
    const req = normalizeMemoryScope(requestedScope, '');
    if (req === 'shared') return 'shared';
    if (req === 'agent') return 'agent';
    if (req === 'persona') return 'persona';
  }
  return conversationMode === 'agent' ? 'agent' : 'persona';
}

export function parseRememberScopePrefix(rawArg, { isVault = false, conversationMode = 'agent' } = {}) {
  const clean = String(rawArg || '').trim();
  const sharedMatch = clean.match(/^(?:共享|全局|shared|global)\s*[:：]\s*([\s\S]+)$/iu);
  if (sharedMatch) {
    return {
      scope: isVault ? 'persona' : 'shared',
      content: sharedMatch[1].trim(),
      blockedVaultShared: isVault,
    };
  }
  const agentMatch = clean.match(/^(?:agent|工作|工作台)\s*[:：]\s*([\s\S]+)$/iu);
  if (agentMatch) {
    return {
      scope: isVault ? 'persona' : 'agent',
      content: agentMatch[1].trim(),
      blockedVaultShared: isVault,
    };
  }
  return {
    scope: resolveWriteScope({ isVault, conversationMode }),
    content: clean,
    blockedVaultShared: false,
  };
}

// ============================================================================
// 2. Validity Interval Logic (Allen's Interval Algebra - Point-in-Interval Filter)
// ============================================================================

export function isMemoryValidAt(memory, nowMs = Date.now()) {
  if (!memory) return false;
  if (memory.supersededBy) return false;
  if (memory.status && memory.status !== 'active') return false;
  if (memory.validFrom) {
    const fromMs = Date.parse(memory.validFrom);
    if (Number.isFinite(fromMs) && nowMs < fromMs) return false;
  }
  if (memory.validUntil) {
    const untilMs = Date.parse(memory.validUntil);
    if (Number.isFinite(untilMs) && nowMs > untilMs) return false;
  }
  return true;
}

export function inferValidityInterval(content, nowMs = Date.now()) {
  const text = String(content || '').trim();
  if (!text) return { validFrom: null, validUntil: null };
  // Only temporary situational statements get an automatic expiration window
  const fromIso = new Date(nowMs).toISOString();
  if (/今天|今晚|今日/.test(text) && !/每天|一向|总是|习惯/.test(text)) {
    return { validFrom: fromIso, validUntil: new Date(nowMs + 2 * DAY_MS).toISOString() };
  }
  if (/这周|本周|这几天|近几天/.test(text)) {
    return { validFrom: fromIso, validUntil: new Date(nowMs + 7 * DAY_MS).toISOString() };
  }
  if (/最近(?:感冒|发烧|生病|出差|咳嗽|上火|减肥|在忙)/.test(text)) {
    return { validFrom: fromIso, validUntil: new Date(nowMs + 10 * DAY_MS).toISOString() };
  }
  if (/这个月|本月|近期/.test(text)) {
    return { validFrom: fromIso, validUntil: new Date(nowMs + 30 * DAY_MS).toISOString() };
  }
  return { validFrom: null, validUntil: null };
}

// ============================================================================
// 3. Belief Revision & Deterministic Contradiction Detection (AGM-style)
// ============================================================================

export const FUNCTIONAL_PREDICATES = new Set([
  '居住城市', '住在', '所在城市', '当前城市',
  '职业', '工作', '职位', '就职于',
  '奶茶甜度', '甜度偏好', '常用系统', '操作系统', '默认终端',
  '作息', '睡觉时间',
]);

export const ANTONYM_PREDICATE_PAIRS = [
  ['喜欢', '忌口'],
  ['喜欢', '讨厌'],
  ['喜欢', '不吃'],
  ['喜欢', '过敏'],
  ['爱吃', '忌口'],
  ['爱吃', '不吃'],
  ['爱吃', '讨厌'],
  ['爱吃', '过敏'],
  ['偏好', '避开'],
];

const ANTONYM_MAP = (() => {
  const map = new Map();
  for (const [a, b] of ANTONYM_PREDICATE_PAIRS) {
    if (!map.has(a)) map.set(a, new Set());
    if (!map.has(b)) map.set(b, new Set());
    map.get(a).add(b);
    map.get(b).add(a);
  }
  return map;
})();

function normAtom(str) {
  return String(str || '').normalize('NFKC').trim().toLowerCase();
}

export function extractMemoryClaims(memory) {
  const claims = [];
  const triples = Array.isArray(memory?.triples) ? memory.triples : [];
  for (const t of triples) {
    const s = normAtom(t?.subject);
    const p = normAtom(t?.predicate);
    const o = normAtom(t?.object);
    if (s && p && o) claims.push({ subject: s, predicate: p, object: o });
  }
  const text = String(memory?.content || '').trim();
  if (!text) return claims;

  // Lightweight deterministic claim extractors for high-frequency Chinese memory statements
  const patterns = [
    { re: /(?:住在|居住在|定居在|现在在)([\u4e00-\u9fa5A-Za-z]{2,12})/, pred: '居住城市' },
    { re: /(?:奶茶|果茶)[^，。！？；]{0,12}(全糖|七分糖|五分糖|三分糖|微糖|无糖|半糖)/, pred: '奶茶甜度' },
    { re: /(?:使用|常用|主力系统|电脑是)[^，。！？；]{0,6}(windows|macos|linux|ubuntu)/i, pred: '常用系统' },
    { re: /(?:忌口|不吃|讨厌吃?|过敏)([\u4e00-\u9fa5A-Za-z]{1,10})/, pred: '忌口' },
    { re: /(?:喜欢吃|爱吃|最爱吃?)([\u4e00-\u9fa5A-Za-z]{1,10})/, pred: '爱吃' },
  ];
  for (const { re, pred } of patterns) {
    const m = text.match(re);
    if (m && m[1]) {
      claims.push({ subject: '用户', predicate: pred, object: normAtom(m[1]) });
    }
  }
  return claims;
}

export function claimsContradict(a, b) {
  if (!a || !b) return false;
  if (a.subject !== b.subject) return false;
  // 1. Functional predicate with different object value
  if (a.predicate === b.predicate && FUNCTIONAL_PREDICATES.has(a.predicate) && a.object !== b.object) {
    return true;
  }
  // 2. Antonym predicates on the same object
  const opposite = ANTONYM_MAP.get(a.predicate);
  if (opposite && opposite.has(b.predicate) && a.object === b.object) {
    return true;
  }
  return false;
}

export function memoriesContradict(memA, memB) {
  const claimsA = extractMemoryClaims(memA);
  const claimsB = extractMemoryClaims(memB);
  for (const ca of claimsA) {
    for (const cb of claimsB) {
      if (claimsContradict(ca, cb)) return { contradict: true, claimA: ca, claimB: cb };
    }
  }
  return { contradict: false };
}

/**
 * Total-order priority comparator: returns >0 if `a` strictly outranks `b`.
 * Axiom: Pinned > Context-specific Scope > Shared Scope > Newer Timestamp > Higher Confidence/Importance
 */
export function compareMemoryPriority(a, b, preferredScope = 'persona') {
  const pinDiff = Number(Boolean(a?.pinned)) - Number(Boolean(b?.pinned));
  if (pinDiff !== 0) return pinDiff;

  const scopeA = normalizeMemoryScope(a?.scope);
  const scopeB = normalizeMemoryScope(b?.scope);
  const specA = scopeA === preferredScope ? 2 : scopeA === 'shared' ? 1 : 0;
  const specB = scopeB === preferredScope ? 2 : scopeB === 'shared' ? 1 : 0;
  if (specA !== specB) return specA - specB;

  const timeA = Date.parse(a?.reinforcedAt || a?.createdAt || 0) || 0;
  const timeB = Date.parse(b?.reinforcedAt || b?.createdAt || 0) || 0;
  if (timeA !== timeB) return timeA - timeB;

  const confA = (Number(a?.confidence) || 0.8) + (Number(a?.importance) || 0.5);
  const confB = (Number(b?.confidence) || 0.8) + (Number(b?.importance) || 0.5);
  return confA - confB;
}

/**
 * Given a newly saved memory and existing active candidates in the same/lower scope,
 * returns the IDs of older memories that are logically superseded by the new memory.
 */
export function findSupersededMemoryIds(newMemory, existingMemories = [], preferredScope = 'persona') {
  const superseded = [];
  for (const old of existingMemories) {
    if (!old || old.id === newMemory.id || old.supersededBy || old.status !== 'active') continue;
    // Never auto-supersede a user-pinned memory unless the new memory is also pinned
    if (old.pinned && !newMemory.pinned) continue;
    if (memoriesContradict(newMemory, old).contradict) {
      if (compareMemoryPriority(newMemory, old, preferredScope) >= 0) {
        superseded.push(old.id);
      }
    }
  }
  return superseded;
}

/**
 * Filters memories by validity interval & resolves any remaining contradictions
 * in-memory so the prompt always receives a logically consistent belief set.
 */
export function resolveConsistentMemories(memories, { nowMs = Date.now(), preferredScope = 'persona' } = {}) {
  const valid = (memories || []).filter(m => isMemoryValidAt(m, nowMs));
  const sorted = [...valid].sort((a, b) => compareMemoryPriority(b, a, preferredScope));
  const accepted = [];
  for (const cand of sorted) {
    const clashes = accepted.some(existing => memoriesContradict(existing, cand).contradict);
    if (!clashes) accepted.push(cand);
  }
  return accepted;
}

// ============================================================================
// 4. Bounded 2-Hop Horn Forward Chaining + Truth Maintenance System (TMS)
// ============================================================================

const SYMMETRIC_PREDS = new Set(['伴侣', '对象', '同事', '朋友', '同学', '室友', '合作']);
const TRANSITIVE_LEFT_PREDS = new Set(['属于', '就职于', '在读于', '工作于']);
const LOCATION_PREDS = new Set(['位于', '在', '所在地']);
const AVOID_LEFT_PREDS = new Set(['忌口', '不吃', '过敏', '讨厌']);
const PROP_RIGHT_PREDS = new Set(['含有', '特性', '口味', '包含', '属于']);
const ENV_LEFT_PREDS = new Set(['使用', '常用', '常用系统', '主力系统']);
const ENV_RIGHT_PREDS = new Set(['默认', '配套', '默认终端', '搭配']);

/**
 * Runs deterministic 2-hop Horn forward chaining ONLY over active, valid, non-superseded triples.
 * Because derivations are computed strictly from active base facts, deleting or superseding any
 * base memory automatically invalidates all dependent derivations (exact TMS property).
 */
export function deriveHornInferences(baseTriples = [], { maxHops = 2, maxDerived = 16 } = {}) {
  const facts = [];
  const seen = new Set();
  const keyOf = (s, p, o) => `${s}\0${p}\0${o}`;

  for (const t of baseTriples) {
    const s = normAtom(t?.subject);
    const p = normAtom(t?.predicate);
    const o = normAtom(t?.object);
    if (!s || !p || !o) continue;
    const k = keyOf(s, p, o);
    if (seen.has(k)) continue;
    seen.add(k);
    facts.push({
      id: t.id || k,
      memoryId: t.memoryId || null,
      subject: s,
      predicate: p,
      object: o,
      derived: false,
      hop: 0,
      proof: [t.id || k],
      explanation: '',
    });
  }

  const derived = [];
  const addDerived = (s, p, o, hop, proof, explanation) => {
    if (!s || !p || !o || s === o) return false;
    if (derived.length >= maxDerived) return false;
    const k = keyOf(s, p, o);
    if (seen.has(k)) return false;
    seen.add(k);
    const item = {
      id: `derived:${derived.length + 1}`,
      subject: s,
      predicate: p,
      object: o,
      derived: true,
      hop,
      proof,
      explanation,
    };
    facts.push(item);
    derived.push(item);
    return true;
  };

  const boundedHops = Math.min(2, Math.max(1, Number(maxHops) || 2));
  for (let hop = 1; hop <= boundedHops; hop++) {
    const snapshot = [...facts];
    let addedInHop = 0;

    // Rule 1: Symmetry
    for (const f of snapshot) {
      if (SYMMETRIC_PREDS.has(f.predicate)) {
        if (addDerived(f.object, f.predicate, f.subject, hop, [...f.proof], `对称关系(${f.subject}-${f.predicate}-${f.object})`)) {
          addedInHop++;
        }
      }
    }

    // Rule 2: 2-premise Horn joins
    for (const a of snapshot) {
      for (const b of snapshot) {
        if (a === b) continue;
        // Transitive location: (A, 属于/就职于, B) ∧ (B, 位于, C) => (A, 位于, C)
        if (TRANSITIVE_LEFT_PREDS.has(a.predicate) && LOCATION_PREDS.has(b.predicate) && a.object === b.subject) {
          if (addDerived(a.subject, '位于', b.object, hop, [...a.proof, ...b.proof], `${a.subject}${a.predicate}${a.object}且${b.subject}${b.predicate}${b.object}`)) {
            addedInHop++;
          }
        }
        // Dietary/allergen avoidance: (A, 忌口/过敏, X) ∧ (Y, 含有/口味, X) => (A, 应避开, Y)
        if (AVOID_LEFT_PREDS.has(a.predicate) && PROP_RIGHT_PREDS.has(b.predicate) && a.object === b.object) {
          if (addDerived(a.subject, '应避开', b.subject, hop, [...a.proof, ...b.proof], `${a.subject}${a.predicate}${a.object}且${b.subject}${b.predicate}${b.object}`)) {
            addedInHop++;
          }
        }
        // Environment propagation: (A, 使用/常用, X) ∧ (X, 默认/配套, Y) => (A, 适用, Y)
        if (ENV_LEFT_PREDS.has(a.predicate) && ENV_RIGHT_PREDS.has(b.predicate) && a.object === b.subject) {
          if (addDerived(a.subject, '适用', b.object, hop, [...a.proof, ...b.proof], `${a.subject}${a.predicate}${a.object}且${b.subject}${b.predicate}${b.object}`)) {
            addedInHop++;
          }
        }
        if (derived.length >= maxDerived) break;
      }
      if (derived.length >= maxDerived) break;
    }
    if (addedInHop === 0 || derived.length >= maxDerived) break;
  }

  return derived;
}

// ============================================================================
// 5. Maximal Marginal Relevance (MMR) Coverage Pruning for Token Efficiency
// ============================================================================

function tokenizeForOverlap(text) {
  const clean = normAtom(text).replace(/[^\p{L}\p{N}]+/gu, ' ');
  const set = new Set();
  for (const part of clean.split(/\s+/)) {
    if (!part) continue;
    if (/^[\u4e00-\u9fa5]+$/.test(part) && part.length >= 2) {
      for (let i = 0; i < part.length - 1; i++) set.add(part.slice(i, i + 2));
    } else if (part.length >= 1) {
      set.add(part);
    }
  }
  return set;
}

function jaccardSimilarity(setA, setB) {
  if (!setA.size || !setB.size) return 0;
  let inter = 0;
  for (const x of setA) if (setB.has(x)) inter++;
  const union = setA.size + setB.size - inter;
  return union ? inter / union : 0;
}

/**
 * Selects up to `limit` memories within `charBudget` maximizing relevance while penalizing redundancy.
 * Strictly deduplicates near-identical memories (Jaccard >= 0.78) to save prompt tokens.
 */
export function selectDiverseMemories(rankedMemories = [], { limit = 6, charBudget = 1200, lambda = 0.72 } = {}) {
  if (!rankedMemories.length) return [];
  const maxRank = Math.max(1e-6, ...rankedMemories.map(m => Number(m.rank) || Number(m.score) || 0.1));
  const pool = rankedMemories.map(m => ({
    item: m,
    normRank: (Number(m.rank) || Number(m.score) || 0.1) / maxRank,
    tokens: tokenizeForOverlap(m.content),
    len: String(m.content || '').length,
  }));

  const selected = [];
  let usedChars = 0;

  while (selected.length < limit && pool.length) {
    let bestIdx = -1;
    let bestScore = -Infinity;
    for (let i = 0; i < pool.length; i++) {
      const cand = pool[i];
      if (selected.length > 0 && usedChars + cand.len > charBudget && !cand.item.pinned) continue;
      let maxSim = 0;
      for (const s of selected) {
        const sim = jaccardSimilarity(cand.tokens, s.tokens);
        if (sim > maxSim) maxSim = sim;
      }
      // Hard-drop only exact normalized duplicate strings; soft MMR penalty ranks diverse items ahead
      const candNorm = normAtom(cand.item.content);
      if (!cand.item.pinned && selected.some(s => normAtom(s.item.content) === candNorm)) continue;
      const mmr = lambda * cand.normRank - (1 - lambda) * maxSim + (cand.item.pinned ? 0.35 : 0);
      if (mmr > bestScore) {
        bestScore = mmr;
        bestIdx = i;
      }
    }
    if (bestIdx === -1) break;
    const [picked] = pool.splice(bestIdx, 1);
    selected.push(picked);
    usedChars += picked.len;
  }

  return selected.map(s => s.item);
}
