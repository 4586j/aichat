import {
  createCipheriv,
  createDecipheriv,
  pbkdf2Sync,
  randomBytes,
  randomUUID,
  scryptSync,
  timingSafeEqual,
} from 'node:crypto';
import {
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmSync,
  statSync,
  writeFileSync,
} from 'node:fs';
import { basename, dirname, join } from 'node:path';
import { gunzipSync, gzipSync } from 'node:zlib';
import { AppError } from './model.mjs';
import { createStore, now } from './store.mjs';
import { createService } from './service.mjs';

const MAGIC_V1 = Buffer.from('QYV1', 'ascii');
const MAGIC_V2 = Buffer.from('QYV2', 'ascii');
export const DEFAULT_PBKDF2_ITERATIONS = 210000;
const LEGACY_SCRYPT_KDF = Object.freeze({ N: 16384, r: 8, p: 1 });
export const VAULT_COOKIE_NAME = 'qiyi_vault';

const MAX_FAILED_ATTEMPTS = 5;
const LOCKOUT_MS = 30 * 1000;

export function normalizeVaultId(raw) {
  if (typeof raw !== 'string') throw new AppError('隐藏空间 ID 不能为空。', 400);
  const clean = raw.normalize('NFKC').trim();
  if (!clean || clean.length > 60 || /[\u0000-\u001f\u007f]/u.test(clean)) {
    throw new AppError('隐藏空间 ID 需为 1～60 个有效字符。', 400);
  }
  return clean;
}

export function validateVaultPassword(raw, label = '密码') {
  if (typeof raw !== 'string') throw new AppError(`${label}不能为空。`, 400);
  if (raw.length < 4 || raw.length > 128) throw new AppError(`${label}长度需为 4～128 个字符。`, 400);
  if (/[\u0000-\u001f\u007f]/u.test(raw)) throw new AppError(`${label}不能包含控制字符。`, 400);
  return raw;
}

export function hashVaultId(normalizedId, saltHex, kdfSpec = { algo: 'pbkdf2-sha256', iterations: DEFAULT_PBKDF2_ITERATIONS }) {
  const rawUtf8 = Buffer.from(`id:${normalizedId}`, 'utf8');
  const salt = Buffer.from(saltHex, 'hex');
  if (kdfSpec?.algo === 'pbkdf2-sha256' || kdfSpec?.kdf === 'pbkdf2-sha256') {
    const iterations = Number(kdfSpec.iterations) || DEFAULT_PBKDF2_ITERATIONS;
    return pbkdf2Sync(rawUtf8.toString('base64'), salt, iterations, 32, 'sha256');
  }
  const n = Number(kdfSpec?.N) || LEGACY_SCRYPT_KDF.N;
  const r = Number(kdfSpec?.r) || LEGACY_SCRYPT_KDF.r;
  const p = Number(kdfSpec?.p) || LEGACY_SCRYPT_KDF.p;
  return scryptSync(rawUtf8, salt, 32, { N: n, r, p, maxmem: 64 * 1024 * 1024 });
}

export function deriveVaultKey(normalizedId, password, saltHex, kdfSpec = { algo: 'pbkdf2-sha256', iterations: DEFAULT_PBKDF2_ITERATIONS }) {
  const rawUtf8 = Buffer.from(`${normalizedId}\0${password}`, 'utf8');
  const salt = Buffer.from(saltHex, 'hex');
  if (kdfSpec?.algo === 'pbkdf2-sha256' || kdfSpec?.kdf === 'pbkdf2-sha256') {
    const iterations = Number(kdfSpec.iterations) || DEFAULT_PBKDF2_ITERATIONS;
    return pbkdf2Sync(rawUtf8.toString('base64'), salt, iterations, 32, 'sha256');
  }
  const n = Number(kdfSpec?.N) || LEGACY_SCRYPT_KDF.N;
  const r = Number(kdfSpec?.r) || LEGACY_SCRYPT_KDF.r;
  const p = Number(kdfSpec?.p) || LEGACY_SCRYPT_KDF.p;
  return scryptSync(rawUtf8, salt, 32, { N: n, r, p, maxmem: 64 * 1024 * 1024 });
}

/**
 * Self-contained cross-platform QYV2 format (Node.js + Android JDK 100% interoperable):
 *   [4B "QYV2"][4B uint32BE headerLen][UTF-8 JSON header][12B IV][16B GCM Tag][AES-256-GCM(gzip(payload))]
 */
export function encryptVaultPayloadV2(payload, key, headerMeta) {
  const headerObj = {
    v: 2,
    slotId: headerMeta.slotId,
    kdf: 'pbkdf2-sha256',
    iterations: Number(headerMeta.iterations) || DEFAULT_PBKDF2_ITERATIONS,
    idSalt: headerMeta.idSalt,
    idHash: headerMeta.idHash,
    kdfSalt: headerMeta.kdfSalt,
  };
  const headerBytes = Buffer.from(JSON.stringify(headerObj), 'utf8');
  const lenBuf = Buffer.alloc(4);
  lenBuf.writeUInt32BE(headerBytes.length, 0);

  const compressed = gzipSync(Buffer.from(JSON.stringify(payload), 'utf8'));
  const iv = randomBytes(12);
  const cipher = createCipheriv('aes-256-gcm', key, iv);
  cipher.setAAD(Buffer.from(`qiyi-vault:${headerObj.slotId}`, 'utf8'));
  const encrypted = Buffer.concat([cipher.update(compressed), cipher.final()]);
  const tag = cipher.getAuthTag();
  return Buffer.concat([MAGIC_V2, lenBuf, headerBytes, iv, tag, encrypted]);
}

export function inspectVaultFileHeader(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 36) return null;
  if (buffer.subarray(0, 4).equals(MAGIC_V2)) {
    const headerLen = buffer.readUInt32BE(4);
    if (headerLen < 2 || headerLen > 65536 || buffer.length < 8 + headerLen + 28) return null;
    try {
      const header = JSON.parse(buffer.subarray(8, 8 + headerLen).toString('utf8'));
      if (header?.v !== 2 || !header.slotId || !header.idSalt || !header.idHash || !header.kdfSalt) return null;
      return { version: 2, header, bodyOffset: 8 + headerLen };
    } catch {
      return null;
    }
  }
  if (buffer.subarray(0, 4).equals(MAGIC_V1)) {
    return { version: 1, header: null, bodyOffset: 4 };
  }
  return null;
}

export function decryptVaultPayload(buffer, key, slotId) {
  const parsedHeader = inspectVaultFileHeader(buffer);
  if (!parsedHeader) {
    throw new AppError('密室文件格式损坏或版本不兼容。', 500);
  }
  const offset = parsedHeader.bodyOffset;
  const effectiveSlotId = parsedHeader.header?.slotId || slotId;
  const iv = buffer.subarray(offset, offset + 12);
  const tag = buffer.subarray(offset + 12, offset + 28);
  const ciphertext = buffer.subarray(offset + 28);
  let compressed;
  try {
    const decipher = createDecipheriv('aes-256-gcm', key, iv);
    decipher.setAAD(Buffer.from(`qiyi-vault:${effectiveSlotId}`, 'utf8'));
    decipher.setAuthTag(tag);
    compressed = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
  } catch {
    throw new AppError('ID 或密码不正确。', 401);
  }
  try {
    const jsonText = gunzipSync(compressed).toString('utf8');
    const parsed = JSON.parse(jsonText);
    if (!parsed || typeof parsed !== 'object') throw new Error('invalid');
    return parsed;
  } catch {
    throw new AppError('密室数据解压失败。', 500);
  }
}

function atomicWriteFile(filePath, content) {
  mkdirSync(dirname(filePath), { recursive: true, mode: 0o700 });
  const tempPath = `${filePath}.${randomUUID()}.tmp`;
  try {
    writeFileSync(tempPath, content, { mode: 0o600, flag: 'wx' });
    renameSync(tempPath, filePath);
  } catch (err) {
    try { rmSync(tempPath, { force: true }); } catch {}
    throw err;
  }
}

function secureEraseFile(filePath) {
  if (!existsSync(filePath)) return;
  try {
    const size = statSync(filePath).size;
    if (size > 0 && size <= 64 * 1024 * 1024) {
      writeFileSync(filePath, randomBytes(size));
    }
  } catch {}
  try {
    rmSync(filePath, { force: true });
  } catch {}
}

export function parseCookieHeader(header = '') {
  const result = {};
  if (typeof header !== 'string' || !header) return result;
  for (const part of header.split(';')) {
    const idx = part.indexOf('=');
    if (idx <= 0) continue;
    const key = part.slice(0, idx).trim();
    const val = part.slice(idx + 1).trim();
    if (key) result[key] = decodeURIComponent(val);
  }
  return result;
}

export function buildVaultCookie(token, { clear = false } = {}) {
  if (clear || !token) {
    return `${VAULT_COOKIE_NAME}=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0`;
  }
  return `${VAULT_COOKIE_NAME}=${encodeURIComponent(token)}; HttpOnly; SameSite=Strict; Path=/`;
}

export function exportVaultStorePayload(store, slotId) {
  const persona = store.get('SELECT * FROM personas ORDER BY createdAt LIMIT 1');
  const documents = store.all('SELECT * FROM documents ORDER BY createdAt');
  const chunks = store.all(`
    SELECT c.id, c.documentId, c.chunkIndex, c.content, COALESCE(v.headingPath, '') AS headingPath
    FROM chunks c
    LEFT JOIN chunk_vectors v ON v.chunkId = c.id
    ORDER BY c.documentId, c.chunkIndex
  `);
  const rawStickers = store.db.prepare(`
    SELECT s.id, s.name, s.description, s.tags, s.mime, s.data, s.animated, s.builtin, s.enabled, s.createdAt,
           COALESCE(p.scene, 'general') AS scene, COALESCE(p.intensity, 2) AS intensity
    FROM stickers s
    LEFT JOIN sticker_profiles p ON p.stickerId = s.id
    ORDER BY s.createdAt DESC
  `).all();
  const stickers = rawStickers.map(row => ({
    id: row.id,
    name: row.name,
    description: row.description,
    tags: row.tags,
    mime: row.mime,
    dataBase64: Buffer.from(row.data).toString('base64'),
    animated: Boolean(row.animated),
    builtin: Boolean(row.builtin),
    enabled: Boolean(row.enabled),
    scene: row.scene || 'general',
    intensity: Number(row.intensity || 2),
    createdAt: row.createdAt,
  }));
  const conversations = store.db.prepare('SELECT * FROM conversations ORDER BY createdAt').all();
  const messages = store.db.prepare('SELECT * FROM messages ORDER BY id').all();
  const memories = store.db.prepare('SELECT * FROM memories ORDER BY createdAt').all();
  const graphEntities = store.db.prepare('SELECT * FROM graph_entities').all();
  const graphRelations = store.db.prepare('SELECT * FROM graph_relations').all();
  const graphEvidence = store.db.prepare('SELECT * FROM graph_evidence').all();
  const memoryGraphState = store.db.prepare('SELECT * FROM memory_graph_state').all();
  const chatStates = store.db.prepare('SELECT * FROM chat_states').all();
  const familiarityState = store.db.prepare('SELECT * FROM familiarity_state').all();
  const conversationIntentState = store.db.prepare('SELECT * FROM conversation_intent_state').all();
  const conversationResponse = store.db.prepare('SELECT * FROM conversation_response').all();
  const bookmarks = store.db.prepare('SELECT * FROM message_bookmarks ORDER BY createdAt DESC').all();

  return {
    version: 1,
    slotId,
    updatedAt: now(),
    persona,
    documents,
    chunks,
    stickers,
    conversations,
    messages,
    memories,
    graphEntities,
    graphRelations,
    graphEvidence,
    memoryGraphState,
    chatStates,
    familiarityState,
    conversationIntentState,
    conversationResponse,
    bookmarks,
  };
}

export function hydrateVaultStore(store, payload) {
  const p = payload?.persona;
  if (!p || !p.id || !p.name || !p.systemPrompt) {
    throw new AppError('密室载荷缺少有效人设数据。', 500);
  }
  const stamp = now();
  store.transaction(() => {
    store.run(
      'INSERT INTO personas (id,name,description,systemPrompt,tone,greeting,createdAt,avatar,model,voiceId) VALUES (?,?,?,?,?,?,?,?,?,?)',
      p.id, p.name, p.description || '', p.systemPrompt, p.tone || '', p.greeting || '',
      p.createdAt || stamp, p.avatar || '', p.model || '', p.voiceId || ''
    );
    for (const d of Array.isArray(payload.documents) ? payload.documents : []) {
      store.run(
        'INSERT INTO documents (id,name,format,charCount,chunkCount,createdAt) VALUES (?,?,?,?,?,?)',
        d.id, d.name, d.format || 'md', Number(d.charCount || 0), Number(d.chunkCount || 0), d.createdAt || stamp
      );
    }
    for (const c of Array.isArray(payload.chunks) ? payload.chunks : []) {
      store.run(
        'INSERT INTO chunks (id,documentId,chunkIndex,content) VALUES (?,?,?,?)',
        c.id, c.documentId, Number(c.chunkIndex || 1), c.content || ''
      );
    }
    for (const s of Array.isArray(payload.stickers) ? payload.stickers : []) {
      const bin = Buffer.from(s.dataBase64 || '', 'base64');
      store.run(
        'INSERT INTO stickers (id,name,description,tags,mime,data,animated,builtin,enabled,createdAt) VALUES (?,?,?,?,?,?,?,?,?,?)',
        s.id, s.name, s.description || '', s.tags || '', s.mime || 'image/png', bin,
        s.animated ? 1 : 0, s.builtin ? 1 : 0, s.enabled === false ? 0 : 1, s.createdAt || stamp
      );
      store.run(
        'INSERT OR REPLACE INTO sticker_profiles (stickerId,scene,intensity) VALUES (?,?,?)',
        s.id, s.scene || 'general', Number(s.intensity || 2)
      );
    }
    for (const c of Array.isArray(payload.conversations) ? payload.conversations : []) {
      store.run(
        'INSERT INTO conversations (id,personaId,title,mode,summaryCursor,summarizedAt,createdAt,updatedAt,kind,scenePrompt,maxAutoTurns,parentConversationId,branchedFromMessageId) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)',
        c.id, c.personaId || p.id, c.title || '新的对话', 'chat', Number(c.summaryCursor || 0),
        c.summarizedAt || stamp, c.createdAt || stamp, c.updatedAt || stamp,
        c.kind || 'direct', c.scenePrompt || '', Number(c.maxAutoTurns || 3),
        c.parentConversationId || null, c.branchedFromMessageId ?? null
      );
    }
    for (const m of Array.isArray(payload.messages) ? payload.messages : []) {
      const sources = typeof m.sources === 'string' ? m.sources : JSON.stringify(m.sources || []);
      const recalledMemories = typeof m.recalledMemories === 'string' ? m.recalledMemories : JSON.stringify(m.recalledMemories || []);
      const attachments = typeof m.attachments === 'string' ? m.attachments : JSON.stringify(m.attachments || []);
      const responseBehavior = typeof m.responseBehavior === 'string' ? m.responseBehavior : JSON.stringify(m.responseBehavior || {});
      store.run(
        'INSERT INTO messages (id,conversationId,role,content,sources,recalledMemories,createdAt,attachments,responseBehavior,musicFeedback,reasoning,origin,readAt,speakerPersonaId,directorNote) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
        m.id, m.conversationId, m.role, m.content, sources, recalledMemories, m.createdAt || stamp,
        attachments, responseBehavior, m.musicFeedback || '', m.reasoning || '',
        m.origin || 'user', m.readAt || null, m.speakerPersonaId || null, m.directorNote || ''
      );
    }
    for (const mem of Array.isArray(payload.memories) ? payload.memories : []) {
      store.run(
        'INSERT INTO memories (id,personaId,content,category,importance,confidence,source,mentions,accessCount,pinned,status,scope,supersededBy,validFrom,validUntil,createdAt,reinforcedAt,lastAccessedAt,confirmedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
        mem.id, mem.personaId || p.id, mem.content, mem.category || 'fact',
        Number(mem.importance ?? 0.7), Number(mem.confidence ?? 0.9), mem.source || 'manual',
        Number(mem.mentions || 1), Number(mem.accessCount || 0), mem.pinned ? 1 : 0,
        mem.status || 'active', 'persona',
        mem.supersededBy || null, mem.validFrom || null, mem.validUntil || null,
        mem.createdAt || stamp, mem.reinforcedAt || stamp,
        mem.lastAccessedAt || null, mem.confirmedAt || null
      );
    }
    for (const ent of Array.isArray(payload.graphEntities) ? payload.graphEntities : []) {
      store.run('INSERT OR IGNORE INTO graph_entities (id,personaId,name,normalizedName,type) VALUES (?,?,?,?,?)', ent.id, ent.personaId || p.id, ent.name, ent.normalizedName, ent.type || 'concept');
    }
    for (const rel of Array.isArray(payload.graphRelations) ? payload.graphRelations : []) {
      store.run('INSERT OR IGNORE INTO graph_relations (id,personaId,subjectId,predicate,normalizedPredicate,objectId) VALUES (?,?,?,?,?,?)', rel.id, rel.personaId || p.id, rel.subjectId, rel.predicate, rel.normalizedPredicate, rel.objectId);
    }
    for (const ev of Array.isArray(payload.graphEvidence) ? payload.graphEvidence : []) {
      store.run('INSERT OR IGNORE INTO graph_evidence (memoryId,relationId) VALUES (?,?)', ev.memoryId, ev.relationId);
    }
    for (const gs of Array.isArray(payload.memoryGraphState) ? payload.memoryGraphState : []) {
      store.run('INSERT OR IGNORE INTO memory_graph_state (memoryId,contentHash,revision,extractedAt) VALUES (?,?,?,?)', gs.memoryId, gs.contentHash, gs.revision, gs.extractedAt || null);
    }
    for (const cs of Array.isArray(payload.chatStates) ? payload.chatStates : []) {
      store.run('INSERT OR REPLACE INTO chat_states (conversationId,value,revision,manualRevision) VALUES (?,?,?,?)', cs.conversationId, typeof cs.value === 'string' ? cs.value : JSON.stringify(cs.value), Number(cs.revision || 0), Number(cs.manualRevision || 0));
    }
    for (const fsRow of Array.isArray(payload.familiarityState) ? payload.familiarityState : []) {
      store.run('INSERT OR REPLACE INTO familiarity_state (personaId,score,note,revision,updatedAt) VALUES (?,?,?,?,?)', fsRow.personaId || p.id, fsRow.score ?? null, fsRow.note || '', Number(fsRow.revision || 0), fsRow.updatedAt || null);
    }
    for (const cis of Array.isArray(payload.conversationIntentState) ? payload.conversationIntentState : []) {
      store.run('INSERT OR REPLACE INTO conversation_intent_state (conversationId,value,version) VALUES (?,?,?)', cis.conversationId, typeof cis.value === 'string' ? cis.value : JSON.stringify(cis.value), Number(cis.version || 1));
    }
    for (const cr of Array.isArray(payload.conversationResponse) ? payload.conversationResponse : []) {
      store.run('INSERT OR REPLACE INTO conversation_response (conversationId,musicMuted) VALUES (?,?)', cr.conversationId, cr.musicMuted ? 1 : 0);
    }
    for (const bm of Array.isArray(payload.bookmarks) ? payload.bookmarks : []) {
      store.run('INSERT OR IGNORE INTO message_bookmarks (id,messageId,conversationId,personaId,note,createdAt) VALUES (?,?,?,?,?,?)', bm.id, bm.messageId, bm.conversationId, bm.personaId || p.id, bm.note || '', bm.createdAt || stamp);
    }
  });
}

export function createVaultManager({ vaultDir = null, stagingDir = null, mainApi, modelOptions = {} } = {}) {
  const manifestPath = vaultDir ? join(vaultDir, 'manifest.json') : null;
  const sessions = new Map();
  let failedAttempts = 0;
  let lockoutUntil = 0;

  function checkRateLimit() {
    const nowMs = Date.now();
    if (lockoutUntil > nowMs) {
      const waitSec = Math.ceil((lockoutUntil - nowMs) / 1000);
      throw new AppError(`尝试次数过多，请 ${waitSec} 秒后再试。`, 429);
    }
  }
  function recordFailure() {
    failedAttempts += 1;
    if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
      lockoutUntil = Date.now() + LOCKOUT_MS;
      failedAttempts = 0;
    }
  }
  function resetFailures() {
    failedAttempts = 0;
    lockoutUntil = 0;
  }

  function readManifest() {
    let manifest = { version: 2, slots: [] };
    if (manifestPath && existsSync(manifestPath)) {
      try {
        const parsed = JSON.parse(readFileSync(manifestPath, 'utf8'));
        if (parsed && Array.isArray(parsed.slots)) {
          manifest = { version: parsed.version || 2, slots: [...parsed.slots] };
        }
      } catch {}
    }
    if (vaultDir && existsSync(vaultDir)) {
      const bySlot = new Map(manifest.slots.map(s => [s.slotId, s]));
      for (const name of readdirSync(vaultDir)) {
        if (!name.endsWith('.vault.enc')) continue;
        const fullPath = join(vaultDir, name);
        try {
          const buf = readFileSync(fullPath);
          const info = inspectVaultFileHeader(buf);
          if (info && info.version === 2 && info.header?.slotId && info.header?.idSalt && info.header?.idHash && info.header?.kdfSalt) {
            const h = info.header;
            const existing = bySlot.get(h.slotId);
            const discovered = {
              slotId: h.slotId,
              idSalt: h.idSalt,
              idHash: h.idHash,
              kdfSalt: h.kdfSalt,
              kdf: { algo: h.kdf || 'pbkdf2-sha256', iterations: h.iterations || DEFAULT_PBKDF2_ITERATIONS },
              file: name,
              createdAt: existing?.createdAt || now(),
              updatedAt: existing?.updatedAt || now(),
            };
            bySlot.set(h.slotId, discovered);
          }
        } catch {}
      }
      manifest.slots = [...bySlot.values()];
    }
    return manifest;
  }

  function writeManifest(manifest) {
    if (!manifestPath) throw new AppError('当前服务未启用密室持久化目录。', 400);
    atomicWriteFile(manifestPath, JSON.stringify(manifest, null, 2));
  }

  function listStagedEntries() {
    if (!stagingDir || !existsSync(stagingDir)) return [];
    const entries = [];
    for (const name of readdirSync(stagingDir)) {
      if (!name.endsWith('.staged.json')) continue;
      const fullPath = join(stagingDir, name);
      try {
        const parsed = JSON.parse(readFileSync(fullPath, 'utf8'));
        if (parsed && parsed.slotId && parsed.idSalt && parsed.idHash && parsed.payload?.persona) {
          entries.push({ filePath: fullPath, ...parsed });
        }
      } catch {}
    }
    return entries;
  }

  function findSlotById(manifest, normalizedId) {
    for (const slot of manifest.slots) {
      try {
        const computed = hashVaultId(normalizedId, slot.idSalt, slot.kdf);
        const expected = Buffer.from(slot.idHash, 'hex');
        if (computed.length === expected.length && timingSafeEqual(computed, expected)) {
          return slot;
        }
      } catch {}
    }
    return null;
  }

  function findStagedById(normalizedId) {
    for (const entry of listStagedEntries()) {
      try {
        const computed = hashVaultId(normalizedId, entry.idSalt, entry.kdf);
        const expected = Buffer.from(entry.idHash, 'hex');
        if (computed.length === expected.length && timingSafeEqual(computed, expected)) {
          return entry;
        }
      } catch {}
    }
    return null;
  }

  function createRuntime(slot, key, payload) {
    const vStore = createStore(':memory:', { skipDefaultPersona: true });
    hydrateVaultStore(vStore, payload);
    const vApi = createService(vStore, {
      ...modelOptions,
      sharedModel: mainApi.model,
      sharedGuides: mainApi.guides,
      sharedTts: mainApi.tts,
      skipBuiltinStickers: true,
      sharedMediaSettings: () => mainApi.media.settings(),
    });
    const filePath = join(vaultDir, basename(slot.file));
    const runtime = {
      slotId: slot.slotId,
      filePath,
      key: Buffer.from(key),
      slotMeta: { ...slot },
      store: vStore,
      api: vApi,
      persona() {
        return vStore.get('SELECT * FROM personas ORDER BY createdAt LIMIT 1');
      },
      persist() {
        const snapshot = exportVaultStorePayload(vStore, slot.slotId);
        const encrypted = encryptVaultPayloadV2(snapshot, runtime.key, {
          slotId: slot.slotId,
          iterations: runtime.slotMeta.kdf?.iterations || DEFAULT_PBKDF2_ITERATIONS,
          idSalt: runtime.slotMeta.idSalt,
          idHash: runtime.slotMeta.idHash,
          kdfSalt: runtime.slotMeta.kdfSalt,
        });
        atomicWriteFile(filePath, encrypted);
        const manifest = readManifest();
        const found = manifest.slots.find(s => s.slotId === slot.slotId);
        if (found) {
          found.updatedAt = now();
          writeManifest(manifest);
        }
      },
      destroy() {
        try { runtime.key.fill(0); } catch {}
        try { vStore.close(); } catch {}
      },
    };
    return runtime;
  }

  function getOrCreateSession(token) {
    if (token && sessions.has(token)) {
      const s = sessions.get(token);
      s.lastSeen = Date.now();
      return { token, session: s, created: false };
    }
    const nextToken = randomBytes(32).toString('hex');
    const session = { slots: new Map(), activeSlotId: null, createdAt: Date.now(), lastSeen: Date.now() };
    sessions.set(nextToken, session);
    return { token: nextToken, session, created: true };
  }

  function getSession(token) {
    if (!token || !sessions.has(token)) return null;
    const s = sessions.get(token);
    s.lastSeen = Date.now();
    return s;
  }

  function statusFor(token) {
    const session = getSession(token);
    const unlocked = [];
    if (session) {
      for (const rt of session.slots.values()) {
        const p = rt.persona();
        if (p) unlocked.push({ slotId: rt.slotId, personaId: p.id, personaName: p.name });
      }
    }
    const manifest = readManifest();
    const stagedCount = listStagedEntries().length;
    return {
      enabled: Boolean(vaultDir),
      hasConfigured: manifest.slots.length > 0,
      hasStaged: stagedCount > 0,
      stagedCount,
      unlocked,
      activeSlotId: session?.activeSlotId || unlocked[0]?.slotId || null,
    };
  }

  function sealStagedVault(token, { vaultId, password, confirmPassword } = {}) {
    checkRateLimit();
    if (!vaultDir) throw new AppError('当前模式未配置密室存储目录。', 400);
    const normalizedId = normalizeVaultId(vaultId);
    const cleanPass = validateVaultPassword(password, '密码');
    if (confirmPassword !== undefined && confirmPassword !== cleanPass) {
      throw new AppError('两次输入的密码不一致。', 400);
    }

    const staged = findStagedById(normalizedId);
    if (!staged) {
      recordFailure();
      throw new AppError('未找到匹配的待封存隐藏空间 ID，或该空间已完成封存。', 404);
    }
    const manifest = readManifest();
    if (manifest.slots.some(s => s.slotId === staged.slotId) || findSlotById(manifest, normalizedId)) {
      throw new AppError('该隐藏空间已完成加密封存，请直接输入 ID 和密码解锁。', 409);
    }

    const kdfSpec = { algo: 'pbkdf2-sha256', iterations: DEFAULT_PBKDF2_ITERATIONS };
    const idSalt = randomBytes(16).toString('hex');
    const idHash = hashVaultId(normalizedId, idSalt, kdfSpec).toString('hex');
    const kdfSalt = randomBytes(16).toString('hex');
    const key = deriveVaultKey(normalizedId, cleanPass, kdfSalt, kdfSpec);

    const fileName = `${staged.slotId}.vault.enc`;
    const encPath = join(vaultDir, fileName);
    const encrypted = encryptVaultPayloadV2(staged.payload, key, {
      slotId: staged.slotId,
      iterations: DEFAULT_PBKDF2_ITERATIONS,
      idSalt,
      idHash,
      kdfSalt,
    });
    atomicWriteFile(encPath, encrypted);

    const stamp = now();
    const slot = {
      slotId: staged.slotId,
      idSalt,
      idHash,
      kdfSalt,
      kdf: kdfSpec,
      file: fileName,
      createdAt: stamp,
      updatedAt: stamp,
    };
    manifest.slots.push(slot);
    writeManifest(manifest);

    secureEraseFile(staged.filePath);
    resetFailures();

    const { token: sessionToken, session } = getOrCreateSession(token);
    if (session.slots.has(slot.slotId)) session.slots.get(slot.slotId).destroy();
    const runtime = createRuntime(slot, key, staged.payload);
    key.fill(0);
    session.slots.set(slot.slotId, runtime);
    session.activeSlotId = slot.slotId;

    return {
      cookie: buildVaultCookie(sessionToken),
      slotId: slot.slotId,
      persona: { ...runtime.persona(), isVault: true, vaultSlotId: slot.slotId },
      vault: statusFor(sessionToken),
    };
  }

  function unlockVault(token, { vaultId, password } = {}) {
    checkRateLimit();
    if (!vaultDir) throw new AppError('当前模式未启用密室存储。', 400);
    const normalizedId = normalizeVaultId(vaultId);
    const manifest = readManifest();
    const slot = findSlotById(manifest, normalizedId);
    if (!slot) {
      const staged = findStagedById(normalizedId);
      if (staged) {
        return {
          needsSeal: true,
          message: '该隐藏空间尚未设置首次密码，请为其设置独立密码完成加密封存。',
        };
      }
      recordFailure();
      throw new AppError('ID 或密码不正确。', 401);
    }

    const cleanPass = validateVaultPassword(password, '密码');
    const filePath = join(vaultDir, basename(slot.file));
    if (!existsSync(filePath)) {
      throw new AppError('密室加密文件缺失，请检查本地数据目录。', 500);
    }
    const key = deriveVaultKey(normalizedId, cleanPass, slot.kdfSalt, slot.kdf);
    let payload;
    try {
      payload = decryptVaultPayload(readFileSync(filePath), key, slot.slotId);
    } catch (err) {
      key.fill(0);
      if (err instanceof AppError && err.status === 401) recordFailure();
      throw err;
    }

    resetFailures();
    const { token: sessionToken, session } = getOrCreateSession(token);
    if (session.slots.has(slot.slotId)) {
      session.slots.get(slot.slotId).destroy();
    }
    const runtime = createRuntime(slot, key, payload);
    key.fill(0);
    session.slots.set(slot.slotId, runtime);
    session.activeSlotId = slot.slotId;

    return {
      cookie: buildVaultCookie(sessionToken),
      slotId: slot.slotId,
      persona: { ...runtime.persona(), isVault: true, vaultSlotId: slot.slotId },
      vault: statusFor(sessionToken),
    };
  }

  function lockVault(token, { slotId = '' } = {}) {
    const session = getSession(token);
    if (!session) {
      return { cookie: buildVaultCookie('', { clear: true }), lockedAll: true, vault: statusFor(null) };
    }
    if (slotId) {
      const rt = session.slots.get(slotId);
      if (rt) {
        rt.destroy();
        session.slots.delete(slotId);
      }
      if (session.activeSlotId === slotId) {
        session.activeSlotId = [...session.slots.keys()][0] || null;
      }
      if (session.slots.size === 0) {
        sessions.delete(token);
        return { cookie: buildVaultCookie('', { clear: true }), lockedAll: true, vault: statusFor(null) };
      }
      return { cookie: null, lockedAll: false, vault: statusFor(token) };
    }
    for (const rt of session.slots.values()) rt.destroy();
    session.slots.clear();
    sessions.delete(token);
    return { cookie: buildVaultCookie('', { clear: true }), lockedAll: true, vault: statusFor(null) };
  }

  function changePassword(token, { vaultId, currentPassword, newPassword, confirmPassword } = {}) {
    checkRateLimit();
    const session = getSession(token);
    if (!session || session.slots.size === 0) throw new AppError('请先解锁该隐藏空间后再修改密码。', 401);
    const normalizedId = normalizeVaultId(vaultId);
    const oldPass = validateVaultPassword(currentPassword, '原密码');
    const nextPass = validateVaultPassword(newPassword, '新密码');
    if (confirmPassword !== undefined && confirmPassword !== nextPass) {
      throw new AppError('两次输入的新密码不一致。', 400);
    }
    const manifest = readManifest();
    const slot = findSlotById(manifest, normalizedId);
    if (!slot || !session.slots.has(slot.slotId)) {
      recordFailure();
      throw new AppError('ID 或原密码不正确。', 401);
    }
    const filePath = join(vaultDir, basename(slot.file));
    const oldKey = deriveVaultKey(normalizedId, oldPass, slot.kdfSalt, slot.kdf);
    try {
      decryptVaultPayload(readFileSync(filePath), oldKey, slot.slotId);
    } catch {
      oldKey.fill(0);
      recordFailure();
      throw new AppError('ID 或原密码不正确。', 401);
    }
    oldKey.fill(0);

    const kdfSpec = { algo: 'pbkdf2-sha256', iterations: DEFAULT_PBKDF2_ITERATIONS };
    const newIdSalt = randomBytes(16).toString('hex');
    const newIdHash = hashVaultId(normalizedId, newIdSalt, kdfSpec).toString('hex');
    const newKdfSalt = randomBytes(16).toString('hex');
    const newKey = deriveVaultKey(normalizedId, nextPass, newKdfSalt, kdfSpec);
    const runtime = session.slots.get(slot.slotId);
    try {
      runtime.key.fill(0);
      runtime.key = Buffer.from(newKey);
      slot.idSalt = newIdSalt;
      slot.idHash = newIdHash;
      slot.kdfSalt = newKdfSalt;
      slot.kdf = kdfSpec;
      slot.updatedAt = now();
      runtime.slotMeta = { ...slot };
      const snapshot = exportVaultStorePayload(runtime.store, slot.slotId);
      const encrypted = encryptVaultPayloadV2(snapshot, runtime.key, {
        slotId: slot.slotId,
        iterations: DEFAULT_PBKDF2_ITERATIONS,
        idSalt: newIdSalt,
        idHash: newIdHash,
        kdfSalt: newKdfSalt,
      });
      atomicWriteFile(filePath, encrypted);
      writeManifest(manifest);
      resetFailures();
    } finally {
      newKey.fill(0);
    }
    return { ok: true, slotId: slot.slotId };
  }

  function exportEncryptedFile(token, slotId) {
    const rt = getRuntimeBySlot(token, slotId);
    if (!rt) throw new AppError('请先解锁该隐藏空间再导出加密包。', 403);
    rt.persist();
    const data = readFileSync(rt.filePath);
    return { fileName: `${rt.slotId}.vault.enc`, data };
  }

  function getUnlockedRuntimes(token) {
    const session = getSession(token);
    return session ? [...session.slots.values()] : [];
  }

  function getRuntimeBySlot(token, slotId) {
    const session = getSession(token);
    if (!session || !slotId) return null;
    return session.slots.get(slotId) || null;
  }

  function findRuntimeByPersona(token, personaId) {
    if (!personaId) return null;
    for (const rt of getUnlockedRuntimes(token)) {
      if (rt.store.get('SELECT id FROM personas WHERE id=?', personaId)) return rt;
    }
    return null;
  }

  function findRuntimeByConversation(token, conversationId) {
    if (!conversationId) return null;
    for (const rt of getUnlockedRuntimes(token)) {
      if (rt.store.get('SELECT id FROM conversations WHERE id=?', conversationId)) return rt;
    }
    return null;
  }

  function findRuntimeByDocument(token, documentId) {
    if (!documentId) return null;
    for (const rt of getUnlockedRuntimes(token)) {
      if (rt.store.get('SELECT id FROM documents WHERE id=?', documentId)) return rt;
    }
    return null;
  }

  function findRuntimeByMemory(token, memoryId) {
    if (!memoryId) return null;
    for (const rt of getUnlockedRuntimes(token)) {
      if (rt.store.get('SELECT id FROM memories WHERE id=?', memoryId)) return rt;
    }
    return null;
  }

  function findRuntimeByBookmark(token, bookmarkId) {
    if (!bookmarkId) return null;
    for (const rt of getUnlockedRuntimes(token)) {
      if (rt.store.get('SELECT id FROM message_bookmarks WHERE id=?', bookmarkId)) return rt;
    }
    return null;
  }

  function findRuntimeByMessage(token, messageId) {
    const numId = Number(messageId);
    if (!Number.isInteger(numId) || numId <= 0) return null;
    for (const rt of getUnlockedRuntimes(token)) {
      if (rt.store.get('SELECT id FROM messages WHERE id=?', numId)) return rt;
    }
    return null;
  }

  function findRuntimeBySticker(token, stickerId) {
    if (!stickerId) return null;
    for (const rt of getUnlockedRuntimes(token)) {
      if (rt.store.get('SELECT id FROM stickers WHERE id=?', stickerId)) return rt;
    }
    return null;
  }

  function decorateBootstrap(baseBootstrap, token) {
    const runtimes = getUnlockedRuntimes(token);
    const vaultStatus = statusFor(token);
    if (!runtimes.length) {
      return { ...baseBootstrap, vault: vaultStatus };
    }

    const personas = [...baseBootstrap.personas];
    const conversations = [...baseBootstrap.conversations];
    const documents = baseBootstrap.documents.map(d => ({ ...d, vaultSlotId: null, personaId: null }));
    const memories = [...baseBootstrap.memories];
    const bookmarks = [...baseBootstrap.bookmarks];
    const stickers = baseBootstrap.media.stickers.map(s => ({ ...s, vaultSlotId: null, personaId: null }));

    for (const rt of runtimes) {
      const vb = rt.api.bootstrap();
      const vp = rt.persona();
      for (const p of vb.personas) personas.push({ ...p, isVault: true, vaultSlotId: rt.slotId });
      for (const c of vb.conversations) conversations.push({ ...c, mode: 'chat', isVault: true, vaultSlotId: rt.slotId });
      for (const d of vb.documents) documents.unshift({ ...d, isVault: true, vaultSlotId: rt.slotId, personaId: vp?.id || null });
      for (const m of vb.memories) memories.push({ ...m, isVault: true, vaultSlotId: rt.slotId });
      for (const b of vb.bookmarks) bookmarks.unshift({ ...b, isVault: true, vaultSlotId: rt.slotId });
      for (const s of vb.media.stickers) stickers.push({ ...s, isVault: true, vaultSlotId: rt.slotId, personaId: vp?.id || null });
    }

    conversations.sort((a, b) => String(b.updatedAt || '').localeCompare(String(a.updatedAt || '')));
    return {
      ...baseBootstrap,
      personas,
      conversations,
      documents,
      memories,
      bookmarks,
      media: { ...baseBootstrap.media, stickers },
      stats: {
        ...baseBootstrap.stats,
        conversationCount: conversations.length,
        documentCount: documents.length,
        activeMemoryCount: memories.filter(m => m.status === 'active').length,
      },
      vault: vaultStatus,
    };
  }

  function close() {
    for (const session of sessions.values()) {
      for (const rt of session.slots.values()) rt.destroy();
      session.slots.clear();
    }
    sessions.clear();
  }

  return {
    statusFor,
    sealStagedVault,
    unlockVault,
    lockVault,
    changePassword,
    exportEncryptedFile,
    getUnlockedRuntimes,
    getRuntimeBySlot,
    findRuntimeByPersona,
    findRuntimeByConversation,
    findRuntimeByDocument,
    findRuntimeByMemory,
    findRuntimeByBookmark,
    findRuntimeByMessage,
    findRuntimeBySticker,
    decorateBootstrap,
    close,
  };
}

export function writeStagedVaultFile(stagingDir, { slotId, vaultId, payload }) {
  const normalizedId = normalizeVaultId(vaultId);
  const kdfSpec = { algo: 'pbkdf2-sha256', iterations: DEFAULT_PBKDF2_ITERATIONS };
  const idSalt = randomBytes(16).toString('hex');
  const idHash = hashVaultId(normalizedId, idSalt, kdfSpec).toString('hex');
  const outPath = join(stagingDir, `${slotId}.staged.json`);
  atomicWriteFile(outPath, JSON.stringify({
    version: 2,
    slotId,
    idSalt,
    idHash,
    kdf: kdfSpec,
    createdAt: now(),
    payload,
  }));
  return outPath;
}
