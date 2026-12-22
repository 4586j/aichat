import { timingSafeEqual } from 'node:crypto';
import { id, now } from './store.mjs';
import { AppError } from './model.mjs';
import { MEMORY_SCOPES } from './memory-logic.mjs';

const VALID_CATEGORIES = new Set(['fact', 'preference', 'goal', 'constraint', 'summary']);
const VALID_DOC_EXTS = /\.(txt|md|json|pdf|docx)$/i;

export function isPrivateLanHost(hostHeader, expectedPort) {
  const raw = String(hostHeader || '').trim().toLowerCase();
  const match = raw.match(/^([0-9.]+|localhost)(?::(\d+))?$/);
  if (!match) return false;
  const hostname = match[1];
  const port = match[2] ? Number(match[2]) : 80;
  if (expectedPort && port !== Number(expectedPort)) return false;
  if (hostname === 'localhost' || hostname === '127.0.0.1') return true;
  const parts = hostname.split('.').map(Number);
  if (parts.length !== 4 || parts.some(n => !Number.isInteger(n) || n < 0 || n > 255)) return false;
  if (parts[0] === 10) return true;
  if (parts[0] === 192 && parts[1] === 168) return true;
  if (parts[0] === 172 && parts[1] >= 16 && parts[1] <= 31) return true;
  return false;
}

export function verifySyncBearerToken(authHeader, configuredToken) {
  const expected = String(configuredToken || '').trim();
  if (!expected) return false;
  const raw = String(authHeader || '').trim();
  const match = raw.match(/^Bearer\s+(.+)$/i);
  if (!match) return false;
  const providedBuf = Buffer.from(match[1].trim(), 'utf8');
  const expectedBuf = Buffer.from(expected, 'utf8');
  if (providedBuf.length !== expectedBuf.length) return false;
  return timingSafeEqual(providedBuf, expectedBuf);
}

export function getSyncCapabilities() {
  return {
    format: 'qiyi-sync-v1',
    version: 1,
    scopes: [...MEMORY_SCOPES],
    authRequired: Boolean(process.env.QIYI_SYNC_TOKEN?.trim()),
    endpoints: [
      'GET /api/sync/v1/capabilities',
      'GET /api/sync/v1/snapshot',
      'POST /api/sync/v1/documents',
      'POST /api/sync/v1/memories',
    ],
  };
}

export function getSyncSnapshot(store) {
  const personas = store.all('SELECT id, name FROM personas ORDER BY createdAt');
  const documents = store.all('SELECT id, name, format, charCount, chunkCount, createdAt FROM documents ORDER BY createdAt');
  const chunks = store.all('SELECT id, documentId, chunkIndex, content FROM chunks ORDER BY documentId, chunkIndex');
  const memories = store.all(
    'SELECT id, personaId, content, category, importance, confidence, pinned, status, scope, supersededBy, validFrom, validUntil, createdAt, reinforcedAt FROM memories ORDER BY createdAt'
  );
  const journals = store.all('SELECT date, mood, summary, userNote, companionComment, scope, personaId, updatedAt FROM daily_journals ORDER BY date DESC');
  return {
    format: 'qiyi-sync-v1',
    version: 1,
    exportedAt: now(),
    data: { personas, documents, chunks, memories, journals },
  };
}

function normalizeDocFileName(rawName) {
  const clean = String(rawName || '').trim().replace(/[\\/]/g, '_').slice(0, 180);
  if (!clean) throw new AppError('文档名称不能为空。', 400);
  return VALID_DOC_EXTS.test(clean) ? clean : `${clean}.md`;
}

export async function syncImportDocument(store, knowledge, input = {}) {
  const rawName = input.name ?? input.title ?? '';
  const name = normalizeDocFileName(rawName);
  const existing = store.get('SELECT * FROM documents WHERE lower(name)=lower(?) LIMIT 1', name);
  if (existing) {
    return { status: 'duplicate', document: existing };
  }
  let base64Data = typeof input.data === 'string' && input.data.trim() ? input.data.trim() : '';
  if (!base64Data && typeof input.content === 'string' && input.content.trim()) {
    base64Data = Buffer.from(input.content, 'utf8').toString('base64');
  }
  if (!base64Data) throw new AppError('文档内容不能为空。', 400);
  const document = await knowledge.importDocument(name, base64Data);
  return { status: 'created', document };
}

export function syncImportMemory(store, input = {}) {
  const content = typeof input.content === 'string' ? input.content.trim().slice(0, 1000) : '';
  if (!content) throw new AppError('记忆内容不能为空。', 400);

  // Reject unrecognized scopes explicitly instead of silently coercing to 'shared'.
  const rawScope = input.scope === undefined || input.scope === null || String(input.scope).trim() === ''
    ? 'persona'
    : String(input.scope).trim().toLowerCase();
  if (!MEMORY_SCOPES.includes(rawScope)) {
    throw new AppError(`不支持的记忆作用域：${rawScope}。仅允许 shared / persona / agent。`, 400);
  }

  const rawCategory = String(input.category ?? input.kind ?? 'fact').trim().toLowerCase();
  const category = VALID_CATEGORIES.has(rawCategory) ? rawCategory : 'fact';

  const rawImp = Number(input.importance ?? input.weight ?? 0.7);
  if (!Number.isFinite(rawImp)) throw new AppError('记忆重要性必须是有效数值。', 400);
  const importance = rawImp > 1
    ? Math.max(0, Math.min(1, Number((rawImp / 5).toFixed(2))))
    : Math.max(0, Math.min(1, rawImp));

  const rawConf = Number(input.confidence ?? 0.85);
  const confidence = Number.isFinite(rawConf) ? Math.max(0, Math.min(1, rawConf)) : 0.85;
  const pinned = input.pinned ? 1 : 0;
  const validFrom = typeof input.validFrom === 'string' && input.validFrom.trim() ? input.validFrom.trim() : null;
  const validUntil = typeof input.validUntil === 'string' && input.validUntil.trim() ? input.validUntil.trim() : null;

  let personaId = typeof input.personaId === 'string' && input.personaId.trim() ? input.personaId.trim() : '';
  if (personaId) {
    const exists = store.get('SELECT id FROM personas WHERE id=?', personaId);
    if (!exists) personaId = '';
  }
  if (!personaId) {
    const fallback = store.get('SELECT id FROM personas ORDER BY createdAt ASC LIMIT 1');
    if (!fallback) throw new AppError('电脑端尚未创建任何角色，无法写入同步记忆。', 400);
    personaId = fallback.id;
  }

  const existing = store.get(
    'SELECT * FROM memories WHERE scope=? AND personaId=? AND lower(trim(content))=lower(trim(?)) LIMIT 1',
    rawScope,
    personaId,
    content
  );
  if (existing) {
    return { status: 'duplicate', memory: existing };
  }

  const memId = id();
  const stamp = now();
  store.run(
    'INSERT INTO memories (id,personaId,content,category,importance,confidence,source,pinned,status,scope,validFrom,validUntil,createdAt,reinforcedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)',
    memId, personaId, content, category, importance, confidence, 'android_lan_sync',
    pinned, 'active', rawScope, validFrom, validUntil, stamp, stamp
  );
  return { status: 'created', memory: store.get('SELECT * FROM memories WHERE id=?', memId) };
}
