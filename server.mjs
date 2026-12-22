import http from 'node:http';
import { readFile, stat } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { dirname, resolve, join } from 'node:path';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { createStore } from './lib/store.mjs';
import { createService } from './lib/service.mjs';
import { AppError } from './lib/model.mjs';
import { PET_CATALOG } from './lib/pets.mjs';
import { petSprite } from './public/pet-motion.js';
import { petClipSprite, PET_CLIPS } from './public/pet-clips.js';
import { SSE_EVENTS, SSE_PHASES } from './public/sse-protocol.js';
import { loadLocalEnvironment, readTunnelConfig, createTunnelManager } from './lib/startup.mjs';
import { createLocalModelKey } from './lib/local-model-key.mjs';
import { createVaultManager, parseCookieHeader, VAULT_COOKIE_NAME } from './lib/hidden-vault.mjs';
import { isPrivateLanHost, verifySyncBearerToken } from './lib/sync-v1.mjs';
import { once } from 'node:events';

const ROOT = fileURLToPath(new URL('.', import.meta.url));
const STATIC = new Map([
  ['/', ['index.html', 'text/html; charset=utf-8']],
  ['/index.html', ['index.html', 'text/html; charset=utf-8']],
  ['/app.js', ['app.js', 'text/javascript; charset=utf-8']],
  ['/streaming.js', ['streaming.js', 'text/javascript; charset=utf-8']],
  ['/attachments.js', ['attachments.js', 'text/javascript; charset=utf-8']],
  ['/sse-protocol.js', ['sse-protocol.js', 'text/javascript; charset=utf-8']],
  ['/styles.css', ['styles.css', 'text/css; charset=utf-8']],
  ['/garden.css', ['garden.css', 'text/css; charset=utf-8']],
  ['/garden-v4.css', ['garden-v4.css', 'text/css; charset=utf-8']],
  ['/garden-ui.js', ['garden-ui.js', 'text/javascript; charset=utf-8']],
  ['/entrance.css', ['entrance.css', 'text/css; charset=utf-8']],
  ['/entrance.js', ['entrance.js', 'text/javascript; charset=utf-8']],
  ['/media.js', ['media.js', 'text/javascript; charset=utf-8']],
  ['/media.css', ['media.css', 'text/css; charset=utf-8']],
  ['/mail.js', ['mail.js', 'text/javascript; charset=utf-8']],
  ['/mail.css', ['mail.css', 'text/css; charset=utf-8']],
  ['/guides.js', ['guides.js', 'text/javascript; charset=utf-8']],
  ['/guides.css', ['guides.css', 'text/css; charset=utf-8']],
  ['/pets.js', ['pets.js', 'text/javascript; charset=utf-8']],
  ['/pets.css', ['pets.css', 'text/css; charset=utf-8']],
  ['/pet-motion.js', ['pet-motion.js', 'text/javascript; charset=utf-8']],
  ['/pet-clips.js', ['pet-clips.js', 'text/javascript; charset=utf-8']],
  ['/pet-framing.js', ['pet-framing.js', 'text/javascript; charset=utf-8']],
  ['/chat-state.js', ['chat-state.js', 'text/javascript; charset=utf-8']],
  ['/chat-state.css', ['chat-state.css', 'text/css; charset=utf-8']],
  ['/response-scenes.js', ['response-scenes.js', 'text/javascript; charset=utf-8']],
  ['/response-policy.js', ['response-policy.js', 'text/javascript; charset=utf-8']],
  ['/autonomy-ui.js', ['autonomy-ui.js', 'text/javascript; charset=utf-8']],
  ['/social-ui.js', ['social-ui.js', 'text/javascript; charset=utf-8']],
  ['/response-policy.css', ['response-policy.css', 'text/css; charset=utf-8']],
  ['/llms.txt', ['../llms.txt', 'text/plain; charset=utf-8']],
  ['/memory-graph.js', ['memory-graph.js', 'text/javascript; charset=utf-8']],
  ['/memory-graph.css', ['memory-graph.css', 'text/css; charset=utf-8']],
  ['/usage-panel.js', ['usage-panel.js', 'text/javascript; charset=utf-8']],
  ['/usage-panel.css', ['usage-panel.css', 'text/css; charset=utf-8']],
  ['/workspace-extras.js', ['workspace-extras.js', 'text/javascript; charset=utf-8']],
  ['/workspace-extras.css', ['workspace-extras.css', 'text/css; charset=utf-8']],
  ['/vendor/cytoscape.esm.min.mjs', ['../node_modules/cytoscape/dist/cytoscape.esm.min.mjs', 'text/javascript; charset=utf-8']],
]);
for (const pet of PET_CATALOG) {
  STATIC.set(pet.image, [pet.image.slice(1), 'image/png']);
  STATIC.set(petSprite(pet.id), [petSprite(pet.id).slice(1), 'image/webp']);
  for (const action of Object.keys(PET_CLIPS)) STATIC.set(petClipSprite(pet.id,action), [petClipSprite(pet.id,action).slice(1), 'image/webp']);
  const legacy = `/assets/pets/${pet.id}-actions-v3.webp`;
  STATIC.set(legacy, [legacy.slice(1), 'image/webp']);
}
const MAX_BODY = 12 * 1024 * 1024;

async function readJson(request) {
  if (request.headers['content-type']?.split(';')[0].trim().toLowerCase() !== 'application/json') throw new AppError('写入请求必须使用 application/json。', 415);
  if (Number(request.headers['content-length']) > MAX_BODY) throw new AppError('请求超过 12 MiB。', 413);
  const buffers = [];
  let size = 0;
  for await (const chunk of request) {
    size += chunk.length;
    if (size > MAX_BODY) throw new AppError('请求超过 12 MiB。', 413);
    buffers.push(chunk);
  }
  try {
    const value = JSON.parse(Buffer.concat(buffers).toString('utf8') || '{}');
    if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('not object');
    return value;
  } catch { throw new AppError('请求必须是有效的 JSON 对象。'); }
}

const STATIC_API_ROUTES = new Map([
  ['GET /api/bootstrap', ({ api }) => api.bootstrap()],
  ['GET /api/sync/v1/capabilities', ({ api }) => api.syncCapabilities()],
  ['GET /api/sync/v1/snapshot', ({ api }) => api.syncSnapshot()],
  ['POST /api/sync/v1/documents', ({ api, input }) => api.syncImportDocument(input)],
  ['POST /api/sync/v1/memories', ({ api, input }) => api.syncImportMemory(input)],
  ['POST /api/chat/approve', ({ api, input }) => api.approveAction(input.ticketId, { approved: Boolean(input.approved), reason: input.reason })],
  ['POST /api/chat/btw', ({ api, input, signal }) => api.askBtw(input, { signal })],
  ['GET /api/chat/pending-approvals', ({ api, query }) => ({ approvals: api.getPendingApprovals(query.get('conversationId') || null) })],
  ['GET /api/traces', ({ api, query }) => api.getTraces({ conversationId: query.get('conversationId') || null, limit: query.get('limit') })],
  ['GET /api/usage', ({ api, query }) => api.getUsageAnalytics({ range: query.get('range') || '7d', conversationId: query.get('conversationId') || null })],
  ['DELETE /api/usage', ({ api }) => api.clearUsageLogs()],
  ['GET /api/tools', ({ api }) => ({ tools: api.toolRegistry.listDefinitions() })],
  ['POST /api/agent/run', ({ api, input }) => api.runAgentTask(input)],
  ['GET /api/chat-state', ({ api, query }) => api.getChatState({ personaId: query.get('personaId'), conversationId: query.get('conversationId') || null })],
  ['POST /api/chat-state', ({ api, input }) => api.updateChatState(input)],
  ['GET /api/response-settings', ({ api }) => ({ responseSettings: api.responsePolicy.settings() })],
  ['PUT /api/response-settings', ({ api, input }) => api.responsePolicy.update(input)],
  ['GET /api/pets', ({ api }) => api.pets.bootstrap()],
  ['PUT /api/pets/settings', ({ api, input }) => api.pets.update(input)],
  ['POST /api/pets/interact', ({ api, input }) => api.pets.interact(input)],
  ['GET /api/guides', ({ api }) => ({ guides: api.guides.bootstrap() })],
  ['POST /api/guides/sync', ({ api }) => api.guides.sync()],
  ['GET /api/mail/settings', ({ api }) => api.mail.bootstrap()],
  ['PUT /api/mail/settings', ({ api, input }) => api.mail.update(input)],
  ['POST /api/mail/verify', ({ api }) => api.mail.verify()],
  ['POST /api/mail/draft', ({ api, input }) => api.mail.draft(input)],
  ['POST /api/mail/prepare', ({ api, input }) => api.mail.prepare(input)],
  ['POST /api/mail/send', ({ api, input }) => api.mail.send(input)],
  ['GET /api/mail/history', ({ api }) => ({ history: api.mail.list() })],
  ['GET /api/media/settings', ({ api }) => api.media.bootstrap()],
  ['PUT /api/media/settings', ({ api, input }) => api.media.update(input)],
  ['GET /api/music/status', ({ api }) => api.media.music.status()],
  ['GET /api/music/search', ({ api, query }) => api.media.music.search(query.get('q') || '', query.get('source') || api.media.settings().musicSource)],
  ['GET /api/music/song', ({ api, query }) => ({ song: api.media.music.get(query.get('id')) })],
  ['GET /api/music/cache', ({ api }) => api.media.music.getCacheStats()],
  ['POST /api/music/cache', ({ api, input }) => {
    if (!input?.id || typeof input.id !== 'string') throw new AppError('歌曲标识不能为空。');
    return api.media.music.cacheSong(input.id, { quality: input.quality });
  }],
  ['DELETE /api/music/cache', ({ api, input, query }) => api.media.music.clearCache(query.get('id') || input?.id)],
  ['GET /api/graph', ({ api, query }) => {
    const archived = query.get('includeArchived') ?? 'false';
    if (!['true', 'false'].includes(archived)) throw new AppError('归档筛选必须为 true 或 false。');
    return api.getGraph({ personaId: query.get('personaId'), includeArchived: archived === 'true' });
  }],
  ['POST /api/graph/extract', ({ api, input }) => api.extractGraph(input)],
  ['GET /api/settings', ({ api }) => ({ settings: api.model.settings() })],
  ['PUT /api/settings', ({ api, input }) => api.updateSettings(input)],
  ['POST /api/settings/test', ({ api }) => api.testModel()],
  ['POST /api/analyze', ({ api, input }) => api.analyze(input)],
  ['POST /api/personas', ({ api, input }) => api.savePersona(input)],
  ['POST /api/conversations', ({ api, input }) => api.createConversation(input)],
  ['POST /api/documents', ({ api, input }) => api.importDocument(input)],
  ['POST /api/chat/parse-attachment', ({ api, input }) => api.parseAttachment(input)],
  ['POST /api/knowledge/search', ({ api, input }) => api.searchKnowledge(input)],
  ['POST /api/memories/summarize', ({ api, input }) => api.summarize(input)],
  ['POST /api/memories/maintain', ({ api }) => api.memory.maintain()],
  ['POST /api/memories', ({ api, input }) => api.saveMemory(input)],
  ['POST /api/tasks', ({ api, input }) => api.saveTask(input)],
  ['GET /api/autonomy/settings', ({ api }) => ({ autonomy: api.autonomy.settings() })],
  ['PUT /api/autonomy/settings', ({ api, input }) => ({ autonomy: api.autonomy.update(input) })],
  ['POST /api/autonomy/pause', ({ api, input }) => ({ autonomy: api.autonomy.pause(input?.paused !== false) })],
  ['GET /api/autonomy/events', ({ api, query }) => api.autonomy.events(Number(query.get('limit')) || 50)],
  ['GET /api/inbox', ({ api, query }) => api.autonomy.inbox({ since: Number(query.get('since')) || 0 })],
  ['POST /api/inbox/read', ({ api, input }) => { api.autonomy.markRead(String(input?.conversationId || '')); return { ok: true }; }],
  ['GET /api/social/settings', ({ api }) => ({ social: api.social.settings() })],
  ['PUT /api/social/settings', ({ api, input }) => ({ social: api.social.update(input) })],
  ['GET /api/social/status', ({ api }) => api.social.status()],
  ['POST /api/social/draft', ({ api, input }) => api.social.draft(input)],
  ['GET /api/messages/search', ({ api, query }) => api.searchMessages({ q: query.get('q') || '', kind: query.get('kind') || 'all', personaId: query.get('personaId') || '', limit: Number(query.get('limit')) || 30 })],
  ['PUT /api/relationships', ({ api, input }) => api.saveRelationship(input)],
  ['POST /api/bookmarks', ({ api, input }) => api.toggleBookmark(input)],
  ['GET /api/models', ({ api }) => api.listModels()],
  ['POST /api/web/clip', ({ api, input }) => api.clipWebpage(input)],
  ['POST /api/personas/import-card', ({ api, input }) => api.importPersonaCard(input)],
  ['GET /api/backup/export', ({ api }) => api.exportBackup()],
  ['POST /api/backup/import', ({ api, input }) => api.importBackup(input)],
]);

const RESOURCE_HANDLERS = {
  approvals: ({ api, method, itemId, action, input }) => {
    if (method === 'POST' && itemId && !action) return api.approveAction(itemId, { approved: Boolean(input.approved), reason: input.reason });
  },
  pets: ({ api, method, itemId, action, input }) => {
    if (method === 'PUT' && itemId && !action) return api.pets.rename(itemId, input);
  },
  guides: ({ api, method, itemId, action }) => {
    if (method === 'GET' && itemId && !action) return { document: api.guides.get(itemId) };
  },
  mail: ({ api, method, itemId, action }) => {
    if (method === 'DELETE' && itemId === 'history' && action) return api.mail.remove(action);
  },
  media: ({ api, method, itemId, action, input }) => {
    if (itemId === 'stickers') {
      if (method === 'POST' && !action) return api.media.upload(input);
      if (method === 'PUT' && action) return api.media.edit(action, input);
      if (method === 'DELETE' && action) return api.media.remove(action);
    }
  },
  personas: ({ api, method, itemId, action, input, query }) => {
    if (method === 'PUT' && itemId && !action) return api.savePersona(input, itemId);
    if (method === 'GET' && itemId && action === 'card') {
      return api.exportPersonaCard(itemId, { includeMemories: query.get('includeMemories') === 'true' });
    }
  },
  journals: ({ api, method, itemId, action, input }) => {
    if (method === 'PUT' && itemId && !action) return api.saveJournal(itemId, input);
    if (method === 'POST' && itemId && action === 'generate') return api.generateJournal(itemId, input);
  },
  conversations: ({ api, method, itemId, action, input, query }) => {
    if (method === 'GET' && itemId && !action) {
      return api.getConversation(itemId, {
        limit: query?.get('limit') || null,
        beforeId: query?.get('beforeId') || null,
      });
    }
    if (method === 'PUT' && itemId && !action) return api.updateConversation(itemId, input);
    if (method === 'POST' && itemId && action === 'branch') return api.branchConversation(itemId, input);
    if (method === 'POST' && itemId && action === 'messages') return api.sendMessage(itemId, input);
    if (method === 'POST' && itemId && action === 'music-feedback') return api.musicFeedback(itemId, input);
  },
  relationships: ({ api, method, itemId, action }) => {
    if (method === 'DELETE' && itemId && !action) return api.deleteRelationship(itemId);
  },
  bookmarks: ({ api, method, itemId, action, input }) => {
    if (method === 'PUT' && itemId && !action) return api.updateBookmark(itemId, input);
    if (method === 'DELETE' && itemId && !action) return api.deleteBookmark(itemId);
  },
  documents: ({ api, method, itemId, action }) => {
    if (method === 'DELETE' && itemId && !action) return api.deleteDocument(itemId);
  },
  memories: ({ api, method, itemId, action, input }) => {
    if (method === 'PUT' && itemId && !action) return api.saveMemory(input, itemId);
    if (method === 'DELETE' && itemId && !action) return api.deleteMemory(itemId);
  },
  tasks: async ({ api, method, itemId, action, input }) => {
    if (method === 'PUT' && itemId && !action) return api.saveTask(input, itemId);
    if (method === 'DELETE' && itemId && !action) return api.deleteTask(itemId);
    if (method === 'POST' && itemId && action === 'run') return { run: await api.scheduler.run(itemId) };
  },
  'resumable-runs': async ({ api, method, itemId, action, input }) => {
    if (method === 'POST' && itemId && action === 'resume') return api.resumeRun(itemId, input || {});
    if (method === 'PUT' && itemId && !action) return api.updateResumableRun(itemId, input || {});
    if (method === 'DELETE' && itemId && !action) return api.cancelResumableRun(itemId);
  },
};

async function route(api, method, pathname, input, query, signal) {
  const parts = pathname.split('/').filter(Boolean).map(decodeURIComponent);
  if (parts.length > 4) throw new AppError('接口不存在。', 404);
  const staticHandler = STATIC_API_ROUTES.get(`${method} ${pathname}`);
  if (staticHandler) return staticHandler({ api, input, query, signal });
  const [, resource, itemId, action] = parts;
  const resourceHandler = RESOURCE_HANDLERS[resource];
  if (resourceHandler) {
    const result = await resourceHandler({ api, method, itemId, action, input, query });
    if (result !== undefined) return result;
  }
  throw new AppError('接口不存在。', 404);
}

async function routeWithVault(api, vault, vaultToken, method, pathname, input, query, setCookie, signal) {
  if (method === 'GET' && pathname === '/api/vault/status') {
    return { vault: vault.statusFor(vaultToken) };
  }
  if (method === 'POST' && pathname === '/api/vault/unlock') {
    const res = vault.unlockVault(vaultToken, input);
    if (res.cookie) setCookie(res.cookie);
    const { cookie, ...body } = res;
    return body;
  }
  if (method === 'POST' && pathname === '/api/vault/seal-staged') {
    const res = vault.sealStagedVault(vaultToken, input);
    if (res.cookie) setCookie(res.cookie);
    const { cookie, ...body } = res;
    return body;
  }
  if (method === 'POST' && pathname === '/api/vault/lock') {
    const res = vault.lockVault(vaultToken, input);
    if (res.cookie) setCookie(res.cookie);
    const { cookie, ...body } = res;
    return body;
  }
  if (method === 'POST' && pathname === '/api/vault/change-password') {
    return vault.changePassword(vaultToken, input);
  }
  if (method === 'GET' && pathname === '/api/bootstrap') {
    return vault.decorateBootstrap(api.bootstrap(), vaultToken);
  }

  // Vault-isolated knowledge base upload & search
  if (method === 'POST' && pathname === '/api/documents' && input?.vaultSlotId) {
    const rt = vault.getRuntimeBySlot(vaultToken, String(input.vaultSlotId));
    if (!rt) throw new AppError('该隐藏知识库未解锁或不存在。', 403);
    const res = await rt.api.importDocument(input);
    rt.persist();
    const vp = rt.persona();
    return { document: { ...res.document, isVault: true, vaultSlotId: rt.slotId, personaId: vp?.id || null } };
  }
  if (method === 'POST' && pathname === '/api/knowledge/search' && input?.vaultSlotId) {
    const rt = vault.getRuntimeBySlot(vaultToken, String(input.vaultSlotId));
    if (!rt) throw new AppError('该隐藏知识库未解锁或不存在。', 403);
    return rt.api.searchKnowledge(input);
  }

  // Vault-isolated conversations creation
  if (method === 'POST' && pathname === '/api/chat/btw') {
    const rt = vault.findRuntimeByConversation(vaultToken, input?.conversationId) || vault.findRuntimeByPersona(vaultToken, input?.personaId);
    if (rt) return rt.api.askBtw(input, { signal });
  }
  if (method === 'POST' && pathname === '/api/conversations') {
    if (input?.kind === 'group' && Array.isArray(input.personaIds)) {
      for (const pid of input.personaIds) {
        if (vault.findRuntimeByPersona(vaultToken, pid)) {
          throw new AppError('加密隐藏角色需在独立密室中单独对话，不可混入公共群聊以防数据泄露。', 400);
        }
      }
    } else if (input?.personaId) {
      const rt = vault.findRuntimeByPersona(vaultToken, input.personaId);
      if (rt) {
        const res = rt.api.createConversation(input);
        rt.persist();
        return { conversation: { ...res.conversation, isVault: true, vaultSlotId: rt.slotId } };
      }
    }
  }

  // Vault-isolated chat-state, graph, memories, bookmarks, message search
  if (pathname === '/api/chat-state') {
    const pid = method === 'GET' ? query.get('personaId') : input?.personaId;
    const cid = method === 'GET' ? query.get('conversationId') : input?.conversationId;
    const rt = vault.findRuntimeByPersona(vaultToken, pid) || vault.findRuntimeByConversation(vaultToken, cid);
    if (rt) {
      if (method === 'GET') return rt.api.getChatState({ personaId: pid, conversationId: cid || null });
      const res = rt.api.updateChatState(input);
      rt.persist();
      return res;
    }
  }
  if (method === 'GET' && pathname === '/api/graph') {
    const rt = vault.findRuntimeByPersona(vaultToken, query.get('personaId'));
    if (rt) {
      const archived = query.get('includeArchived') ?? 'false';
      if (!['true', 'false'].includes(archived)) throw new AppError('归档筛选必须为 true 或 false。');
      return rt.api.getGraph({ personaId: query.get('personaId'), includeArchived: archived === 'true' });
    }
  }
  if (method === 'POST' && pathname === '/api/graph/extract') {
    const rt = vault.findRuntimeByPersona(vaultToken, input?.personaId);
    if (rt) {
      const res = await rt.api.extractGraph(input);
      rt.persist();
      return res;
    }
  }
  if (method === 'POST' && pathname === '/api/memories/summarize') {
    const rt = vault.findRuntimeByPersona(vaultToken, input?.personaId);
    if (rt) {
      const res = await rt.api.summarize(input);
      rt.persist();
      return res;
    }
  }
  if (method === 'POST' && pathname === '/api/memories') {
    const rt = vault.findRuntimeByPersona(vaultToken, input?.personaId);
    if (rt) {
      const res = rt.api.saveMemory(input);
      rt.persist();
      return { memory: { ...res.memory, isVault: true, vaultSlotId: rt.slotId } };
    }
  }
  if (method === 'POST' && pathname === '/api/bookmarks') {
    const rt = vault.findRuntimeByMessage(vaultToken, input?.messageId);
    if (rt) {
      const res = rt.api.toggleBookmark(input);
      rt.persist();
      return res;
    }
  }
  if (method === 'GET' && pathname === '/api/messages/search') {
    const q = query.get('q') || '';
    const kind = query.get('kind') || 'all';
    const personaId = query.get('personaId') || '';
    const limit = Number(query.get('limit')) || 30;
    if (personaId) {
      const rt = vault.findRuntimeByPersona(vaultToken, personaId);
      if (rt) return rt.api.searchMessages({ q, kind, personaId, limit });
    } else {
      const unlocked = vault.getUnlockedRuntimes(vaultToken);
      if (unlocked.length) {
        const combined = [...(api.searchMessages({ q, kind, personaId: '', limit }).results || [])];
        for (const rt of unlocked) {
          for (const row of (rt.api.searchMessages({ q, kind, personaId: '', limit }).results || [])) {
            combined.push({ ...row, isVault: true, vaultSlotId: rt.slotId });
          }
        }
        combined.sort((a, b) => String(b.createdAt || '').localeCompare(String(a.createdAt || '')));
        return { results: combined.slice(0, Math.max(1, Math.min(80, limit))) };
      }
    }
  }

  // Resource routes for vault entities
  const parts = pathname.split('/').filter(Boolean).map(decodeURIComponent);
  if (parts.length >= 3 && parts[0] === 'api') {
    const [, resource, itemId, action] = parts;
    if (resource === 'conversations' && itemId) {
      const rt = vault.findRuntimeByConversation(vaultToken, itemId);
      if (rt) {
        if (method === 'GET' && !action) {
          return rt.api.getConversation(itemId, {
            limit: query?.get('limit') || null,
            beforeId: query?.get('beforeId') || null,
          });
        }
        if (method === 'PUT' && !action) { const res = rt.api.updateConversation(itemId, input); rt.persist(); return res; }
        if (method === 'POST' && action === 'branch') { const res = rt.api.branchConversation(itemId, input); rt.persist(); return res; }
        if (method === 'POST' && action === 'messages') { const res = await rt.api.sendMessage(itemId, input); rt.persist(); return res; }
        if (method === 'POST' && action === 'music-feedback') { const res = rt.api.musicFeedback(itemId, input); rt.persist(); return res; }
      }
    }
    if (resource === 'personas' && itemId) {
      const rt = vault.findRuntimeByPersona(vaultToken, itemId);
      if (rt) {
        if (method === 'PUT' && !action) {
          const res = rt.api.savePersona(input, itemId);
          rt.persist();
          return { persona: { ...res.persona, isVault: true, vaultSlotId: rt.slotId } };
        }
        if (method === 'GET' && action === 'card') {
          return rt.api.exportPersonaCard(itemId, { includeMemories: query.get('includeMemories') === 'true' });
        }
      }
    }
    if (resource === 'documents' && method === 'DELETE' && itemId && !action) {
      const rt = vault.findRuntimeByDocument(vaultToken, itemId);
      if (rt) { const res = rt.api.deleteDocument(itemId); rt.persist(); return res; }
    }
    if (resource === 'memories' && itemId && !action) {
      const rt = vault.findRuntimeByMemory(vaultToken, itemId);
      if (rt) {
        if (method === 'PUT') { const res = rt.api.saveMemory(input, itemId); rt.persist(); return res; }
        if (method === 'DELETE') { const res = rt.api.deleteMemory(itemId); rt.persist(); return res; }
      }
    }
    if (resource === 'bookmarks' && itemId && !action) {
      const rt = vault.findRuntimeByBookmark(vaultToken, itemId);
      if (rt) {
        if (method === 'PUT') { const res = rt.api.updateBookmark(itemId, input); rt.persist(); return res; }
        if (method === 'DELETE') { const res = rt.api.deleteBookmark(itemId); rt.persist(); return res; }
      }
    }
    if (resource === 'media' && itemId === 'stickers') {
      if (method === 'POST' && !action && input?.vaultSlotId) {
        const rt = vault.getRuntimeBySlot(vaultToken, String(input.vaultSlotId));
        if (!rt) throw new AppError('该隐藏空间未解锁或不存在。', 403);
        const res = rt.api.media.upload(input);
        rt.persist();
        return res;
      }
      if ((method === 'PUT' || method === 'DELETE') && action) {
        const rt = vault.findRuntimeBySticker(vaultToken, action);
        if (rt) {
          const res = method === 'PUT' ? rt.api.media.edit(action, input) : rt.api.media.remove(action);
          rt.persist();
          return res;
        }
      }
    }
  }

  return route(api, method, pathname, input, query, signal);
}

export async function startServer({ port = 4317, dbPath = join(ROOT, 'data', 'agent.sqlite'), scheduler = true, modelOptions = {}, vaultOptions = null } = {}) {
  const store = createStore(dbPath);
  const effectiveModelOptions = {
    ...modelOptions,
    ...(dbPath !== ':memory:' && !('ttsKeyStore' in modelOptions)
      ? { ttsKeyStore: createLocalModelKey(join(dirname(dbPath), 'tts-key.local')) }
      : {}),
    ...(dbPath !== ':memory:' && !('attachmentsDir' in modelOptions)
      ? { attachmentsDir: join(dirname(dbPath), 'attachments') }
      : {}),
  };
  const api = createService(store, effectiveModelOptions);
  const resolvedVaultDir = vaultOptions && 'vaultDir' in vaultOptions
    ? vaultOptions.vaultDir
    : (dbPath !== ':memory:' ? join(dirname(dbPath), 'vaults') : null);
  const resolvedStagingDir = vaultOptions && 'stagingDir' in vaultOptions
    ? vaultOptions.stagingDir
    : (dbPath !== ':memory:' ? (process.env.AGENT_VAULT_STAGING_DIR || 'D:\\AGY_Work\\wechat-export\\staged-vaults') : null);
  const vault = createVaultManager({
    vaultDir: resolvedVaultDir,
    stagingDir: resolvedStagingDir,
    mainApi: api,
    modelOptions: effectiveModelOptions,
  });
  let currentPort;
  const sseClients = new Set();
  const server = http.createServer(async (request, response) => {
    response.setHeader('X-Content-Type-Options', 'nosniff');
    response.setHeader('Referrer-Policy', 'no-referrer');
    response.setHeader('X-Frame-Options', 'DENY');
    response.setHeader('Cache-Control', 'no-store');
    response.setHeader('Content-Security-Policy', "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self'; font-src 'self'; frame-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; object-src 'none'");
    const json = (status, data) => {
      if (response.destroyed) return;
      response.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
      response.end(JSON.stringify(data));
    };
    try {
      const allowedHosts = [`127.0.0.1:${currentPort}`, `localhost:${currentPort}`];
      const host = request.headers.host;
      const isLocalHost = allowedHosts.includes(host);
      const rawPath = String(request.url || '').split('?')[0];
      const isSyncV1Route = rawPath.startsWith('/api/sync/v1/');
      const syncToken = String(process.env.QIYI_SYNC_TOKEN || '').trim();
      if (!isLocalHost) {
        if (!isSyncV1Route || !syncToken || !isPrivateLanHost(host, currentPort)) {
          throw new AppError('仅接受本机地址访问。', 403);
        }
        if (!verifySyncBearerToken(request.headers.authorization, syncToken)) {
          throw new AppError('局域网同步配对凭据无效或缺失。', 401);
        }
      } else if (isSyncV1Route && syncToken && request.headers.authorization && !verifySyncBearerToken(request.headers.authorization, syncToken)) {
        throw new AppError('局域网同步配对凭据无效。', 401);
      }
      const url = new URL(request.url, `http://${host}`);
      const origin = request.headers.origin;
      const isSocialExt = url.pathname.startsWith('/api/social/')
        && typeof origin === 'string'
        && /^chrome-extension:\/\/[a-z]{32}$/u.test(origin);
      if (isSocialExt) {
        response.setHeader('Access-Control-Allow-Origin', origin);
        response.setHeader('Access-Control-Allow-Methods', 'GET, POST, PUT, OPTIONS');
        response.setHeader('Access-Control-Allow-Headers', 'Content-Type');
        response.setHeader('Vary', 'Origin');
        if (request.method === 'OPTIONS') {
          response.writeHead(204);
          return response.end();
        }
      } else {
        if (origin && origin !== `http://${host}`) throw new AppError('拒绝跨站访问。', 403);
        if (request.headers['sec-fetch-site'] === 'cross-site') throw new AppError('拒绝跨站访问。', 403);
      }
      const vaultToken = parseCookieHeader(request.headers.cookie)[VAULT_COOKIE_NAME] || null;
      if (request.method === 'GET' && url.pathname === '/api/vault/export') {
        const exported = vault.exportEncryptedFile(vaultToken, url.searchParams.get('slotId') || '');
        response.writeHead(200, {
          'Content-Type': 'application/octet-stream',
          'Content-Disposition': `attachment; filename="${exported.fileName}"`,
          'Content-Length': exported.data.length,
        });
        return response.end(exported.data);
      }
      if (['GET', 'HEAD'].includes(request.method) && /^\/guides\/[a-z]+\.md$/.test(url.pathname)) {
        const doc = api.guides.get(url.pathname.slice(8, -3));
        const content = Buffer.from(doc.content + '\n');
        response.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8', 'Content-Length': content.length });
        return response.end(request.method === 'HEAD' ? undefined : content);
      }
      if (['GET', 'HEAD'].includes(request.method) && url.pathname.startsWith('/api/attachments/')) {
        const key = decodeURIComponent(url.pathname.slice('/api/attachments/'.length));
        const file = api.attachmentStore?.read(key);
        if (!file) throw new AppError('附件不存在。', 404);
        response.writeHead(200, {
          'Content-Type': file.mime,
          'Content-Length': file.buffer.length,
          'X-Content-Type-Options': 'nosniff',
          'Cache-Control': 'private, max-age=3600',
        });
        return response.end(request.method === 'HEAD' ? undefined : file.buffer);
      }
      if (request.method === 'GET' && url.pathname === '/api/tts/settings') {
        return json(200, { tts: api.tts.settings() });
      }
      if (request.method === 'PUT' && url.pathname === '/api/tts/settings') {
        const input = await readJson(request);
        return json(200, { tts: api.tts.updateSettings(input) });
      }
      if (request.method === 'POST' && url.pathname === '/api/tts/synthesize') {
        const input = await readJson(request);
        const controller = new AbortController();
        const abort = () => controller.abort();
        request.on('close', abort);
        response.on('close', abort);
        try {
          let resolvedVoice = typeof input.voiceId === 'string' ? input.voiceId.trim() : '';
          if (!resolvedVoice && typeof input.personaId === 'string' && input.personaId.trim()) {
            const pid = input.personaId.trim();
            const vaultRt = vault.findRuntimeByPersona(vaultToken, pid);
            if (vaultRt) {
              resolvedVoice = vaultRt.persona()?.voiceId || '';
            } else if (!pid.startsWith('vault-persona-')) {
              resolvedVoice = store.get('SELECT voiceId FROM personas WHERE id=?', pid)?.voiceId || '';
            } else {
              throw new AppError('该隐藏空间尚未解锁。', 403);
            }
          }
          const audio = await api.tts.synthesize({
            text: input.text,
            voiceId: resolvedVoice,
            signal: controller.signal,
          });
          if (!response.destroyed) {
            response.writeHead(200, {
              'Content-Type': audio.mime,
              'Content-Length': audio.data.length,
              'Cache-Control': 'no-store',
            });
            response.end(audio.data);
          }
        } finally {
          request.off('close', abort);
          response.off('close', abort);
        }
        return;
      }
      if (['GET','HEAD'].includes(request.method) && url.pathname === '/api/media/sticker-image') {
        const stickerId = url.searchParams.get('id');
        const vaultRt = vault.findRuntimeBySticker(vaultToken, stickerId);
        const image = vaultRt
          ? await vaultRt.api.media.image(stickerId, request.method)
          : await api.media.image(stickerId, request.method);
        response.writeHead(200,{'Content-Type':image.mime,'Content-Length':image.size});
        return response.end(request.method==='HEAD'?undefined:image.data);
      }
      if (['GET','HEAD'].includes(request.method) && ['/api/music/stream','/api/music/cover'].includes(url.pathname)) {
        const range=request.headers.range;
        if(range && (!/^bytes=\d*-\d*$/u.test(range)||range==='bytes=-'))throw new AppError('音频范围请求无效。',416);
        const controller=new AbortController();
        const abort=()=>controller.abort();
        response.once('close',abort);
        try {
          const upstream=await api.media.music.resource(url.searchParams.get('id'),url.pathname.endsWith('/cover'),range,controller.signal);
          const headers={};
          for(const key of ['content-type','content-length','content-range','accept-ranges','x-cache'])if(upstream.headers.has(key))headers[key]=upstream.headers.get(key);
          if(url.pathname==='/api/music/stream')headers['cache-control']='private, max-age=3600';
          if(upstream.status===416){await upstream.body?.cancel();response.writeHead(416,headers);return response.end();}
          response.writeHead(upstream.status,headers);
          if(request.method==='HEAD'||!upstream.body){await upstream.body?.cancel();return response.end();}
          await pipeline(Readable.fromWeb(upstream.body),response,{signal:controller.signal});
          return;
        } finally {response.removeListener('close',abort);controller.abort();}
      }
      if (url.pathname.startsWith('/api/')) {
        const method = request.method;
        const input = ['POST', 'PUT', 'DELETE'].includes(method) ? await readJson(request) : {};
        if(method==='GET'&&url.pathname==='/api/events'){
          const controller=new AbortController();
          response.writeHead(200,{'Content-Type':'text/event-stream; charset=utf-8','X-Accel-Buffering':'no'});
          response.flushHeaders();
          response.write('retry: 5000\n\n');
          const unsubscribe=api.autonomy.subscribe(({type,...data})=>{if(!response.destroyed&&!response.writableNeedDrain)response.write(`event: ${type}\ndata: ${JSON.stringify(data)}\n\n`);});
          const heartbeat=setInterval(()=>{if(!response.destroyed&&!response.writableNeedDrain)response.write(': keepalive\n\n');},25000);
          const cleanup=()=>{clearInterval(heartbeat);unsubscribe();controller.abort();};
          response.once('close',cleanup);
          sseClients.add(response);response.once('close',()=>sseClients.delete(response));
          return;
        }
        const streamPath=/^\/api\/conversations\/([^/]+)\/messages$/u.exec(url.pathname);
        if(method==='POST'&&streamPath&&request.headers.accept?.includes('text/event-stream')){
          const conversationId=decodeURIComponent(streamPath[1]);
          const controller=new AbortController();
          const abort=()=>controller.abort();response.once('close',abort);
          response.writeHead(200,{'Content-Type':'text/event-stream; charset=utf-8','X-Accel-Buffering':'no'});
          response.flushHeaders();
          const stripMsgImages = msg => {
            if (!msg || !Array.isArray(msg.attachments) || !msg.attachments.some(a => a?.type === 'image' && a?.content)) return msg;
            return {
              ...msg,
              attachments: msg.attachments.map(a =>
                a?.type === 'image' && a?.content ? { ...a, content: '', deferredPreview: true } : a
              )
            };
          };
          const stripSsePayload = data => {
            if (!data || typeof data !== 'object') return data;
            let next = data;
            if (next.userMessage) next = { ...next, userMessage: stripMsgImages(next.userMessage) };
            if (next.message) next = { ...next, message: stripMsgImages(next.message) };
            if (Array.isArray(next.messages)) next = { ...next, messages: next.messages.map(stripMsgImages) };
            return next;
          };
          const emit=async({type,...data})=>{
            controller.signal.throwIfAborted();
            const safeData=stripSsePayload(data);
            if(!response.write(`event: ${type}\ndata: ${JSON.stringify(safeData)}\n\n`))await once(response,'drain',{signal:controller.signal});
          };
          const heartbeat=setInterval(()=>{if(!response.destroyed&&!response.writableNeedDrain)response.write(': keepalive\n\n');},15000);
          try{
            await emit({type:SSE_EVENTS.STATUS,phase:SSE_PHASES.THINKING});
            const vaultRt = vault.findRuntimeByConversation(vaultToken, conversationId);
            const result = vaultRt
              ? await vaultRt.api.sendMessage(conversationId, input, { onEvent: emit, signal: controller.signal })
              : await api.sendMessage(conversationId, input, { onEvent: emit, signal: controller.signal });
            if (vaultRt) vaultRt.persist();
            await emit({type:SSE_EVENTS.DONE,...result});
          }catch(error){
            if(!controller.signal.aborted)await emit({type:SSE_EVENTS.ERROR,message:error instanceof AppError?error.message:'回复生成失败，请稍后重试。',status:error instanceof AppError?error.status:500});
          }finally{
            clearInterval(heartbeat);response.removeListener('close',abort);controller.abort();response.end();
          }
          return;
        }
        if(method==='POST'&&url.pathname==='/api/agent/run'&&request.headers.accept?.includes('text/event-stream')){
          const controller=new AbortController();
          const abort=()=>controller.abort();response.once('close',abort);
          response.writeHead(200,{'Content-Type':'text/event-stream; charset=utf-8','X-Accel-Buffering':'no'});
          response.flushHeaders();
          const emit=async(data)=>{
            controller.signal.throwIfAborted();
            const type=data.type||'message';
            if(!response.write(`event: ${type}\ndata: ${JSON.stringify(data)}\n\n`))await once(response,'drain',{signal:controller.signal});
          };
          const heartbeat=setInterval(()=>{if(!response.destroyed&&!response.writableNeedDrain)response.write(': keepalive\n\n');},15000);
          try{
            const result=await api.runAgentTask({...input,stream:{emit},signal:controller.signal});
            await emit({type:SSE_EVENTS.DONE,...result});
          }catch(error){
            if(!controller.signal.aborted)await emit({type:SSE_EVENTS.ERROR,message:error instanceof AppError?error.message:'Agent 任务执行失败。',status:error instanceof AppError?error.status:500});
          }finally{
            clearInterval(heartbeat);response.removeListener('close',abort);controller.abort();response.end();
          }
          return;
        }
        const setCookie = cookieHeader => { if (cookieHeader) response.setHeader('Set-Cookie', cookieHeader); };
        const reqController = url.pathname === '/api/chat/btw' ? new AbortController() : null;
        const onReqClose = reqController ? () => { if (!response.writableEnded) reqController.abort(); } : null;
        if (onReqClose) response.once('close', onReqClose);
        try {
          return json(200, await routeWithVault(api, vault, vaultToken, method, url.pathname, input, url.searchParams, setCookie, reqController?.signal));
        } finally {
          if (onReqClose) response.removeListener('close', onReqClose);
        }
      }
      const asset = STATIC.get(url.pathname);
      if (!asset || !['GET', 'HEAD'].includes(request.method)) throw new AppError('页面不存在。', 404);
      const filePath = join(ROOT, 'public', asset[0]);
      const fileStat = await stat(filePath);
      const etag = `W/"${fileStat.size}-${Math.floor(fileStat.mtimeMs)}"`;
      if (url.pathname.startsWith('/assets/pets/')) {
        response.setHeader('Cache-Control', 'public, max-age=31536000, immutable');
      } else {
        response.setHeader('Cache-Control', 'no-cache');
        response.setHeader('ETag', etag);
      }
      if (request.headers['if-none-match'] === etag) {
        response.writeHead(304);
        response.end();
        return;
      }
      const contents = await readFile(filePath);
      response.writeHead(200, { 'Content-Type': asset[1], 'Content-Length': contents.length });
      response.end(request.method === 'HEAD' ? undefined : contents);
    } catch (error) {
      if(response.destroyed)return;
      if(response.headersSent){response.destroy();return;}
      if (error instanceof AppError) return json(error.status, { error: error.message });
      if (error instanceof URIError) return json(400, { error: '请求路径无效。' });
      console.error('请求处理失败：', error.code || error.name);
      return json(500, { error: '本地服务处理失败，请检查终端中的错误类型。' });
    }
  });
  server.requestTimeout = 120000;
  server.headersTimeout = 15000;
  await new Promise((resolveListen, reject) => {
    server.once('error', reject);
    server.listen(port, process.env.HOST || '127.0.0.1', resolveListen);
  }).catch(error => { store.close(); throw error; });
  currentPort = server.address().port;
  if (scheduler) api.scheduler.start();
  return {
    server, store, api, vault, url: `http://127.0.0.1:${currentPort}`,
    async close() {
      for (const client of sseClients) client.destroy();
      await new Promise((resolveClose, reject) => server.close(error => error ? reject(error) : resolveClose()));
      await api.scheduler.stop();
      vault.close();
      store.close();
    },
  };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  loadLocalEnvironment(join(ROOT,'.env'));
  const port = Number(process.env.PORT || 4317);
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('PORT 必须是 1～65535 的整数。');
  const tunnelConfig=readTunnelConfig();
  if(tunnelConfig?.forwards.some(pair=>pair.local===port))throw new Error('SSH 转发端口不能占用聊天应用端口。');
  const tunnels=createTunnelManager(tunnelConfig);
  let closing = false;
  let app;
  const shutdown = async () => {
    if (closing) return;
    closing = true;
    try { await app?.close(); } finally { await tunnels.close(); }
  };
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
  try {
    await tunnels.start();
    const dataDir = process.env.AGENT_DATA_DIR ? resolve(process.env.AGENT_DATA_DIR) : join(ROOT, 'data');
    if(!closing)app=await startServer({ port, dbPath: join(dataDir, 'agent.sqlite'), modelOptions: { modelKeyStore: createLocalModelKey(join(dataDir, 'model-key.local')) } });
    if(closing)await app?.close();
    else {
      console.log(`栖忆 AI Agent 已启动：${app.url}`);
      console.log('仅本机访问；关闭终端后定时任务暂停。首次使用请在设置中配置模型。');
    }
  } catch(error) { await shutdown(); throw error; }
}

