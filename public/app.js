import { gardenPanorama, gardenLattice, gardenPond, gardenCenser, initGardenUI, placeGardenPlayer } from './garden-ui.js';
import { startEntrance } from './entrance.js';
import { mountMemoryGraph } from './memory-graph.js';
import { createMediaUI } from './media.js';
import { createMailUI } from './mail.js';
import { createGuidesUI } from './guides.js';
import { createPetsUI } from './pets.js';
import { createChatStateUI } from './chat-state.js';
import { createResponseUI } from './response-policy.js';
import { createUsageUI } from './usage-panel.js';
import { SSE_EVENTS, SSE_PHASES } from './sse-protocol.js';
import { isSafeImageAttachment, imageAttachmentSrc, hydrateDeferredImages, renderAttachmentChipsHTML } from './attachments.js';
import { createAutonomyUI } from './autonomy-ui.js';
import { createSocialUI } from './social-ui.js';
import { openGlobalSearchModal, openRelationshipDialog, openBookmarkNoteDialog, openLongImageDialog, openUrlClipDialog, renderSplitCanvasPane, openMoodJournalModal, openPersonaCardExportDialog, openBackupImportDialog } from './workspace-extras.js';
import { renderRichWidgetBlock, composeFormSubmission } from './rich-widgets.js';

const $ = (selector, root = document) => root.querySelector(selector);
const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];
const escapeHTML = value => String(value ?? '').replace(/[&<>"']/g, char => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[char]));
const e = escapeHTML;
const text = value => value == null ? '' : typeof value === 'object' ? JSON.stringify(value, null, 2) : String(value);
const checked = value => value ? ' checked' : '';
const disabled = value => value ? ' disabled' : '';
const selected = (a, b) => String(a ?? '') === String(b ?? '') ? ' selected' : '';
const endpointId = value => encodeURIComponent(String(value));
const MAX_FILE_SIZE = 8 * 1024 * 1024;
const PAGES = {
  chat: ['对话', 'chat', '01'], personas: ['人设', 'personas', '02'],
  knowledge: ['知识库', 'book', '03'], memories: ['记忆', 'leaf', '04'],
  tasks: ['任务', 'clock', '05'], settings: ['设置', 'settings', '06']
};
const CATEGORIES = { fact: '事实', preference: '偏好', goal: '目标', constraint: '约束', summary: '摘要' };
const TASK_TYPES = { reminder: '应用内提醒', summarize: '角色上下文总结', prompt: 'AI 提问' };
const ICON_PATHS = {
  chat: '<path d="M21 11.5a8.4 8.4 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.4 8.4 0 0 1-3.8-.9L3 21l1.9-5.7a8.4 8.4 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.4 8.4 0 0 1 3.8-.9h.5a8.5 8.5 0 0 1 8 8v.5Z"/><path d="M8 11h8M8 14h5"/>',
  personas: '<rect x="4" y="3" width="16" height="18" rx="3"/><circle cx="12" cy="9" r="3"/><path d="M7 18c0-5 10-5 10 0"/>',
  users: '<path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>',
  book: '<path d="M12 5v16M12 5C8 2 3 3 3 3v16s5-1 9 2c4-3 9-2 9-2V3s-5-1-9 2Z"/><path d="M6 7h3M15 7h3M6 11h3M15 11h3"/>',
  leaf: '<path d="M20 3C6 2 2 8 5 15s15 5 15-12Z"/><path d="M3 21 15 9M8 16v-5M11 13h5"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
  settings: '<path d="M4 7h16M4 17h16"/><circle cx="9" cy="7" r="2" fill="currentColor"/><circle cx="15" cy="17" r="2" fill="currentColor"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  arrow: '<path d="M5 12h14m-5-5 5 5-5 5"/>',
  chevron: '<path d="m6 9 6 6 6-6"/>',
  send: '<path d="m22 2-7 20-4-9-9-4L22 2ZM22 2 11 13"/>',
  refresh: '<path d="M20 7v5h-5M4 17v-5h5"/><path d="M6 6a8 8 0 0 1 13 2l1 4M4 12l1 4a8 8 0 0 0 13 2"/>',
  upload: '<path d="M12 16V3m-5 5 5-5 5 5M4 15v5a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-5"/>',
  lock: '<rect x="5" y="10" width="14" height="11" rx="2"/><path d="M8 10V7a4 4 0 0 1 8 0v3M12 14v3"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v6M12 7v.1"/>',
  close: '<path d="m6 6 12 12M6 18 18 6"/>',
  check: '<path d="m5 12 4 4L19 6"/>',
  trash: '<path d="M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7M14 10v7"/>',
  edit: '<path d="m15 4 5 5M4 20l5-1L21 7a2 2 0 0 0-4-4L5 15l-1 5Z"/>',
  pin: '<path d="m9 3 8 8M10 4l-4 6-3 1 10 10 1-3 6-4M3 21l5-5"/>',
  search: '<circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/>',
  spark: '<path d="m12 3 2.5 6.5L21 12l-6.5 2.5L12 21l-2.5-6.5L3 12l6.5-2.5L12 3Z"/>',
  archive: '<rect x="3" y="3" width="18" height="5" rx="1"/><path d="M5 8v13h14V8M9 12h6"/>',
  play: '<path d="m8 4 12 8-12 8V4Z"/>',
  shield: '<path d="m12 3 8 3v6c0 5-8 9-8 9s-8-4-8-9V6l8-3Z"/><path d="m8 12 3 3 5-6"/>',
  code: '<polyline points="16 18 22 12 16 6"/><polyline points="8 6 2 12 8 18"/>',
  copy: '<rect width="14" height="14" x="8" y="8" rx="2" ry="2"/><path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2"/>',
  file: '<path d="M14.5 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7.5L14.5 2z"/><polyline points="14 2 14 8 20 8"/>',
  download: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/>',
  external: '<path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"/><polyline points="15 3 21 3 21 9"/><line x1="10" y1="14" x2="21" y2="3"/>',
  eye: '<path d="M2 12s3-7 10-7 10 7 10 7-3 7-10 7-10-7-10-7Z"/><circle cx="12" cy="12" r="3"/>',
  share: '<circle cx="18" cy="5" r="3"/><circle cx="6" cy="12" r="3"/><circle cx="18" cy="19" r="3"/><line x1="8.59" y1="13.51" x2="15.42" y2="17.49"/><line x1="15.41" y1="6.51" x2="8.59" y2="10.49"/>',
  quote: '<path d="M3 21c3 0 7-1 7-8V5c0-1.1-.9-2-2-2H4c-1.1 0-2 .9-2 2v6c0 1.1.9 2 2 2h4c0 3.5-1 5.5-5 6v2Zm11 0c3 0 7-1 7-8V5c0-1.1-.9-2-2-2h-4c-1.1 0-2 .9-2 2v6c0 1.1.9 2 2 2h4c0 3.5-1 5.5-5 6v2Z"/>',
  branch: '<circle cx="6" cy="6" r="2.5"/><circle cx="6" cy="18" r="2.5"/><circle cx="18" cy="8" r="2.5"/><path d="M6 8.5v7M6 12c0-2 3-4 9.5-4"/>',
  star: '<polygon points="12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2"/>',
  volume: '<polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.54 8.46a5 5 0 0 1 0 7.07"/><path d="M19.07 4.93a10 10 0 0 1 0 14.14"/>'
};
function icon(name) {
  return `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${ICON_PATHS[name] || ICON_PATHS.leaf}</svg>`;
}
function button(label, action, { id = '', kind = '', iconName = '', busy = false, extra = '' } = {}) {
  return `<button type="button" class="button ${e(kind)}" data-action="${e(action)}"${id ? ` data-id="${e(id)}"` : ''}${disabled(busy)} ${extra}>${iconName ? icon(iconName) : ''}${e(label)}</button>`;
}
function date(value, withTime = true) {
  if (!value) return '—';
  const d = new Date(value);
  if (Number.isNaN(d.getTime())) return '—';
  return new Intl.DateTimeFormat('zh-CN', withTime ? { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false } : { year: 'numeric', month: '2-digit', day: '2-digit' }).format(d);
}
function localDateInput(value) {
  const d = new Date(value || Date.now() + 5 * 60 * 1000);
  if (Number.isNaN(d.getTime())) return '';
  const pad = n => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}
function number(value) { return value == null || !Number.isFinite(Number(value)) ? '—' : Number(value).toLocaleString('zh-CN'); }
function decimal(value) { return value == null || !Number.isFinite(Number(value)) ? '—' : Number(value).toFixed(2); }
function initial(name) { return [...String(name || '栖')][0]; }
const AVATAR_PRESETS = ['🍵', '🌙', '🌿', '🦊', '🐱', '📚', '🎨', '✨'];
const USER_AVATAR_PRESETS = ['🧑', '🌿', '🍵', '🌙', '🐱', '🦊', '🎨', '✨'];
function renderPersonaAvatar(persona, extraClass = '') {
  const cls = extraClass ? ` ${extraClass}` : '';
  const avatar = String(persona?.avatar || '').trim();
  if (avatar.startsWith('data:image/')) {
    return `<span class="avatar has-image${cls}"><img src="${e(avatar)}" alt="" draggable="false"></span>`;
  }
  if (avatar) {
    return `<span class="avatar has-emoji${cls}" aria-hidden="true">${e(avatar)}</span>`;
  }
  return `<span class="avatar${cls}" aria-hidden="true">${e(initial(persona?.name))}</span>`;
}
function renderUserAvatar(extraClass = '', avatarOverride = undefined) {
  const avatar = String(avatarOverride !== undefined ? avatarOverride : (state.data?.settings?.userAvatar || '')).trim();
  return renderPersonaAvatar({ name: '我', avatar }, extraClass);
}
function focusHighlightCard(selector) {
  const el = $(selector);
  if (!el) return;
  el.scrollIntoView({ behavior: 'smooth', block: 'center' });
  el.classList.remove('is-highlighted');
  void el.offsetWidth;
  el.classList.add('is-highlighted');
}
let pendingHighlight = null;
function heading(title, subtitle, eyebrow, actions = '') {
  return `<div class="page-heading">${gardenPanorama}<div><div class="eyebrow">${e(PAGES[state.page]?.[0] || eyebrow)}</div><h1>${e(title)}</h1><p>${e(subtitle)}</p></div>${actions ? `<div class="heading-actions">${actions}</div>` : ''}</div>`;
}
function notice(content, variant = '', iconName = 'info') { return `<div class="notice ${e(variant)}">${icon(iconName)}<p>${e(content)}</p></div>`; }
function errorHTML(error) { return error ? `<div class="inline-error" role="alert">${e(error)}</div>` : ''; }
function empty(iconName, title, description, action = '') {
  return `<div class="empty-state"><div class="empty-icon">${icon(iconName)}</div><h3>${e(title)}</h3><p>${e(description)}</p>${action}</div>`;
}
function analysisContent(value) {
  if (Array.isArray(value) && value.length) return `<ul class="analysis-list">${value.map(item => `<li class="plain-text">${e(text(item))}</li>`).join('')}</ul>`;
  return `<p class="plain-text">${e((Array.isArray(value) ? '' : text(value)) || '模型未提供此项。')}</p>`;
}

const state = {
  data: null, page: Object.hasOwn(PAGES, location.hash.slice(1)) ? location.hash.slice(1) : 'chat',
  connection: 'loading', lastSync: null, bootstrapError: '', refreshing: false, dataVersion: 0,
  personaId: '', conversationId: null, personaConversations: new Map(),
  chatMode: (() => {
    try { return localStorage.getItem('qiyi-chat-mode') === 'agent' ? 'agent' : 'chat'; } catch { return 'chat'; }
  })(),
  messages: new Map(), messagePageMeta: new Map(), loadingConversations: new Set(), loadErrors: new Map(),
  drafts: new Map(), draftVersions: new Map(), chatErrors: new Map(), streamFailures: new Map(), sending: null, newConversationBusy: false,
  setupPrompts: new Set(),
  submittedWidgetForms: new Set(),
  attachments: new Map(),
  analysis: { text: '', target: '', fileName: '', result: null, resultTarget: '', busy: false, error: '' },
  knowledge: { scope: 'public', query: '', result: null, resultQuery: '', busy: false, uploading: false, error: '', uploadError: '' },
  memoryRole: 'all', memoryStatus: 'active', memoryView: 'list', busy: new Set(),
  graph: { personaId: '', includeArchived: false, data: null, loading: false, error: '', sequence: 0 },
  settingsDraft: null, settingsDirty: false, settingsSaving: false, settingsError: '',
  testBusy: false, testResult: null,
  chatStatusOpen: (() => {
    try {
      const saved = sessionStorage.getItem('qiyi_chat_status_open');
      if (saved !== null) return saved === 'true';
    } catch {}
    const params = typeof location !== 'undefined' ? new URLSearchParams(location.search) : null;
    if (params && (params.has('state') || params.has('response') || params.has('status'))) return true;
    return Boolean(typeof navigator !== 'undefined' && navigator.webdriver);
  })(),
  composerHidden: false,
  composerPinned: false,
  narratorMode: false,
  silenceNotices: new Map(),
  historyFilter: 'current',
  selectingForImage: false,
  selectedMessageIds: new Set(),
  bookmarkRole: 'all',
  activeCanvas: null,
  availableModels: [],
  slashSelectedIndex: 0,
  btwCard: null
};
const PC_SLASH_COMMANDS = [
  { id: 'subagent', group: '工具与调研', cmd: '/subagent', alias: '/调研', desc: '并行拉起 1～3 路只读隔离子代理查证汇总', hint: '输入调研目标，用 | 分隔最多 3 路并行 · 例：/调研 方案A | 方案B', needsNonVault: true, needsHelperOrAgent: true },
  { id: 'kb', group: '工具与调研', cmd: '/kb', alias: '/书阁', desc: '强制先检索本地书阁再作答', hint: '输入关键词或问题 · 例：/书阁 上下文压缩机制' },
  { id: 'calc', group: '工具与调研', cmd: '/calc', alias: '/算', desc: '强制走确定性数学沙箱计算器，禁止心算', hint: '输入数学表达式 · 例：/算 (238.5 + 18) / 3' },
  { id: 'time', group: '工具与调研', cmd: '/time', alias: '/时间', desc: '获取本地精确时间或做日期推算', hint: '留空返回当前精确时间，或输入日期问题 · 例：/时间 距离国庆还有几天' },
  { id: 'music', group: '工具与调研', cmd: '/music', alias: '/点歌', desc: '强制直达点歌检索', hint: '输入歌名或歌手 · 例：/点歌 周杰伦 晴天', needsMusic: true },
  { id: 'btw', group: '思维与对话', cmd: '/btw', alias: '/顺便', desc: '无痕旁白快问，带当前上下文但不写入聊天记录', hint: '输入旁白问题，阅后即焚不污染主线 · 例：/顺便 刚刚说的 RRF 是啥' },
  { id: 'grill', group: '思维与对话', cmd: '/grill', alias: '/追问', desc: '深度反向追问，每次抛 1～2 个关键问题理清边界', hint: '输入你的想法或待决策方案 · 例：/追问 我想重构这套缓存层' },
  { id: 'plan', group: '思维与对话', cmd: '/plan', alias: '/规划', desc: '只规划不动手：先出分步方案，本轮严禁写操作', hint: '输入任务目标 · 例：/规划 给导出模块加上进度条', agentOnly: true },
  { id: 'remember', group: '记忆与会话', cmd: '/remember', alias: '/记住', desc: '直接写入当前人设长期记忆（零 Token 消耗）', hint: '输入要记住的偏好或事实 · 例：/记住 我喝奶茶固定三分糖去冰', needsNonVault: true },
  { id: 'fork', group: '记忆与会话', cmd: '/fork', alias: '/分支', desc: '从当前会话分叉一条平行新对话，保留原线不动', hint: '直接按 Enter 即可分叉当前对话', needsConversation: true }
];
function availablePcSlashCommands() {
  const activeConv = currentConversation();
  const isGroup = isGroupConversation(activeConv);
  const personaId = state.personaId;
  const vault = isVaultPersona(personaId);
  const isCompanion = !isGroup && (vault || (activeConv ? conversationModeOf(activeConv) === 'chat' : state.chatMode === 'chat'));
  const helperEnabled = state.data?.settings?.companionHelperEnabled !== false;
  const musicEnabled = Boolean(state.data?.media?.settings?.musicEnabled);
  const hasConversation = Boolean(state.conversationId);
  return PC_SLASH_COMMANDS.filter(item => {
    if (item.needsNonVault && vault) return false;
    if (item.agentOnly && (isCompanion || isGroup)) return false;
    if (item.needsHelperOrAgent && isCompanion && !helperEnabled) return false;
    if (item.needsMusic && !musicEnabled) return false;
    if (item.needsConversation && !hasConversation) return false;
    return true;
  });
}
function matchPcSlashQuery(raw) {
  const trimmed = String(raw || '').trimStart();
  if (!trimmed.startsWith('/')) return { mode: 'none', items: [], active: null };
  const avail = availablePcSlashCommands();
  const spaceIdx = trimmed.search(/[\s\n]/);
  if (spaceIdx === -1) {
    const q = trimmed.slice(1).toLowerCase();
    const items = avail.filter(item =>
      !q ||
      item.cmd.slice(1).toLowerCase().includes(q) ||
      item.alias.slice(1).toLowerCase().includes(q) ||
      item.desc.toLowerCase().includes(q)
    );
    return { mode: items.length ? 'palette' : 'none', items, active: null };
  }
  const token = trimmed.slice(0, spaceIdx).toLowerCase();
  const active = avail.find(item => item.cmd.toLowerCase() === token || item.alias.toLowerCase() === token) || null;
  return { mode: active ? 'hint' : 'none', items: [], active };
}
function renderSlashOverlayMarkup(draftText) {
  const m = matchPcSlashQuery(draftText);
  if (m.mode === 'palette') {
    const idx = Math.min(Math.max(0, state.slashSelectedIndex), m.items.length - 1);
    state.slashSelectedIndex = idx;
    let lastGroup = '';
    const rows = m.items.map((item, i) => {
      const groupHtml = item.group !== lastGroup
        ? `<div class="slash-group-label">${e(item.group)}</div>`
        : '';
      lastGroup = item.group;
      return `${groupHtml}<button type="button" class="slash-item${i === idx ? ' is-selected' : ''}" data-action="pick-slash-cmd" data-id="${e(item.cmd)}" role="option" aria-selected="${i === idx ? 'true' : 'false'}"><span class="slash-item-head"><code class="slash-cmd">${e(item.cmd)}</code><span class="slash-alias">${e(item.alias)}</span></span><span class="slash-desc">${e(item.desc)}</span></button>`;
    }).join('');
    return `<div id="slash-palette" class="slash-palette" role="listbox" aria-label="快捷指令选择">${rows}</div><div id="slash-hint-bar" class="slash-hint-bar" hidden></div>`;
  }
  if (m.mode === 'hint' && m.active) {
    return `<div id="slash-palette" class="slash-palette" hidden></div><div id="slash-hint-bar" class="slash-hint-bar"><span class="slash-hint-badge">${e(m.active.cmd)}</span><span>${e(m.active.hint)}</span></div>`;
  }
  return `<div id="slash-palette" class="slash-palette" hidden></div><div id="slash-hint-bar" class="slash-hint-bar" hidden></div>`;
}
function renderBtwCardMarkup() {
  const card = state.btwCard;
  if (!card) return '';
  return `<div id="btw-floating-card" class="btw-floating-card" role="status" aria-live="polite"><div class="btw-card-head"><span class="btw-card-badge">/btw 无痕旁白</span><span class="btw-card-q">${e(card.question)}</span><button type="button" class="btw-close-btn" data-action="close-btw-card" aria-label="关闭无痕旁白">×</button></div><div class="btw-card-body">${card.loading ? '<span class="muted">正在无痕快答（不会写入聊天记录）…</span>' : card.error ? `<span class="error-inline">${e(card.error)}</span>` : `<div class="plain-text">${e(card.answer)}</div>`}</div></div>`;
}
function syncSlashCommandUi() {
  const host = document.getElementById('slash-overlay-host');
  const input = document.getElementById('chat-input');
  if (!host || !input) return;
  host.innerHTML = renderSlashOverlayMarkup(input.value);
}
function applySlashCommand(cmdToken) {
  const input = document.getElementById('chat-input');
  if (!input) return;
  const nextVal = cmdToken === '/fork' ? '/fork' : `${cmdToken} `;
  input.value = nextVal;
  const key = currentDraftKey();
  state.drafts.set(key, nextVal);
  state.draftVersions.set(key, (state.draftVersions.get(key) || 0) + 1);
  state.slashSelectedIndex = 0;
  syncSlashCommandUi();
  input.focus();
  input.setSelectionRange(nextVal.length, nextVal.length);
}
const main = $('#main');
const dialog = $('#editor-dialog');
let dialogState = null;
let dialogSaving = false;
let refreshSequence = 0;
let lastBootstrapFingerprint = '';
const seenMessageKeys = new Set();
const TTS_PRESET_FALLBACK = {
  siliconflow: { id: 'siliconflow', label: '硅基流动 SiliconFlow (CosyVoice2)', baseUrl: 'https://api.siliconflow.cn/v1/audio/speech', model: 'FunAudioLLM/CosyVoice2-0.5B', defaultVoice: 'FunAudioLLM/CosyVoice2-0.5B:bella' },
  minimax: { id: 'minimax', label: 'MiniMax 海螺语音 (t2a_v2)', baseUrl: 'https://api.minimaxi.com/v1/t2a_v2', model: 'speech-02-hd', defaultVoice: '' },
  fish: { id: 'fish', label: 'Fish Audio (v1/tts)', baseUrl: 'https://api.fish.audio/v1/tts', model: 's3-pro', defaultVoice: '' },
  openai: { id: 'openai', label: '通用 OpenAI 兼容 (/v1/audio/speech)', baseUrl: 'https://api.openai.com/v1/audio/speech', model: 'tts-1', defaultVoice: 'alloy' }
};
const ttsState = {
  audio: null,
  playingKey: '',
  loadingKey: '',
  abort: null,
  cache: new Map(),
  revealedKeys: new Set(),
  saving: false,
  testing: false,
  testResult: null
};
function ttsConfig() {
  const server = state.data?.tts;
  const provider = server?.provider && TTS_PRESET_FALLBACK[server.provider] ? server.provider : 'siliconflow';
  const preset = server?.presets?.[provider] || TTS_PRESET_FALLBACK[provider];
  return {
    provider,
    baseUrl: server?.baseUrl || preset.baseUrl,
    model: server?.model || preset.model,
    defaultVoice: server?.defaultVoice || '',
    speed: Number.isFinite(Number(server?.speed)) ? Number(server.speed) : 1,
    voiceMode: server?.voiceMode === 'voice_only' ? 'voice_only' : 'normal',
    autoPlay: Boolean(server?.autoPlay),
    hasApiKey: Boolean(server?.hasApiKey),
    presets: server?.presets || TTS_PRESET_FALLBACK
  };
}
function sanitizeClientVoiceText(raw) {
  return String(raw || '')
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/`([^`]+)`/g, '$1')
    .replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, '$1')
    .replace(/https?:\/\/\S+/g, ' ')
    .replace(/\[表情:[^\]\n]{1,24}\]/g, '')
    .replace(/\[\d{1,2}\]/g, '')
    .replace(/\s*\|\|\|\s*/g, '，')
    .replace(/[*#_>~]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}
function estimateVoiceSeconds(raw) {
  const len = sanitizeClientVoiceText(raw).length;
  if (!len) return 1;
  return Math.max(1, Math.min(60, Math.round(len / 4.2)));
}
function voiceBarWidthPx(sec) {
  return Math.round(Math.min(240, 88 + Math.min(Math.max(sec, 1), 30) * 5.2));
}
function syncTtsDomState() {
  $$('[data-action="play-tts"]').forEach(el => {
    const key = el.dataset.ttsKey || '';
    const isPlaying = Boolean(key && key === ttsState.playingKey);
    const isLoading = Boolean(key && key === ttsState.loadingKey);
    el.classList.toggle('is-playing', isPlaying);
    el.classList.toggle('is-loading', isLoading);
    el.setAttribute('aria-pressed', String(isPlaying));
    const label = el.querySelector('.tts-play-label');
    if (label) label.textContent = isLoading ? '合成中…' : isPlaying ? '停止播放' : '听语音';
    const secEl = el.querySelector('.wechat-voice-sec');
    if (secEl) {
      const baseSec = el.dataset.ttsSec || '1';
      secEl.textContent = isLoading ? '合成中…' : `${baseSec}″`;
    }
  });
}
function stopTtsPlayback({ sync = true } = {}) {
  if (ttsState.abort) {
    try { ttsState.abort.abort(); } catch {}
    ttsState.abort = null;
  }
  if (ttsState.audio) {
    try { ttsState.audio.pause(); ttsState.audio.src = ''; } catch {}
    ttsState.audio = null;
  }
  ttsState.playingKey = '';
  ttsState.loadingKey = '';
  if (sync) syncTtsDomState();
}
function purgeTtsCache() {
  stopTtsPlayback({ sync: false });
  for (const blobUrl of ttsState.cache.values()) {
    try { URL.revokeObjectURL(blobUrl); } catch {}
  }
  ttsState.cache.clear();
  ttsState.revealedKeys.clear();
}
async function playTtsSegment({ key, text: rawText, personaId = '', voiceId = '' }) {
  const cleanText = sanitizeClientVoiceText(rawText);
  if (!cleanText) {
    toast('这条消息没有可朗读的文字内容。', 'info');
    return;
  }
  if ((ttsState.playingKey && ttsState.playingKey === key) || (ttsState.loadingKey && ttsState.loadingKey === key)) {
    stopTtsPlayback();
    return;
  }
  stopTtsPlayback({ sync: false });
  const cfg = ttsConfig();
  const cacheKey = `${personaId}|${voiceId}|${cfg.provider}|${cfg.model}|${cfg.speed}|${cleanText}`;
  let blobUrl = ttsState.cache.get(cacheKey) || '';
  if (!blobUrl) {
    const controller = new AbortController();
    ttsState.abort = controller;
    ttsState.loadingKey = key;
    syncTtsDomState();
    try {
      const response = await fetch('/api/tts/synthesize', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ text: cleanText, personaId, voiceId }),
        signal: controller.signal
      });
      if (!response.ok) {
        let errMsg = `语音合成失败（HTTP ${response.status}）`;
        try {
          const errBody = await response.json();
          if (errBody?.error) errMsg = errBody.error;
        } catch {}
        throw new Error(errMsg);
      }
      const blob = await response.blob();
      blobUrl = URL.createObjectURL(blob);
      if (ttsState.cache.size >= 40) {
        const oldestKey = ttsState.cache.keys().next().value;
        const oldestUrl = ttsState.cache.get(oldestKey);
        if (oldestUrl) { try { URL.revokeObjectURL(oldestUrl); } catch {} }
        ttsState.cache.delete(oldestKey);
      }
      ttsState.cache.set(cacheKey, blobUrl);
    } catch (error) {
      if (controller.signal.aborted || error?.name === 'AbortError') return;
      ttsState.loadingKey = '';
      ttsState.abort = null;
      syncTtsDomState();
      toast(error.message || '云端语音合成失败，请检查设置页中的 TTS 配置。', 'error');
      return;
    } finally {
      if (ttsState.abort === controller) ttsState.abort = null;
    }
  }
  if (ttsState.loadingKey && ttsState.loadingKey !== key) return;
  const audio = new Audio(blobUrl);
  ttsState.audio = audio;
  ttsState.loadingKey = '';
  ttsState.playingKey = key;
  syncTtsDomState();
  audio.onended = () => {
    if (ttsState.audio === audio) {
      ttsState.audio = null;
      ttsState.playingKey = '';
      syncTtsDomState();
    }
  };
  audio.onerror = () => {
    if (ttsState.audio === audio) {
      ttsState.audio = null;
      ttsState.playingKey = '';
      syncTtsDomState();
      toast('音频播放失败，请重试。', 'error');
    }
  };
  try {
    await audio.play();
  } catch (error) {
    if (ttsState.audio === audio) {
      ttsState.audio = null;
      ttsState.playingKey = '';
      syncTtsDomState();
    }
    toast(error?.name === 'NotAllowedError' ? '浏览器拦截了自动发声，请手动点击语音条播放。' : (error?.message || '无法播放语音。'), 'info');
  }
}
async function toggleVoiceMode() {
  const next = ttsConfig().voiceMode === 'voice_only' ? 'normal' : 'voice_only';
  stopTtsPlayback({ sync: false });
  const res = await api('/tts/settings', 'PUT', { voiceMode: next });
  if (state.data && res?.tts) state.data.tts = res.tts;
  renderPage();
  toast(next === 'voice_only' ? '已切换为「纯语音模式」（微信绿色语音条，可点按转文字）。' : '已切换为「普通模式」（文字气泡 + 🔊 点播语音）。');
}
function collectTtsFormPayload() {
  const form = $('#tts-settings-form');
  if (!form) return null;
  const data = new FormData(form);
  const clearApiKey = Boolean($('#tts-clearApiKey', form)?.checked);
  return {
    provider: String(data.get('provider') || 'siliconflow').trim(),
    baseUrl: String(data.get('baseUrl') || '').trim(),
    model: String(data.get('model') || '').trim(),
    defaultVoice: String(data.get('defaultVoice') || '').trim(),
    speed: Number(data.get('speed') || 1),
    voiceMode: String(data.get('voiceMode') || 'normal').trim(),
    autoPlay: Boolean($('#tts-autoPlay', form)?.checked),
    clearApiKey,
    apiKey: clearApiKey ? '' : String(data.get('apiKey') || '')
  };
}
async function saveTtsSettings({ notify = true } = {}) {
  if (ttsState.saving) return false;
  const payload = collectTtsFormPayload();
  if (!payload) return false;
  ttsState.saving = true;
  ttsState.testResult = null;
  renderPage();
  try {
    const res = await api('/tts/settings', 'PUT', payload);
    if (state.data && res?.tts) state.data.tts = res.tts;
    purgeTtsCache();
    if (notify) toast('云端语音复刻配置已保存（密钥仅存本机，绝不入库）。');
    return true;
  } catch (error) {
    ttsState.testResult = { ok: false, message: error.message || '保存失败。' };
    if (notify) toast(error.message || '保存语音配置失败。', 'error');
    return false;
  } finally {
    ttsState.saving = false;
    renderPage();
  }
}
async function testTtsSettings() {
  if (ttsState.testing || ttsState.saving) return;
  const saved = await saveTtsSettings({ notify: false });
  if (!saved) return;
  ttsState.testing = true;
  ttsState.testResult = null;
  renderPage();
  try {
    const cfg = ttsConfig();
    if (!cfg.hasApiKey) throw new Error('请先填写 TTS API Key 再测试发声。');
    await playTtsSegment({
      key: 'tts-settings-test',
      text: '你好呀，现在听到的是云端复刻声音的测试播报。',
      personaId: '',
      voiceId: cfg.defaultVoice || ''
    });
    ttsState.testResult = { ok: true, message: '合成请求已返回并开始试听。' };
  } catch (error) {
    ttsState.testResult = { ok: false, message: error.message || '测试发声失败。' };
  } finally {
    ttsState.testing = false;
    renderPage();
  }
}
function bootstrapFingerprint(data) {
  try { return JSON.stringify(data); } catch { return ''; }
}
function markMessagesSeen(conversationId, list = []) {
  for (const m of Array.isArray(list) ? list : []) {
    if (m && m.id != null) seenMessageKeys.add(`${conversationId || 'new'}:${m.id}`);
  }
}
let disposeGraph = null;
const mediaUI = createMediaUI({ request: api, toast, redraw: () => renderPage() });
const mailUI = createMailUI({ request: api, toast, redraw: () => renderPage() });
const guidesUI = createGuidesUI({ request: api, askInChat: beginGuideQuestion });
const petsUI = createPetsUI({ request: api, toast, redraw: () => renderPage() });
const chatStateUI = createChatStateUI({ request: api, redraw: () => { if (state.page === 'chat') renderPage(); }, onSaved: acceptStateSave });
const autonomyUI = createAutonomyUI({ request: api, toast, redraw: () => { if (state.page === 'settings') renderPage(); }, onPush: event => receivePush(event) });
const socialUI = createSocialUI({ request: api, toast, redraw: () => { if (state.page === 'settings') renderPage(); } });
const usageUI = createUsageUI({ request: api, getConversationId: () => state.conversationId, toast });
function receivePush(event) {
  if (event.type === 'run_paused' || event.type === 'run_resumed') {
    if (event.type === 'run_resumed' && event.conversationId && event.message) {
      const list = state.messages.get(event.conversationId);
      if (list && !list.some(item => item.id === event.message.id)) state.messages.set(event.conversationId, [...list, event.message]);
    }
    if (event.type === 'run_resumed') toast('断点任务已自动恢复完成。', 'success');
    const viewing = Boolean(event.conversationId && state.page === 'chat' && state.conversationId === event.conversationId);
    void refreshData({ silent: true, background: true, draw: false }).then(() => { if (!isUserInteractingWithMain()) renderPage({ toBottom: viewing }); });
    return;
  }
  const { conversationId, message } = event;
  const list = state.messages.get(conversationId);
  if (list && !list.some(item => item.id === message.id)) state.messages.set(conversationId, [...list, message]);
  const viewing = state.page === 'chat' && state.conversationId === conversationId;
  const persona = state.data?.personas?.find(item => item.id === event.personaId);
  if (!viewing) toast(`：`);
  void refreshData({ silent: true, background: true, draw: false }).then(() => { if (state.page === 'chat' && !isUserInteractingWithMain()) renderPage({ toBottom: viewing }); });
}
const responseUI = createResponseUI({ request:api, redraw:() => renderPage(), toast,
  onSettings:info => { state.data.responseSettings=info; },
  onFeedback:result => {
    if (result.message) { const messages=state.messages.get(result.conversationId); if(messages)state.messages.set(result.conversationId,messages.map(message=>message.id===result.message.id?result.message:message)); }
    if (result.chatState) chatStateUI.receive(result.chatState);
  },
});
const mobileLayout = window.matchMedia('(max-width: 700px)');
let layoutFrame = null;

function scheduleMobileLayout() {
  if (layoutFrame !== null) return;
  layoutFrame = requestAnimationFrame(() => {
    layoutFrame = null;
    const viewport = window.visualViewport;
    if (viewport && viewport.scale !== 1) return;
    const editing = document.activeElement?.matches('input:not([type="checkbox"]), textarea, select');
    const height = viewport?.height || innerHeight;
    document.body.dataset.keyboardOpen = String(Boolean(mobileLayout.matches && editing && innerHeight - height > 120));
    document.documentElement.style.setProperty('--visible-height', `${height}px`);
    document.documentElement.style.setProperty('--visible-top', `${viewport?.offsetTop || 0}px`);
    placeGardenPlayer();
  usageUI.syncMount();
  });
}

initGardenUI(startEntrance);
window.__replayGardenEntrance = (options) => startEntrance({ force: true, ...options });
startEntrance();
window.addEventListener('resize', scheduleMobileLayout);
window.addEventListener('qiyi-player-layout', scheduleMobileLayout);
window.visualViewport?.addEventListener('resize', scheduleMobileLayout);
document.addEventListener('focusin', scheduleMobileLayout);
document.addEventListener('focusout', scheduleMobileLayout);
mobileLayout.addEventListener('change', () => {
  scheduleMobileLayout();
});

async function api(path, method = 'GET', data, {signal} = {}) {
  let response;
  try {
    response = await fetch(`/api${path}`, {
      method, credentials: 'same-origin', cache: 'no-store', signal,
      headers: { Accept: 'application/json', ...(method === 'GET' ? {} : { 'Content-Type': 'application/json' }) },
      ...(method === 'GET' ? {} : { body: JSON.stringify(data ?? {}) })
    });
  } catch (error) {
    if(signal?.aborted) throw error;
    state.connection = 'offline';
    updateShell();
    throw new Error('无法连接本地服务。请确认服务仍在运行，然后重试；当前输入已保留。');
  }
  let result;
  try { result = await response.json(); }
  catch {
    state.connection = 'offline';
    updateShell();
    throw new Error(`本地服务未返回有效 JSON（HTTP ${response.status}），请检查服务状态。`);
  }
  state.connection = 'online';
  updateShell();
  if (!response.ok || result?.error) throw new Error(result?.error || `请求失败（HTTP ${response.status}）`);
  return result;
}
function toast(message, kind = 'success') {
  const item = document.createElement('div');
  item.className = `toast${kind === 'error' ? ' error' : ''}`;
  item.setAttribute('role', kind === 'error' ? 'alert' : 'status');
  item.innerHTML = `${icon(kind === 'error' ? 'info' : 'check')}<span></span><button type="button" class="icon-button" aria-label="关闭通知">${icon('close')}</button>`;
  $('span', item).textContent = String(message);
  $('button', item).addEventListener('click', () => item.remove());
  while ($('#toasts').children.length >= 3) $('#toasts').firstElementChild.remove();
  $('#toasts').append(item);
  setTimeout(() => item.remove(), kind === 'error' ? 12000 : 6500);
}
function currentPersona() { return state.data?.personas.find(p => p.id === state.personaId); }
function personaById(id) { return state.data?.personas.find(p => p.id === id) || null; }
function isVaultPersona(id) { return Boolean(personaById(id)?.isVault); }
function isVaultConversation(convOrId) {
  const conv = typeof convOrId === 'string' ? state.data?.conversations?.find(c => c.id === convOrId) : convOrId;
  return Boolean(conv?.isVault || (conv?.personaId && isVaultPersona(conv.personaId)));
}
function conversationModeOf(conv) {
  if (!conv) return state.chatMode;
  if (conv.isVault || isVaultPersona(conv.personaId)) return 'chat';
  return conv.mode === 'chat' ? 'chat' : 'agent';
}
function isCompanionChat(conv = currentConversation(), persona = currentPersona()) {
  if (isGroupConversation(conv)) return false;
  if (persona && isVaultPersona(persona.id)) return true;
  if (conv) return conversationModeOf(conv) === 'chat';
  return state.chatMode === 'chat';
}
function personaModeKey(personaId, mode = state.chatMode) {
  return `${mode === 'agent' ? 'agent' : 'chat'}:${personaId}`;
}
function unlockedVaults() { return state.data?.vault?.unlocked || []; }
function currentConversation() { return state.data?.conversations?.find(c => c.id === state.conversationId) || null; }
function isGroupConversation(conv = currentConversation()) { return Boolean(conv && conv.kind === 'group'); }
function groupMembers(conv = currentConversation()) {
  if (!conv || !Array.isArray(conv.memberIds)) return [];
  return conv.memberIds.map(id => personaById(id)).filter(Boolean);
}
function messagePersona(message, fallback) {
  return (message?.speakerPersonaId && personaById(message.speakerPersonaId)) || fallback || null;
}
function personaName(id) { return state.data?.personas.find(p => p.id === id)?.name || '未关联角色'; }
function currentDraftKey() { return state.conversationId || `new:${state.chatMode}:${state.personaId}`; }

function currentAttachments(key = currentDraftKey()) {
  return state.attachments.get(key) || [];
}
function setAttachments(list, key = currentDraftKey()) {
  state.attachments.set(key, list);
  renderAttachments();
}
function removeAttachment(id, key = currentDraftKey()) {
  const next = currentAttachments(key).filter(a => a.id !== id);
  state.attachments.set(key, next);
  renderAttachments();
}
function renderAttachmentChips(attachments) {
  return renderAttachmentChipsHTML(attachments, { escapeHTML: e, formatNumber: number, renderIcon: icon });
}
function renderAttachments() {
  const container = document.getElementById('composer-attachments');
  if (container) {
    container.innerHTML = renderAttachmentChips(currentAttachments());
  }
}
async function addFilesToChat(fileList) {
  if (!fileList || !fileList.length) return;
  const key = currentDraftKey();
  const current = [...currentAttachments(key)];
  const textFormats = [
    'txt', 'md', 'json', 'csv', 'py', 'js', 'mjs', 'cjs', 'ts', 'jsx', 'tsx', 'html', 'css',
    'sql', 'yaml', 'yml', 'xml', 'c', 'cpp', 'h', 'hpp', 'java', 'rs', 'go', 'sh', 'bat', 'ps1',
    'log', 'env', 'ini', 'toml'
  ];
  for (const file of fileList) {
    if (file.size > 8 * 1024 * 1024) {
      toast(`文件 ${file.name} 超过 8 MiB，无法附加`, 'error');
      continue;
    }
    const ext = file.name.split('.').pop()?.toLowerCase() || '';
    if (file.type.startsWith('image/')) {
      const dataUrl = await fileToBase64(file);
      current.push({
        id: 'att_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7),
        name: file.name || 'image.png',
        format: ext || 'png',
        type: 'image',
        size: file.size,
        content: `data:${file.type};base64,${dataUrl}`
      });
      toast(`已附加图片：${file.name || '图片'}`);
    } else if (textFormats.includes(ext) || file.type.startsWith('text/') || ext === '') {
      try {
        const text = await file.text();
        const lineCount = text.split('\n').length;
        current.push({
          id: 'att_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7),
          name: file.name,
          format: ext || 'txt',
          type: 'text',
          size: file.size,
          lineCount,
          charCount: text.length,
          content: text.slice(0, 40000)
        });
        toast(`已附加文件：${file.name} (${lineCount} 行)`);
      } catch {
        toast(`读取文件 ${file.name} 失败`, 'error');
      }
    } else if (['docx', 'pdf'].includes(ext)) {
      try {
        toast(`正在解析 ${file.name}…`, 'info');
        const b64 = await fileToBase64(file);
        const parsed = await api('/chat/parse-attachment', 'POST', { name: file.name, data: b64 });
        current.push({
          id: 'att_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7),
          name: file.name,
          format: ext,
          type: 'text',
          size: file.size,
          lineCount: parsed.lineCount || 0,
          charCount: parsed.charCount || 0,
          content: parsed.text.slice(0, 40000)
        });
        toast(`已附加文档：${file.name}`);
      } catch (err) {
        toast(err.message || `解析文档 ${file.name} 失败`, 'error');
      }
    } else {
      toast(`不支持的文件格式：.${ext}`, 'error');
    }
  }
  setAttachments(current, key);
  if (state.composerHidden) showComposer({ pin: true });
}
function previewAttachmentDialog(att) {
  if (!att) return;
  dialogState = { type: 'attachment-preview' };
  const isSafeImage = isSafeImageAttachment(att);
  dialog.innerHTML = `
    <div class="dialog-header">
      <h2 id="dialog-title">${e(att.name)}</h2>
      <button type="button" class="icon-button" data-action="close-dialog" aria-label="关闭">${icon('close')}</button>
    </div>
    <div class="dialog-body">
      <div class="attachment-chip" style="margin-bottom:12px;">
        <span class="attachment-format">${e((att.format || 'FILE').toUpperCase())}</span>
        <span class="attachment-name">${e(att.name)}</span>
        <span class="attachment-size">${att.lineCount ? `${att.lineCount} 行 · ` : ''}${number(att.size)} B</span>
      </div>
      ${isSafeImage ? `<img src="${e(att.content)}" alt="${e(att.name)}" style="max-width:100%;max-height:400px;border-radius:4px;">` : `<pre class="artifact-preview-code"><code>${e(att.content)}</code></pre>`}
    </div>
  `;
  if (!dialog.open) dialog.showModal();
}
function autoResizeTextarea(textarea) {
  if (!textarea) return;
  textarea.style.height = 'auto';
  const newHeight = Math.min(Math.max(textarea.scrollHeight, 42), 160);
  textarea.style.height = `${newHeight}px`;
}
function exportCurrentConversation() {
  const current = state.data?.conversations?.find(c => c.id === state.conversationId);
  const persona = currentPersona();
  const messages = state.messages.get(state.conversationId) || [];
  if (!messages.length) {
    toast('当前对话没有可导出的消息', 'info');
    return;
  }
  const title = current?.title || '栖忆对话记录';
  const roleName = persona?.name || '伙伴';
  let md = `# 对话记录 · ${title}\n\n`;
  md += `- 参与角色：${roleName}\n`;
  md += `- 导出时间：${new Date().toLocaleString('zh-CN')}\n`;
  md += `- 消息总数：${messages.length} 条\n\n---\n\n`;

  for (const m of messages) {
    const isUser = m.role === 'user';
    const sender = isUser ? '用户' : roleName;
    const time = date(m.createdAt);
    md += `### ${isUser ? '👤 ' : '🌸 '}${sender} (${time})\n\n`;
    if (m.attachments && m.attachments.length) {
      md += `*📎 附件：${m.attachments.map(a => `${a.name} (${a.format})`).join(', ')}*\n\n`;
    }
    if (!isUser && m.reasoning) {
      md += `<details><summary>思考过程</summary>\n\n${m.reasoning}\n\n</details>\n\n`;
    }
    md += `${m.content}\n\n---\n\n`;
  }

  const blob = new Blob([md], { type: 'text/markdown; charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = `${title}-${new Date().toISOString().slice(0, 10)}.md`;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 60000);
  toast('已导出 Markdown 对话记录');
}

async function requestChat(path,content,onEvent,{signal}={}){
  let transport;
  try{transport=await import('./streaming.js');}
  catch{return api(path,'POST',typeof content==='string'?{content}:content,{signal});} // A newer page can still chat with an older running server during upgrade.
  return transport.requestChat(path,content,onEvent,{signal});
}
function acceptStateSave(result) {
  const conversation = result.conversation;
  if (conversation && !state.data.conversations.some(row => row.id === conversation.id)) state.data.conversations.unshift(conversation);
  if (conversation && state.personaId === conversation.personaId && !state.conversationId) {
    const key = currentDraftKey(); state.conversationId = conversation.id;
    state.messages.set(conversation.id, []); state.personaConversations.set(conversation.personaId, conversation.id);
    if (state.drafts.has(key)) { state.drafts.set(conversation.id, state.drafts.get(key)); state.drafts.delete(key); }
    if (state.attachments.has(key)) { state.attachments.set(conversation.id, state.attachments.get(key)); state.attachments.delete(key); }
    if (state.setupPrompts.delete(key)) state.setupPrompts.add(conversation.id);
  }
  toast('状态修改已保存，将用于后续回复。');
}
function beginGuideQuestion(question) {
  if (!state.data?.settings.model || !state.personaId) { toast('请先完成模型配置，再向 AI 提问。', 'error'); return false; }
  if (state.sending) { toast('当前回复尚未结束，请稍后再填写新问题。', 'error'); return false; }
  const key = currentDraftKey();
  if (state.drafts.get(key)?.trim() && !window.confirm('用配置问题替换当前聊天草稿？')) return false;
  state.drafts.set(key, question);
  location.hash = 'chat'; navigate('chat');
  return true;
}
function personaOptions(value, { all = false, blank = false } = {}) {
  return `${all ? `<option value="all"${selected(value, 'all')}>所有角色</option>` : ''}${blank ? `<option value=""${selected(value, '')}>不关联角色</option>` : ''}${(state.data?.personas || []).map(p => `<option value="${e(p.id)}"${selected(value, p.id)}>${e(p.name)}</option>`).join('')}`;
}
function updateShell() {
  document.body.dataset.page = state.page;
  const statuses = { loading: '正在连接本地服务', online: '本地服务已连接', offline: '本地服务不可达' };
  const settings = state.data?.settings;
  const configured = Boolean(settings?.baseUrl && settings?.model);
  const modelState = configured ? `${settings.model} · ${state.testResult?.ok ? '本次测试通过' : '未验证连接'}` : '尚未配置模型';
  $('#connection-status').innerHTML = `<div class="status-line"><span class="status-dot ${e(state.connection)}"></span>${e(statuses[state.connection])}</div><div class="connection-model">${e(modelState)}</div>`;
  $('#current-page').textContent = PAGES[state.page][0];
  $$('#navigation a').forEach(a => a.setAttribute('aria-current', a.dataset.page === state.page ? 'page' : 'false'));
  $('#sync-status').textContent = state.lastSync ? `${state.connection === 'offline' ? '当前为缓存数据 · ' : ''}上次同步 ${date(state.lastSync)}` : '尚未读取本地数据';
  const refresh = $('#refresh-button');
  refresh.disabled = state.refreshing;
  const spinState = String(Boolean(state.refreshing));
  if (refresh.dataset.spinning !== spinState) {
    refresh.dataset.spinning = spinState;
    refresh.innerHTML = state.refreshing ? '<span class="spinner" aria-hidden="true"></span>' : icon('refresh');
  }
  const topbarUserAvatar = $('#topbar-user-avatar');
  if (topbarUserAvatar) {
    const avatarKey = String(settings?.userAvatar || '');
    if (topbarUserAvatar.dataset.avatarKey !== avatarKey) {
      topbarUserAvatar.dataset.avatarKey = avatarKey;
      topbarUserAvatar.innerHTML = renderUserAvatar('mini', avatarKey);
    }
  }
  const vaultUnlocked = unlockedVaults();
  const vaultEntryBtn = $('#vault-entry-btn');
  const vaultEntryLabel = $('#vault-entry-label');
  const vaultQuickLock = $('#vault-quick-lock-btn');
  if (vaultEntryBtn && vaultEntryLabel) {
    vaultEntryBtn.classList.toggle('is-unlocked', vaultUnlocked.length > 0);
    vaultEntryLabel.textContent = vaultUnlocked.length > 0 ? `密室已启 (${vaultUnlocked.length})` : '本地存储';
  }
  if (vaultQuickLock) {
    vaultQuickLock.hidden = vaultUnlocked.length === 0;
  }
}
function initializeSettingsDraft() {
  if (state.settingsDraft) return;
  const settings = state.data?.settings || {};
  state.settingsDraft = {
    baseUrl: settings.baseUrl || '', model: settings.model || '', apiKey: '', clearApiKey: false,
    musicToolMode: settings.musicToolMode ?? 'tags', intentMode: settings.intentMode ?? 'legacy',
    memoryMessageThreshold: settings.memoryMessageThreshold ?? 20,
    memoryIntervalHours: settings.memoryIntervalHours ?? 6, memoryBudget: settings.memoryBudget ?? 300,
    agentMaxSteps: settings.agentMaxSteps ?? 20,
    agentDuplicateThreshold: settings.agentDuplicateThreshold ?? 5,
    agentFailureThreshold: settings.agentFailureThreshold ?? 5,
    agentSecurityLevel: settings.agentSecurityLevel ?? 'standard',
    criticEnabled: settings.criticEnabled ?? true,
    criticMaxRetries: settings.criticMaxRetries ?? 1,
    agentSystemPrompt: settings.agentSystemPrompt ?? '',
    userAvatar: settings.userAvatar ?? ''
  };
}
function isUserInteractingWithMain() {
  if (state.sending) return true;
  if (document.querySelector('.artifact-open-dropdown.open')) return true;
  const selection = window.getSelection?.();
  if (selection && selection.toString().trim().length > 0) return true;
  const active = document.activeElement;
  if (active && main && main.contains(active) && ['INPUT', 'TEXTAREA', 'SELECT'].includes(active.tagName)) return true;
  return false;
}

async function refreshData({ silent = false, draw = true, background = false } = {}) {
  if (background && isUserInteractingWithMain()) draw = false;
  const sequence = ++refreshSequence;
  const hadBootstrapError = Boolean(state.bootstrapError);
  if (!background) {
    state.refreshing = true;
    updateShell();
  }
  try {
    const data = await api('/bootstrap');
    if (!data || !data.settings || !['personas', 'conversations', 'documents', 'memories', 'tasks', 'runs'].every(key => Array.isArray(data[key]))) {
      throw new Error('初始化数据不符合接口契约，请检查本地服务版本。');
    }
    if (sequence !== refreshSequence) return false;
    const nextFingerprint = bootstrapFingerprint(data);
    const dataChanged = nextFingerprint !== lastBootstrapFingerprint;
    if (dataChanged) {
      lastBootstrapFingerprint = nextFingerprint;
      state.dataVersion += 1;
    }
    if (background && !dataChanged && !hadBootstrapError) draw = false;
    state.data = data;
    for (const conversation of data.conversations) {
      if (conversation.isVault) continue;
      const recovered = localStorage.getItem('active_flight:' + conversation.id);
      if (recovered !== null && !state.drafts.has(conversation.id)) state.drafts.set(conversation.id, recovered);
    }
    if (state.knowledge.scope !== 'public' && !(data.vault?.unlocked || []).some(v => v.slotId === state.knowledge.scope)) {
      state.knowledge.scope = 'public';
      state.knowledge.result = null;
    }
    mediaUI.sync(data.media);
    mailUI.sync(data.mail);
    guidesUI.sync(data.guides, Boolean(data.settings.model));
    petsUI.sync(data.pets);
    responseUI.sync(data.responseSettings);
    autonomyUI.sync(data.autonomy);
    socialUI.sync(data.social);
    state.bootstrapError = '';
    state.lastSync = new Date().toISOString();
    if (!data.personas.some(p => p.id === state.personaId)) {
    let savedPersona = '';
      try { savedPersona = localStorage.getItem('qiyi-active-persona') || ''; } catch {}
      if (savedPersona && data.personas.some(p => p.id === savedPersona)) {
        state.personaId = savedPersona;
      } else {
        state.personaId = (data.personas.find(p => p.name === '望舒') || data.personas[0])?.id || '';
      }
    }
    if (isVaultPersona(state.personaId)) state.chatMode = 'chat';
    const activeMode = state.chatMode;
    let candidate = state.conversationId;
    const matchesDirectMode = c => c.kind !== 'group' && c.personaId === state.personaId && conversationModeOf(c) === activeMode;
    if (!candidate || !data.conversations.some(c => c.id === candidate && (c.kind === 'group' || matchesDirectMode(c)))) {
      let savedActive = null;
      let savedConv = null;
      try {
        savedActive = localStorage.getItem('qiyi-active-conversation');
        const activeGroup = savedActive ? data.conversations.find(c => c.id === savedActive && c.kind === 'group') : null;
        if (activeGroup) savedConv = activeGroup.id;
        else {
          const modeSaved = localStorage.getItem('qiyi-persona-conversation:' + personaModeKey(state.personaId, activeMode));
          const legacySaved = localStorage.getItem('qiyi-persona-conversation:' + state.personaId);
          savedConv = (modeSaved && data.conversations.some(c => c.id === modeSaved && matchesDirectMode(c)) ? modeSaved : null)
            || (legacySaved && data.conversations.some(c => c.id === legacySaved && matchesDirectMode(c)) ? legacySaved : null)
            || (data.conversations.some(c => c.id === savedActive && matchesDirectMode(c)) ? savedActive : null);
        }
      } catch {}
      if (!savedConv) savedConv = state.personaConversations.get(personaModeKey(state.personaId, activeMode));
      if (savedConv && data.conversations.some(c => c.id === savedConv && (c.kind === 'group' || matchesDirectMode(c)))) {
        candidate = savedConv;
      } else {
        const history = data.conversations.filter(matchesDirectMode);
        candidate = history.length > 0 ? history[0].id : null;
      }
    }
    state.conversationId = candidate;
    const candidateConv = candidate ? data.conversations.find(c => c.id === candidate) : null;
    if (candidate && candidateConv) {
      if (candidateConv.kind !== 'group') state.personaConversations.set(personaModeKey(state.personaId, conversationModeOf(candidateConv)), candidate);
      if (!candidateConv.isVault && !isVaultPersona(state.personaId)) {
        try {
          localStorage.setItem('qiyi-active-persona', candidateConv.kind === 'group' ? state.personaId : candidateConv.personaId);
          localStorage.setItem('qiyi-active-conversation', candidate);
          if (candidateConv.kind !== 'group') localStorage.setItem('qiyi-persona-conversation:' + personaModeKey(state.personaId, conversationModeOf(candidateConv)), candidate);
        } catch {}
      }
      if (!state.messages.has(candidate) && (!state.sending || state.sending.conversationId !== candidate)) {
        await loadConversation(candidate);
      }
    } else if (!isVaultPersona(state.personaId)) {
      try {
        localStorage.setItem('qiyi-active-persona', state.personaId);
        localStorage.removeItem('qiyi-active-conversation');
      } catch {}
    }
    if (state.memoryRole !== 'all' && !data.personas.some(p => p.id === state.memoryRole)) state.memoryRole = 'all';
    if (!state.settingsDirty && !state.settingsSaving) state.settingsDraft = null;
    initializeSettingsDraft();
    if (!data.personas.some(p => p.id === state.graph.personaId)) state.graph.personaId = state.personaId;
    if (draw) renderPage();
    if (state.page === 'memories' && state.memoryView === 'graph') await loadGraph();
    return true;
  } catch (error) {
    if (sequence !== refreshSequence) return false;
    state.bootstrapError = error.message;
    if (!silent) toast(error.message, 'error');
    if (draw) renderPage();
    return false;
  } finally {
    if (sequence === refreshSequence) state.refreshing = false;
    updateShell();
  }
}
function renderPage({ toBottom = false } = {}) {
  cancelPendingLivePatch();
  disposeGraph?.();
  disposeGraph = null;
  const active = document.activeElement;
  const focus = main.contains(active) && active.id ? { id: active.id, start: active.selectionStart, end: active.selectionEnd } : null;
  const previousMessages = $('#chat-messages');
  const scroll = previousMessages ? { key: previousMessages.dataset.conversation, top: previousMessages.scrollTop, nearBottom: previousMessages.scrollHeight - previousMessages.scrollTop - previousMessages.clientHeight < 70 } : null;
  const opened = new Set($$('details[open][data-detail]', main).map(d => d.dataset.detail));
  updateShell();
  // Keep the real player node and all its listeners alive while the view is replaced.
  const player = $('#music-dock');
  if (player && main.contains(player)) $('#garden-player-host').append(player);
  const usagePane = $('#usage-side-pane');
  if (usagePane && main.contains(usagePane)) $('.app-shell')?.append(usagePane);
  const companionHost = $('#garden-companion');
  if (state.data) petsUI.syncCompanion(companionHost);
  else if (companionHost) { companionHost.innerHTML = ''; delete companionHost.dataset.companionKey; }
  main.setAttribute('aria-busy', String(!state.data && !state.bootstrapError));
  if (!state.data) {
    main.innerHTML = state.bootstrapError
      ? `${heading('连接本地服务', '页面已就绪，请连接本地服务以读取你的资料。', 'YOUR LOCAL SPACE')}${errorHTML(state.bootstrapError)}<div class="card">${empty('leaf', '暂时无法读取数据', '没有使用演示数据。启动本地服务后，点击重试。', button('重新连接', 'refresh', { kind: 'primary', iconName: 'refresh' }))}</div>`
      : `<div class="loading-state" role="status"><span class="spinner" aria-hidden="true"></span>正在读取本地数据…</div>`;
    placeGardenPlayer();
  usageUI.syncMount();
    return;
  }
  const views = { chat: renderChat, personas: renderPersonas, knowledge: renderKnowledge, memories: renderMemories, tasks: renderTasks, settings: renderSettings };
  guidesUI.setModelConfigured(Boolean(state.data.settings.model));
  petsUI.setChatState(Boolean(state.sending));
  const isGroupChat = isGroupConversation();
  if (state.page === 'chat' && !isGroupChat) {
    chatStateUI.setContext({ personaId: state.personaId, conversationId: state.conversationId, roleName: currentPersona()?.name, canEdit: !(state.sending && !state.conversationId) }, String(state.dataVersion));
    const currentState = chatStateUI.current();
    responseUI.setContext({conversationId:state.conversationId},currentState);
  }
  if (isGroupChat) petsUI.setResponseBehavior(null, false);
  else petsUI.setResponseBehavior(chatStateUI.current(),responseUI.settings().petLinked);
  main.innerHTML = `${state.bootstrapError ? notice('最近一次数据同步失败，以下显示上次成功读取的数据。可使用右上角刷新重试。', 'warning') : ''}${views[state.page]()}${state.page === 'settings' ? responseUI.renderSettings() + mediaUI.renderSettings() + mailUI.renderSettings() + petsUI.renderSettings() : ''}`;
  placeGardenPlayer();
  usageUI.syncMount();
  const graphContainer = $('#memory-graph-container');
  if (graphContainer && state.graph.data && !state.graph.loading) {
    disposeGraph = mountMemoryGraph(graphContainer, { data: state.graph.data, onOpenMemory: id => {
      const memory = state.data.memories.find(item => item.id === id);
      if (memory) openMemoryEditor(memory);
    } });
  }
  $$('details[data-detail]', main).forEach(d => { if (opened.has(d.dataset.detail)) d.open = true; });
  if (focus) {
    const element = document.getElementById(focus.id);
    if (element && main.contains(element)) {
      element.focus({ preventScroll: true });
      if (typeof element.setSelectionRange === 'function' && focus.start != null) {
        try { element.setSelectionRange(focus.start, focus.end); } catch { /* Numeric fields have no text selection. */ }
      }
    }
  }
  const messageList = $('#chat-messages');
  if (messageList) {
    messageList.scrollTop = toBottom || !scroll || scroll.key !== messageList.dataset.conversation || scroll.nearBottom ? messageList.scrollHeight : scroll.top;
    bindChatScrollIndicator(messageList);
  }
  if (pendingHighlight && Date.now() < pendingHighlight.until) {
    focusHighlightCard(pendingHighlight.selector);
  } else {
    pendingHighlight = null;
  }
  scheduleMobileLayout();
}
function navigate(page) {
  if (!Object.hasOwn(PAGES, page)) page = 'chat';
  state.page = page;
  renderPage();
  if (page === 'chat' && state.conversationId && !state.messages.has(state.conversationId)) void loadConversation(state.conversationId);
  if (page === 'memories' && state.memoryView === 'graph') void loadGraph();
  main.focus({ preventScroll: true });
  window.scrollTo({ top: 0, behavior: 'instant' });
}

function sourceItems(sources = []) {
  return (Array.isArray(sources) ? sources : []).map((source, idx) => {
    const guide = source.kind === 'configuration-guide' && ['start', 'model', 'stickers', 'music', 'email', 'troubleshooting'].includes(source.guideId);
    return `<div class="evidence-item" data-source-index="${idx + 1}"><strong><span class="citation-index">[${idx + 1}]</span> ${e(source.name || '知识片段')} <span class="pill">块 ${e(source.index ?? '—')}</span></strong>${guide ? `<span class="guide-source-label">${source.origin === 'github' ? 'GitHub 本地副本' : '应用内置副本'} · 修订 ${e(source.revision)}</span>` : ''}<p class="plain-text">${e(source.content)}</p>${source.score != null ? `<span class="micro muted">相关性 ${e(decimal(source.score))}</span>` : ''}${guide ? `<div><button type="button" class="button small guide-source-link" data-guide-action="open" data-guide-id="${e(source.guideId)}">阅读本机指南</button></div>` : ''}</div>`;
  }).join('');
}
function recalledItems(memories = []) {
  return (Array.isArray(memories) ? memories : []).map(memory => `<div class="evidence-item"><strong>${e(CATEGORIES[memory.category] || memory.category || '长期记忆')}</strong><p class="plain-text">${e(memory.content)}</p>${memory.source ? `<p class="plain-text">来源：${e(text(memory.source))}</p>` : ''}</div>`).join('');
}
window.formatMessageContent = formatMessageContent;
const ARTIFACT_EXT_MAP = {
  python: 'py', py: 'py',
  javascript: 'js', js: 'js',
  typescript: 'ts', ts: 'ts',
  html: 'html', htm: 'html',
  css: 'css',
  json: 'json',
  markdown: 'md', md: 'md',
  shell: 'sh', sh: 'sh', bash: 'sh', zsh: 'sh',
  sql: 'sql',
  c: 'c', cpp: 'cpp', 'c++': 'cpp', h: 'h', hpp: 'hpp',
  java: 'java',
  go: 'go',
  rust: 'rs', rs: 'rs',
  yaml: 'yaml', yml: 'yaml',
  xml: 'xml',
  svg: 'svg',
  txt: 'txt', text: 'txt'
};

const ARTIFACT_MIME_MAP = {
  py: 'text/x-python; charset=utf-8',
  js: 'text/javascript; charset=utf-8',
  ts: 'text/typescript; charset=utf-8',
  html: 'text/html; charset=utf-8',
  css: 'text/css; charset=utf-8',
  json: 'application/json; charset=utf-8',
  md: 'text/markdown; charset=utf-8',
  sh: 'text/x-sh; charset=utf-8',
  sql: 'text/x-sql; charset=utf-8',
  c: 'text/x-c; charset=utf-8',
  cpp: 'text/x-c++src; charset=utf-8',
  java: 'text/x-java-source; charset=utf-8',
  go: 'text/x-go; charset=utf-8',
  rs: 'text/rust; charset=utf-8',
  yaml: 'text/yaml; charset=utf-8',
  xml: 'application/xml; charset=utf-8',
  svg: 'image/svg+xml; charset=utf-8',
  txt: 'text/plain; charset=utf-8'
};

function isExportableArtifact(info, code, precedingProse, userPrompt) {
  const trimmedCode = (code || '').trim();
  const trimmedInfo = (info || '').trim();
  const contextText = `${userPrompt || ''} ${precedingProse || ''}`.trim();
  
  if (trimmedInfo && (/[:.=]/i.test(trimmedInfo) || /\s+[a-zA-Z0-9_\-./]+\.[a-zA-Z0-9_-]+/i.test(trimmedInfo))) {
    return true;
  }

  const lines = trimmedCode ? trimmedCode.split('\n') : [];
  for (const line of lines.slice(0, 3)) {
    if (/(?:#|\/\/|\/\*|<!--)\s*(?:filename:?\s*|file:?\s*)?[a-zA-Z0-9_\-./]+\.[a-zA-Z0-9_-]+/i.test(line)) {
      return true;
    }
  }

  const hasUserFileRequest = /生成.*文件|创建.*文件|保存.*文件|保存为|导出|另存为|写入.*文件|下载.*文件|输出.*文件|写到.*文件/i.test(contextText) ||
    /`?[a-zA-Z0-9_\-]+\.(?:py|js|ts|html|css|json|md|sh|sql|cpp|c|java|go|rs|yaml|yml|xml|svg|txt)`?/i.test(contextText);

  if (hasUserFileRequest) {
    return true;
  }

  if (/<!DOCTYPE\s+html|<html[\s>]|<svg[\s>]/i.test(trimmedCode)) {
    return true;
  }

  const nonEmptyLines = lines.filter(l => l.trim().length > 0);
  if (nonEmptyLines.length < 25 || trimmedCode.length < 500) {
    return false;
  }

  return true;
}

function detectArtifactMeta(info, code, precedingProse, userPrompt) {
  let lang = 'code';
  let filename = '';
  const context = `${userPrompt || ''} ${precedingProse || ''}`.trim();
  const trimmed = (info || '').trim();
  if (trimmed) {
    const parts = trimmed.split(/[\s:=]+/);
    if (parts.length > 1) {
      lang = parts[0].toLowerCase();
      filename = parts.slice(1).join('_').replace(/["']/g, '').trim();
    } else if (parts[0].includes('.')) {
      filename = parts[0];
      const dotExt = filename.split('.').pop().toLowerCase();
      lang = Object.keys(ARTIFACT_EXT_MAP).find(k => ARTIFACT_EXT_MAP[k] === dotExt) || dotExt;
    } else {
      lang = parts[0].toLowerCase();
    }
  }

  if (!filename && code) {
    const lines = code.slice(0, 300).split('\n').slice(0, 3);
    for (const line of lines) {
      const match = line.match(/(?:#|\/\/|\/\*|<!--)\s*(?:filename:?\s*|file:?\s*)?([a-zA-Z0-9_\-./]+\.[a-zA-Z0-9_-]+)/i);
      if (match && match[1] && !match[1].startsWith('http')) {
        filename = match[1].trim();
        break;
      }
    }
  }

  if (!filename && context) {
    const match = context.match(/`?([a-zA-Z0-9_\-]+\.(?:py|js|ts|html|css|json|md|sh|sql|cpp|c|java|go|rs|yaml|yml|xml|svg|txt))`?/i);
    if (match && match[1]) filename = match[1].trim();
  }

  const ext = ARTIFACT_EXT_MAP[lang] || 'txt';
  if (!filename && code) {
    if (lang === 'python' || ext === 'py') {
      const funcMatch = code.match(/def\s+([a-zA-Z0-9_]+)\s*\(/);
      const classMatch = code.match(/class\s+([a-zA-Z0-9_]+)/);
      if (funcMatch) filename = funcMatch[1] + '.py';
      else if (classMatch) filename = classMatch[1].toLowerCase() + '.py';
    } else if (lang === 'javascript' || lang === 'js' || ext === 'js') {
      const funcMatch = code.match(/(?:function|const|let)\s+([a-zA-Z0-9_]+)\s*=?\s*(?:function|\()/);
      if (funcMatch) filename = funcMatch[1] + '.js';
    } else if (ext === 'html' || /<!DOCTYPE\s+html|<html/i.test(code)) {
      filename = 'index.html';
    } else if (ext === 'svg' || /<svg/i.test(code)) {
      filename = 'illustration.svg';
    } else if (ext === 'json') {
      filename = 'data.json';
    } else if (ext === 'md') {
      filename = 'document.md';
    }
  }

  if (!filename) {
    const base = lang === 'code' ? 'file' : lang;
    filename = base + '.' + ext;
  }
  const finalExt = filename.includes('.') ? filename.split('.').pop().toLowerCase() : ext;
  const finalLang = lang === 'code' && ARTIFACT_EXT_MAP[finalExt] ? (Object.keys(ARTIFACT_EXT_MAP).find(k => ARTIFACT_EXT_MAP[k] === finalExt) || finalExt) : lang;
  return {
    lang: finalLang,
    filename,
    ext: finalExt,
    mime: ARTIFACT_MIME_MAP[finalExt] || 'text/plain; charset=utf-8'
  };
}

function openArtifactPreviewModal({ filename, ext, lang, code }) {
  let dialog = document.getElementById('artifact-preview-dialog');
  if (!dialog) {
    dialog = document.createElement('dialog');
    dialog.id = 'artifact-preview-dialog';
    dialog.className = 'artifact-preview-modal';
    dialog.setAttribute('aria-labelledby', 'artifact-preview-title');
    dialog.addEventListener('click', e => {
      if (e.target === dialog) dialog.close();
    });
    document.body.appendChild(dialog);
  }
  dialog.dataset.code = code;
  dialog.dataset.filename = filename;
  dialog.dataset.ext = ext;
  dialog.dataset.lang = lang;

  let bodyContent = '';
  if (ext === 'html') {
    bodyContent = '<iframe class="artifact-preview-frame" sandbox="allow-scripts allow-modals" srcdoc="' + e(code) + '"></iframe>';
  } else if (ext === 'svg') {
    const svgDoc = '<!DOCTYPE html><html><head><meta charset="utf-8"><style>html,body{margin:0;padding:0;width:100%;height:100%;display:flex;align-items:center;justify-content:center;background:transparent;overflow:auto;}svg{max-width:100%;max-height:100%;}</style></head><body>' + code + '</body></html>';
    bodyContent = '<iframe class="artifact-preview-frame" sandbox="allow-scripts allow-modals" srcdoc="' + e(svgDoc) + '"></iframe>';
  } else {
    bodyContent = '<div class="artifact-preview-code-wrap"><pre class="artifact-preview-code"><code>' + e(code) + '</code></pre></div>';
  }

  dialog.innerHTML = `
    <header class="dialog-header artifact-preview-header">
      <div class="artifact-preview-heading">
        <div class="artifact-preview-icon">${icon('file')}</div>
        <div>
          <h3 id="artifact-preview-title">${e(filename)}</h3>
          <span class="small muted">${e(lang.toUpperCase())} · 实时内容预览</span>
        </div>
      </div>
      <div class="artifact-preview-header-actions">
        <button type="button" class="button small artifact-btn" data-artifact-preview-action="copy">${icon('copy')}<span>复制</span></button>
        <button type="button" class="button small primary artifact-btn" data-artifact-preview-action="save">${icon('download')}<span>另存为</span></button>
        <button type="button" class="icon-button" data-artifact-preview-action="close" aria-label="关闭预览">${icon('close')}</button>
      </div>
    </header>
    <div class="artifact-preview-body">
      ${bodyContent}
    </div>
  `;
  dialog.showModal();
}

function formatInlineMarkdown(str, { sourceCount = 0 } = {}) {
  if (!str) return '';
  const parts = String(str).split(/(`[^`\n]+`|\*\*[^*\n]+\*\*|\[[^\]\n]+\]\(https?:\/\/[^\s)]+\)|\[\d+\])/g);
  return parts.map(part => {
    if (part.startsWith('`') && part.endsWith('`') && part.length > 2) {
      return '<code class="inline-code">' + e(part.slice(1, -1)) + '</code>';
    }
    if (part.startsWith('**') && part.endsWith('**') && part.length > 4) {
      return '<strong>' + e(part.slice(2, -2)) + '</strong>';
    }
    const linkMatch = /^\[([^\]\n]+)\]\((https?:\/\/[^\s)]+)\)$/.exec(part);
    if (linkMatch) {
      return `<a class="md-link" href="${e(linkMatch[2])}" target="_blank" rel="noopener noreferrer">${e(linkMatch[1])}</a>`;
    }
    const citeMatch = /^\[(\d+)\]$/.exec(part);
    if (citeMatch && sourceCount > 0) {
      const idx = Number(citeMatch[1]);
      if (idx >= 1 && idx <= sourceCount) {
        return `<button type="button" class="citation-badge" data-action="jump-source" data-source-index="${idx}" title="查看知识来源 [${idx}]">[${idx}]</button>`;
      }
    }
    return e(part);
  }).join('');
}

function formatRichProse(segment, options = {}) {
  if (!segment) return '';
  const sourceCount = Number(options.sourceCount || 0);
  const hasRichSyntax = /(?:^#{1,4}\s|^[-*]\s+|^\d+\.\s+|^>\s?|\*\*[^*\n]+\*\*|^\|.+\|$|\[[^\]\n]+\]\(https?:\/\/)/m.test(segment) || (sourceCount > 0 && /\[\d+\]/.test(segment));
  if (!hasRichSyntax) {
    const parts = segment.split(/(`[^`\n]+`)/g);
    return parts.map(part => {
      if (part.startsWith('`') && part.endsWith('`') && part.length > 2) {
        return '<code class="inline-code">' + e(part.slice(1, -1)) + '</code>';
      }
      return e(part);
    }).join('');
  }

  const lines = segment.split(/\r?\n/);
  const out = [];
  let i = 0;

  while (i < lines.length) {
    const line = lines[i];
    const trimmed = line.trim();

    // Markdown Table block
    if (trimmed.startsWith('|') && trimmed.endsWith('|') && i + 1 < lines.length && /^\s*\|[\s:|-]+\|\s*$/.test(lines[i + 1])) {
      const parseCells = row => row.trim().replace(/^\||\|$/g, '').split('|').map(c => c.trim());
      const headers = parseCells(trimmed);
      i += 2; // skip header & separator
      const rows = [];
      while (i < lines.length && lines[i].trim().startsWith('|') && lines[i].trim().endsWith('|')) {
        rows.push(parseCells(lines[i]));
        i++;
      }
      out.push(
        `<div class="md-table-wrap"><table class="md-table"><thead><tr>${headers.map(h => `<th>${formatInlineMarkdown(h, options)}</th>`).join('')}</tr></thead><tbody>${rows.map(r => `<tr>${r.map(c => `<td>${formatInlineMarkdown(c, options)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`
      );
      continue;
    }

    // Markdown Heading
    const headingMatch = trimmed.match(/^(#{1,4})\s+(.+)$/);
    if (headingMatch) {
      const level = Math.min(4, Math.max(3, headingMatch[1].length));
      out.push(`<h${level} class="md-heading">${formatInlineMarkdown(headingMatch[2], options)}</h${level}>`);
      i++;
      continue;
    }

    // Blockquote block
    if (/^>\s?/.test(trimmed)) {
      const quoteLines = [];
      while (i < lines.length && /^>\s?/.test(lines[i].trim())) {
        quoteLines.push(formatInlineMarkdown(lines[i].trim().replace(/^>\s?/, ''), options));
        i++;
      }
      out.push(`<blockquote class="md-quote">${quoteLines.join('<br>')}</blockquote>`);
      continue;
    }

    // Ordered list block
    if (/^\d+\.\s+/.test(trimmed)) {
      const items = [];
      while (i < lines.length && /^\d+\.\s+/.test(lines[i].trim())) {
        items.push(`<li>${formatInlineMarkdown(lines[i].trim().replace(/^\d+\.\s+/, ''), options)}</li>`);
        i++;
      }
      out.push(`<ol class="md-list md-olist">${items.join('')}</ol>`);
      continue;
    }

    // Unordered list block
    if (/^[-*]\s+/.test(trimmed)) {
      const items = [];
      while (i < lines.length && /^[-*]\s+/.test(lines[i].trim())) {
        items.push(`<li>${formatInlineMarkdown(lines[i].trim().replace(/^[-*]\s+/, ''), options)}</li>`);
        i++;
      }
      out.push(`<ul class="md-list">${items.join('')}</ul>`);
      continue;
    }

    if (!trimmed) {
      out.push('<div class="md-spacer"></div>');
      i++;
      continue;
    }

    out.push(`<p class="md-paragraph">${formatInlineMarkdown(line, options)}</p>`);
    i++;
  }

  return out.join('');
}

function formatMessageContent(content, userPrompt = '', options = {}) {
  if (!content) return '';
  const text = String(content);
  const sourceCount = Number(options.sourceCount || 0);
  const hasRichSyntax = /(?:```|`|\*\*[^*\n]+\*\*|^#{1,4}\s|^[-*]\s+|^\d+\.\s+|^>\s?|^\|.+\|$|\[[^\]\n]+\]\(https?:\/\/)/m.test(text) || (sourceCount > 0 && /\[\d+\]/.test(text));
  if (!hasRichSyntax) {
    return e(text);
  }
  const blockRegex = /```([^\n\r]*)\r?\n?([\s\S]*?)(?:```|$)/g;
  let lastIndex = 0;
  let match;
  let html = '';
  let prevProse = '';

  const formatText = (segment) => formatRichProse(segment, options);

  while ((match = blockRegex.exec(text)) !== null) {
    if (match.index > lastIndex) {
      const prose = text.slice(lastIndex, match.index).trim();
      if (prose) {
        prevProse = prose;
        html += '<div class="message-prose">' + formatText(prose) + '</div>';
      }
    }
    const info = (match[1] || '').trim();
    const code = match[2];
    const closed = match[0].endsWith('```') && match[0].length >= info.length + 6;
    const widgetHtml = renderRichWidgetBlock({ info, code, closed, submittedKeys: state.submittedWidgetForms });
    if (widgetHtml) {
      html += widgetHtml;
      lastIndex = match.index + match[0].length;
      continue;
    }
    const isExportable = isExportableArtifact(info, code, prevProse, userPrompt);
    const meta = detectArtifactMeta(info, code, prevProse, userPrompt);

    if (isExportable) {
      html += '<section class="artifact-card" data-lang="' + e(meta.lang) + '" data-filename="' + e(meta.filename) + '" data-ext="' + e(meta.ext) + '" data-is-file="true">' +
        '<header class="artifact-header">' +
          '<div class="artifact-meta">' +
            '<span class="artifact-badge">' + icon('file') + ' 文件产物</span>' +
            '<span class="artifact-filename" title="' + e(meta.filename) + '">' + e(meta.filename) + '</span>' +
            '<span class="artifact-lang">' + e(meta.lang.toUpperCase() || 'CODE') + '</span>' +
          '</div>' +
          '<div class="artifact-actions">' +
            '<button type="button" class="artifact-btn" data-artifact-action="open-canvas" title="在右侧分屏画布中预览与编辑">' +
              icon('eye') + '<span>分屏预览</span>' +
            '</button>' +
            '<button type="button" class="artifact-btn artifact-copy-btn" data-artifact-action="copy" title="复制代码到剪贴板">' +
              icon('copy') + '<span>复制</span>' +
            '</button>' +
            '<button type="button" class="artifact-btn artifact-save-btn" data-artifact-action="save" title="另存为本地文件 (' + e(meta.filename) + ')">' +
              icon('download') + '<span>另存为</span>' +
            '</button>' +
            '<div class="artifact-dropdown">' +
              '<button type="button" class="artifact-btn artifact-open-btn" data-artifact-action="toggle-menu" aria-haspopup="true" aria-expanded="false" title="用其他方式打开或预览">' +
                icon('external') + '<span>打开方式</span>' + icon('chevron') +
              '</button>' +
              '<div class="artifact-menu" role="menu">' +
                '<button type="button" class="artifact-menu-item" data-artifact-action="open-tab">' +
                  icon('external') + '<span>新窗口打开 / 运行</span>' +
                '</button>' +
                '<button type="button" class="artifact-menu-item" data-artifact-action="open-preview">' +
                  icon('eye') + '<span>页面内实时预览</span>' +
                '</button>' +
                '<button type="button" class="artifact-menu-item" data-artifact-action="open-share">' +
                  icon('share') + '<span>调用系统应用 / 分享</span>' +
                '</button>' +
              '</div>' +
            '</div>' +
          '</div>' +
        '</header>' +
        '<div class="artifact-body">' +
          '<pre class="artifact-code" tabindex="0"><code>' + e(code) + '</code></pre>' +
        '</div>' +
      '</section>';
    } else {
      // Short snippet without export request: show compact snippet card with copy only
      html += '<section class="artifact-card is-snippet" data-lang="' + e(meta.lang) + '" data-is-snippet="true">' +
        '<header class="artifact-header">' +
          '<div class="artifact-meta">' +
            '<span class="artifact-badge">' + icon('code') + ' 代码片段</span>' +
            '<span class="artifact-lang">' + e(meta.lang.toUpperCase() || 'CODE') + '</span>' +
          '</div>' +
          '<div class="artifact-actions">' +
            '<button type="button" class="artifact-btn" data-artifact-action="open-canvas" title="在右侧分屏画布中预览与编辑">' +
              icon('eye') + '<span>分屏预览</span>' +
            '</button>' +
            '<button type="button" class="artifact-btn artifact-copy-btn" data-artifact-action="copy" title="复制代码到剪贴板">' +
              icon('copy') + '<span>复制</span>' +
            '</button>' +
          '</div>' +
        '</header>' +
        '<div class="artifact-body">' +
          '<pre class="artifact-code" tabindex="0"><code>' + e(code) + '</code></pre>' +
        '</div>' +
      '</section>';
    }

    lastIndex = match.index + match[0].length;
  }

  if (lastIndex < text.length) {
    const trailing = text.slice(lastIndex).trim();
    if (trailing) html += '<div class="message-prose">' + formatText(trailing) + '</div>';
  }

  return html || '<div class="message-prose">' + formatText(text) + '</div>';
}

function formatDurationLabel(ms) {
  const num = Number(ms);
  if (!Number.isFinite(num) || num <= 0) return '';
  const totalSec = Math.max(1, Math.round(num / 1000));
  if (totalSec < 60) return `${totalSec}s`;
  const m = Math.floor(totalSec / 60);
  const s = totalSec % 60;
  return s > 0 ? `${m}m ${s}s` : `${m}m`;
}

function safeJsonParse(raw) {
  if (!raw || typeof raw !== 'string') return null;
  try {
    return JSON.parse(raw);
  } catch {
    return null;
  }
}

function formatCalcResultNumber(val) {
  const n = Number(val);
  if (!Number.isFinite(n)) return String(val ?? '');
  if (Number.isInteger(n)) return n.toLocaleString('zh-CN');
  return Number(n.toFixed(4)).toLocaleString('zh-CN', { maximumFractionDigits: 4 });
}

function extractAgentTrace(source, isLive = false) {
  if (!source) return null;
  if (isLive) {
    const rawSteps = Array.isArray(source.thoughtSteps) ? source.thoughtSteps : [];
    const results = Array.isArray(source.toolResults) ? source.toolResults : [];
    const steps = rawSteps.map(ts => {
      const tr = results.find(r => r.step === ts.step && r.tool === ts.tool);
      const obs = tr ? (typeof tr.result === 'string' ? tr.result : JSON.stringify(tr.result)) : (ts.observation || '');
      return {
        step: ts.step,
        thought: ts.thought || '',
        explanation: ts.explanation || '',
        tool: ts.tool,
        arguments: ts.arguments || '{}',
        observation: obs,
        status: tr ? tr.status : (ts.status || 'executing')
      };
    });
    const durationMs = source.createdAt ? Math.max(1000, Date.now() - Date.parse(source.createdAt)) : 0;
    return {
      durationMs,
      steps,
      criticResult: source.criticResult || null,
      phase: source.phase || ''
    };
  }

  const persisted = source.responseBehavior?.agentTrace;
  if (persisted && Array.isArray(persisted.steps) && persisted.steps.length > 0) {
    return persisted;
  }

  // Fallback parser for historical messages that contain "[步骤 N] 调用工具 ..." in reasoning
  const reasoning = String(source.reasoning || '');
  if (reasoning.includes('[步骤 ')) {
    const lines = reasoning.split(/\r?\n/);
    const steps = [];
    let criticResult = persisted?.criticResult || null;
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i].trim();
      const m = line.match(/^\[步骤\s*(\d+)\]\s*调用工具\s*([a-zA-Z0-9_:-]+)\((.*)\)\s*(?:->\s*(.*))?$/);
      if (m) {
        let obs = m[4] || '';
        if (!obs && i + 1 < lines.length && lines[i + 1].includes('↳ 工具返回:')) {
          obs = lines[i + 1].split('↳ 工具返回:')[1].trim();
        }
        steps.push({
          step: Number(m[1]),
          thought: '',
          explanation: '',
          tool: m[2],
          arguments: m[3] || '{}',
          observation: obs,
          status: 'success'
        });
      }
      if (line.startsWith('[意图审核]')) {
        const scoreMatch = line.match(/\((\d+)\/100\)|第\s*(\d+)\s*分/);
        criticResult = {
          passed: true,
          score: scoreMatch ? Number(scoreMatch[1] || scoreMatch[2]) : 90,
          retries: 1
        };
      }
    }
    if (steps.length > 0) {
      return {
        durationMs: persisted?.durationMs || 0,
        steps,
        criticResult
      };
    }
  }

  return persisted || null;
}

function buildCodexIntro(steps) {
  for (const s of steps) {
    const exp = String(s.explanation || '').trim();
    if (exp && /[\u4e00-\u9fa5]{6,}/.test(exp) && !exp.startsWith('{') && !exp.startsWith('<')) {
      return exp.length > 110 ? exp.slice(0, 110) + '…' : exp;
    }
  }
  const counts = {};
  const order = [];
  for (const s of steps) {
    if (!s.tool) continue;
    if (!counts[s.tool]) order.push(s.tool);
    counts[s.tool] = (counts[s.tool] || 0) + 1;
  }
  const phrases = order.map(tool => {
    const c = counts[tool];
    if (tool === 'get_system_time') return '获取当前系统的真实日期、时间与星期参数';
    if (tool === 'calculator') return c > 1 ? `分 ${c} 步调用数学沙箱精算各阶段指标表达式` : '调用数学沙箱精算目标表达式数值';
    if (tool === 'data_stats') return c > 1 ? `分 ${c} 次执行批量数据的描述性统计汇总` : '对目标数据集执行精准统计汇总';
    if (tool === 'date_calculator') return c > 1 ? `分 ${c} 次执行精确日历天数差与日期推算` : '执行精确日历日期差值与星期推算';
    if (tool === 'knowledge_deep_search') return c > 1 ? `分 ${c} 次在本地知识库中执行深度检索` : '在本地知识库中检索相关文档片段';
    if (tool === 'search_music') return '在本地与在线曲库中检索匹配的音乐曲目';
    return `调用 ${tool} 工具获取实测数据`;
  });
  if (!phrases.length) return '我先分步调用本地工具采集实测数据，再汇总整理最终答复。';
  if (phrases.length === 1) return `我先${phrases[0]}，再结合实测结果整理完整答复。`;
  return `我先${phrases[0]}，再${phrases.slice(1).join('、')}，保留原始精度并汇总最终结论。`;
}

function formatCodexStepCommand(step) {
  const argsObj = safeJsonParse(step.arguments) || {};
  const obsObj = safeJsonParse(step.observation);
  let cmdText = `${step.tool}(${step.arguments || '{}'})`;
  let resultBrief = '';

  if (step.tool === 'get_system_time') {
    cmdText = 'get_system_time --timezone Asia/Shanghai --locale zh-CN';
    if (obsObj) {
      resultBrief = `${obsObj.localeTime || obsObj.iso || ''}${obsObj.weekday ? ` (${obsObj.weekday})` : ''}`.trim();
    }
  } else if (step.tool === 'calculator') {
    const expr = argsObj.expression ?? argsObj.expr ?? step.arguments;
    cmdText = `calculator --expr "${expr}"`;
    if (obsObj && obsObj.result !== undefined) {
      resultBrief = formatCalcResultNumber(obsObj.result);
    }
  } else if (step.tool === 'data_stats') {
    const len = Array.isArray(argsObj.values) ? argsObj.values.length : 0;
    cmdText = `data_stats --count ${len}`;
    if (obsObj && obsObj.sum !== undefined) {
      resultBrief = `合计 ${formatCalcResultNumber(obsObj.sum)} · 均值 ${formatCalcResultNumber(obsObj.mean)}`;
    }
  } else if (step.tool === 'date_calculator') {
    cmdText = argsObj.mode === 'diff'
      ? `date_calculator --diff ${argsObj.startDate || ''}..${argsObj.endDate || ''}`
      : `date_calculator --offset ${argsObj.baseDate || 'today'} ${Number(argsObj.offsetDays) >= 0 ? '+' : ''}${argsObj.offsetDays ?? 0}d`;
    if (obsObj) {
      resultBrief = obsObj.mode === 'diff'
        ? `相差 ${obsObj.diffDays} 天 (${obsObj.weeks} 周 ${obsObj.remainingDays} 天)`
        : `${obsObj.resultDate || ''}${obsObj.weekday ? ` (${obsObj.weekday})` : ''}`.trim();
    }
  } else if (step.tool === 'knowledge_deep_search') {
    const q = argsObj.query ?? '';
    const limit = argsObj.limit ?? 5;
    cmdText = `knowledge_deep_search --query "${q}" --limit ${limit}`;
    if (obsObj) {
      resultBrief = `命中 ${obsObj.count ?? (Array.isArray(obsObj.results) ? obsObj.results.length : 0)} 处知识片段`;
    }
  } else if (step.tool === 'search_music') {
    cmdText = `search_music --query "${argsObj.query ?? ''}"`;
    if (obsObj) {
      resultBrief = obsObj.status === 'found' && obsObj.song ? `找到《${obsObj.song.title}》` : (obsObj.message || obsObj.status || '');
    }
  } else if (step.observation) {
    resultBrief = String(step.observation).slice(0, 64);
  }

  const verb = step.status === 'executing'
    ? '正在运行'
    : step.status === 'rejected'
      ? '已拒绝'
      : step.status === 'circuit_broken'
        ? '已熔断'
        : step.status === 'error'
          ? '运行异常'
          : '已运行';

  return { verb, cmdText, resultBrief };
}

function buildCodexConclusion(steps) {
  const completed = steps.filter(s => s.status === 'success' && s.observation);
  if (!completed.length) return '';
  const summaryParts = [];
  const calcItems = [];

  for (const s of completed) {
    const obsObj = safeJsonParse(s.observation);
    const argsObj = safeJsonParse(s.arguments) || {};
    if (s.tool === 'get_system_time' && obsObj) {
      summaryParts.push(`系统当前时间为 ${obsObj.localeTime || obsObj.iso || '已同步'}${obsObj.weekday ? `（${obsObj.weekday}）` : ''}`);
    } else if (s.tool === 'calculator' && obsObj && obsObj.result !== undefined) {
      const expr = argsObj.expression ?? obsObj.expression ?? '';
      calcItems.push(`${expr ? `${expr} = ` : ''}${formatCalcResultNumber(obsObj.result)}`);
    } else if (s.tool === 'data_stats' && obsObj && obsObj.sum !== undefined) {
      summaryParts.push(`统计 ${obsObj.count} 项数据（合计 ${formatCalcResultNumber(obsObj.sum)}，均值 ${formatCalcResultNumber(obsObj.mean)}，中位数 ${formatCalcResultNumber(obsObj.median)}）`);
    } else if (s.tool === 'date_calculator' && obsObj) {
      summaryParts.push(obsObj.mode === 'diff'
        ? `日历精算 ${obsObj.startDate} 至 ${obsObj.endDate} 相差 ${obsObj.diffDays} 天`
        : `日历推算结果为 ${obsObj.resultDate}（${obsObj.weekday}）`);
    } else if (s.tool === 'knowledge_deep_search' && obsObj) {
      summaryParts.push(`知识库深层检索召回 ${obsObj.count ?? 0} 条关联片段`);
    }
  }

  if (calcItems.length) {
    summaryParts.push(`已完成 ${calcItems.length} 项数学表达式求值（${calcItems.join('；')}）`);
  }
  if (!summaryParts.length) {
    summaryParts.push(`已完成 ${completed.length} 项工具实测调用并获取返回数据`);
  }

  return `确认${summaryParts.join('，')}。所有工具链实测结果均已校验对齐，保留原始数据生成以下分析结果。`;
}

function renderCodexWorkflow(trace, { isLive = false } = {}) {
  if (!trace || !Array.isArray(trace.steps) || !trace.steps.length) return '';
  const steps = trace.steps;
  const hasExecuting = steps.some(s => s.status === 'executing');
  const introText = buildCodexIntro(steps);
  const conclusionText = buildCodexConclusion(steps);

  const rowsHtml = steps.map((step, idx) => {
    const { verb, cmdText, resultBrief } = formatCodexStepCommand(step);
    const stepKey = `${step.step ?? idx}-${step.tool || ''}-${idx}`;
    return `
      <details class="codex-cmd-item${step.status === 'executing' ? ' is-executing' : ''}" data-step-key="${e(stepKey)}">
        <summary class="codex-cmd-row">
          <span class="codex-term-icon" aria-hidden="true">&gt;_</span>
          <span class="codex-cmd-verb">${e(verb)}</span>
          <span class="codex-cmd-text">${e(cmdText)}</span>
          ${resultBrief ? `<span class="codex-cmd-result">→ ${e(resultBrief)}</span>` : ''}
        </summary>
        <div class="codex-cmd-detail">
          <div class="codex-detail-line"><span class="muted">调用指令：</span><code>${e(step.tool)}(${e(step.arguments || '{}')})</code></div>
          ${step.observation ? `<div class="codex-detail-line"><span class="muted">返回结果：</span><code>${e(step.observation)}</code></div>` : ''}
        </div>
      </details>
    `;
  }).join('');

  let statusLineText = `整理了推演结论并运行了 ${steps.length} 项命令`;
  if (isLive && trace.phase === 'reviewing') {
    statusLineText = `运行了 ${steps.length} 项命令 · 正在执行意图与事实核验…`;
  } else if (isLive && trace.phase === 'reflecting') {
    statusLineText = `运行了 ${steps.length} 项命令 · 正在根据审核反馈修正完善…`;
  } else if (trace.criticResult) {
    const score = trace.criticResult.score != null ? ` (${trace.criticResult.score}/100)` : '';
    statusLineText = trace.criticResult.retries > 0
      ? `整理了推演结论并运行了 ${steps.length} 项命令 · 经审核修正后通过${score}`
      : `整理了推演结论并运行了 ${steps.length} 项命令 · 完成意图与事实核验${score}`;
  }

  return `
    <section class="codex-workflow" aria-label="多步工具推演轨迹">
      <p class="codex-intro">${e(introText)}</p>
      <details class="codex-cmd-group" open>
        <summary class="codex-cmd-summary">
          <span class="codex-term-icon" aria-hidden="true">&gt;_</span>
          <span class="codex-cmd-summary-title">${hasExecuting ? '正在运行命令' : '运行了命令'}</span>
          <span class="codex-cmd-chevron" aria-hidden="true">⌄</span>
        </summary>
        <div class="codex-cmd-list">${rowsHtml}</div>
      </details>
      ${conclusionText ? `<p class="codex-conclusion">${e(conclusionText)}</p>` : ''}
      <div class="codex-status-line">
        <span class="codex-status-icon" aria-hidden="true">${icon('edit')}</span>
        <span>${e(statusLineText)}</span>
      </div>
    </section>
  `;
}

function renderWechatVoiceSegment(part, segKey, speakerId, userPrompt, opts = {}) {
  const cleanVoice = sanitizeClientVoiceText(part);
  if (!cleanVoice) {
    return `<div class="companion-bubble">${formatMessageContent(part, userPrompt, opts)}</div>`;
  }
  const sec = estimateVoiceSeconds(part);
  const widthPx = voiceBarWidthPx(sec);
  const isPlaying = ttsState.playingKey === segKey;
  const isLoading = ttsState.loadingKey === segKey;
  const isRevealed = ttsState.revealedKeys.has(segKey);
  return `<div class="wechat-voice-item" data-voice-item="${e(segKey)}">
    <button type="button" class="wechat-voice-bar${isPlaying ? ' is-playing' : ''}${isLoading ? ' is-loading' : ''}" data-action="play-tts" data-tts-key="${e(segKey)}" data-tts-sec="${sec}" data-tts-text="${e(part)}" data-persona-id="${e(speakerId || '')}" style="width:${widthPx}px" aria-pressed="${isPlaying ? 'true' : 'false'}" aria-label="播放语音，约 ${sec} 秒">
      <span class="wechat-voice-wave" aria-hidden="true"><svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle class="wave-dot" cx="6" cy="12" r="1.4" fill="currentColor" stroke="none"/><path class="wave-arc-1" d="M10.5 8.5a5 5 0 0 1 0 7"/><path class="wave-arc-2" d="M14 5.5a9.2 9.2 0 0 1 0 13"/></svg></span>
      <span class="wechat-voice-sec">${isLoading ? '合成中…' : `${sec}″`}</span>
    </button>
    <div class="wechat-voice-meta">
      <button type="button" class="wechat-voice-toggle" data-action="toggle-voice-text" data-tts-key="${e(segKey)}">${isRevealed ? '收起文字' : '转文字'}</button>
    </div>
    ${isRevealed ? `<div class="wechat-voice-transcript">${formatMessageContent(part, userPrompt, opts)}</div>` : ''}
  </div>`;
}

function formatAssistantBody(text, userPrompt, opts = {}) {
  const raw = String(text || '');
  const voiceMode = ttsConfig().voiceMode;
  const parts = raw.includes('|||')
    ? raw.split(/\s*\|\|\|\s*/).map(p => p.trim()).filter(Boolean)
    : [raw];
  if (voiceMode === 'voice_only' && opts.messageId != null && sanitizeClientVoiceText(raw)) {
    const baseKey = `msg:${opts.messageId}`;
    return `<div class="wechat-voice-stack">${parts.map((part, idx) => renderWechatVoiceSegment(part, `${baseKey}:${idx}`, opts.speakerId || '', userPrompt, opts)).join('')}</div>`;
  }
  if (raw.includes('|||')) {
    if (parts.length > 1) {
      return `<div class="companion-bubble-stack">${parts.map(part => `<div class="companion-bubble">${formatMessageContent(part, userPrompt, opts)}</div>`).join('')}</div>`;
    }
    return formatMessageContent(parts[0] || '', userPrompt, opts);
  }
  return formatMessageContent(raw, userPrompt, opts);
}

function companionHelperStepLabel(tool) {
  if (tool === 'ask_agent_helper') return '后台只读小助理核查';
  if (tool === 'get_system_time') return '核对系统时间';
  if (tool === 'calculator') return '精确计算';
  if (tool === 'date_calculator') return '日历推算';
  if (tool === 'search_music') return '查找歌曲';
  return tool || '生活协助';
}
function renderCompanionHelperPill(trace) {
  const steps = Array.isArray(trace?.steps) ? trace.steps : [];
  if (!steps.length) return '';
  const hasSubAgent = steps.some(s => s.tool === 'ask_agent_helper');
  const title = hasSubAgent
    ? `后台小助理已协助核查 (${steps.length} 步) · 点开查看`
    : `顺手协助了 ${steps.length} 项小事 · 点开核对`;
  const rows = steps.map(s => {
    const label = companionHelperStepLabel(s.tool);
    const obs = String(s.observation || '').trim().slice(0, 600);
    return `<div class="companion-helper-row"><strong>${e(label)}</strong>${obs ? `<div class="plain-text">${e(obs)}</div>` : ''}</div>`;
  }).join('');
  return `<details class="companion-helper-pill"><summary>${e(title)}</summary><div class="companion-helper-body">${rows}</div></details>`;
}

function renderMessage(message, persona, prevMessage, { isGroup = false, conversationId = state.conversationId, isCompanion = false } = {}) {
  const isUser = message.role === 'user';
  const isNarrator = isUser && message.origin === 'narrator';
  const msgKey = message.id != null ? `${conversationId || 'new'}:${message.id}` : '';
  const entering = Boolean(msgKey && !seenMessageKeys.has(msgKey) && (!isUser || isNarrator));
  if (msgKey) seenMessageKeys.add(msgKey);
  const isBookmarked = (state.data?.bookmarks || []).some(b => Number(b.messageId) === Number(message.id));
  const selectCheckHtml = state.selectingForImage
    ? `<label class="message-select-check"><input type="checkbox" data-select-message-id="${e(message.id)}"${checked(state.selectedMessageIds.has(Number(message.id)))}><span>选入长图</span></label>`
    : '';
  const bookmarkBtn = `<button type="button" class="btn-msg-action${isBookmarked ? ' is-bookmarked' : ''}" data-action="toggle-bookmark" data-id="${e(message.id)}" title="${isBookmarked ? '取消摘录收藏' : '收藏此消息'}" aria-label="${isBookmarked ? '取消摘录收藏' : '收藏此消息'}">${icon('star')}</button>`;
  if (isNarrator) {
    return `<article class="message narrator${entering ? ' is-entering' : ''}" data-message-id="${e(message.id)}"><div class="narrator-stage-card"><div class="narrator-stage-head">${selectCheckHtml}<span class="narrator-pill">旁白</span><time datetime="${e(message.createdAt)}">${e(date(message.createdAt))}</time><div class="message-actions-bar">${bookmarkBtn}<button type="button" class="btn-msg-action" data-action="branch-message" data-id="${e(message.id)}" title="从这里开启分支" aria-label="从这里开启分支">${icon('branch')}</button><button type="button" class="btn-msg-action" data-action="copy-message" data-id="${e(message.id)}" title="复制旁白" aria-label="复制旁白">${icon('copy')}</button><button type="button" class="btn-msg-action" data-action="quote-message" data-id="${e(message.id)}" title="引用旁白" aria-label="引用旁白">${icon('quote')}</button></div></div><div class="narrator-content plain-text">${formatMessageContent(message.content, '')}</div></div></article>`;
  }
  const speaker = isUser ? null : messagePersona(message, persona);
  const userPrompt = (!isUser && prevMessage && prevMessage.role === 'user') ? prevMessage.content : '';
  const sources = Array.isArray(message.sources) ? message.sources : [];
  const memories = Array.isArray(message.recalledMemories) ? message.recalledMemories : [];
  const rememberAction = (isGroup || localStorage.getItem('qiyi-show-remember') === 'true') ? button('保存记忆', 'remember-reply', { id: message.id, kind: 'small btn-leaf' }) : '';
  const attachments = Array.isArray(message.attachments) ? message.attachments : [];
  const userAttachmentsHtml = isUser && attachments.length ? `<div class="message-attachments-list">${attachments.map(att => `<div class="attachment-chip is-message${isSafeImageAttachment(att) ? ' is-image' : ''}">${isSafeImageAttachment(att) ? `<img class="attachment-thumb" src="${e(att.content)}" alt="${e(att.name)}" loading="lazy">` : ''}<span class="attachment-format">${e((att.format || 'FILE').toUpperCase())}</span><span class="attachment-name" title="${e(att.name)}">${e(att.name)}</span><span class="attachment-size">${att.lineCount ? `${att.lineCount} 行 · ` : ''}${number(att.size)} B</span>${att.content ? `<button type="button" class="attachment-btn" data-action="preview-message-attachment" data-msg-id="${e(message.id)}" data-att-id="${e(att.id || att.name)}" title="查看附件内容">${icon('eye')}</button>` : ''}</div>`).join('')}</div>` : '';
  const rawTrace = !isUser ? extractAgentTrace(message, false) : null;
  const trace = !isCompanion ? rawTrace : null;
  const durationLabel = trace?.durationMs ? formatDurationLabel(trace.durationMs) : '';
  const codexWorkflowHtml = !isUser && !isCompanion && trace?.steps?.length ? renderCodexWorkflow(trace, { isLive: false }) : '';
  const companionHelperHtml = !isUser && isCompanion && rawTrace?.steps?.length ? renderCompanionHelperPill(rawTrace) : '';
  const regenerateBtn = !isUser && !isGroup && userPrompt ? `<button type="button" class="btn-msg-action" data-action="regenerate-message" data-id="${e(message.id)}" title="重新生成回复" aria-label="重新生成回复"${disabled(Boolean(state.sending))}>${icon('refresh')}</button>` : '';
  const directorBadge = !isUser && isGroup && message.directorNote ? `<span class="group-director-note" title="${e(message.directorNote)}">${e(message.directorNote)}</span>` : '';
  const avatarHtml = isUser
    ? `<button type="button" class="avatar-link-trigger" data-action="go-user-settings" title="点击前往设置更换我的头像" aria-label="前往设置更换我的头像">${renderUserAvatar()}</button>`
    : (speaker?.id
        ? `<button type="button" class="avatar-link-trigger" data-action="open-persona-profile" data-id="${e(speaker.id)}" title="点击前往「人设」查看 ${e(speaker.name)}" aria-label="查看「${e(speaker.name)}」人设">${renderPersonaAvatar(speaker)}</button>`
        : renderPersonaAvatar(speaker));
  const speakerId = speaker?.id || persona?.id || '';
  const voiceMode = ttsConfig().voiceMode;
  const msgTtsKey = message.id != null ? `msg:${message.id}` : '';
  const canSpeak = !isUser && Boolean(msgTtsKey) && Boolean(sanitizeClientVoiceText(message.content));
  const ttsPlaying = Boolean(msgTtsKey && ttsState.playingKey === msgTtsKey);
  const ttsLoading = Boolean(msgTtsKey && ttsState.loadingKey === msgTtsKey);
  const ttsActionBtn = (canSpeak && voiceMode !== 'voice_only')
    ? `<button type="button" class="button small btn-leaf tts-play-btn${ttsPlaying ? ' is-playing' : ''}${ttsLoading ? ' is-loading' : ''}" data-action="play-tts" data-tts-key="${e(msgTtsKey)}" data-tts-text="${e(message.content)}" data-persona-id="${e(speakerId)}" aria-pressed="${ttsPlaying ? 'true' : 'false'}" title="使用云端复刻声音朗读此消息">${icon('volume')}<span class="tts-play-label">${ttsLoading ? '合成中…' : ttsPlaying ? '停止播放' : '听语音'}</span></button>`
    : '';
  return `<article class="message ${isUser ? 'user' : 'assistant'}${entering ? ' is-entering' : ''}" data-message-id="${e(message.id)}"${speaker?.id ? ` data-speaker-persona-id="${e(speaker.id)}"` : ''}><div class="message-meta">${selectCheckHtml}${avatarHtml}<span>${e(isUser ? '你' : speaker?.name || '助手')}</span>${!isUser && message.origin && message.origin !== 'user' ? `<span class="pill origin-badge">${message.origin === 'task' ? '任务' : '主动'}</span>` : ''}${directorBadge}<time datetime="${e(message.createdAt)}">${e(date(message.createdAt))}</time><div class="message-actions-bar">${regenerateBtn}${bookmarkBtn}<button type="button" class="btn-msg-action" data-action="branch-message" data-id="${e(message.id)}" title="从这里开启分支" aria-label="从这里开启分支">${icon('branch')}</button><button type="button" class="btn-msg-action" data-action="copy-message" data-id="${e(message.id)}" title="复制消息全文" aria-label="复制消息全文">${icon('copy')}</button><button type="button" class="btn-msg-action" data-action="quote-message" data-id="${e(message.id)}" title="引用此消息" aria-label="引用此消息">${icon('quote')}</button></div></div>${userAttachmentsHtml}${!isUser&&!isCompanion&&message.reasoning?`<details class="message-reasoning" data-detail="reasoning-${e(message.id)}"><summary>思考过程${durationLabel ? `<span class="reasoning-duration"> · 用时 ${e(durationLabel)}</span>` : ''}</summary><div class="reasoning-text plain-text">${e(message.reasoning)}</div></details>`:''}${codexWorkflowHtml}${companionHelperHtml}<div class="message-content plain-text">${isUser ? formatMessageContent(message.content, '', { sourceCount: sources.length }) : formatAssistantBody(message.content, userPrompt, { sourceCount: isCompanion ? 0 : sources.length, messageId: message.id, speakerId })}</div>${!isUser ? (isGroup ? '' : responseUI.renderMessage(message)) + `<div class="message-mail-action">${ttsActionBtn}${isGroup || isCompanion ? '' : '<button type="button" class="button small btn-fan" data-mail-action="from-reply">写成邮件</button>'}${rememberAction}</div>` : ''}${!isCompanion && sources.length ? `<details class="evidence-group" data-detail="sources-${e(message.id)}"><summary>知识来源 · ${sources.length} 处引用</summary><div class="evidence-items">${sourceItems(sources)}</div></details>` : ''}${!isCompanion && memories.length ? `<details class="evidence-group" data-detail="memories-${e(message.id)}"><summary>记忆依据 · ${memories.length} 条命中</summary><div class="evidence-items">${recalledItems(memories)}</div></details>` : ''}</article>`;
}
function renderApprovalCards(approvals = []) {
  const pending = (Array.isArray(approvals) ? approvals : []).filter(t => t && t.status === 'pending');
  if (!pending.length) return '';
  return pending.map(ticket => `
    <div class="card card-pad approval-ticket-card" data-ticket-id="${e(ticket.id)}" style="margin:10px 0;border:1px solid var(--frame-accent, #c48a47);">
      <div class="card-header" style="margin-bottom:6px">
        <strong>${icon('shield')} 指令安全审批请求 · <code>${e(ticket.toolCall?.name || '未知工具')}</code></strong>
        <span class="pill warning">${e(ticket.riskLevel === 'critical' ? '高危拦截' : '敏感确认')}</span>
      </div>
      <p class="small muted" style="margin:4px 0">${e(ticket.reason || '该指令需要你的明确授权后方可执行。')}</p>
      <pre class="plain-text" style="font-size:12px;margin:6px 0;padding:6px 8px;background:var(--paper-soft, rgba(0,0,0,0.04));border-radius:6px;overflow-x:auto"><code>${e(ticket.toolCall?.arguments || '{}')}</code></pre>
      <div class="card-actions" style="margin-top:8px;display:flex;gap:8px">
        <button type="button" class="button small primary" data-action="decide-approval" data-id="${e(ticket.id)}" data-decision="approve">允许执行</button>
        <button type="button" class="button small" data-action="decide-approval" data-id="${e(ticket.id)}" data-decision="reject">拒绝执行</button>
      </div>
    </div>
  `).join('');
}
function livePhase(reply){
  if (reply.isGroup && reply.waitingDirector && !reply.content && !reply.failed) {
    return reply.stopping ? '正在停止…' : '场记正在协调下一位发言角色…';
  }
  if (reply.isCompanion) {
    if (reply.failed) return '发送中断';
    if (reply.stopping) return '正在停止…';
    if (reply.phase === 'searching_music') return '正在帮你找歌…';
    if (reply.phase === 'searching_sources' || (Array.isArray(reply.thoughtSteps) && reply.thoughtSteps.length)) {
      return '正在帮你查一下…';
    }
    return '对方正在输入…';
  }
  return reply.failed ? '生成中断'
    : reply.stopping ? '正在停止…'
    : reply.phase === 'awaiting_approval' ? '等待你确认敏感指令…'
    : reply.phase === 'reviewing' ? '正在核验意图与事实…'
    : reply.phase === 'reflecting' ? '正在根据核验反思完善…'
    : reply.phase === 'thinking' ? (reply.phaseDetail ? `正在深度推演 (${reply.phaseDetail})…` : '正在多轮深度思考…')
    : reply.content ? '正在输出…'
    : ({understanding:'正在理解…',searching_music:'正在查找歌曲…',searching_sources:'正在查找资料…',finalizing:'正在整理回复…'}[reply.phase] || '正在思考…');
}
function livePlaceholder(reply){
  if (reply.failed) return '回复未完成，请重新发送。';
  if (reply.isGroup && reply.waitingDirector && !reply.content) return '正在判断谁最适合接话…';
  if (reply.isCompanion) return '对方正在输入…';
  return reply.reasoning ? '正在组织回复…' : '正在思考…';
}
function renderLiveReply(reply,persona){
  const activeSpeaker = reply.isGroup ? reply.activeSpeaker : null;
  const displayName = activeSpeaker?.name || (reply.isGroup ? '场记调度' : (persona?.name || '助手'));
  const speakerTarget = activeSpeaker ? (personaById(activeSpeaker.personaId) || activeSpeaker) : persona;
  const liveAvatarHtml = (reply.isGroup && !activeSpeaker)
    ? '<span class="avatar" aria-hidden="true">剧</span>'
    : renderPersonaAvatar(speakerTarget);
  const directorBadge = activeSpeaker?.directorReason ? `<span class="group-director-note" title="${e(activeSpeaker.directorReason)}">${e(activeSpeaker.directorReason)}</span>` : '';
  const hideReasoning = Boolean(reply.isCompanion);
  const approvalsHtml = renderApprovalCards(reply.approvals);
  const trace = hideReasoning ? null : extractAgentTrace(reply, true);
  const hasSteps = Boolean(trace?.steps?.length);
  const workflowHtml = hasSteps ? renderCodexWorkflow(trace, { isLive: true }) : '';
  const durationLabel = trace?.durationMs ? formatDurationLabel(trace.durationMs) : '';
  const userPreviewHtml = (!reply.continueScene && !reply.userMessageSaved && reply.inputContent)
    ? renderMessage({role:'user',origin:reply.origin||'user',content:reply.inputContent,attachments:reply.attachments,createdAt:reply.createdAt},persona,null,{isCompanion:hideReasoning})
    : '';
  return `${userPreviewHtml}<article id="live-reply" class="message assistant live-reply ${reply.failed?'is-interrupted':'is-streaming'}" aria-live="off"><div class="message-meta">${liveAvatarHtml}<span>${e(displayName)}</span>${directorBadge}<span class="generation-state" role="status" aria-live="polite"><span class="thinking-dot" aria-hidden="true"></span><span class="generation-label">${livePhase(reply)}</span></span></div><details class="message-reasoning" data-live-reasoning${!hideReasoning&&reply.reasoningOpen&&!hasSteps?' open':''}${!hideReasoning&&reply.reasoning?'':' hidden'}><summary>思考过程${durationLabel ? `<span class="reasoning-duration"> · 用时 ${e(durationLabel)}</span>` : ''}</summary><div class="reasoning-text plain-text">${e(reply.reasoning)}</div></details><div class="live-workflow" data-live-workflow${workflowHtml?'':' hidden'}>${workflowHtml}</div><div class="live-approvals" data-live-approvals${approvalsHtml?'':' hidden'}>${approvalsHtml}</div><div class="message-content plain-text live-body${reply.content?'':' is-waiting'}">${formatAssistantBody(reply.content||livePlaceholder(reply), reply.inputContent)}</div>${reply.failed?'<p class="small muted stream-interrupted-note">这是未完成的临时内容，请重新读取会话确认是否已保存。</p>':''}</article>`;
}
let livePatchFrame = 0;
let pendingLiveReply = null;
function cancelPendingLivePatch() {
  if (livePatchFrame) {
    cancelAnimationFrame(livePatchFrame);
    livePatchFrame = 0;
  }
  pendingLiveReply = null;
}
let supportsDisplayTransition;
function canTransitionDisplay() {
  if (supportsDisplayTransition !== undefined) return supportsDisplayTransition;
  if (!window.CSS?.supports?.('transition-behavior', 'allow-discrete') || !document.body) {
    return false;
  }
  const probe = document.createElement('div');
  probe.style.cssText = 'transition: display 1s allow-discrete !important; display: block;';
  document.body.appendChild(probe);
  getComputedStyle(probe).display;
  probe.style.display = 'none';
  supportsDisplayTransition = getComputedStyle(probe).display === 'block';
  probe.remove();
  return supportsDisplayTransition;
}
function showAnimatedControl(el) {
  if (!el) return;
  el.removeAttribute('data-closing');
  el.hidden = false;
}
async function hideAnimatedControl(el, shouldRemainHidden) {
  if (!el || el.hidden) return;
  if (canTransitionDisplay()) {
    el.hidden = true;
    return;
  }
  el.setAttribute('data-closing', '');
  const animations = el.getAnimations?.() || [];
  if (animations.length > 0) {
    await Promise.race([
      Promise.allSettled(animations.map(a => a.finished)),
      new Promise(r => setTimeout(r, 400))
    ]);
  }
  if (el.hasAttribute('data-closing') && shouldRemainHidden()) {
    el.removeAttribute('data-closing');
    el.hidden = true;
  }
}
function syncComposerPanelAttributes() {
  const panel = $('#chat-panel');
  const pinTag = $('#chat-composer-pin-tag');
  const showBtn = $('#chat-composer-show');
  const hideBtn = $('#chat-composer-hide');
  if (panel) {
    panel.classList.toggle('is-composer-hidden', state.composerHidden);
    panel.classList.toggle('is-composer-pinned', !state.composerHidden && state.composerPinned);
    panel.dataset.composerState = state.composerHidden ? 'hidden' : (state.composerPinned ? 'pinned' : 'default');
  }
  if (pinTag) pinTag.hidden = state.composerHidden || !state.composerPinned;
  if (showBtn) showBtn.setAttribute('aria-expanded', state.composerHidden ? 'false' : 'true');
  if (hideBtn) hideBtn.setAttribute('aria-expanded', state.composerHidden ? 'false' : 'true');
}
function hideComposer() {
  const alreadyHidden = state.composerHidden;
  state.composerHidden = true;
  state.composerPinned = false;
  const input = $('#chat-input');
  if (input && document.activeElement === input) input.blur();
  const wrap = $('#composer-wrap');
  const showBtn = $('#chat-composer-show');
  syncComposerPanelAttributes();
  if (showBtn) showAnimatedControl(showBtn);
  if (!wrap || alreadyHidden) return;
  wrap.classList.add('is-collapsed');
  const transitions = (wrap.getAnimations?.() || []).filter(a => a instanceof CSSTransition);
  if (transitions.length > 0) {
    Promise.allSettled(transitions.map(t => t.finished)).then(() => {
      if (state.composerHidden && wrap.isConnected && wrap.classList.contains('is-collapsed')) {
        wrap.hidden = true;
      }
    });
  } else {
    wrap.hidden = true;
  }
}
function showComposer({ pin = true, focus = false } = {}) {
  state.composerHidden = false;
  state.composerPinned = Boolean(pin);
  const wrap = $('#composer-wrap');
  const showBtn = $('#chat-composer-show');
  syncComposerPanelAttributes();
  if (showBtn) void hideAnimatedControl(showBtn, () => !state.composerHidden);
  if (wrap) {
    if (wrap.hidden) {
      wrap.hidden = false;
      wrap.classList.add('is-collapsed');
      void wrap.offsetHeight;
    }
    wrap.classList.remove('is-collapsed');
  }
  const list = $('#chat-messages');
  if (list) {
    list._upScrollAccum = 0;
    list._lastScrollTop = list.scrollTop;
  }
  if (focus) {
    requestAnimationFrame(() => $('#chat-input')?.focus());
  }
}
function resetComposerState() {
  state.composerHidden = false;
  state.composerPinned = false;
}
function updateChatScrollButton(list = $('#chat-messages')) {
  const btn = $('#chat-scroll-bottom');
  if (!btn || !list) return;
  const dist = list.scrollHeight - list.scrollTop - list.clientHeight;
  btn.hidden = dist < 140;
}
function bindChatScrollIndicator(list) {
  if (!list) return;
  list._lastScrollTop = list.scrollTop;
  list._upScrollAccum = 0;
  if (list.dataset.scrollBound === 'true') {
    updateChatScrollButton(list);
    return;
  }
  list.dataset.scrollBound = 'true';
  list.addEventListener('scroll', () => {
    updateChatScrollButton(list);
    const currentTop = list.scrollTop;
    const prevTop = typeof list._lastScrollTop === 'number' ? list._lastScrollTop : currentTop;
    const deltaUp = prevTop - currentTop;
    list._lastScrollTop = currentTop;

    if (deltaUp <= 0) {
      list._upScrollAccum = 0;
      return;
    }
    if (state.composerHidden || state.composerPinned) {
      list._upScrollAccum = 0;
      return;
    }
    const maxScroll = list.scrollHeight - list.clientHeight;
    const distFromBottom = maxScroll - currentTop;
    if (maxScroll <= 80 || distFromBottom < 20) return;

    const input = $('#chat-input');
    const activelyDrafting = Boolean(input && document.activeElement === input && input.value.trim().length > 0);
    if (activelyDrafting) return;

    list._upScrollAccum = (list._upScrollAccum || 0) + deltaUp;
    if (list._upScrollAccum >= 24) {
      list._upScrollAccum = 0;
      hideComposer();
    }
  }, { passive: true });
  updateChatScrollButton(list);
}
function patchLiveReply(reply){
  const article=$('#live-reply'),list=$('#chat-messages');if(!article||!list)return;
  const nearBottom=list.scrollHeight-list.scrollTop-list.clientHeight<80;
  const label=$('.generation-label',article),phase=livePhase(reply);if(label.textContent!==phase)label.textContent=phase;
  const hideReasoning = Boolean(reply.isCompanion);
  const trace = hideReasoning ? null : extractAgentTrace(reply, true);
  const hasSteps = Boolean(trace?.steps?.length);
  const reasoning=$('[data-live-reasoning]',article);reasoning.hidden=hideReasoning || !reply.reasoning;
  if (hasSteps && reasoning.hasAttribute('open')) reasoning.removeAttribute('open');
  const thinkingText=$('.reasoning-text',reasoning),thinkingAtBottom=thinkingText.scrollHeight-thinkingText.scrollTop-thinkingText.clientHeight<40;
  thinkingText.textContent=reply.reasoning;if(thinkingAtBottom)thinkingText.scrollTop=thinkingText.scrollHeight;
  const workflowBox=$('[data-live-workflow]',article);
  if(workflowBox){
    const html=hasSteps?renderCodexWorkflow(trace,{isLive:true}):'';
    workflowBox.hidden=!html;
    if(workflowBox.dataset.lastHtml!==html){
      const openKeys = new Set($$('details.codex-cmd-item[open]', workflowBox).map(d => d.dataset.stepKey).filter(Boolean));
      const group = $('details.codex-cmd-group', workflowBox);
      const groupOpen = group ? group.open : true;
      workflowBox.innerHTML = html;
      workflowBox.dataset.lastHtml = html;
      const nextGroup = $('details.codex-cmd-group', workflowBox);
      if (nextGroup) nextGroup.open = groupOpen;
      if (openKeys.size) {
        $$('details.codex-cmd-item[data-step-key]', workflowBox).forEach(d => {
          if (openKeys.has(d.dataset.stepKey)) d.open = true;
        });
      }
    }
  }
  const approvalsBox=$('[data-live-approvals]',article);
  if(approvalsBox){const html=renderApprovalCards(reply.approvals);approvalsBox.hidden=!html;if(approvalsBox.innerHTML!==html)approvalsBox.innerHTML=html;}
  const body=$('.live-body',article);body.classList.toggle('is-waiting',!reply.content);
  const nextBodyHtml = formatAssistantBody(reply.content||livePlaceholder(reply), reply.inputContent);
  if (body.dataset.lastHtml !== nextBodyHtml) {
    body.innerHTML = nextBodyHtml;
    body.dataset.lastHtml = nextBodyHtml;
  }
  if(nearBottom) { list.scrollTop=list.scrollHeight; list._lastScrollTop=list.scrollTop; list._upScrollAccum=0; }
  updateChatScrollButton(list);
}
function scheduleLiveReplyPatch(reply, { immediate = false } = {}) {
  pendingLiveReply = reply;
  if (immediate) {
    if (livePatchFrame) { cancelAnimationFrame(livePatchFrame); livePatchFrame = 0; }
    const target = pendingLiveReply;
    pendingLiveReply = null;
    patchLiveReply(target);
    return;
  }
  if (livePatchFrame) return;
  livePatchFrame = requestAnimationFrame(() => {
    livePatchFrame = 0;
    if (!pendingLiveReply) return;
    const target = pendingLiveReply;
    pendingLiveReply = null;
    patchLiveReply(target);
  });
}
function renderSetupPrompt(key) {
  if (!state.setupPrompts.has(key)) return '';
  const configured = Boolean(state.data.settings.model);
  const busy = Boolean(state.sending || state.testBusy || state.settingsSaving);
  return `<article class="setup-message" aria-label="快捷配置消息"><div class="message-meta"><span class="avatar" aria-hidden="true">${icon('settings')}</span><span>本地配置助手</span><span class="pill">无需模型</span></div><div class="message-content setup-message-body"><h2>${configured ? '模型信息已保存，可以继续了' : '先连上模型，再开始聊天'}</h2><p>${configured ? '保存不代表连接成功。你可以先测试已保存的连接，再发送输入框里保留的那句话。' : '你的第一句话已保留在输入框中。先完成下面三步，就能开始对话。'}</p>${!configured ? '<ol><li>准备模型服务的基础地址（Base URL）、模型 ID 和 API Key；无需认证的本机服务可不填 Key。</li><li>点击“快捷配置模型”填写并保存；基础地址不要带 /chat/completions。</li><li>保存后可手动测试连接，再继续发送刚才的话。</li></ol>' : ''}<div class="setup-message-actions">${configured ? `${button(state.testBusy ? '正在测试…' : '测试已保存的连接', 'test-settings', { busy, iconName: 'play' })}${button('继续发送', 'resume-setup-chat', { busy, kind: 'primary', iconName: 'send' })}` : button('快捷配置模型', 'quick-model-setup', { busy, kind: 'primary', iconName: 'settings' })}<button type="button" class="button" data-guide-action="open" data-guide-id="model">查看配置方法</button>${configured ? button('调整模型配置', 'quick-model-setup', { busy }) : ''}</div>${configured && state.testResult ? `<p class="${state.testResult.ok ? 'inline-success' : 'inline-error'}" role="status">${e(state.testResult.message || '连接测试完成。')}</p>` : ''}<details class="setup-optional"><summary>音乐、邮件和表情包怎么配？</summary><p>这些功能可以稍后分别配置，不影响先开始聊天。</p><div class="setup-message-actions"><button type="button" class="button small" data-guide-action="open" data-guide-id="music">音乐配置方法</button><button type="button" class="button small" data-guide-action="open" data-guide-id="email">邮件配置方法</button><button type="button" class="button small" data-guide-action="open" data-guide-id="stickers">表情包配置方法</button></div></details></div></article>`;
}
function renderResumableBanner(run) {
  if (!run) return '';
  const busy = state.busy.has(`resume:${run.id}`) || run.status === 'running';
  const kindLabel = run.kind === 'group' ? '群聊接力' : run.kind === 'task' ? '定时任务' : '对话';
  return `<div class="resumable-run-banner" data-resumable-run-id="${e(run.id)}" role="status">
    <div class="resumable-run-info">
      <strong>${icon('clock')} ${e(kindLabel)}因模型限流已暂停${run.step ? ` · 已保留至第 ${e(run.step)} 步` : ''}</strong>
      <span class="micro muted">${busy ? '正在恢复执行…' : `预计 ${e(date(run.resumeAt))} 自动继续`}${run.modelOverride ? ` · 指定模型：${e(run.modelOverride)}` : ''}${run.retryCount ? ` · 第 ${e(run.retryCount)} 次退避` : ''}</span>
    </div>
    <div class="resumable-run-actions">
      ${button(busy ? '恢复中…' : '立即继续', 'resume-run-now', { id: run.id, kind: 'small primary', iconName: 'play', busy })}
      ${button('调整时间/换模型', 'edit-resumable-run', { id: run.id, kind: 'small btn-scroll', busy })}
      ${button('取消', 'cancel-resumable-run', { id: run.id, kind: 'small', busy })}
    </div>
  </div>`;
}
function renderBranchSwitcher(activeConv) {
  if (!activeConv || !state.data?.conversations?.length) return '';
  const allConvs = state.data.conversations;
  const convMap = new Map(allConvs.map(c => [c.id, c]));
  let root = activeConv;
  const seen = new Set([root.id]);
  while (root.parentConversationId && convMap.has(root.parentConversationId) && !seen.has(root.parentConversationId)) {
    root = convMap.get(root.parentConversationId);
    seen.add(root.id);
  }
  const family = [];
  const queue = [root];
  const visited = new Set([root.id]);
  while (queue.length) {
    const item = queue.shift();
    family.push(item);
    for (const child of allConvs) {
      if (child.parentConversationId === item.id && !visited.has(child.id)) {
        visited.add(child.id);
        queue.push(child);
      }
    }
  }
  if (family.length <= 1) return '';
  return `<div class="branch-switcher-bar" role="navigation" aria-label="对话分支切换">
    <span class="branch-switcher-label">${icon('branch')} 分支线 (${family.length})</span>
    ${family.map(item => `<button type="button" class="branch-chip${item.id === activeConv.id ? ' is-active' : ''}" data-action="switch-branch-conversation" data-id="${e(item.id)}" title="${e(item.title)}">${item.id === root.id ? '主线 · ' : ''}${e(item.title || '未命名')}</button>`).join('')}
  </div>`;
}
function renderChat() {
  const persona = currentPersona();
  const activeConv = currentConversation();
  const isGroup = isGroupConversation(activeConv);
  const members = isGroup ? groupMembers(activeConv) : [];
  const groupConvs = state.data.conversations.filter(c => c.kind === 'group').sort((a, b) => String(b.updatedAt).localeCompare(String(a.updatedAt)));
  const messages = state.messages.get(state.conversationId) || [];
  const loading = state.loadingConversations.has(state.conversationId);
  const key = currentDraftKey();
  const setupPrompt = renderSetupPrompt(key);
  const sendingHere = state.sending && (state.sending.conversationId ? state.sending.conversationId === state.conversationId : state.sending.personaId === state.personaId && !state.conversationId);
  const activeMemories = state.data.memories.filter(m => m.personaId === state.personaId && m.status === 'active').length;
  const pinnedMemories = state.data.memories.filter(m => m.personaId === state.personaId && m.status === 'active' && m.pinned).length;
  const title = activeConv?.title;
  const loadError = state.loadErrors.get(state.conversationId);
  const silenceReason = state.silenceNotices.get(key) || '';
  const description = isGroup
    ? (activeConv.scenePrompt || `在场角色：${members.map(m => m.name).join('、')}`)
    : (persona?.description || '创建和编辑角色，让对话更符合你的习惯。');
  const linked = responseUI.settings();
  const companion = isCompanionChat(activeConv, persona);
  const effectiveMode = isGroup ? 'group' : (companion ? 'chat' : 'agent');
  const triggerTitle = isGroup ? (title || '未命名群聊') : (persona?.name || '选择角色');
  const triggerSub = isGroup
    ? `群聊 · ${members.length} 位角色：${members.map(m => m.name).join('、')}`
    : `${title || (companion ? '新的陪伴聊天' : '新的 Agent 任务')} · ${companion ? '陪伴模式' : 'Agent 模式'}`;
  const greetingParts = String(persona?.greeting || '今天想聊点什么？随时跟我说说。')
    .split(/\s*\|\|\|\s*/).map(s => s.trim()).filter(Boolean);

  return `${heading(
    isGroup ? '多人情景剧' : (companion ? '今天，聊点什么？' : '交给 Agent 帮你办妥'),
    isGroup ? '多人情景互动，场记自动判断谁来回应、何时留白。' : (companion ? '微信式自然情感陪伴，支持表情包、语音与一起听歌。' : '多步工具调用、联网检索、书阁深搜、代码演算与敏感审批。'),
    isGroup ? '情景群聊' : (companion ? '陪伴模式' : 'Agent 工作台'),
    button(state.selectingForImage ? '退出多选' : '生成长图', 'toggle-select-export', { kind: 'btn-scroll', iconName: 'share', busy: !messages.length }) +
    button('导出对话', 'export-conversation', { kind: 'btn-scroll', iconName: 'download', busy: !messages.length }) +
    button('历史对话', 'conversation-history', { kind: 'btn-scroll', iconName: 'book' }) +
    button('新建群聊', 'create-group-chat', { kind: 'btn-scroll', iconName: 'users' }) +
    button(state.newConversationBusy ? '正在新建…' : '新建对话', 'new-conversation', { kind: 'primary', iconName: 'plus', busy: !persona || state.newConversationBusy }))}
    <div class="marble-balustrade-bar" aria-hidden="true"><svg viewBox="0 0 1200 22" preserveAspectRatio="none"><use href="#sym-marble-balustrade" x="0" y="-10" width="600" height="32"/><use href="#sym-marble-balustrade" x="600" y="-10" width="600" height="32"/></svg></div>
    <div class="chat-grid${state.activeCanvas ? ' has-canvas-open' : ''}"><section class="card card-begonia chat-panel${isGroup ? ' is-group-chat' : companion ? ' is-companion-mode' : ' is-agent-mode'}${state.composerHidden ? ' is-composer-hidden' : ''}${!state.composerHidden && state.composerPinned ? ' is-composer-pinned' : ''}" id="chat-panel" data-chat-mode="${effectiveMode}" data-composer-state="${state.composerHidden ? 'hidden' : state.composerPinned ? 'pinned' : 'default'}" aria-label="${isGroup ? '多角色群聊' : companion ? '情感陪伴聊天' : 'Agent 任务工作台'}"><div id="chat-drop-overlay" class="chat-drop-overlay" aria-hidden="true"><div class="drop-overlay-card">${icon('upload')}<h3>拖入文件即可添加</h3><p>松开鼠标将文件附加到当前对话</p></div></div><span class="scroll-dowel scroll-dowel-left" aria-hidden="true"></span><span class="scroll-dowel scroll-dowel-right" aria-hidden="true"></span>${petsUI.renderCompanion(true)}
      <div class="chat-toolbar"><div class="persona-control">
        <div class="persona-picker-dropdown" id="persona-picker-dropdown">
          <button type="button" class="persona-picker-trigger" id="persona-picker-trigger" aria-haspopup="listbox" aria-expanded="false" title="切换对话角色或群聊"${disabled(!persona)}>
            ${isGroup ? '<span class="avatar avatar-octagon is-group-avatar" aria-hidden="true">群</span>' : renderPersonaAvatar(persona, 'avatar-octagon')}
            <div class="persona-picker-info">
              <div class="persona-picker-title-row">
                <span class="persona-picker-name">${e(triggerTitle)}</span>
                <svg class="persona-picker-arrow" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 6l4 4 4-4"/></svg>
              </div>
              <div class="persona-subtitle truncate" title="${e(triggerSub)}">${e(triggerSub)}</div>
            </div>
          </button>
          <div class="persona-picker-menu" id="persona-picker-menu" role="listbox" aria-label="角色与群聊列表">
            <div class="persona-picker-menu-header">
              <span class="persona-picker-menu-title">切换单聊角色</span>
              <span class="seal-stamp-red mini">共 ${state.data.personas.length} 位</span>
            </div>
            <div class="persona-picker-list">
              ${state.data.personas.map(p => `
                <div class="persona-picker-item ${!isGroup && p.id === state.personaId ? 'is-active' : ''}" role="option" aria-selected="${!isGroup && p.id === state.personaId}" data-persona-id="${e(p.id)}" tabindex="0">
                  ${renderPersonaAvatar(p, 'avatar-octagon mini')}
                  <div class="persona-item-info">
                    <div class="persona-item-name-row">
                      <span class="persona-item-name">${e(p.name)}</span>
                      ${!isGroup && p.id === state.personaId ? '<span class="seal-stamp-red mini">当前</span>' : ''}
                    </div>
                    <div class="persona-item-desc truncate" title="${e(p.tone || p.description || '')}">${e(p.tone || p.description || '无设定说明')}</div>
                  </div>
                </div>
              `).join('')}
              ${groupConvs.length ? `
                <div class="persona-picker-group-divider"><span>群聊与情景剧</span><span class="seal-stamp-red mini">${groupConvs.length} 场</span></div>
                ${groupConvs.map(g => {
                  const gMembers = (g.memberIds || []).map(pid => personaById(pid)?.name).filter(Boolean).join('、');
                  return `
                    <div class="persona-picker-item persona-picker-group-item ${g.id === state.conversationId ? 'is-active' : ''}" role="option" aria-selected="${g.id === state.conversationId}" data-group-conversation-id="${e(g.id)}" tabindex="0">
                      <span class="avatar avatar-octagon mini is-group-avatar" aria-hidden="true">群</span>
                      <div class="persona-item-info">
                        <div class="persona-item-name-row">
                          <span class="persona-item-name">${e(g.title || '未命名群聊')}</span>
                          ${g.id === state.conversationId ? '<span class="seal-stamp-red mini">当前</span>' : ''}
                        </div>
                        <div class="persona-item-desc truncate" title="${e(gMembers)}">${e(gMembers || '群聊')}</div>
                      </div>
                    </div>
                  `;
                }).join('')}
              ` : ''}
            </div>
            <div class="persona-picker-footer">
              <button type="button" class="persona-picker-action" data-action="create-group-chat">
                ${icon('users')}
                <span>新建群聊 / 情景剧</span>
              </button>
              <a class="persona-picker-action" href="#personas">
                <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M8 3v10M3 8h10"/></svg>
                <span>管理角色</span>
              </a>
            </div>
          </div>
        </div>
        <div class="persona-select-wrap">
          <label class="sr-only" for="chat-persona">选择聊天角色</label>
          <select id="chat-persona" class="persona-native-select"${disabled(!persona)}>${personaOptions(state.personaId)}${!persona ? '<option value="">请先创建角色</option>' : ''}</select>
        </div>
      </div>
      ${isGroup ? `
        <div class="chat-toolbar-meta group-toolbar-meta">
          <div class="group-stage-roster" aria-label="在场角色，点击插入 @点名">
            ${members.map(m => `<button type="button" class="group-member-chip" data-action="mention-member" data-id="${e(m.id)}" title="点击向输入框插入 @${e(m.name)}；点名必回">${renderPersonaAvatar(m, 'mini')}<span>${e(m.name)}</span></button>`).join('')}
          </div>
          <button type="button" class="button small btn-scroll" id="edit-group-chat-btn" data-action="edit-group-chat" title="修改群聊名称、成员与情景设定">群聊设置</button>
          <span class="seal-stamp-red">群聊</span>
        </div>
      ` : `
        <div class="chat-toolbar-meta">
          <div class="chat-mode-switch" role="group" aria-label="对话模式">
            <button type="button" class="chat-mode-btn${effectiveMode === 'chat' ? ' is-active' : ''}" data-action="switch-chat-mode" data-mode="chat" aria-pressed="${effectiveMode === 'chat' ? 'true' : 'false'}" title="情感陪伴聊天（微信气泡节奏、隐藏思考过程、关闭任务工具）">陪伴</button>
            <button type="button" class="chat-mode-btn${effectiveMode === 'agent' ? ' is-active' : ''}" data-action="switch-chat-mode" data-mode="agent" aria-pressed="${effectiveMode === 'agent' ? 'true' : 'false'}" title="Agent 助理模式（多步工具调用、联网检索、代码演算与任务规划）">Agent</button>
          </div>
          <button type="button" class="button small btn-scroll chat-voice-mode-btn${ttsConfig().voiceMode === 'voice_only' ? ' active' : ''}" id="toggle-voice-mode" data-action="toggle-voice-mode" aria-pressed="${ttsConfig().voiceMode === 'voice_only' ? 'true' : 'false'}" title="在「普通模式（文字+点播语音）」与「纯语音模式（微信绿色语音条）」间切换">${icon('volume')}<span>${ttsConfig().voiceMode === 'voice_only' ? '纯语音' : '普通模式'}</span></button>
          <button type="button" class="button small btn-scroll chat-status-toggle-btn${state.chatStatusOpen ? ' active' : ''}" id="toggle-chat-status" data-action="toggle-chat-status" aria-expanded="${state.chatStatusOpen ? 'true' : 'false'}" aria-controls="chat-status-drawer" title="点击展开/折叠当前状态与回复联动">当前状态</button>
        </div>
      `}</div>
      ${renderBranchSwitcher(activeConv)}
      ${state.selectingForImage ? `
        <div class="export-select-bar" role="region" aria-label="多选导出长图工具栏">
          <span>已选 <strong>${state.selectedMessageIds.size}</strong> 条消息用于长图分享</span>
          <div class="export-select-actions">
            ${button('全选当前', 'select-all-messages', { kind: 'small' })}
            ${button('预览并导出长图', 'open-long-image-preview', { kind: 'small primary', iconName: 'share', busy: state.selectedMessageIds.size === 0 })}
            ${button('取消', 'toggle-select-export', { kind: 'small' })}
          </div>
        </div>
      ` : ''}
      ${isGroup ? '' : `
        <div class="chat-status-drawer${state.chatStatusOpen ? ' is-open' : ''}" id="chat-status-drawer"${state.chatStatusOpen ? '' : ' hidden'}>
          ${chatStateUI.renderBar()}
          <div class="garden-session"><span>回复联动：${linked.petLinked ? '宠物' : '宠物已关闭'} · ${linked.musicLinked ? '音乐' : '音乐已关闭'} · ${linked.stickerLinked ? '表情' : '表情已关闭'}</span>${companion ? `<button type="button" class="button small btn-leaf${state.data?.settings?.companionHelperEnabled !== false ? ' active' : ''}" data-action="toggle-companion-helper" aria-pressed="${state.data?.settings?.companionHelperEnabled !== false ? 'true' : 'false'}" title="开启后陪伴模式可顺手处理听歌/时间/算账，并在需要时调用后台只读 Agent 子代理">陪伴小助手：${state.data?.settings?.companionHelperEnabled !== false ? '开' : '关'}</button>` : ''}${button('回复设置', 'response-settings', { kind: 'small btn-leaf' })}</div>
          ${responseUI.renderSession()}
        </div>
      `}
      <div id="chat-messages" class="chat-messages" tabindex="0" data-conversation="${e(key)}" role="log" aria-live="polite" aria-relevant="additions text" aria-label="聊天消息" aria-busy="${Boolean(loading || sendingHere)}">
        ${loadError ? `${errorHTML(loadError)}${button('重新读取会话', 'reload-conversation', { iconName: 'refresh', busy: loading })}` : ''}
        ${state.conversationId && state.messagePageMeta.get(state.conversationId)?.hasMore ? `<div class="chat-load-more" style="text-align:center;margin:8px 0;">${button(state.messagePageMeta.get(state.conversationId)?.loadingMore ? '正在加载更早消息…' : '加载更早消息', 'load-older-messages', { iconName: 'refresh', busy: Boolean(state.messagePageMeta.get(state.conversationId)?.loadingMore) })}</div>` : ''}
        ${messages.length ? messages.map((m, idx, all) => renderMessage(m, persona, all[idx - 1], { isGroup, isCompanion: companion })).join('') : setupPrompt || sendingHere || state.streamFailures.has(key) ? '' : loading ? '<div class="loading-state" role="status"><span class="spinner"></span>正在读取对话…</div>' : isGroup ? `<div class="chat-welcome"><div class="orbit-mark" aria-hidden="true">${icon('users')}</div><h2>${e(title || '多人情景剧已就绪')}</h2><div class="welcome-rule"></div><span class="greeting-label">在场角色：${e(members.map(m => m.name).join(' · '))}</span><p class="plain-text">${e(activeConv.scenePrompt || '可以直接打字开启对话，切换到「旁白」推进场景变化，或直接点击「继续聊」看角色先聊起来。')}</p><div class="group-welcome-actions">${button('让角色先开场', 'continue-group-scene', { kind: 'primary', iconName: 'play', busy: Boolean(state.sending) })}</div></div>` : !persona ? `<div class="chat-welcome"><div class="orbit-mark" aria-hidden="true">${icon('leaf')}</div><h2>先创建一个角色</h2><div class="welcome-rule"></div><p>创建角色后即可开始对话。</p>${button('创建角色', 'create-persona', { kind: 'primary', iconName: 'plus' })}</div>` : companion ? `<div class="chat-welcome chat-welcome-companion">${renderPersonaAvatar(persona, 'avatar-octagon')}<h2>${e(persona.name)}</h2><div class="companion-bubble-stack chat-welcome-bubbles">${greetingParts.map(part => `<div class="companion-bubble">${e(part)}</div>`).join('')}</div></div>` : `<div class="chat-welcome"><div class="orbit-mark" aria-hidden="true">${icon('leaf')}</div><h2>${e(persona.name)} · Agent 助理</h2><div class="welcome-rule"></div><span class="greeting-label">多步工具调用 · 书阁检索 · 精确计算与审批</span><p class="plain-text">${e(persona.greeting || '可以让我检索本地知识库、做数据计算、整理长文或分析你附带的文件。')}</p><span class="micro muted">发送消息后才会调用模型与工具</span></div>`}
        ${setupPrompt}
        ${sendingHere&&!state.sending.completed ? renderLiveReply(state.sending,persona) : !sendingHere&&state.streamFailures.has(key) ? renderLiveReply(state.streamFailures.get(key),persona) : ''}
        ${isGroup && silenceReason && !sendingHere ? `<div class="group-silence-banner" id="group-silence-banner" role="status"><span>本轮众人静听未插话：${e(silenceReason)}</span><div class="group-silence-actions">${members.slice(0, 4).map(m => `<button type="button" class="button small" data-action="continue-group-speaker" data-id="${e(m.id)}">点名 ${e(m.name)} 回应</button>`).join('')}</div></div>` : ''}
      </div>
      <div class="chat-floating-dock" id="chat-floating-dock">
        <button type="button" id="chat-scroll-bottom" class="chat-scroll-bottom" data-action="scroll-chat-bottom" hidden aria-label="回到最新回复">↓ 回到最新回复</button>
        <button type="button" id="chat-composer-show" class="chat-composer-show" data-action="show-composer"${state.composerHidden ? '' : ' hidden'} aria-controls="composer-wrap" aria-expanded="${state.composerHidden ? 'false' : 'true'}" aria-label="展开输入框" title="展开并固定输入框"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 19V5"/><path d="m5 12 7-7 7 7"/></svg></button>
      </div>
      ${state.conversationId ? renderResumableBanner((state.data?.resumableRuns || []).find(r => r.conversationId === state.conversationId)) : ''}
      <div id="composer-wrap" class="composer-wrap${state.composerHidden ? ' is-collapsed' : ''}"${state.composerHidden ? ' hidden' : ''}>${renderBtwCardMarkup()}<div id="slash-overlay-host">${renderSlashOverlayMarkup(state.drafts.get(key) || '')}</div>${errorHTML(state.chatErrors.get(key))}<div class="composer-paperweight"><div class="composer-pw-left"><span>${isGroup && state.narratorMode ? '发送旁白' : companion ? '私聊消息' : 'Agent 指令'}</span><button type="button" id="composer-slash-btn" class="composer-narrator-btn" data-action="trigger-slash-picker" title="快捷指令（也可直接输入 / 唤起）"><span>/ 指令</span></button><label class="composer-attach-label" title="添加文件或图片附件">${icon('plus')}<span>添加文件</span><input id="chat-file-input" type="file" multiple accept=".txt,.md,.json,.csv,.py,.js,.ts,.html,.css,.sql,.yaml,.yml,.xml,.c,.cpp,.h,.java,.rs,.go,.sh,.bat,.ps1,.log,.docx,.pdf,image/*" style="display:none"></label>${companion ? '' : `<button type="button" class="composer-narrator-btn" data-action="open-chat-url-clip" title="抓取公开网页正文作为本条附件">${icon('external')}<span>添加网址</span></button>`}${isGroup ? `<button type="button" id="composer-narrator-toggle" class="composer-narrator-btn${state.narratorMode ? ' is-active' : ''}" data-action="toggle-narrator" aria-pressed="${state.narratorMode ? 'true' : 'false'}" title="切换为发送场景变化或舞台旁白">旁白模式</button>` : ''}</div><div class="composer-pw-right"><span class="keyboard-hint">Enter 发送 · Shift + Enter 换行</span><span class="touch-hint">换行继续写，轻触发送</span><span id="chat-composer-pin-tag" class="composer-pin-tag"${!state.composerHidden && state.composerPinned ? '' : ' hidden'} title="已固定，滚动消息时不会自动隐藏">已固定</span><button type="button" id="chat-composer-hide" class="composer-hide-btn" data-action="hide-composer" aria-controls="composer-wrap" aria-expanded="${state.composerHidden ? 'false' : 'true'}" aria-label="隐藏输入框" title="隐藏输入框"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m6 9 6 6 6-6"/></svg><span>隐藏</span></button></div></div><form id="chat-form" class="composer${isGroup && state.narratorMode ? ' is-narrator' : ''}"><div id="composer-attachments" class="composer-attachments">${renderAttachmentChips(currentAttachments())}</div><label class="sr-only" for="chat-input">${isGroup ? '向群聊发送消息或旁白' : '发送给当前角色的消息'}</label><textarea id="chat-input" name="content" rows="2" maxlength="8000" placeholder="${isGroup ? (state.narratorMode ? '写一段舞台旁白或场景变化（例如：檐外骤雨响起，茶香微散…）' : '在群聊发言，可用 @角色名 指定某个伙伴回应…') : companion ? `和${e(persona?.name || '伙伴')}说点什么…` : `向 ${e(persona?.name || 'Agent')} 下达任务，支持工具调用、检索与文件分析…`}"${disabled(!persona || loading)}>${e(state.drafts.get(key) || '')}</textarea><div class="composer-bottom"><span class="composer-hint">${isGroup ? '群聊内容不会自动写入长期记忆，可手动保存单条' : companion ? '陪伴聊天保存在本地 · 无任务工具干扰' : 'Agent 模式 · 自动按需调用本地工具与知识库'}</span><div class="composer-actions-row">${isGroup && !sendingHere ? `<button type="button" id="group-continue-btn" class="button small btn-scroll" data-action="continue-group-scene"${disabled(loading || Boolean(loadError) || Boolean(state.sending))} title="自己不发言，让角色们顺着当前剧情继续聊一轮">${icon('play')}<span>继续聊</span></button>` : ''}${sendingHere ? `<button class="button small" type="button" data-action="stop-chat"${disabled(state.sending.stopping)}>${state.sending.stopping ? '正在停止…' : '停止生成'}</button>` : `<button class="button primary small" type="submit"${disabled(!persona || loading || Boolean(loadError) || Boolean(state.sending))}>${icon('send')}${state.sending ? '等待回复' : (isGroup && state.narratorMode ? '发旁白' : '发送')}</button>`}</div></div></form></div>
    </section><aside class="chat-aside"${state.activeCanvas ? ' hidden' : ''} aria-label="当前角色与会话信息">
      ${isGroup ? `
        <section class="card card-begonia persona-summary is-group-summary">${gardenLattice}<div class="eyebrow">当前群聊 · ${members.length} 人</div><div class="persona-head-row"><span class="avatar is-group-avatar" aria-hidden="true">群</span><div><h2>${e(title || '情景群聊')}</h2><span class="seal-stamp-red persona-tone">最多 ${e(activeConv.maxAutoTurns || 3)} 人接话</span></div></div><p class="plain-text" title="${e(description)}">${e(description.length > 90 ? description.slice(0,90) + '…' : description)}</p><div class="group-aside-members">${members.map(m => `<span class="pill">${e(m.name)}</span>`).join('')}</div><div style="margin-top:8px">${button('群聊设置', 'edit-group-chat', { kind: 'small btn-scroll' })}</div></section>
      ` : `
        <section class="card card-begonia persona-summary">${gardenLattice}<div class="eyebrow">当前角色</div><div class="persona-head-row">${persona ? `<button type="button" class="avatar-edit-trigger" data-action="edit-persona" data-id="${e(persona.id)}" title="点击设置头像与人设" aria-label="设置${e(persona.name)}的头像与人设">${renderPersonaAvatar(persona)}</button>` : renderPersonaAvatar(null)}<div><h2>${e(persona?.name || '未选择角色')}</h2>${persona?.tone ? `<span class="seal-stamp-red persona-tone" title="${e(persona.tone)}">${e(persona.tone)}</span>` : ''}${persona?.model ? `<span class="pill" title="该角色使用专属模型">模型：${e(persona.model)}</span>` : ''}</div></div><p class="plain-text" title="${e(description)}">${e(description.length > 90 ? description.slice(0,90) + '…' : description)}</p>${persona ? `<div>${button('查看人设', 'edit-persona', { id: persona.id, kind: 'small btn-scroll' })}</div>` : button('创建角色','create-persona',{kind:'small'})}</section>
      `}
      <section class="card card-begonia aside-card garden-memory"><h3><span>记忆</span><span class="seal-stamp-red">当前角色</span></h3>${gardenPond}<div class="memory-stats"><a class="stat-line" href="#memories"><span>活跃记忆</span><strong data-memory-count="active">${number(activeMemories)}</strong></a><a class="stat-line" href="#memories"><span>固定记忆</span><strong data-memory-count="pinned">${number(pinnedMemories)}</strong></a><a class="stat-line" href="#knowledge"><span>知识库文档</span><strong data-memory-count="documents">${number(state.data.documents.length)}</strong></a></div><div class="garden-memory-links"><a href="#memories">管理记忆</a><span>·</span><a href="#knowledge">查看知识库</a></div>${gardenCenser}<div class="switch-demo-row"><span>场景动画</span><button type="button" class="bamboo-switch" data-garden-action="scenes" role="switch" aria-checked="true"><span class="bamboo-track"><span class="bamboo-knob"></span></span><span data-garden-scenes-label>开启</span></button></div></section>
      <section id="garden-music-slot" class="garden-music-slot" aria-label="音乐"><div class="card music-empty"><div class="music-empty-heading">${icon('play')}<div><strong>背景音乐</strong><small>${state.data.media?.settings?.musicBaseUrl ? '选一首喜欢的歌，陪你聊天' : '配置音乐服务后，可搜索和播放'}</small></div></div><button type="button" class="button small bamboo-primary" data-media-action="open-music">选择音乐</button></div></section>
    </aside>${state.activeCanvas ? renderSplitCanvasPane({ canvas: state.activeCanvas, formatMarkdownHtml: str => formatMessageContent(str, '') }) : ''}</div>`;
}

let historyPage = 0;
function showConversationHistory(reset = false) {
  if (dialogSaving) return;
  if (reset) {
    historyPage = 0;
    state.historyFilter = isGroupConversation() ? 'group' : 'current';
  }
  const allConvs = state.data.conversations;
  const groupCount = allConvs.filter(c => c.kind === 'group').length;
  const filter = state.historyFilter === 'group' ? 'group' : 'current';
  const activeMode = isVaultPersona(state.personaId) ? 'chat' : state.chatMode;
  const modeLabel = activeMode === 'agent' ? 'Agent 任务' : '陪伴聊天';
  const history = (filter === 'group'
    ? allConvs.filter(c => c.kind === 'group')
    : allConvs.filter(c => c.kind !== 'group' && c.personaId === state.personaId && conversationModeOf(c) === activeMode)
  ).sort((a, b) => String(b.updatedAt).localeCompare(String(a.updatedAt)));
  const pages = Math.max(1, Math.ceil(history.length / 8));
  historyPage = Math.min(Math.max(0, historyPage), pages - 1);
  dialogState = { type: 'history' };
  dialog.innerHTML = `<div class="dialog-header"><h2 id="dialog-title">历史对话</h2><button type="button" class="icon-button" data-action="close-dialog" aria-label="关闭对话框">${icon('close')}</button></div><div class="dialog-body"><div class="history-filter-tabs" role="tablist" aria-label="对话范围"><button type="button" role="tab" aria-selected="${filter === 'current'}" class="button small${filter === 'current' ? ' primary' : ''}" data-action="history-filter" data-id="current">${e(currentPersona()?.name || '当前角色')} · ${e(modeLabel)}</button><button type="button" role="tab" aria-selected="${filter === 'group'}" class="button small${filter === 'group' ? ' primary' : ''}" data-action="history-filter" data-id="group">全部群聊 (${groupCount})</button></div><p class="small muted">${filter === 'group' ? `共 ${history.length} 场群聊` : `${e(currentPersona()?.name)} · ${e(modeLabel)} · ${history.length} 个对话`}</p><div class="history-list">${history.length ? history.slice(historyPage * 8, (historyPage + 1) * 8).map(c => {
    const memberLabel = c.kind === 'group' ? (c.memberIds || []).map(pid => personaById(pid)?.name).filter(Boolean).join('、') : '';
    return `<button type="button" class="history-item${c.id === state.conversationId ? ' active' : ''}" data-action="open-conversation" data-id="${e(c.id)}">${icon(c.kind === 'group' ? 'users' : 'chat')}<span><strong>${e(c.title || '未命名对话')}${c.kind === 'group' ? ' <span class="pill">群聊</span>' : ''}</strong><small>${e(date(c.updatedAt || c.createdAt))}${memberLabel ? ` · ${e(memberLabel)}` : ''}</small></span></button>`;
  }).join('') : `<p class="small muted">${filter === 'group' ? '还没有群聊记录，点击「新建群聊」即可创建。' : `当前模式下还没有${e(modeLabel)}记录，发送第一条消息即可开始。`}</p>`}</div><div class="history-pagination">${button('上一页','history-previous',{kind:'small',busy:historyPage===0})}<span>${historyPage+1} / ${pages}</span>${button('下一页','history-next',{kind:'small',busy:historyPage===pages-1})}</div></div>`;
  if (!dialog.open) dialog.showModal();
}
async function jumpToConversationMessage(conversationId, messageId) {
  if (!conversationId) return;
  const selector = messageId ? `[data-message-id="${CSS.escape(String(messageId))}"]` : '';
  if (selector) pendingHighlight = { selector, until: Date.now() + 2000 };
  if (state.page !== 'chat') {
    location.hash = 'chat';
    navigate('chat');
  }
  await openConversation(conversationId);
  if (selector) focusHighlightCard(selector);
}
async function loadConversation(id) {
  if (!id || state.loadingConversations.has(id)) return;
  state.loadingConversations.add(id);
  state.loadErrors.delete(id);
  renderPage();
  try {
    const result = await api(`/conversations/${endpointId(id)}?limit=50`);
    markMessagesSeen(id, result.messages || []);
    state.messages.set(id, result.messages || []);
    state.messagePageMeta.set(id, {
      hasMore: Boolean(result.hasMore),
      oldestMessageId: result.oldestMessageId ?? result.messages?.[0]?.id ?? null,
      loadingMore: false,
    });
    if ((result.messages || []).some(m => m.origin && m.origin !== 'user' && !m.readAt)) void api('/inbox/read', 'POST', { conversationId: id }).catch(() => {});
    if (state.conversationId === id && currentConversation()?.kind !== 'group') void chatStateUI.refresh();
  } catch (error) { state.loadErrors.set(id, error.message); }
  finally { state.loadingConversations.delete(id); if (state.page === 'chat') renderPage(); }
}
async function loadOlderMessages(id) {
  const meta = state.messagePageMeta.get(id);
  if (!id || !meta?.hasMore || meta.loadingMore || !meta.oldestMessageId) return;
  state.messagePageMeta.set(id, { ...meta, loadingMore: true });
  renderPage();
  const listEl = $('#chat-messages');
  const prevHeight = listEl ? listEl.scrollHeight : 0;
  try {
    const result = await api(`/conversations/${endpointId(id)}?limit=50&beforeId=${encodeURIComponent(meta.oldestMessageId)}`);
    const older = result.messages || [];
    const current = state.messages.get(id) || [];
    const seen = new Set(current.map(m => m.id));
    const merged = [...older.filter(m => !seen.has(m.id)), ...current];
    state.messages.set(id, merged);
    state.messagePageMeta.set(id, {
      hasMore: Boolean(result.hasMore),
      oldestMessageId: result.oldestMessageId ?? merged[0]?.id ?? null,
      loadingMore: false,
    });
    if (state.page === 'chat' && state.conversationId === id) {
      renderPage({ toBottom: false });
      const nextListEl = $('#chat-messages');
      if (nextListEl) nextListEl.scrollTop += Math.max(0, nextListEl.scrollHeight - prevHeight);
    }
  } catch (error) {
    state.messagePageMeta.set(id, { ...meta, loadingMore: false });
    toast(error.message || '加载更早消息失败。', 'error');
    if (state.page === 'chat') renderPage();
  }
}
async function openConversation(id) {
  const conversation = state.data.conversations.find(c => c.id === id);
  if (!conversation) return;
  resetComposerState();
  state.narratorMode = false;
  state.selectingForImage = false;
  state.selectedMessageIds.clear();
  if (conversation.kind !== 'group') {
    state.personaId = conversation.personaId;
    const convMode = conversationModeOf(conversation);
    state.chatMode = convMode;
    state.personaConversations.set(personaModeKey(conversation.personaId, convMode), id);
  } else if (!state.personaId) {
    state.personaId = conversation.personaId;
  }
  state.conversationId = id;
  if (!isVaultConversation(conversation)) {
    try {
      localStorage.setItem('qiyi-active-persona', state.personaId);
      localStorage.setItem('qiyi-active-conversation', id);
      if (conversation.kind !== 'group') {
        const convMode = conversationModeOf(conversation);
        localStorage.setItem('qiyi-chat-mode', convMode);
        localStorage.setItem('qiyi-persona-conversation:' + personaModeKey(conversation.personaId, convMode), id);
      }
    } catch {}
  }
  renderPage();
  if (!state.sending || state.sending.conversationId !== id) await loadConversation(id);
}
function switchChatMode(nextMode) {
  const targetMode = nextMode === 'agent' ? 'agent' : 'chat';
  if (!state.data) return;
  let targetPersonaId = state.personaId;
  if (targetMode === 'agent' && isVaultPersona(targetPersonaId)) {
    const publicPersona = state.data.personas.find(p => !p.isVault && p.name === '望舒')
      || state.data.personas.find(p => !p.isVault);
    if (!publicPersona) {
      toast('请先创建一个普通角色再使用 Agent 模式。', 'info');
      return;
    }
    targetPersonaId = publicPersona.id;
    toast('已切至 Agent 模式（密室伴侣仅在陪伴模式中聊天）', 'info');
  }
  resetComposerState();
  state.narratorMode = false;
  state.selectingForImage = false;
  state.selectedMessageIds.clear();
  state.chatMode = targetMode;
  state.personaId = targetPersonaId;
  try { localStorage.setItem('qiyi-chat-mode', targetMode); } catch {}
  const modeKey = personaModeKey(targetPersonaId, targetMode);
  let remembered = null;
  try { remembered = localStorage.getItem('qiyi-persona-conversation:' + modeKey); } catch {}
  if (!remembered) remembered = state.personaConversations.get(modeKey);
  const matches = c => c.kind !== 'group' && c.personaId === targetPersonaId && conversationModeOf(c) === targetMode;
  let convId = state.data.conversations.some(c => c.id === remembered && matches(c)) ? remembered : null;
  if (!convId) {
    const history = state.data.conversations.filter(matches);
    convId = history.length > 0 ? history[0].id : null;
  }
  state.conversationId = convId;
  if (convId) {
    state.personaConversations.set(modeKey, convId);
    if (!isVaultPersona(targetPersonaId)) {
      try {
        localStorage.setItem('qiyi-active-persona', targetPersonaId);
        localStorage.setItem('qiyi-active-conversation', convId);
        localStorage.setItem('qiyi-persona-conversation:' + modeKey, convId);
      } catch {}
    }
  } else if (!isVaultPersona(targetPersonaId)) {
    try {
      localStorage.setItem('qiyi-active-persona', targetPersonaId);
      localStorage.removeItem('qiyi-active-conversation');
    } catch {}
  }
  renderPage();
  if (state.conversationId && !state.messages.has(state.conversationId)) void loadConversation(state.conversationId);
}
function selectPersona(id) {
  resetComposerState();
  state.narratorMode = false;
  state.selectingForImage = false;
  state.selectedMessageIds.clear();
  state.personaId = id;
  if (isVaultPersona(id)) state.chatMode = 'chat';
  const activeMode = isVaultPersona(id) ? 'chat' : state.chatMode;
  const modeKey = personaModeKey(id, activeMode);
  let remembered = null;
  try {
    remembered = localStorage.getItem('qiyi-persona-conversation:' + modeKey);
  } catch {}
  if (!remembered) remembered = state.personaConversations.get(modeKey);
  const matches = c => c.kind !== 'group' && c.personaId === id && conversationModeOf(c) === activeMode;
  let convId = state.data.conversations.some(c => c.id === remembered && matches(c)) ? remembered : null;
  if (!convId) {
    const history = state.data.conversations.filter(matches);
    convId = history.length > 0 ? history[0].id : null;
  }
  state.conversationId = convId;
  if (convId) {
    state.personaConversations.set(modeKey, convId);
    if (!isVaultPersona(id)) {
      try {
        localStorage.setItem('qiyi-active-persona', id);
        localStorage.setItem('qiyi-active-conversation', convId);
        localStorage.setItem('qiyi-persona-conversation:' + modeKey, convId);
      } catch {}
    }
  } else if (!isVaultPersona(id)) {
    try {
      localStorage.setItem('qiyi-active-persona', id);
      localStorage.removeItem('qiyi-active-conversation');
    } catch {}
  }
  renderPage();
  if (state.conversationId && !state.messages.has(state.conversationId)) void loadConversation(state.conversationId);
}
async function newConversation() {
  if (state.newConversationBusy || !state.personaId) return;
  resetComposerState();
  state.selectingForImage = false;
  state.selectedMessageIds.clear();
  const personaId = state.personaId;
  const mode = isVaultPersona(personaId) ? 'chat' : state.chatMode;
  const modeKey = personaModeKey(personaId, mode);
  state.newConversationBusy = true;
  renderPage();
  try {
    const { conversation } = await api('/conversations', 'POST', { personaId, mode });
    state.data.conversations.unshift(conversation);
    state.messages.set(conversation.id, []);
    state.personaConversations.set(modeKey, conversation.id);
    if (state.personaId === personaId) {
      state.conversationId = conversation.id;
      if (!isVaultPersona(personaId)) {
        try {
          localStorage.setItem('qiyi-active-persona', personaId);
          localStorage.setItem('qiyi-active-conversation', conversation.id);
          localStorage.setItem('qiyi-persona-conversation:' + modeKey, conversation.id);
        } catch {}
      }
    }
    await refreshData({ silent: true });
    if (state.page === 'chat') $('#chat-input')?.focus();
  } catch (error) { toast(error.message, 'error'); }
  finally { state.newConversationBusy = false; renderPage(); }
}
async function executeChatTurn({ continueScene = false, targetPersonaId = null, overrideContent = null } = {}) {
  if (state.sending || !state.personaId || state.loadingConversations.has(state.conversationId) || state.loadErrors.has(state.conversationId)) return;
  const activeConv = currentConversation();
  const isGroup = isGroupConversation(activeConv);
  let key = currentDraftKey();
  const rawDraft = continueScene ? '' : (state.drafts.get(key) || '');
  const draftVersion = state.draftVersions.get(key) || 0;
  const initialAttachments = continueScene || overrideContent !== null ? [] : currentAttachments(key);
  const content = continueScene ? '' : (overrideContent !== null ? String(overrideContent).trim() : (rawDraft.trim() || (initialAttachments.length ? `请查看并分析附件：${initialAttachments.map(a => a.name).join('、')}` : '')));
  if (!continueScene && !content) { $('#chat-input')?.focus(); return; }
  if (continueScene && !isGroup) return;

  // Instant / ephemeral client-side slash commands (/btw, /remember, /fork)
  if (!continueScene && content.startsWith('/')) {
    const sm = content.match(/^(\/\S+)(?:\s+([\s\S]*))?$/u);
    const tok = sm ? sm[1].toLowerCase() : '';
    const arg = sm ? String(sm[2] || '').trim() : '';
    if (tok === '/btw' || tok === '/顺便') {
      if (!arg) { toast('用法：/btw <旁白问题>（阅后即焚，不写入聊天记录）', 'info'); return; }
      state.drafts.delete(key);
      const btwSeq = (state.btwSeq = (state.btwSeq || 0) + 1);
      const btwConvId = state.conversationId;
      const btwPersonaId = state.personaId;
      state.btwCard = { question: arg, answer: '', loading: true, error: '' };
      renderPage();
      try {
        const res = await api('/chat/btw', 'POST', { conversationId: btwConvId, personaId: btwPersonaId, question: arg });
        if (state.btwSeq !== btwSeq) return;
        state.btwCard = { question: arg, answer: res.answer || '（暂无回复）', loading: false, error: '' };
      } catch (err) {
        if (state.btwSeq !== btwSeq) return;
        state.btwCard = { question: arg, answer: '', loading: false, error: err.message || '旁白提问失败。' };
      }
      renderPage();
      return;
    }
    if (tok === '/remember' || tok === '/记住') {
      if (isVaultPersona(state.personaId)) { toast('密室模式为独立加密隐私空间，不支持写入主库长期记忆。', 'error'); return; }
      if (!arg) { toast('用法：/remember <内容>（或 /记住 共享：<通用档案>）', 'info'); return; }
      const sharedMatch = arg.match(/^(?:共享|全局|shared|global)\s*[:：]\s*([\s\S]+)$/iu);
      const agentMatch = arg.match(/^(?:agent|工作|工作台)\s*[:：]\s*([\s\S]+)$/iu);
      const activeMode = activeConv ? conversationModeOf(activeConv) : state.chatMode;
      const scope = sharedMatch ? 'shared' : agentMatch ? 'agent' : (activeMode === 'agent' ? 'agent' : 'persona');
      const memContent = (sharedMatch ? sharedMatch[1] : agentMatch ? agentMatch[1] : arg).trim();
      const scopeLabel = scope === 'shared' ? '全局共享记忆' : scope === 'agent' ? 'Agent 工作记忆' : '角色专属记忆';
      try {
        await api('/memories', 'POST', { personaId: state.personaId, content: memContent, category: 'fact', scope, importance: 0.85, pinned: false });
        state.drafts.delete(key);
        toast(`已写入${scopeLabel}：${memContent.slice(0, 32)}`, 'success');
        await refreshData({ silent: true });
        renderPage();
      } catch (err) { toast(err.message || '写入记忆失败。', 'error'); }
      return;
    }
    if (tok === '/fork' || tok === '/分支') {
      if (!state.conversationId) { toast('当前还没有可分叉的对话。', 'info'); return; }
      try {
        const { conversation } = await api(`/conversations/${endpointId(state.conversationId)}/branch`, 'POST', {});
        state.drafts.delete(key);
        if (conversation?.id) {
          state.conversationId = conversation.id;
          await refreshData({ silent: true });
          await loadConversation(conversation.id);
          toast('已从当前对话分叉出新会话，原线保持不变。', 'success');
        }
      } catch (err) { toast(err.message || '分叉会话失败。', 'error'); }
      return;
    }
  }
  if (!state.data.settings.model && !(isGroup ? groupMembers(activeConv).length && groupMembers(activeConv).every(m => m.model) : currentPersona()?.model)) {
    state.setupPrompts.add(key);
    state.chatErrors.delete(key);
    renderPage({ toBottom: true });
    return;
  }
  const personaId = state.personaId;
  let conversationId = state.conversationId;
  const turnMode = isVaultPersona(personaId) ? 'chat' : (activeConv ? conversationModeOf(activeConv) : state.chatMode);
  const origin = isGroup && state.narratorMode ? 'narrator' : 'user';
  state.silenceNotices.delete(key);
  state.sending = {
    isGroup,
    isCompanion: !isGroup && turnMode === 'chat',
    continueScene,
    personaId,
    conversationId,
    inputContent: content,
    origin,
    attachments: [...initialAttachments],
    activeSpeaker: null,
    waitingDirector: isGroup,
    userMessageSaved: false,
    content: '',
    reasoning: '',
    reasoningOpen: !(!isGroup && turnMode === 'chat'),
    phase: 'thinking',
    controller: new AbortController(),
    createdAt: new Date().toISOString()
  };
  const outgoing = state.sending;
  state.streamFailures.delete(key);
  state.chatErrors.delete(key);
  renderPage({ toBottom: true });
  try {
    if (!conversationId) {
      const { conversation } = await api('/conversations', 'POST', { personaId, mode: turnMode });
      conversationId = conversation.id;
      const modeKey = personaModeKey(personaId, turnMode);
      state.data.conversations.unshift(conversation);
      state.messages.set(conversationId, []);
      state.drafts.set(conversationId, state.drafts.get(key) || rawDraft);
      state.draftVersions.set(conversationId, state.draftVersions.get(key) || 0); state.draftVersions.delete(key);
      if (state.attachments.has(key)) {
        state.attachments.set(conversationId, state.attachments.get(key));
        state.attachments.delete(key);
      }
      if (state.setupPrompts.delete(key)) state.setupPrompts.add(conversationId);
      state.drafts.delete(key);
      state.personaConversations.set(modeKey, conversationId);
      if (state.personaId === personaId && state.conversationId === null) {
        state.conversationId = conversationId;
        if (!isVaultPersona(personaId)) {
          try {
            localStorage.setItem('qiyi-active-persona', personaId);
            localStorage.setItem('qiyi-active-conversation', conversationId);
            localStorage.setItem('qiyi-persona-conversation:' + modeKey, conversationId);
          } catch {}
        }
      }
      key = conversationId;
      state.sending.conversationId = conversationId;
      renderPage({ toBottom: true });
    }
    outgoing.controller.signal.throwIfAborted();
    if (!continueScene && !isVaultPersona(personaId)) localStorage.setItem('active_flight:' + conversationId, content);
    const draftAttachments = continueScene ? [] : currentAttachments(key);
    const payload = isGroup
      ? (continueScene
          ? { continueScene: true, ...(targetPersonaId ? { targetPersonaId } : {}) }
          : {
              content,
              origin,
              attachments: draftAttachments.map(a => ({ id: a.id, name: a.name, format: a.format, type: a.type, size: a.size, lineCount: a.lineCount, charCount: a.charCount, content: a.content }))
            })
      : {
          content,
          attachments: draftAttachments.map(a => ({ id: a.id, name: a.name, format: a.format, type: a.type, size: a.size, lineCount: a.lineCount, charCount: a.charCount, content: a.content }))
        };

    const draftAttById = new Map(draftAttachments.map(a => [a.id, a]));
    const hydrateSentImages = msg => hydrateDeferredImages(msg, draftAttById);
    const result = await requestChat(`/conversations/${endpointId(conversationId)}/messages`, payload, event => {
      if (outgoing.controller.signal.aborted) return;
      const messages = state.messages.get(conversationId) || [];
      if (event.type === SSE_EVENTS.USER_MESSAGE && event.userMessage) {
        outgoing.userMessageSaved = true;
        const userMsg = hydrateSentImages(event.userMessage);
        if (!messages.some(m => m.id === userMsg.id)) messages.push(userMsg);
        state.messages.set(conversationId, messages);
        if (state.page === 'chat' && state.conversationId === conversationId) renderPage({ toBottom: true });
        return;
      }
      if (event.type === SSE_EVENTS.SPEAKER_START) {
        outgoing.waitingDirector = false;
        outgoing.activeSpeaker = { personaId: event.personaId, name: event.personaName, avatar: event.personaAvatar || '', directorReason: event.directorReason || '' };
        outgoing.content = '';
        outgoing.reasoning = '';
        outgoing.thoughtSteps = [];
        outgoing.toolResults = [];
        outgoing.phase = 'thinking';
        if (state.page === 'chat' && state.conversationId === conversationId) renderPage({ toBottom: true });
        return;
      }
      if (event.type === SSE_EVENTS.SPEAKER_DONE && event.message) {
        if (!messages.some(m => m.id === event.message.id)) messages.push(event.message);
        state.messages.set(conversationId, messages);
        outgoing.activeSpeaker = null;
        outgoing.waitingDirector = true;
        outgoing.content = '';
        outgoing.reasoning = '';
        if (state.page === 'chat' && state.conversationId === conversationId) renderPage({ toBottom: true });
        return;
      }
      if (event.type === SSE_EVENTS.STATUS) {
        outgoing.phase = event.phase;
        outgoing.phaseDetail = event.reason || (event.step ? `第 ${event.step} 步` : '');
        if (event.criticResult) outgoing.criticResult = event.criticResult;
        if (event.phase === SSE_PHASES.REFLECTING) {
          outgoing.reasoning += `${outgoing.reasoning ? '\n' : ''}[意图审核] 第 ${event.score ?? 0} 分未通过：${event.reason || '正在补充完善'}\n`;
        }
      }
      if (event.type === SSE_EVENTS.THOUGHT_STEP) {
        outgoing.thoughtSteps = outgoing.thoughtSteps || [];
        outgoing.thoughtSteps.push(event);
        outgoing.phaseDetail = `第 ${event.step} 步 · 调用 ${event.tool}`;
        outgoing.reasoning += `${outgoing.reasoning ? '\n' : ''}[步骤 ${event.step}] 调用工具 ${event.tool}(${event.arguments || '{}'})\n`;
      }
      if (event.type === SSE_EVENTS.APPROVAL_REQUESTED) {
        outgoing.approvals = outgoing.approvals || [];
        if (event.ticket) {
          outgoing.approvals.push(event.ticket);
          outgoing.phase = 'awaiting_approval';
          outgoing.reasoning += `${outgoing.reasoning ? '\n' : ''}[安全审批] 指令 ${event.ticket.toolCall?.name || '工具'} 需确认：${event.ticket.reason || ''}\n`;
        }
      }
      if (event.type === SSE_EVENTS.TOOL_RESULT) {
        outgoing.toolResults = outgoing.toolResults || [];
        outgoing.toolResults.push(event);
        const obs = typeof event.result === 'string' ? event.result : JSON.stringify(event.result);
        outgoing.reasoning += `  ↳ 工具返回: ${obs.slice(0, 180)}\n`;
      }
      if (event.type === SSE_EVENTS.REASONING) outgoing.reasoning += event.delta || '';
      if (event.type === SSE_EVENTS.CONTENT) outgoing.content = typeof event.content === 'string' ? event.content : outgoing.content + (event.delta || '');
      if (state.page === 'chat' && state.conversationId === conversationId) {
        const isImmediate = event.type !== SSE_EVENTS.CONTENT && event.type !== SSE_EVENTS.REASONING;
        scheduleLiveReplyPatch(outgoing, { immediate: isImmediate });
      }
    }, { signal: outgoing.controller.signal });
    outgoing.controller.signal.throwIfAborted();
    outgoing.completed = true;
    localStorage.removeItem('active_flight:' + conversationId);
    if (result.chatState) chatStateUI.receive(result.chatState);
    usageUI.refreshIfOpen();
    if (result.pausedRun) {
      if (state.data) {
        const list = (state.data.resumableRuns || []).filter(r => r.id !== result.pausedRun.id);
        state.data.resumableRuns = [result.pausedRun, ...list];
      }
      toast(`模型限流已保存断点，预计 ${date(result.pausedRun.resumeAt)} 自动继续。`, 'info');
    } else if (isGroup && !result.messages?.length && result.silenceReason) {
      state.silenceNotices.set(conversationId, result.silenceReason);
    } else {
      petsUI.react('reply', '回复来啦，陪你慢慢看。');
    }
    const messages = state.messages.get(conversationId) || [];
    const hydratedUserMsg = hydrateSentImages(result.userMessage);
    const finalizedList = isGroup
      ? [hydratedUserMsg, ...(Array.isArray(result.messages) ? result.messages : [])]
      : [hydratedUserMsg, result.message ? { ...result.message, sources: result.sources ?? result.message?.sources ?? [], recalledMemories: result.recalledMemories ?? result.message?.recalledMemories ?? [] } : null];
    for (const message of finalizedList) {
      if (message && message.id != null && !messages.some(m => m.id === message.id)) messages.push(message);
    }
    state.messages.set(conversationId, messages);
    state.setupPrompts.delete(key);
    if (!continueScene && overrideContent === null && state.drafts.get(key) === rawDraft && (state.draftVersions.get(key) || 0) === draftVersion) {
      state.drafts.delete(key);
      state.attachments.delete(key);
      renderAttachments();
    }
    state.chatErrors.delete(key);
    const autoReply = !isGroup && result.message?.id != null && ttsConfig().autoPlay && ttsConfig().hasApiKey && sanitizeClientVoiceText(result.message.content)
      ? { message: result.message, personaId: result.message.speakerPersonaId || personaId || '' }
      : null;
    const existingConv = (state.data?.conversations || []).find(c => c.id === conversationId);
    if (existingConv) {
      const updatedTitle = existingConv.title === '新的对话' && content
        ? content.slice(0, 32)
        : existingConv.title;
      const updatedConv = { ...existingConv, title: updatedTitle, updatedAt: new Date().toISOString() };
      state.data.conversations = [
        updatedConv,
        ...state.data.conversations.filter(c => c.id !== conversationId)
      ];
    } else {
      await refreshData({ silent: true, draw: false });
    }
    if (autoReply) {
      const vm = ttsConfig().voiceMode;
      const raw = String(autoReply.message.content || '');
      const segs = raw.includes('|||') ? raw.split(/\s*\|\|\|\s*/).map(p => p.trim()).filter(Boolean) : [raw];
      const firstVoiceIdx = segs.findIndex(p => Boolean(sanitizeClientVoiceText(p)));
      const autoText = vm === 'voice_only' && firstVoiceIdx >= 0 ? segs[firstVoiceIdx] : raw;
      const autoKey = vm === 'voice_only' && firstVoiceIdx >= 0 ? `msg:${autoReply.message.id}:${firstVoiceIdx}` : `msg:${autoReply.message.id}`;
      setTimeout(() => { void playTtsSegment({ key: autoKey, text: autoText, personaId: autoReply.personaId }); }, 80);
    }
  } catch (error) {
    if (outgoing.content || outgoing.reasoning) state.streamFailures.set(key, { ...outgoing, failed: true });
    const message = outgoing.controller.signal.aborted
      ? (isGroup ? '已请求停止；前面已说完的角色台词已保留。' : '已请求停止；输入已保留。如回复刚好完成，请重新读取会话确认。')
      : error.message;
    if (!outgoing.controller.signal.aborted) petsUI.react('error', '先慢慢来，我们可以再试一次。');
    state.chatErrors.set(key, message);
    if (currentDraftKey() === key) state.composerHidden = false;
    if (state.page !== 'chat' || currentDraftKey() !== key) toast(message, 'error');
  } finally {
    state.sending = null;
    renderPage({ toBottom: state.conversationId === conversationId });
  }
}
async function sendMessage() {
  return executeChatTurn({ continueScene: false });
}
async function continueGroupScene(targetPersonaId = null) {
  return executeChatTurn({ continueScene: true, targetPersonaId });
}

function renderPersonas() {
  const a = state.analysis;
  const analysisFields = [ ['overview', '整体观察'], ['traits', '特征与互动偏好'], ['speakingStyle', '表达与说话风格'], ['boundaries', '可能的边界'], ['evidence', '引用证据与推测依据'] ];
  return `${heading('人设', '创建、编辑角色，或从聊天记录生成草稿。', '人设管理', button('私园密室', 'open-vault-dialog', { kind: 'btn-scroll', iconName: 'lock' }) + `<label class="button btn-scroll file-select">${icon('upload')}<span>导入角色卡</span><input id="import-persona-card-file" type="file" accept=".json,application/json" style="display:none"></label>` + button('角色关系', 'open-relationships', { kind: 'btn-scroll', iconName: 'users' }) + button('创建角色', 'create-persona', { kind: 'primary', iconName: 'plus' }))}
    <div class="studio-grid"><section aria-label="我的角色"><div class="card-header"><h2>我的角色</h2><span class="small-label">${state.data.personas.length} 个角色</span></div><div class="stack persona-list">${state.data.personas.length ? state.data.personas.map(p => `<article class="card persona-card" data-persona-card="${e(p.id)}"><div class="persona-card-head"><button type="button" class="avatar-edit-trigger" data-action="edit-persona" data-id="${e(p.id)}" title="点击更换头像或编辑角色" aria-label="更换${e(p.name)}的头像">${renderPersonaAvatar(p)}</button><div><h3>${e(p.name)}</h3><span class="micro muted">创建于 ${e(date(p.createdAt, false))}</span></div></div><p class="plain-text">${e(p.description || '还没有简介，可以在编辑中写下角色的故事。')}</p>${p.isVault ? '<span class="pill vault-pill">加密密室 · 独立库</span>' : ''}${p.tone ? `<span class="pill">${e(p.tone)}</span>` : ''}${p.model ? `<span class="pill" title="该角色使用专属模型">模型：${e(p.model)}</span>` : ''}${p.voiceId ? '<span class="pill" title="已绑定专属云端复刻音色">专属音色</span>' : ''}<div class="card-actions">${button('开始对话', 'chat-as-persona', { id: p.id, kind: 'small', iconName: 'chat' })}${p.isVault ? button('独立知识库', 'open-vault-knowledge', { id: p.vaultSlotId, kind: 'subtle small', iconName: 'book' }) : button('关系', 'open-relationships', { id: p.id, kind: 'subtle small', iconName: 'users' })}${button('导出角色卡', 'export-persona-card', { id: p.id, kind: 'subtle small', iconName: 'download' })}${button('编辑', 'edit-persona', { id: p.id, kind: 'subtle small', iconName: 'edit' })}</div></article>`).join('') : `<div class="card">${empty('personas', '一个名字，一种陪伴', '创建角色后即可开始对话，每个角色拥有独立的长期记忆。')}</div>`}</div></section>
    <section class="card card-pad"><div class="card-header"><h2>从对话中认识一个人</h2><span class="pill">人物分析</span></div><p class="small muted">粘贴聊天记录，或选择 UTF-8 文本文件，生成有证据的人设草稿。</p>${notice('点击「分析聊天记录」后，所选文件或粘贴的聊天内容与目标人物会发送至你配置的模型服务。请先获得相关人员授权。', '', 'shield')}
      <form id="analysis-form"><div class="field" style="margin-top:20px"><label for="analysis-target">目标人物 <span>填写记录中的名称或昵称</span></label><input id="analysis-target" name="target" required maxlength="120" placeholder="例如：聊天记录中的「小林」" value="${e(a.target)}"></div><div class="field"><label for="analysis-text">聊天记录</label><textarea id="analysis-text" name="text" rows="9" required maxlength="60000" placeholder="在这里粘贴对话，保留说话者名称，以便区分观察与引用证据。">${e(a.text)}</textarea></div><label class="button small file-select">${icon('upload')}选择 TXT / MD / JSON<input id="analysis-file" type="file" accept=".txt,.md,.json,text/plain,text/markdown,application/json" aria-label="选择待分析的聊天记录文件"${disabled(a.busy)}></label>${a.fileName ? `<p class="file-name">已载入：${e(a.fileName)} · 可继续编辑上方文本</p>` : '<p class="file-name">文件最大 8 MiB；单次分析最多 60,000 字符。选择文件仅载入文本，不会自动分析。</p>'}${errorHTML(a.error)}<div class="form-actions"><button type="submit" class="button primary"${disabled(a.busy)}>${a.busy ? '<span class="spinner"></span>' : icon('spark')}${a.busy ? '正在分析，请稍候…' : '分析聊天记录'}</button></div></form>
      ${a.result ? `<section class="analysis-result" aria-label="人物分析预览"><div class="card-header"><h2>分析预览 · ${e(a.resultTarget)}</h2><span class="pill">尚未创建角色</span></div>${notice('以下为模型基于本次记录的观察与推测，不是确定的人格结论或心理诊断。请核对原文证据，再决定哪些内容值得保留。', 'warning')}${analysisFields.map(([key, label]) => `<div class="analysis-section"><h3>${e(label)}</h3>${analysisContent(a.result[key])}</div>`).join('')}<div class="analysis-section"><h3>人设提示词草稿</h3><pre class="plain-text">${e(text(a.result.personaPrompt) || '模型未提供提示词，可在下一步手动填写。')}</pre></div>${button('编辑草稿并确认创建', 'use-analysis', { kind: 'primary', iconName: 'edit' })}<p class="micro muted" style="margin:10px 0 0">下一步仍可修改；只有点击「确认创建角色」才会保存。</p></section>` : ''}
    </section></div>`;
}
async function readAnalysisFile(file) {
  if (!file) return;
  try {
    if (!/\.(txt|md|json)$/i.test(file.name)) throw new Error('人物分析仅支持 UTF-8 TXT、MD 或 JSON 文本文件。');
    if (file.size > MAX_FILE_SIZE) throw new Error('文件超过 8 MiB，请拆分后重试。');
    if (!file.size) throw new Error('文件为空，请选择包含聊天记录的文件。');
    let content;
    try { content = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer()); }
    catch { throw new Error('无法按 UTF-8 读取文件，请转换为 UTF-8 编码后重试。'); }
    if (!content.trim()) throw new Error('文件没有可分析的文字。');
    state.analysis.text = content;
    state.analysis.fileName = file.name;
    state.analysis.error = content.length > 60000 ? `文本已完整载入（${number(content.length)} 字符），但单次分析最多 60,000 字符。请先精简聊天记录。` : '';
    renderPage();
  } catch (error) { state.analysis.error = error.message; renderPage(); }
}
async function analyze() {
  const a = state.analysis;
  if (a.busy) return;
  const input = { text: a.text.trim(), target: a.target.trim() };
  if (!input.text || !input.target) { a.error = '请填写目标人物和聊天记录。'; renderPage(); return; }
  if (input.text.length > 60000) { a.error = `记录共 ${number(input.text.length)} 个字符，超过单次分析的 60,000 字符限制。请精简上方文本后重试，已载入内容不会丢失。`; renderPage(); return; }
  a.busy = true;
  a.error = '';
  renderPage();
  try {
    const { analysis } = await api('/analyze', 'POST', input);
    if (!analysis || typeof analysis !== 'object') throw new Error('模型未返回有效的分析结果，请重试。');
    a.result = analysis;
    a.resultTarget = input.target;
    toast('分析已完成。请核对证据，人设仍是未保存的草稿。');
  } catch (error) { a.error = error.message; }
  finally { a.busy = false; renderPage(); }
}

function renderKnowledge() {
  const k = state.knowledge;
  const vaults = unlockedVaults();
  const activeVault = k.scope !== 'public' ? vaults.find(v => v.slotId === k.scope) : null;
  const visibleDocs = (state.data.documents || []).filter(d => activeVault ? d.vaultSlotId === activeVault.slotId : !d.vaultSlotId);
  const scopeBar = vaults.length ? `<div class="vault-scope-bar" role="group" aria-label="知识库空间切换"><span class="vault-scope-label">知识库空间：</span>${button('公共知识库', 'switch-knowledge-scope', { id: 'public', kind: !activeVault ? 'small primary' : 'small subtle' })}${vaults.map(v => button(`${v.personaName} · 独立加密库`, 'switch-knowledge-scope', { id: v.slotId, kind: activeVault?.slotId === v.slotId ? 'small primary' : 'small subtle', iconName: 'lock' })).join('')}</div>` : '';
  const scopePill = activeVault ? `<span class="pill vault-pill">${e(activeVault.personaName)} 专属加密</span>` : '<span class="pill">全角色共享</span>';
  return `${heading('知识库', activeVault ? `当前位于「${activeVault.personaName}」的独立加密知识库，内容仅该角色可见，锁定后完全隐藏。` : '导入文档，检索资料，查看回答引用的来源。', '本地知识库')}
    ${scopeBar}
    <div class="two-column"><div class="stack"><section class="card card-pad"><div class="card-header"><h2>导入文档</h2><div class="card-actions" style="margin:0">${!activeVault ? button('抓取网页入库', 'open-knowledge-url-clip', { kind: 'small btn-scroll', iconName: 'external' }) : ''}${scopePill}</div></div><div id="document-drop" class="drop-zone" aria-label="拖放知识库文档">${k.uploading ? '<span class="spinner" aria-hidden="true"></span>' : icon('upload')}<h3>${k.uploading ? '正在本地解析文档…' : (activeVault ? `导入到「${e(activeVault.personaName)}」独立加密库` : '把值得保留的资料放在这里')}</h3><p>拖入文件，或点击选择 · 每个文件最大 8 MiB<br>TXT · Markdown · JSON · 文字型 PDF · DOCX</p><label class="button file-select">${icon('plus')}选择文件<input id="document-files" type="file" multiple accept=".txt,.md,.json,.pdf,.docx" aria-label="选择导入知识库的文件"${disabled(k.uploading)}></label></div>${errorHTML(k.uploadError)}<div style="margin-top:16px">${notice(activeVault ? '导入的文档会以 AES-256-GCM 静态加密存入该密室独立文件，不写入公共数据库。' : '导入在本地提取文字，不调用模型；对话引用的相关片段会发送至已配置的模型。原文件不保留。扫描型 PDF 不支持 OCR，请先转为文字。', '', 'lock')}</div></section>
      <section class="card card-pad"><div class="card-header"><h2>${activeVault ? `${e(activeVault.personaName)} 的专属文档` : '我的文档'}</h2><span class="small-label">${visibleDocs.length} 份文档</span></div><div class="document-list">${visibleDocs.length ? visibleDocs.map(d => `<article class="document-row"><span class="file-badge" aria-hidden="true">${e(d.format || d.name?.split('.').pop() || 'FILE')}</span><div class="document-info"><strong>${e(d.name)}</strong><small>${number(d.charCount)} 字符 · ${number(d.chunkCount)} 分块 · ${e(date(d.createdAt, false))}</small></div><button type="button" class="icon-button" data-action="delete-document" data-id="${e(d.id)}" aria-label="删除文档 ${e(d.name)}" title="删除文档">${icon('trash')}</button></article>`).join('') : empty('book', '知识，从第一份资料开始', '导入常用笔记、项目资料或个人记录，之后可以直接在对话里提问。')}</div></section></div>
    <section class="card card-pad"><div class="card-header"><h2>试着寻找一个答案</h2>${icon('search')}</div><p class="small muted">${activeVault ? `仅检索「${e(activeVault.personaName)}」独立加密知识库，绝不混入其他角色或公共库。` : '本地关键词检索，不调用模型。预览哪些原文片段可能用于回答。'}</p><form id="knowledge-form"><div class="field"><label for="knowledge-query">你想查找什么？</label><input id="knowledge-query" name="query" required maxlength="1000" value="${e(k.query)}" placeholder="输入一个主题、问题或关键词"></div><button type="submit" class="button primary"${disabled(k.busy)}>${k.busy ? '<span class="spinner"></span>' : icon('search')}${k.busy ? '检索中…' : '检索资料'}</button></form>${errorHTML(k.error)}<div class="search-result" aria-live="polite">${k.result !== null ? `<div class="card-header"><h3>「${e(k.resultQuery)}」的结果</h3><span class="pill">${k.result.length} 个片段</span></div>${k.result.length ? sourceItems(k.result) : empty('search', '暂未找到相关片段', '尝试使用更具体的关键词，或先导入与这个问题相关的文档。')}` : empty('search', '让每一处引用都可查', '检索后会显示原文、文件名与块序号。检索结果不是模型生成的答案。')}</div></section></div>`;
}
function fileToBase64(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error(`无法读取文件：${file.name}`));
    reader.onload = () => resolve(String(reader.result).split(',')[1]);
    reader.readAsDataURL(file);
  });
}
async function uploadDocuments(files) {
  if (state.knowledge.uploading || !files.length) return;
  state.knowledge.uploading = true;
  state.knowledge.uploadError = '';
  renderPage();
  const errors = [];
  let imported = 0;
  for (const file of files) {
    try {
      if (!/\.(txt|md|json|pdf|docx)$/i.test(file.name)) throw new Error('不支持该格式，请选择 TXT、MD、JSON、PDF 或 DOCX。');
      if (file.size > MAX_FILE_SIZE) throw new Error('文件超过 8 MiB，请拆分后重试。');
      if (!file.size) throw new Error('空文件无法导入。');
      const data = await fileToBase64(file);
      const vaultSlotId = state.knowledge.scope !== 'public' ? state.knowledge.scope : undefined;
      const { document: documentItem } = await api('/documents', 'POST', { name: file.name, data, ...(vaultSlotId ? { vaultSlotId } : {}) });
      state.data.documents.unshift(documentItem);
      imported += 1;
    } catch (error) { errors.push(`${file.name}：${error.message}`); }
  }
  state.knowledge.uploading = false;
  state.knowledge.uploadError = errors.join('\n');
  if (imported) toast(`已导入 ${imported} 份文档，内容已在本地建立索引。`);
  if (errors.length && state.page !== 'knowledge') toast(errors.join('\n'), 'error');
  await refreshData({ silent: true });
}
async function searchKnowledge() {
  const k = state.knowledge;
  if (k.busy || !k.query.trim()) return;
  const query = k.query.trim();
  k.busy = true;
  k.error = '';
  renderPage();
  try {
    const vaultSlotId = state.knowledge.scope !== 'public' ? state.knowledge.scope : undefined;
    const result = await api('/knowledge/search', 'POST', { query, ...(vaultSlotId ? { vaultSlotId } : {}) });
    k.result = result.sources || [];
    k.resultQuery = query;
  }
  catch (error) { k.error = error.message; }
  finally { k.busy = false; renderPage(); }
}

function memoryViewSwitch() {
  return `<div class="heading-actions" style="margin-bottom:20px" role="group" aria-label="记忆显示方式">${button('记忆列表', 'memory-view-list', { kind: state.memoryView === 'list' ? 'primary' : '', extra: `aria-pressed="${state.memoryView === 'list'}"` })}${button('知识图谱', 'memory-view-graph', { kind: state.memoryView === 'graph' ? 'primary' : '', extra: `aria-pressed="${state.memoryView === 'graph'}"` })}${button(`摘录收藏${state.data?.bookmarks?.length ? ` (${state.data.bookmarks.length})` : ''}`, 'memory-view-bookmarks', { kind: state.memoryView === 'bookmarks' ? 'primary' : '', iconName: 'star', extra: `aria-pressed="${state.memoryView === 'bookmarks'}"` })}</div>`;
}
function renderBookmarksPage() {
  const all = state.data?.bookmarks || [];
  const filtered = all.filter(b => state.bookmarkRole === 'all' || b.personaId === state.bookmarkRole);
  return `${heading('摘录收藏', '珍藏对话中的触动瞬间与佳句，随时回溯原文或附记心得。', '记忆管理')}
    ${memoryViewSwitch()}
    <div class="card filter-bar">
      <div class="field"><label for="bookmark-role">按角色筛选</label><select id="bookmark-role">${personaOptions(state.bookmarkRole, { all: true })}</select></div>
      <span class="filter-count">当前筛选 · ${filtered.length} 条摘录</span>
    </div>
    ${filtered.length ? `<div class="memory-grid">${filtered.map(b => {
      const speakerLabel = b.role === 'user' ? (b.origin === 'narrator' ? '旁白' : '我') : (personaName(b.speakerPersonaId || b.personaId) || '伙伴');
      return `<article class="card memory-card bookmark-card" data-bookmark-id="${e(b.id)}">
        <div class="memory-top">
          <span class="pill">${b.conversationKind === 'group' ? '群聊' : '单聊'}</span>
          <span class="pill">${e(speakerLabel)}</span>
          <span class="memory-persona truncate" title="${e(b.conversationTitle || '')}">${e(b.conversationTitle || '对话')}</span>
        </div>
        <p class="memory-content plain-text">${e(b.content)}</p>
        ${b.note ? `<p class="small" style="margin:6px 0 0;color:var(--gold, #b5832c)">备注：${e(b.note)}</p>` : ''}
        <div class="memory-metrics"><span>收藏于 ${e(date(b.createdAt))}</span></div>
        <div class="card-actions">
          ${button('定位原对话', 'jump-bookmark', { id: b.id, kind: 'small primary', iconName: 'chat' })}
          ${button('编辑备注', 'edit-bookmark-note', { id: b.id, kind: 'subtle small', iconName: 'edit' })}
          <span class="spacer"></span>
          <button type="button" class="icon-button" data-action="delete-bookmark" data-id="${e(b.id)}" aria-label="取消收藏" title="取消收藏">${icon('trash')}</button>
        </div>
      </article>`;
    }).join('')}</div>` : `<div class="card">${empty('star', '还没有收藏过对白', '在聊天中点击任意消息右上角的星标，即可珍藏在这里。')}</div>`}`;
}
function renderGraphPage() {
  const g = state.graph;
  return `${heading('记忆图谱', '查看记忆中的实体关系及其原始依据。', 'MEMORY CONSTELLATION', button('添加记忆', 'create-memory', { kind: 'primary', iconName: 'plus' }))}${memoryViewSwitch()}
    <div class="card filter-bar"><div class="field"><label for="graph-persona">图谱所属角色</label><select id="graph-persona">${personaOptions(g.personaId)}</select></div><label class="checkbox-label"><input id="graph-archived" type="checkbox"${checked(g.includeArchived)}>包含归档记忆</label>${button('提取待处理关系', 'extract-graph', { iconName: 'spark', busy: g.loading || !g.data?.stats.pendingCount })}${button('刷新图谱', 'refresh-graph', { iconName: 'refresh', busy: g.loading })}</div>
    <div style="margin-bottom:20px">${notice('图谱查看、拖拽和搜索均在本地完成。点击提取并确认后，每批最多 20 条待处理活跃记忆会发送至已配置的模型；模型关系需自行核实。也可编辑记忆，手动填写关系。')}</div>
    ${errorHTML(g.error)}${g.loading ? '<div class="loading-state" role="status"><span class="spinner"></span>正在读取记忆网络…</div>' : '<section id="memory-graph-container" aria-label="记忆知识图谱"></section>'}`;
}
async function loadGraph() {
  if (!state.data || !state.graph.personaId) return;
  const g = state.graph;
  const sequence = ++g.sequence;
  const personaId = g.personaId, includeArchived = g.includeArchived;
  g.loading = true; g.error = ''; g.data = null;
  if (state.page === 'memories' && state.memoryView === 'graph') renderPage();
  try {
    const data = await api(`/graph?personaId=${endpointId(personaId)}&includeArchived=${includeArchived}`);
    if (sequence === g.sequence) g.data = data;
  } catch (error) { if (sequence === g.sequence) g.error = error.message; }
  finally {
    if (sequence === g.sequence) {
      g.loading = false;
      if (state.page === 'memories' && state.memoryView === 'graph') renderPage();
    }
  }
}
function openGraphExtraction() {
  openDialog('为原始记忆提取关系', `${notice('将这个角色最多 20 条待处理活跃记忆发送至你配置的模型服务。仅从明确文字提取，不处理归档记忆。请勿发送未获授权或含秘密的内容。', '', 'shield')}<p>角色：${e(personaName(state.graph.personaId))}</p><p class="dialog-description">已有手动关系不会被覆盖；提取期间修改过的条目会跳过。结果保存到本机 SQLite，不会自动继续下一批。</p>`, '确认并提取关系', { type: 'graph-extract', personaId: state.graph.personaId });
}
function renderMemories() {
  if (state.memoryView === 'graph') return renderGraphPage();
  if (state.memoryView === 'bookmarks') return renderBookmarksPage();
  const memories = state.data.memories.filter(m => {
    const scope = m.scope || 'persona';
    const roleMatch = state.memoryRole === 'all'
      || (state.memoryRole === '__shared__' ? scope === 'shared'
        : state.memoryRole === '__agent__' ? scope === 'agent'
        : m.personaId === state.memoryRole && scope === 'persona');
    return roleMatch && (state.memoryStatus === 'all' || m.status === state.memoryStatus);
  }).sort((a, b) => Number(Boolean(b.pinned)) - Number(Boolean(a.pinned)) || String(b.reinforcedAt || b.createdAt).localeCompare(String(a.reinforcedAt || a.createdAt)));
  return `${heading('记忆', '查看、编辑和整理每个角色保存的记忆。', '记忆管理', `${button('整理维护', 'maintain-memories', { iconName: 'leaf', busy: state.busy.has('maintain') })}${button('手动总结', 'summarize-memories', { iconName: 'spark', busy: !state.data.personas.length })}${button('添加记忆', 'create-memory', { kind: 'primary', iconName: 'plus', busy: !state.data.personas.length })}`)}
    ${memoryViewSwitch()}
    <div class="notice memory-note">${icon('info')}<p>固定记忆不参与自动遗忘；新建或最近确认不足 7 天的条目受保护。低保留分数的旧记忆可被归档，而非删除。归档后不再注入对话，恢复或编辑会刷新确认时间。</p></div>
    ${errorHTML(state.data.settings.lastMemoryError ? `最近一次自动总结未完成：${state.data.settings.lastMemoryError}` : '')}
    <div class="card filter-bar"><div class="field"><label for="memory-role">记忆作用域 / 角色</label><select id="memory-role"><option value="all"${selected(state.memoryRole, 'all')}>全部作用域</option><option value="__shared__"${selected(state.memoryRole, '__shared__')}>全局共享（所有人设 + Agent）</option><option value="__agent__"${selected(state.memoryRole, '__agent__')}>Agent 独立工作记忆</option>${(state.data?.personas || []).map(p => `<option value="${e(p.id)}"${selected(state.memoryRole, p.id)}>${e(p.name)} · 角色专属</option>`).join('')}</select></div><div class="field"><label for="memory-status">记忆状态</label><select id="memory-status"><option value="active"${selected(state.memoryStatus, 'active')}>活跃记忆</option><option value="archived"${selected(state.memoryStatus, 'archived')}>已归档</option><option value="all"${selected(state.memoryStatus, 'all')}>全部状态</option></select></div><span class="filter-count">当前筛选 · ${memories.length} 条记忆</span></div>
    ${memories.length ? `<div class="memory-grid">${memories.map(m => {
      const busy = state.busy.has(`memory:${m.id}`);
      const mScope = m.scope || 'persona';
      const scopeTag = mScope === 'shared' ? '<span class="pill success">全局共享</span>' : mScope === 'agent' ? '<span class="pill">Agent 工作</span>' : '<span class="pill">角色专属</span>';
      const supersededTag = m.supersededBy ? '<span class="pill warning">已被新记忆覆盖</span>' : '';
      return `<article class="card memory-card ${m.status === 'archived' || m.supersededBy ? 'archived' : ''}"><div class="memory-top"><span class="pill">${e(CATEGORIES[m.category] || m.category)}</span>${scopeTag}${m.pinned ? '<span class="pill success">固定保留</span>' : ''}${supersededTag}${m.status === 'archived' ? '<span class="pill warning">已归档</span>' : ''}<span class="memory-persona">${e(mScope === 'shared' ? '全局共享' : mScope === 'agent' ? '栖忆 Agent' : personaName(m.personaId))}</span></div><p class="memory-content plain-text">${e(m.content)}</p><div class="memory-metrics"><span>保留分数 <strong>${e(decimal(m.score))}</strong></span><span>重要性 <strong>${e(decimal(m.importance))}</strong></span><span>置信度 <strong>${e(decimal(m.confidence))}</strong></span></div><details class="memory-detail" data-detail="memory-${e(m.id)}"><summary>来源与记忆轨迹</summary><p class="plain-text">来源：${e(text(m.source) || '未提供')}<br>提及 ${number(m.mentions)} 次 · 引用 ${number(m.accessCount)} 次<br>创建：${e(date(m.createdAt))}<br>最近确认：${e(date(m.reinforcedAt))}<br>最近访问：${e(date(m.lastAccessedAt))}</p></details><div class="card-actions">${button('编辑', 'edit-memory', { id: m.id, kind: 'subtle small', iconName: 'edit', busy })}${button(m.pinned ? '取消固定' : '固定', 'pin-memory', { id: m.id, kind: 'subtle small', iconName: 'pin', busy })}${button(m.status === 'active' ? '归档' : '恢复', 'archive-memory', { id: m.id, kind: 'subtle small', iconName: m.status === 'active' ? 'archive' : 'refresh', busy })}<span class="spacer"></span><button type="button" class="icon-button" data-action="delete-memory" data-id="${e(m.id)}" aria-label="永久删除记忆" title="永久删除"${disabled(busy)}>${icon('trash')}</button></div></article>`;
    }).join('')}</div>` : `<div class="card">${empty('leaf', state.memoryStatus === 'archived' ? '这里还没有归档的记忆' : '记忆会在对话中慢慢生长', state.memoryStatus === 'archived' ? '日后淡忘的条目会留在这里，随时可以恢复。' : '你可以手动添加重要的信息，也可以在对话后使用总结，让模型提炼值得保留的内容。')}</div>`}`;
}
async function updateMemory(id, patch) {
  const key = `memory:${id}`;
  if (state.busy.has(key)) return;
  state.busy.add(key);
  renderPage();
  try {
    const { memory } = await api(`/memories/${endpointId(id)}`, 'PUT', patch);
    state.data.memories = state.data.memories.map(m => m.id === id ? memory : m);
    await refreshData({ silent: true });
    toast(patch.status === 'archived' ? '记忆已归档，之后可以恢复。' : patch.status === 'active' ? '记忆已恢复，确认时间已刷新。' : patch.pinned ? '已固定这条记忆。' : '已取消固定。');
  } catch (error) { toast(error.message, 'error'); }
  finally { state.busy.delete(key); renderPage(); }
}
async function maintainMemories() {
  if (state.busy.has('maintain')) return;
  state.busy.add('maintain');
  renderPage();
  try {
    const result = await api('/memories/maintain', 'POST');
    toast(`维护完成：归档 ${number(result.archived)} 条记忆，未永久删除任何条目。`);
    await refreshData({ silent: true });
  } catch (error) { toast(error.message, 'error'); }
  finally { state.busy.delete('maintain'); renderPage(); }
}

function runStatus(status) {
  if (['success', 'completed', 'ok'].includes(status)) return ['成功', 'success'];
  if (['failed', 'error'].includes(status)) return ['失败', 'danger'];
  if (status === 'paused_quota') return ['限流暂停', 'warning'];
  if (['running', 'pending'].includes(status)) return ['执行中', 'warning'];
  return [status || '未知状态', ''];
}
function renderRun(run) {
  const [label, variant] = runStatus(run.status);
  return `<details class="run-item" data-detail="run-${e(run.id)}"><summary>${e(run.taskName || state.data.tasks.find(t => t.id === run.taskId)?.name || '历史任务')}<span class="pill ${e(variant)}">${e(label)}</span><small>${e(date(run.startedAt))}${run.finishedAt ? ` → ${e(date(run.finishedAt))}` : ' · 尚未完成'}</small></summary><div class="run-result plain-text">${e(text(run.result) || '本次运行没有返回文本结果。')}</div></details>`;
}
function renderTasks() {
  const runs = [...state.data.runs].sort((a, b) => String(b.startedAt).localeCompare(String(a.startedAt)));
  const pausedRuns = state.data.resumableRuns || [];
  return `${heading('任务', '设置提醒、记忆总结或定时 AI 提问。', '定时任务', button('创建任务', 'create-task', { kind: 'primary', iconName: 'plus' }))}
    <div style="margin-bottom:21px">${notice('任务仅在本地服务运行时执行；服务关闭或电脑休眠时不会推送，重启后过期任务补跑一次。遇到模型 429 限流时会自动保存断点并按冷却时间续跑。', '', 'clock')}</div>
    ${pausedRuns.length ? `<section class="card card-pad resumable-runs-panel" aria-label="等待额度恢复的断点任务"><div class="card-header"><h2>等待额度恢复的断点任务</h2><span class="pill warning">${pausedRuns.length} 项待续跑</span></div><div class="stack">${pausedRuns.map(r => {
      const busy = state.busy.has(`resume:${r.id}`) || r.status === 'running';
      const kindLabel = r.kind === 'group' ? '群聊' : r.kind === 'task' ? '定时任务' : '单聊';
      return `<article class="resumable-run-banner" style="margin:0" data-resumable-run-id="${e(r.id)}"><div class="resumable-run-info"><strong><span class="pill">${e(kindLabel)}</span> ${e(r.title || '未命名任务')}${r.step ? ` · 第 ${e(r.step)} 步` : ''}</strong><span class="micro muted">预计 ${e(date(r.resumeAt))} 自动继续${r.modelOverride ? ` · 模型：${e(r.modelOverride)}` : ''} · ${e(r.lastError || '模型限流')}</span></div><div class="resumable-run-actions">${r.conversationId ? button('查看对话', 'open-conversation-from-run', { id: r.conversationId, kind: 'small' }) : ''}${button(busy ? '恢复中…' : '立即继续', 'resume-run-now', { id: r.id, kind: 'small primary', iconName: 'play', busy })}${button('调整/换模型', 'edit-resumable-run', { id: r.id, kind: 'small btn-scroll', busy })}${button('取消', 'cancel-resumable-run', { id: r.id, kind: 'small', busy })}</div></article>`;
    }).join('')}</div></section>` : ''}
    <div class="two-column"><section aria-label="任务列表"><div class="card-header"><h2>我的任务</h2><span class="small-label">${state.data.tasks.filter(t => t.enabled).length} ENABLED / ${state.data.tasks.length} TOTAL</span></div><div class="task-list">${state.data.tasks.length ? state.data.tasks.map(t => {
      const busy = state.busy.has(`task:${t.id}`) || t.running;
      const latest = runs.find(r => r.taskId === t.id);
      const latestStatus = latest ? runStatus(latest.status) : null;
      return `<article class="card task-card"><div class="task-top"><span class="task-icon">${icon(t.type === 'reminder' ? 'clock' : t.type === 'summarize' ? 'leaf' : 'spark')}</span><div class="task-name"><h3>${e(t.name)}</h3><span class="pill">${e(TASK_TYPES[t.type] || t.type)}</span>${t.running ? '<span class="pill warning">正在执行</span>' : ''}</div><button type="button" class="switch" role="switch" aria-checked="${Boolean(t.enabled)}" aria-label="启用任务 ${e(t.name)}" data-action="toggle-task" data-id="${e(t.id)}"${disabled(busy)}><span class="switch-track" aria-hidden="true"></span>${t.enabled ? '已启用' : '已停用'}</button></div><div class="task-details"><span>${t.scheduleType === 'interval' ? `每 ${e(number(t.intervalMinutes))} 分钟` : '一次性任务'}</span><span>${t.enabled ? '下次执行' : '计划时间'}：${e(date(t.nextRunAt))}</span>${t.personaId ? `<span>角色：${e(personaName(t.personaId))}</span>` : ''}</div>${t.prompt ? `<p class="task-prompt plain-text">${e(t.prompt)}</p>` : ''}${latest ? `<p class="micro muted" style="margin:13px 0 0">最近执行：${e(date(latest.startedAt))} <span class="pill ${e(latestStatus[1])}">${e(latestStatus[0])}</span> · 结果见右侧执行记录</p>` : '<p class="micro muted" style="margin:13px 0 0">尚无执行记录</p>'}<div class="card-actions">${button(busy ? '执行处理中' : '立即运行', 'run-task', { id: t.id, kind: 'small', iconName: 'play', busy })}${button('编辑', 'edit-task', { id: t.id, kind: 'subtle small', iconName: 'edit', busy })}<span class="spacer"></span><button type="button" class="icon-button" data-action="delete-task" data-id="${e(t.id)}" aria-label="删除任务 ${e(t.name)}"${disabled(busy)}>${icon('trash')}</button></div></article>`;
    }).join('') : `<div class="card">${empty('clock', '给未来留一张便笺', '先创建一个应用内提醒吧，无需配置模型即可使用。', button('创建第一个任务', 'create-task', { kind: 'primary', iconName: 'plus' }))}</div>`}</div></section>
    <section class="card card-pad"><div class="card-header"><h2>执行记录</h2><span class="small-label">${runs.length} 条记录</span></div><p class="micro muted">展开查看真实结果或错误。页面每分钟同步本地任务状态，也可手动刷新。</p>${runs.length ? runs.map(renderRun).join('') : empty('clock', '还没有发生的事', '任务运行后，开始时间、完成状态和结果会保存在这里。')}</section></div>`;
}
async function taskAction(id, operation) {
  const task = state.data.tasks.find(t => t.id === id);
  const key = `task:${id}`;
  if (!task || task.running || state.busy.has(key)) return;
  state.busy.add(key);
  renderPage();
  try {
    if (operation === 'run') {
      const { run } = await api(`/tasks/${endpointId(id)}/run`, 'POST');
      if (run) state.data.runs = [run, ...state.data.runs.filter(r => r.id !== run.id)];
      const status = runStatus(run?.status);
      toast(`任务运行${status[0]}，可在执行记录中查看结果。`, status[1] === 'danger' ? 'error' : 'success');
    } else {
      const { task: updated } = await api(`/tasks/${endpointId(id)}`, 'PUT', { enabled: !task.enabled });
      state.data.tasks = state.data.tasks.map(t => t.id === id ? updated : t);
      toast(updated.enabled ? '任务已启用。' : '任务已停用。');
    }
  } catch (error) { toast(error.message, 'error'); }
  finally { state.busy.delete(key); await refreshData({ silent: true }); }
}

const MODEL_SETTING_KEYS = ['baseUrl','model','apiKey','clearApiKey','musicToolMode','intentMode'];
function modelSettingsDirty() {
  const draft=state.settingsDraft,saved=state.data.settings;
  return Boolean(draft && (draft.baseUrl.trim()!==saved.baseUrl || draft.model.trim()!==saved.model || draft.musicToolMode!==(saved.musicToolMode??'tags') || draft.intentMode!==(saved.intentMode??'legacy') || draft.apiKey || draft.clearApiKey));
}
function settingsDirtyFromDraft() {
  return modelSettingsDirty()
    || ['memoryMessageThreshold','memoryIntervalHours','memoryBudget','agentMaxSteps','agentDuplicateThreshold','agentFailureThreshold','criticMaxRetries'].some(key=>Number(state.settingsDraft[key])!==state.data.settings[key])
    || state.settingsDraft.agentSecurityLevel !== (state.data.settings.agentSecurityLevel ?? 'standard')
    || (state.settingsDraft.criticEnabled === true || state.settingsDraft.criticEnabled === 'true') !== (state.data.settings.criticEnabled ?? true)
    || (state.settingsDraft.agentSystemPrompt ?? '') !== (state.data.settings.agentSystemPrompt ?? '')
    || (state.settingsDraft.userAvatar ?? '') !== (state.data.settings.userAvatar ?? '');
}
function syncUserAvatarSettingsUI() {
  if (!state.settingsDraft) return;
  const avatar = String(state.settingsDraft.userAvatar || '').trim();
  const preview = $('#settings-user-avatar-preview');
  if (preview) preview.innerHTML = renderUserAvatar('avatar-preview-lg', avatar);
  $$('[data-action="pick-user-avatar"]').forEach(btn => {
    const active = btn.dataset.id === avatar;
    btn.classList.toggle('is-selected', active);
    btn.setAttribute('aria-pressed', String(active));
  });
  state.settingsDirty = settingsDirtyFromDraft();
  updateSettingsActions();
}
function modelTestLabel() {
  if(state.testBusy)return '正在测试…';
  if(!modelSettingsDirty())return '测试已保存的连接';
  return state.settingsDraft.clearApiKey ? '清除密钥并测试' : '保存并测试连接';
}
function modelTestHint() {
  return modelSettingsDirty() ? '点击后先保存本轮模型配置，再发送一次连接测试；记忆设置单独保存。' : '测试会发送一条请求到已保存的模型服务。';
}
function keyIntentHint() {
  return state.settingsDraft.clearApiKey ? '已选择清除本机密钥，输入框中的新 Key 不会使用。若要使用新 Key，请取消勾选。' : '保存后 Key 只存放在本机，重启后自动恢复，不会发送到浏览器或提交到 Git。';
}
function updateSettingsActions() {
  const test=$('#settings-model-test');
  if(test){test.innerHTML=icon('play')+e(modelTestLabel());test.dataset.action=modelSettingsDirty()?'save-test-settings':'test-settings';}
  const testHint=$('#settings-model-test-hint');if(testHint)testHint.textContent=modelTestHint();
  const keyHint=$('#settings-key-hint');if(keyHint){keyHint.textContent=keyIntentHint();keyHint.classList.toggle('inline-error',state.settingsDraft.clearApiKey);}
  const hint=$('.settings-actions > .muted');if(hint)hint.textContent=state.settingsDirty?'有尚未保存的修改；模型可在上方单独保存并测试':'配置来自本地服务';
}
function renderSettings() {
  initializeSettingsDraft();
  const s = state.settingsDraft;
  const apiKeySet = Boolean(state.data.settings.hasApiKey);
  return `${heading('设置', '配置模型、记忆、回复、媒体与邮件服务。', '应用设置', '<button type="button" class="button" data-guide-action="open">配置指南</button>')}${guidesUI.renderEntry()}
    <div class="settings-grid"><form id="settings-form"><section class="card settings-card"><h2><span class="section-number">01</span>模型连接</h2><div class="field"><label for="settings-baseUrl">Base URL <span>OpenAI 兼容服务地址</span></label><input id="settings-baseUrl" type="url" name="baseUrl" required maxlength="500" value="${e(s.baseUrl)}" placeholder="例如：https://api.openai.com/v1" autocomplete="off" spellcheck="false"><small>填写服务文档指定的基础地址，通常以 /v1 结尾。也支持本机部署的兼容服务。</small></div><div class="field"><label for="settings-model">模型名称</label><div class="field-row" style="align-items:center;gap:8px"><input id="settings-model" name="model" maxlength="160" list="settings-model-list" value="${e(s.model)}" placeholder="填写或选择服务商提供的模型 ID" autocomplete="off" spellcheck="false"><datalist id="settings-model-list">${state.availableModels.map(m => `<option value="${e(m)}"></option>`).join('')}</datalist>${button('获取可用模型', 'fetch-settings-models', { kind: 'small btn-scroll', iconName: 'refresh' })}</div></div><div class="field"><label for="settings-intentMode">聊天理解模式</label><select id="settings-intentMode" name="intentMode"><option value="legacy"${selected(s.intentMode, 'legacy')}>兼容模式</option><option value="semantic"${selected(s.intentMode, 'semantic')}>语义模式（试用）</option></select><small>语义模式先分析意图并检索，再生成回答，每轮通常调用模型两次。可随时切回兼容模式。</small></div><div class="field"><label for="settings-musicToolMode">点歌调用方式</label><select id="settings-musicToolMode" name="musicToolMode" aria-describedby="settings-musicToolMode-hint"><option value="tags"${selected(s.musicToolMode, 'tags')}>文本标签（兼容模式）</option><option value="native"${selected(s.musicToolMode, 'native')}>原生工具调用</option></select><small id="settings-musicToolMode-hint">默认使用文本标签，保留现有服务商行为。原生模式需模型支持 tools，每次点歌最多一次检索、两次模型请求；服务错误不会自动切换重试。歌曲始终点击才播放；普通连接测试不验证工具能力。</small></div><div class="field"><label for="settings-apiKey">API Key <span>${apiKeySet ? '服务端已有密钥，不会下发到页面' : '服务端尚无密钥，本地模型可不需要'}</span></label><input id="settings-apiKey" type="password" name="apiKey" maxlength="2000" value="${e(s.apiKey)}" placeholder="留空保留当前密钥" autocomplete="new-password" spellcheck="false"${disabled(s.clearApiKey)}><small id="settings-key-hint" class="${s.clearApiKey?'inline-error':''}">${e(keyIntentHint())}</small></div><label class="checkbox-label"><input id="settings-clearApiKey" name="clearApiKey" type="checkbox"${checked(s.clearApiKey)}>清除本机模型密钥（保存后生效）</label>${notice('空白密钥表示保持原值；清除后不会再使用环境变量中的模型 Key。', '', 'lock')}<div class="card-actions">${button('保存模型配置', 'save-model-settings', { iconName: 'check', busy: state.testBusy || state.settingsSaving })}${button(modelTestLabel(), modelSettingsDirty()?'save-test-settings':'test-settings', { iconName: 'play', busy: state.testBusy || state.settingsSaving, extra:'id="settings-model-test"' })}<span id="settings-model-test-hint" class="micro muted">${e(modelTestHint())}</span></div>${state.testResult ? `<div id="settings-model-result" class="${state.testResult.ok ? 'inline-success' : 'inline-error'}" role="status">${e(state.testResult.message || (state.testResult.ok ? '连接测试成功。' : '连接测试失败。'))}</div>` : ''}</section>
      <section class="card settings-card"><h2><span class="section-number">02</span>记忆设置</h2><div class="field-row"><div class="field"><label for="settings-memoryMessageThreshold">总结消息阈值 <span>条</span></label><input id="settings-memoryMessageThreshold" type="number" name="memoryMessageThreshold" required min="2" max="200" step="1" value="${e(s.memoryMessageThreshold)}"><small>会话中未总结的新消息达到该值时触发。</small></div><div class="field"><label for="settings-memoryIntervalHours">总结时间间隔 <span>小时</span></label><input id="settings-memoryIntervalHours" type="number" name="memoryIntervalHours" required min="1" max="720" step="1" value="${e(s.memoryIntervalHours)}"><small>有新消息且距上次总结达到该间隔时触发。</small></div></div><div class="field"><label for="settings-memoryBudget">每个角色的活跃记忆预算 <span>条</span></label><input id="settings-memoryBudget" type="number" name="memoryBudget" required min="10" max="5000" step="1" value="${e(s.memoryBudget)}"><small>超过预算时优先归档低分记忆。固定或处于保护期的条目可能使数量暂时超出预算，不会强制删除。</small></div></section>
      <section class="card settings-card"><h2><span class="section-number">03</span>Agent 推理与指令安全</h2><div class="field-row"><div class="field"><label for="settings-agentMaxSteps">最大推理思考轮数 <span>(0-100 轮)</span></label><input id="settings-agentMaxSteps" type="number" name="agentMaxSteps" required min="0" max="100" step="1" value="${e(s.agentMaxSteps ?? 20)}"><small>设置为 0 则关闭多轮循环推演；1～100 允许复杂任务深入思考与多步工具调用。</small></div><div class="field"><label for="settings-agentSecurityLevel">指令安全检测级别</label><select id="settings-agentSecurityLevel" name="agentSecurityLevel"><option value="standard"${selected(s.agentSecurityLevel, 'standard')}>标准模式（敏感/破坏性操作需同意）</option><option value="strict"${selected(s.agentSecurityLevel, 'strict')}>严格模式（所有工具调用均需确认）</option><option value="loose"${selected(s.agentSecurityLevel, 'loose')}>宽松模式（仅高危系统指令需确认）</option></select><small>写文件、删文档、执行终端命令等指令在实际运行前需人工审批确认。</small></div></div><div class="field-row"><div class="field"><label for="settings-agentDuplicateThreshold">连续调用熔断阈值 <span>次</span></label><input id="settings-agentDuplicateThreshold" type="number" name="agentDuplicateThreshold" required min="1" max="20" step="1" value="${e(s.agentDuplicateThreshold ?? 5)}"><small>检测到连续 5 次执行相同参数工具时触发熔断，防止陷入逻辑死循环。</small></div><div class="field"><label for="settings-agentFailureThreshold">连续失败阻断阈值 <span>次</span></label><input id="settings-agentFailureThreshold" type="number" name="agentFailureThreshold" required min="1" max="20" step="1" value="${e(s.agentFailureThreshold ?? 5)}"><small>工具调用连续异常 5 次时阻断重试，强制总结回答避免资源消耗。</small></div></div><div class="field-row"><div class="field"><label for="settings-criticEnabled">回答意图对齐审核器</label><select id="settings-criticEnabled" name="criticEnabled"><option value="true"${selected(String(s.criticEnabled ?? true), 'true')}>开启（回答后核验意图，未通过时自动反思）</option><option value="false"${selected(String(s.criticEnabled ?? true), 'false')}>关闭（直接输出候选回答，响应速度优先）</option></select><small>由独立 Critic 审核模型比对用户意图与工具事实，确保多目标任务不遗漏、数值准确。</small></div><div class="field"><label for="settings-criticMaxRetries">审核未通过时最大反思轮数 <span>(0-2 轮)</span></label><input id="settings-criticMaxRetries" type="number" name="criticMaxRetries" required min="0" max="2" step="1" value="${e(s.criticMaxRetries ?? 1)}"><small>审核判定不符合用户预期时，注入改进建议要求模型重思的上限轮数。</small></div></div><div class="field" style="margin-top:12px"><label for="settings-agentSystemPrompt">Agent 专属工作提示词 <span>选填 · 单聊 Agent 模式不再受陪伴人设语气影响</span></label><textarea id="settings-agentSystemPrompt" name="agentSystemPrompt" rows="3" maxlength="2000" placeholder="留空即使用内置「栖忆 Agent」高效干活提示词；也可补充你的固定工作偏好（例如：结论先行、代码给最小改动、先列风险点）">${e(s.agentSystemPrompt ?? '')}</textarea><small>仅作用于单聊「Agent」模式，陪伴模式与群聊仍保持各自人设不变。</small></div></section>
      <section class="card settings-card garden-controls garden-appearance-card" aria-label="外观与主题设置"><h2><span class="section-number">04</span>园林外观与主题</h2><div class="field"><label>界面风格 <span>可在新版园林与原有界面之间随时切换</span></label><div class="theme-options ui-style-options" role="group" aria-label="界面风格"><button type="button" class="button small inspector-btn btn-scroll" data-ui-style-select="v4" aria-pressed="true">新园林（v4）</button><button type="button" class="button small inspector-btn btn-scroll" data-ui-style-select="classic" aria-pressed="false">原有风格</button></div><small>「新园林（v4）」采用花窗隔扇、多宝阁看板、折扇工具栏与器物气泡；「原有风格」完整保留原版界面。</small></div><div class="field"><label>界面主题 <span>春园 / 秋庭 / 夜雨三套配色</span></label><div class="theme-options garden-theme-cards" role="group" aria-label="界面主题"><button type="button" class="button small inspector-btn btn-leaf theme-card-btn" data-garden-theme-select="spring" aria-pressed="true"><span class="theme-mini-window" aria-hidden="true"><svg viewBox="0 0 64 64"><rect width="64" height="64" fill="#d9e8e0"/><circle cx="48" cy="16" r="6" fill="#f7e7c2"/><path d="M0 44 Q18 28 36 37 T64 33 L64 64 L0 64 Z" fill="#2d5f53"/><circle cx="48" cy="26" r="2.8" fill="#d96b64"/></svg></span><span>春园</span></button><button type="button" class="button small inspector-btn btn-leaf theme-card-btn" data-garden-theme-select="autumn" aria-pressed="false"><span class="theme-mini-window" aria-hidden="true"><svg viewBox="0 0 64 64"><rect width="64" height="64" fill="#f5e3c6"/><circle cx="46" cy="16" r="7" fill="#e69d52"/><path d="M0 44 Q20 28 38 37 T64 33 L64 64 L0 64 Z" fill="#8f452c"/><circle cx="16" cy="22" r="4.5" fill="#c4442f"/></svg></span><span>秋庭</span></button><button type="button" class="button small inspector-btn btn-leaf theme-card-btn" data-garden-theme-select="night" aria-pressed="false"><span class="theme-mini-window" aria-hidden="true"><svg viewBox="0 0 64 64"><rect width="64" height="64" fill="#171d1e"/><circle cx="45" cy="16" r="7" fill="#f3dfb2"/><ellipse cx="17" cy="20" rx="4.5" ry="5.5" fill="#c74636" stroke="#efd298" stroke-width="0.8"/><path d="M0 46 Q20 34 38 41 T64 37 L64 64 L0 64 Z" fill="#2c5953"/></svg></span><span>夜雨</span></button></div><small>春园为暖宣青绿日间；秋庭为霜枫暖金傍晚；夜雨为黑漆螺钿暗色护眼。</small></div><div class="field"><label>动态与显示</label><div class="inspector-controls garden-setting-actions"><button type="button" class="button small inspector-btn btn-scroll" data-garden-action="scenes" aria-pressed="true">场景动画</button><button type="button" class="button small inspector-btn btn-scroll" data-garden-action="focus" aria-pressed="false">专注模式</button><button type="button" class="button small inspector-btn btn-scroll" data-garden-action="entrance">重播入场</button></div><small>控制场景动效播放与暂停；开启「专注模式」可隐藏侧边装饰并拓宽对话阅读区。</small></div></section>
      <section id="settings-user-avatar" class="card settings-card" aria-label="我的头像设置"><h2><span class="section-number">05</span>我的头像</h2><div class="field"><label for="settings-user-avatar-file">在对话和顶部栏显示你的头像 <span>支持本地图片、表情或留空显示「我」</span></label><div class="persona-avatar-editor"><div id="settings-user-avatar-preview" class="persona-avatar-preview-box">${renderUserAvatar('avatar-preview-lg', s.userAvatar)}</div><div class="persona-avatar-controls"><div class="persona-avatar-actions"><label class="button small file-select" for="settings-user-avatar-file">${icon('upload')}<span>上传图片</span><input id="settings-user-avatar-file" class="sr-only" type="file" accept="image/png,image/jpeg,image/webp,image/gif" aria-label="上传我的头像图片"></label><button type="button" class="button small" data-action="clear-user-avatar">恢复默认</button>${button('保存头像', 'save-user-avatar', { kind: 'small primary', iconName: 'check', busy: state.testBusy || state.settingsSaving })}</div><div class="persona-avatar-presets" role="group" aria-label="快捷用户头像">${USER_AVATAR_PRESETS.map(emoji => `<button type="button" class="avatar-preset-chip${(s.userAvatar || '') === emoji ? ' is-selected' : ''}" data-action="pick-user-avatar" data-id="${e(emoji)}" aria-pressed="${(s.userAvatar || '') === emoji ? 'true' : 'false'}" title="设为 ${e(emoji)} 头像">${e(emoji)}</button>`).join('')}</div></div></div><small>点击对话中的自己头像或右上角个人头像，都会直接来到这里。</small></div></section>
      ${errorHTML(state.settingsError)}<div class="settings-actions"><span class="muted">${state.settingsDirty ? '有尚未保存的修改；模型可在上方单独保存并测试' : '配置来自本地服务'}</span><button type="submit" class="button primary"${disabled(state.settingsSaving || state.testBusy)}>${state.settingsSaving ? '<span class="spinner"></span>' : icon('check')}${state.settingsSaving ? '正在保存…' : '保存设置'}</button></div></form>
    <section id="settings-tts-card" class="card settings-card" aria-label="云端声音复刻与语音播报设置">
      <h2><span class="section-number">06</span>云端声音复刻与语音播报 (TTS)</h2>
      <p class="small muted">预设支持硅基流动 CosyVoice2、MiniMax 海螺语音、Fish Audio 与 OpenAI 兼容接口。在对应服务商上传你的参考干声获取音色 ID 后，填入各角色的「专属复刻音色 ID」即可发出真实复刻语音。</p>
      <form id="tts-settings-form">
        <div class="field-row">
          <div class="field">
            <label for="tts-provider">语音服务商预设</label>
            <select id="tts-provider" name="provider">
              ${Object.values(ttsConfig().presets).map(p => `<option value="${e(p.id)}"${selected(ttsConfig().provider, p.id)}>${e(p.label)}</option>`).join('')}
            </select>
            <small>切换服务商会自动更新接口地址与推荐模型，之后可按需微调。</small>
          </div>
          <div class="field">
            <label for="tts-voiceMode">对话语音展示模式</label>
            <select id="tts-voiceMode" name="voiceMode">
              <option value="normal"${selected(ttsConfig().voiceMode, 'normal')}>普通模式（文字气泡 + 🔊 点播听语音）</option>
              <option value="voice_only"${selected(ttsConfig().voiceMode, 'voice_only')}>纯语音模式（微信绿色语音条 + 点按转文字）</option>
            </select>
            <small>也可在聊天顶栏右上角一键切换，随时在文字和微信语音条之间自由切换。</small>
          </div>
        </div>
        <div class="field">
          <label for="tts-baseUrl">语音接口地址 (Base URL)</label>
          <input id="tts-baseUrl" type="url" name="baseUrl" required maxlength="500" value="${e(ttsConfig().baseUrl)}" placeholder="https://api.siliconflow.cn/v1/audio/speech" autocomplete="off" spellcheck="false">
        </div>
        <div class="field-row">
          <div class="field">
            <label for="tts-model">语音模型 (Model)</label>
            <input id="tts-model" name="model" maxlength="160" value="${e(ttsConfig().model)}" placeholder="例如：FunAudioLLM/CosyVoice2-0.5B" autocomplete="off" spellcheck="false">
          </div>
          <div class="field">
            <label for="tts-speed">语速 <span>(0.5～2.0)</span></label>
            <input id="tts-speed" type="number" name="speed" min="0.5" max="2.0" step="0.05" value="${e(ttsConfig().speed)}">
          </div>
        </div>
        <div class="field">
          <label for="tts-defaultVoice">全局默认音色 ID <span>未设置专属音色的角色将使用此项</span></label>
          <input id="tts-defaultVoice" name="defaultVoice" maxlength="240" value="${e(ttsConfig().defaultVoice)}" placeholder="硅基流动填 speech:xxx / MiniMax 填 voice_id / Fish 填 reference_id" autocomplete="off" spellcheck="false">
        </div>
        <div class="field">
          <label for="tts-apiKey">TTS API Key <span>${ttsConfig().hasApiKey ? '本机已保存语音密钥，不会下发到页面' : '尚未配置语音密钥'}</span></label>
          <input id="tts-apiKey" type="password" name="apiKey" maxlength="2000" value="" placeholder="${ttsConfig().hasApiKey ? '留空保持已保存的语音密钥' : '填写所选语音服务商的 API Key'}" autocomplete="new-password" spellcheck="false">
          <small>密钥单独加密存放在本机 <code>data/tts-key.local</code>，绝不写入数据库或备份文件。</small>
        </div>
        <label class="checkbox-label"><input id="tts-autoPlay" name="autoPlay" type="checkbox"${checked(ttsConfig().autoPlay)}>收到新回复后自动发声播报</label>
        <label class="checkbox-label"><input id="tts-clearApiKey" name="clearApiKey" type="checkbox">清除本机已保存的 TTS 密钥</label>
        <div class="card-actions" style="margin-top:12px">
          ${button(ttsState.saving ? '正在保存…' : '保存语音配置', 'save-tts-settings', { kind: 'primary small', iconName: 'check', busy: ttsState.saving || ttsState.testing })}
          ${button(ttsState.testing ? '合成试听中…' : '保存并试听发声', 'test-tts-settings', { kind: 'small btn-leaf', iconName: 'volume', busy: ttsState.saving || ttsState.testing })}
        </div>
        ${ttsState.testResult ? `<div id="settings-tts-result" class="${ttsState.testResult.ok ? 'inline-success' : 'inline-error'}" role="status">${e(ttsState.testResult.message)}</div>` : ''}
      </form>
    </section>
    <section id="settings-backup-card" class="card settings-card" aria-label="数据备份与恢复"><h2><span class="section-number">07</span>数据备份与恢复</h2><p class="small muted">将所有角色、关系、会话、摘录收藏、日记、长期记忆、文档与任务导出为单个 JSON 文件。</p>${notice('安全提示：导出的备份文件会自动剥离模型 API Key、TTS 语音密钥、SMTP 密码与媒体密钥，便于安心迁移或归档。', '', 'lock')}<div class="card-actions">${button('导出本地备份', 'export-workspace-backup', { kind: 'primary small', iconName: 'download' })}<label class="button small file-select">${icon('upload')}<span>导入恢复备份</span><input id="import-workspace-backup-file" type="file" accept=".json,application/json" style="display:none"></label></div></section>
    ${autonomyUI.renderCard()}
    ${socialUI.renderCard(state.data?.personas || [])}
    <aside class="card settings-aside"><div class="eyebrow">YOUR DATA, YOUR CHOICE</div><h3>安心，来自清楚的边界。</h3><div class="boundary-item"><strong>${icon('lock')}留在这台设备</strong><p>角色、会话、提取后的文档、记忆与任务保存在本地 SQLite 中。本地存储不等于加密，请自行做好磁盘保护与备份。</p></div><div class="boundary-item"><strong>${icon('arrow')}何时发送到模型</strong><p>聊天、人物分析、记忆总结与 AI 任务会发送相应文本。聊天还可能携带相关知识片段和长期记忆，请只选择获准使用的内容。</p></div><div class="boundary-item"><strong>${icon('shield')}没有隐形的动作</strong><p>邮件由你填写收件人、预览并确认后才通过已配置的 SMTP 服务发送。AI 与定时任务不会自动发信。定时任务仅在本地服务运行时执行。</p></div><div class="boundary-item"><strong>${icon('leaf')}随时修正与遗忘</strong><p>模型可能误解你的意思。你可以查看记忆来源、修改、归档、恢复，或在明确确认后永久删除。</p></div></aside></div>`;
}
async function saveSettings({modelOnly=false,avatarOnly=false,notify=true}={}) {
  if (state.settingsSaving || state.testBusy) return false;
  const draft = { ...state.settingsDraft };
  const payload = avatarOnly
    ? { userAvatar: draft.userAvatar ?? '' }
    : {
        baseUrl: draft.baseUrl.trim(), model: draft.model.trim(), apiKey: draft.clearApiKey ? '' : draft.apiKey,
        musicToolMode: draft.musicToolMode, intentMode: draft.intentMode,
        clearApiKey: draft.clearApiKey, ...(!modelOnly ? {
          memoryMessageThreshold: Number(draft.memoryMessageThreshold),
          memoryIntervalHours: Number(draft.memoryIntervalHours),
          memoryBudget: Number(draft.memoryBudget),
          agentMaxSteps: Number(draft.agentMaxSteps),
          agentDuplicateThreshold: Number(draft.agentDuplicateThreshold),
          agentFailureThreshold: Number(draft.agentFailureThreshold),
          agentSecurityLevel: draft.agentSecurityLevel,
          criticEnabled: draft.criticEnabled === true || draft.criticEnabled === 'true',
          criticMaxRetries: Number(draft.criticMaxRetries ?? 1),
          agentSystemPrompt: String(draft.agentSystemPrompt ?? '').trim(),
          userAvatar: draft.userAvatar ?? ''
        } : {})
      };
  state.settingsSaving = true;
  state.settingsError = '';
  renderPage();
  try {
    const { settings } = await api('/settings', 'PUT', payload);
    state.data.settings = settings;
    state.testResult = null;
    // Keep edits made while saving; discard submitted secrets from frontend state after success.
    const current = state.settingsDraft;
    const keys = avatarOnly ? ['userAvatar'] : (modelOnly ? MODEL_SETTING_KEYS : Object.keys(draft));
    const unchanged = keys.every(key => current[key] === draft[key]);
    if (unchanged) {
      for(const key of keys)current[key]=key==='apiKey'?'':key==='clearApiKey'?false:settings[key];
    }
    else if (!avatarOnly) {
      if (current.apiKey === draft.apiKey) current.apiKey = '';
      if (current.clearApiKey === draft.clearApiKey) current.clearApiKey = false;
    }
    state.settingsDirty=settingsDirtyFromDraft();
    if(notify)toast(unchanged ? (avatarOnly ? '我的头像已保存。' : modelOnly?'模型配置已保存。不会自动发送模型测试。':'设置已保存。不会自动发送模型测试。') : '已保存提交时的设置，之后输入的修改仍待保存。');
    return true;
  } catch (error) {
    if(modelOnly)state.testResult={ok:false,message:error.message};
    else state.settingsError = error.message;
    return false;
  }
  finally { state.settingsSaving = false; renderPage(); }
}
async function testSettings({saveDraft=false}={}) {
  if (state.testBusy || state.settingsSaving) return;
  if(saveDraft){
    if(!state.settingsDraft.baseUrl.trim()||!state.settingsDraft.model.trim()){
      state.testResult={ok:false,message:'请填写 Base URL 和模型名称，再保存并测试连接。'};renderPage();return;
    }
    if(!await saveSettings({modelOnly:true,notify:false}))return;
    if(modelSettingsDirty()){
      state.testResult={ok:false,message:'保存期间模型配置又有修改，请再次点击保存并测试连接。'};renderPage();return;
    }
  }
  state.testBusy = true;
  state.testResult = null;
  renderPage();
  try { state.testResult = await api('/settings/test', 'POST'); }
  catch (error) { state.testResult = { ok: false, message: error.message }; }
  finally { state.testBusy = false; renderPage(); }
}

function field(id, label, control, hint = '') {
  return `<div class="field"><label for="${e(id)}">${e(label)}</label>${control}${hint ? `<small>${e(hint)}</small>` : ''}</div>`;
}
function openDialog(title, content, submitLabel, config) {
  if (dialogSaving) return;
  dialogState = config;
  dialog.innerHTML = `<div class="dialog-header"><h2 id="dialog-title">${e(title)}</h2><button type="button" class="icon-button" data-action="close-dialog" aria-label="关闭对话框">${icon('close')}</button></div><form id="editor-form" class="dialog-body"><fieldset>${content}</fieldset><div id="dialog-error" class="inline-error" role="alert" hidden></div><div class="dialog-footer"><button type="button" class="button" data-action="close-dialog">取消</button><button id="dialog-submit" type="submit" class="button ${config.type === 'confirm' ? 'danger' : 'primary'}">${e(submitLabel)}</button></div></form>`;
  if (!dialog.open) dialog.showModal();
  const firstControl = $('input:not([type="hidden"]):not([type="file"]), select, textarea', dialog);
  (firstControl || (config.type === 'confirm' ? $('[data-action="close-dialog"]', dialog) : $('#dialog-submit')))?.focus();
}
async function fileToAvatarDataUrl(file) {
  if (!file) throw new Error('请选择图片文件。');
  if (file.size > 8 * 1024 * 1024) throw new Error('头像图片大小不能超过 8 MB。');
  const mime = String(file.type || '').toLowerCase();
  const extOk = /\.(png|jpe?g|webp|gif)$/i.test(file.name || '');
  if (!['image/png', 'image/jpeg', 'image/webp', 'image/gif'].includes(mime) && !(mime === '' && extOk)) {
    throw new Error('头像仅支持 PNG、JPG、WebP 或 GIF 图片。');
  }
  if (mime === 'image/gif' && file.size <= 256 * 1024) {
    return new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(String(reader.result || ''));
      reader.onerror = () => reject(new Error('读取图片失败，请重试。'));
      reader.readAsDataURL(file);
    });
  }
  const url = URL.createObjectURL(file);
  try {
    const img = await new Promise((resolve, reject) => {
      const node = new Image();
      node.onload = () => resolve(node);
      node.onerror = () => reject(new Error('无法解析该图片文件，请更换图片。'));
      node.src = url;
    });
    const width = img.naturalWidth || img.width || 0;
    const height = img.naturalHeight || img.height || 0;
    if (!width || !height) throw new Error('图片尺寸无效。');
    const side = Math.min(width, height);
    const sx = Math.floor((width - side) / 2);
    const sy = Math.floor((height - side) / 2);
    const canvas = document.createElement('canvas');
    canvas.width = 160;
    canvas.height = 160;
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('浏览器不支持图片裁剪。');
    ctx.drawImage(img, sx, sy, side, side, 0, 0, 160, 160);
    let dataUrl = canvas.toDataURL('image/webp', 0.86);
    if (!dataUrl.startsWith('data:image/webp') || dataUrl.length > 360_000) {
      dataUrl = canvas.toDataURL('image/png');
    }
    if (dataUrl.length > 480_000) {
      canvas.width = 96;
      canvas.height = 96;
      ctx.drawImage(img, sx, sy, side, side, 0, 0, 96, 96);
      dataUrl = canvas.toDataURL('image/jpeg', 0.82);
    }
    if (dataUrl.length > 524288) throw new Error('头像压缩后仍超过限制，请换一张较简洁的图片。');
    return dataUrl;
  } finally {
    URL.revokeObjectURL(url);
  }
}
function syncPersonaAvatarPreview() {
  if (dialogState?.type !== 'persona') return;
  const input = $('#persona-avatar-input', dialog);
  const preview = $('#persona-avatar-preview', dialog);
  const nameInput = $('#persona-name', dialog);
  if (!input || !preview) return;
  const avatar = input.value.trim();
  const name = nameInput?.value.trim() || '栖';
  preview.innerHTML = renderPersonaAvatar({ name, avatar }, 'avatar-preview-lg');
  $$('[data-action="pick-persona-avatar"]', dialog).forEach(btn => {
    const selectedPreset = btn.dataset.id === avatar;
    btn.classList.toggle('is-selected', selectedPreset);
    btn.setAttribute('aria-pressed', String(selectedPreset));
  });
}
function openVaultDialog({ mode = 'unlock', presetId = '' } = {}) {
  const vaults = unlockedVaults();
  const hasStaged = Boolean(state.data?.vault?.hasStaged);
  const unlockedHtml = vaults.length ? `<div class="vault-slot-list" aria-label="已解锁密室">${vaults.map(v => `
    <div class="vault-slot-card">
      <div class="vault-slot-meta">
        <strong>${e(v.personaName)}</strong>
        <span class="micro muted">独立加密人设 · 独立知识库</span>
      </div>
      <div class="vault-slot-actions">
        ${button('对话', 'vault-enter-chat', { id: v.personaId, kind: 'small primary' })}
        ${button('知识库', 'open-vault-knowledge', { id: v.slotId, kind: 'small subtle' })}
        <a class="button small subtle" href="/api/vault/export?slotId=${encodeURIComponent(v.slotId)}" download="${e(v.slotId)}.vault.enc">导出给手机</a>
        ${button('改密码', 'open-vault-change-password', { id: v.slotId, kind: 'small subtle' })}
        ${button('锁定', 'lock-vault-slot', { id: v.slotId, kind: 'small subtle' })}
      </div>
    </div>
  `).join('')}<div class="form-actions" style="margin-top:4px">${button('一键全部锁定', 'lock-vault-all', { kind: 'small danger', iconName: 'lock' })}</div></div><hr class="vault-divider">` : '';

  const isSeal = mode === 'seal';
  const modeNotice = isSeal
    ? notice('首次启用该隐藏空间：请输入你为该 ID 设定的专属独立密码（4～128 位）。保存后将以 AES-256-GCM 静态加密落盘，并自动擦除明文暂存文件。', '', 'shield')
    : notice(hasStaged ? '输入隐藏空间 ID 与专属密码解锁。若该 ID 尚未设置首次密码，提交后会自动引导完成加密封存。' : '输入隐藏空间 ID 与对应独立密码，即可启动该隐藏人设及其独立加密知识库。密码不写入数据库，锁定或重启后自动隐身。', '', 'lock');

  const switchAction = isSeal
    ? `<div style="margin-top:8px">${button('返回已有密室解锁', 'vault-mode-unlock', { kind: 'subtle small' })}</div>`
    : (hasStaged ? `<div style="margin-top:8px">${button('首次设置密码并封存待启用密室', 'vault-mode-seal', { kind: 'subtle small' })}</div>` : '');

  openDialog(
    isSeal ? '私园密室 · 首次加密封存' : '私园密室 · 独立加密空间',
    `${unlockedHtml}${modeNotice}
     ${field('vault-id', '隐藏空间 ID', `<input id="vault-id" name="vaultId" required maxlength="60" value="${e(presetId)}" placeholder="输入隐藏空间 ID" autocomplete="off">`)}
     ${field('vault-password', isSeal ? '设置专属密码' : '专属密码', `<input id="vault-password" name="password" type="password" required minlength="4" maxlength="128" placeholder="${isSeal ? '设置 4～128 位独立密码' : '输入该 ID 对应的专属密码'}" autocomplete="off">`)}
     ${isSeal ? field('vault-password-confirm', '确认专属密码', `<input id="vault-password-confirm" name="confirmPassword" type="password" required minlength="4" maxlength="128" placeholder="再次输入确认密码" autocomplete="off">`) : ''}
     ${switchAction}`,
    isSeal ? '加密封存并启动' : '验证并启动',
    { type: isSeal ? 'vault-seal' : 'vault-unlock' }
  );
}
function openVaultChangePasswordDialog(slotId) {
  const item = unlockedVaults().find(v => v.slotId === slotId);
  if (!item) return;
  openDialog(
    `修改密室密码 · ${item.personaName}`,
    `${notice('修改密码会使用新密码重新执行 AES-256-GCM 加密覆盖磁盘密室文件。请牢记新密码，丢失后无法找回。', 'warning', 'shield')}
     ${field('vault-chg-id', '确认隐藏空间 ID', `<input id="vault-chg-id" name="vaultId" required maxlength="60" placeholder="输入该空间对应的登录 ID" autocomplete="off">`)}
     ${field('vault-chg-old', '当前密码', `<input id="vault-chg-old" name="currentPassword" type="password" required minlength="4" maxlength="128" autocomplete="off">`)}
     ${field('vault-chg-new', '新密码', `<input id="vault-chg-new" name="newPassword" type="password" required minlength="4" maxlength="128" autocomplete="off">`)}
     ${field('vault-chg-confirm', '确认新密码', `<input id="vault-chg-confirm" name="confirmPassword" type="password" required minlength="4" maxlength="128" autocomplete="off">`)}`,
    '确认修改并重加密',
    { type: 'vault-change-password', slotId }
  );
}
async function lockVaultScope(slotId = '') {
  purgeTtsCache();
  const lockedConvs = (state.data?.conversations || []).filter(c => c.isVault && (!slotId || c.vaultSlotId === slotId));
  const lockedPersonas = (state.data?.personas || []).filter(p => p.isVault && (!slotId || p.vaultSlotId === slotId));
  await api('/vault/lock', 'POST', slotId ? { slotId } : {});
  for (const c of lockedConvs) {
    state.messages.delete(c.id);
    state.messagePageMeta.delete(c.id);
    state.drafts.delete(c.id);
    state.attachments.delete(c.id);
    state.loadErrors.delete(c.id);
  }
  for (const p of lockedPersonas) {
    state.drafts.delete(`new:${p.id}`);
    state.drafts.delete(`new:chat:${p.id}`);
    state.drafts.delete(`new:agent:${p.id}`);
    state.attachments.delete(`new:${p.id}`);
    state.attachments.delete(`new:chat:${p.id}`);
    state.attachments.delete(`new:agent:${p.id}`);
    state.personaConversations.delete(p.id);
    state.personaConversations.delete(personaModeKey(p.id, 'chat'));
    state.personaConversations.delete(personaModeKey(p.id, 'agent'));
    if (state.personaId === p.id) { state.personaId = ''; state.conversationId = null; }
  }
  if (lockedPersonas.length || !slotId) {
    state.btwSeq = (state.btwSeq || 0) + 1;
    state.btwCard = null;
  }
  if (!slotId || state.knowledge.scope === slotId) {
    state.knowledge.scope = 'public';
    state.knowledge.result = null;
  }
  if (dialog.open && dialogState?.type?.startsWith('vault-')) dialog.close();
  await refreshData({ silent: true });
  toast(slotId ? '已锁定并隐藏该密室。' : '所有隐藏密室已锁定并清除内存痕迹。');
}
function openQuickModelSetup() {
  const settings = state.data.settings;
  openDialog('快捷配置模型', `${notice('你的聊天草稿会继续保留。保存只更新模型连接信息，不会自动测试或发送聊天内容。')}
    ${field('quick-model-baseUrl', '模型基础地址（Base URL）', `<input id="quick-model-baseUrl" name="baseUrl" type="url" required maxlength="500" value="${e(settings.baseUrl)}" placeholder="填写服务商提供的基础地址" autocomplete="off">`, '程序会自动追加 /chat/completions，不要重复填写该后缀。')}
    ${field('quick-model-name', '模型 ID', `<input id="quick-model-name" name="model" required maxlength="160" value="${e(settings.model)}" placeholder="填写服务商实际提供的模型 ID" autocomplete="off">`)}
    ${field('quick-model-key', '模型 API Key', `<input id="quick-model-key" name="apiKey" type="password" maxlength="2000" autocomplete="new-password" placeholder="${settings.hasApiKey ? '已配置，留空保留' : '无需认证的本机服务可留空'}">`, '保存到本机，重启后自动恢复；不要把密钥贴到聊天中。')}`, '保存快捷配置', { type: 'quick-model' });
}
function openPersonaEditor(persona, fromAnalysis = false) {
  const draft = persona || (fromAnalysis ? {
    name: state.analysis.resultTarget.slice(0, 60),
    description: typeof state.analysis.result.overview === 'string' ? state.analysis.result.overview.slice(0, 300) : '',
    systemPrompt: text(state.analysis.result.personaPrompt), tone: '', greeting: '', avatar: ''
  } : {});
  const currentAvatar = String(draft.avatar || '').trim();
  const avatarField = `<div class="field persona-avatar-field"><label for="persona-avatar-file">角色头像 <span>支持本地图片、表情或留空用首字</span></label>
    <div class="persona-avatar-editor">
      <div id="persona-avatar-preview" class="persona-avatar-preview-box">${renderPersonaAvatar({ name: draft.name, avatar: currentAvatar }, 'avatar-preview-lg')}</div>
      <div class="persona-avatar-controls">
        <div class="persona-avatar-actions">
          <label class="button small file-select" for="persona-avatar-file">${icon('upload')}<span>上传图片</span><input id="persona-avatar-file" class="sr-only" type="file" accept="image/png,image/jpeg,image/webp,image/gif" aria-label="上传角色头像图片"></label>
          <button type="button" class="button small" data-action="clear-persona-avatar">恢复默认</button>
        </div>
        <div class="persona-avatar-presets" role="group" aria-label="快捷表情头像">${AVATAR_PRESETS.map(emoji => `<button type="button" class="avatar-preset-chip${currentAvatar === emoji ? ' is-selected' : ''}" data-action="pick-persona-avatar" data-id="${e(emoji)}" aria-pressed="${currentAvatar === emoji ? 'true' : 'false'}" title="设为 ${e(emoji)} 头像">${e(emoji)}</button>`).join('')}</div>
      </div>
    </div>
    <input type="hidden" id="persona-avatar-input" name="avatar" value="${e(currentAvatar)}">
  </div>`;
  openDialog(persona ? '编辑角色' : fromAnalysis ? '把观察，写成一个角色' : '创建一位新伙伴', `${fromAnalysis ? notice('这是来自分析结果的可编辑草稿，尚未保存。名称与简介已按字段长度截取，完整分析仍在预览中。核对并调整提示词后，点击下方确认才会创建角色。') : ''}
    ${avatarField}
    ${field('persona-name', '角色名称', `<input id="persona-name" name="name" required maxlength="60" value="${e(draft.name)}" placeholder="给这位伙伴一个名字">`)}
    ${field('persona-description', '简介', `<textarea id="persona-description" name="description" maxlength="300" rows="2" placeholder="用一两句话介绍 TA…">${e(draft.description)}</textarea>`, '最多 300 个字符。')}
    ${field('persona-tone', '说话语气', `<input id="persona-tone" name="tone" maxlength="200" value="${e(draft.tone)}" placeholder="例如：温和、清晰，适度幽默">`)}
    <div class="field"><label for="persona-model">专属模型 <span>留空则使用全局模型${state.data.settings.model ? `（${e(state.data.settings.model)}）` : ''}</span></label>
      <div class="field-row" style="align-items:center;gap:8px"><input id="persona-model" name="model" maxlength="160" list="persona-model-list" value="${e(draft.model || '')}" placeholder="填写或选择模型 ID，例如 gpt-4o-mini" autocomplete="off" spellcheck="false"><datalist id="persona-model-list">${state.availableModels.map(m => `<option value="${e(m)}"></option>`).join('')}</datalist>${button('获取可用模型', 'fetch-persona-models', { kind: 'small btn-scroll', iconName: 'refresh' })}</div>
      <small>与全局设置共用同一 Base URL 与 API Key；单聊、群聊中该角色的回复都会使用此模型。</small></div>
    ${field('persona-voiceId', '专属复刻音色 ID (voiceId · 选填)', `<input id="persona-voiceId" name="voiceId" maxlength="240" value="${e(draft.voiceId || '')}" placeholder="硅基流动 speech:xxx / MiniMax voice_id / Fish reference_id" autocomplete="off" spellcheck="false">`, '留空则回退到「设置 → 云端语音」中的全局默认音色；隐藏密室角色的音色 ID 仅加密存放在密室文件内。')}
    ${field('persona-greeting', '开场白', `<textarea id="persona-greeting" name="greeting" maxlength="1000" rows="2" placeholder="第一次开始对话时，想对你说些什么？">${e(draft.greeting)}</textarea>`)}
    ${field('persona-systemPrompt', '人设系统提示词', `<textarea id="persona-systemPrompt" name="systemPrompt" class="large-textarea" required maxlength="8000" rows="6" placeholder="描述角色的身份、表达方式、回应偏好与边界…">${e(draft.systemPrompt)}</textarea>`, '最多 8000 个字符。人设会参与模型请求，但不能覆盖应用的隐私和安全边界。')}`, persona ? '保存修改' : '确认创建角色', { type: 'persona', id: persona?.id });
}
function openGroupChatDialog(conv = null) {
  const publicPersonas = (state.data?.personas || []).filter(p => !p.isVault);
  if (publicPersonas.length < 2) {
    toast('请先创建至少 2 位公共角色，再开启多角色群聊（加密密室角色仅支持私密单聊）。', 'info');
    return;
  }
  const existingIds = new Set(conv?.memberIds || []);
  const defaultIds = existingIds.size >= 2
    ? existingIds
    : new Set([publicPersonas.find(p => p.id === state.personaId)?.id || publicPersonas[0]?.id, publicPersonas.find(p => p.id !== (publicPersonas.find(x => x.id === state.personaId)?.id || publicPersonas[0]?.id))?.id].filter(Boolean));
  const maxTurns = Number(conv?.maxAutoTurns) || 3;
  const membersHtml = `<div class="group-member-check-grid" role="group" aria-label="选择参与角色">${publicPersonas.map(p => `
    <label class="group-member-check">
      <input type="checkbox" name="personaIds" value="${e(p.id)}"${checked(defaultIds.has(p.id))}>
      ${renderPersonaAvatar(p, 'mini')}
      <span class="group-member-check-info">
        <strong>${e(p.name)}</strong>
        <small>${e(p.tone || p.description || '无简介')}</small>
      </span>
    </label>
  `).join('')}</div>`;
  openDialog(conv ? '群聊设置' : '新建群聊 / 情景剧', `
    ${field('group-title', '群聊名称（选填）', `<input id="group-title" name="title" maxlength="100" value="${e(conv?.title || '')}" placeholder="留空将自动按在场角色命名">`)}
    <div class="field"><label>选择在场角色 <span>至少勾选 2 位</span></label>${membersHtml}</div>
    ${field('group-scenePrompt', '情景设定（选填）', `<textarea id="group-scenePrompt" name="scenePrompt" rows="3" maxlength="2000" placeholder="写下场景氛围、事件起因或人物关系，例如：江南雨夜茶馆闲坐；留空即为普通多人群聊…">${e(conv?.scenePrompt || '')}</textarea>`)}
    ${field('group-maxAutoTurns', '单轮最多接话人数', `<select id="group-maxAutoTurns" name="maxAutoTurns">
      <option value="1"${selected(1, maxTurns)}>1 人（克制精准）</option>
      <option value="2"${selected(2, maxTurns)}>2 人</option>
      <option value="3"${selected(3, maxTurns)}>3 人（推荐 · 自然互动）</option>
      <option value="4"${selected(4, maxTurns)}>4 人</option>
      <option value="5"${selected(5, maxTurns)}>5 人（热闹群聊）</option>
    </select>`, '场记会根据对话语境动态决定由 0～N 人依次接话，不会每次全员硬回。')}
    <div style="margin-top:8px">${button('设定角色间关系', 'open-relationships', { kind: 'small btn-scroll', iconName: 'users' })}</div>
  `, conv ? '保存群聊设置' : '创建并进入群聊', { type: 'group-chat', id: conv?.id || '' });
}
function openMemoryEditor(memory, defaultPersonaId = '') {
  const draft = memory || { personaId: defaultPersonaId || (state.memoryView === 'graph' ? state.graph.personaId : state.memoryRole !== 'all' ? state.memoryRole : state.personaId), category: 'fact', importance: .7, confidence: .8, source: 'manual', pinned: false };
  const triplesText = (draft.triples || []).map(t => `${t.subject.name} | ${t.predicate} | ${t.object.name}`).join('\n');
  const categories = { ...CATEGORIES };
  if (draft.category && !categories[draft.category]) categories[draft.category] = draft.category;
  openDialog(memory ? '修正一条记忆' : '留下一条重要的记忆', `${field('memory-personaId', '所属角色', `<select id="memory-personaId" name="personaId" required${disabled(Boolean(memory))}>${personaOptions(draft.personaId)}</select>`)}
    ${field('memory-content', '记忆内容', `<textarea id="memory-content" name="content" class="large-textarea" required maxlength="1000" rows="4" placeholder="记录一个清晰、具体、可确认的信息…">${e(draft.content)}</textarea>`, '最多 1000 个字符。')}
    ${field('memory-triples', '图谱关系（可选）', `<textarea id="memory-triples" name="triples" rows="3" maxlength="1800" placeholder="用户 | 喜欢 | 茉莉茶&#10;茉莉茶 | 属于 | 花茶">${e(triplesText)}</textarea>`, '每行：主体 | 关系 | 客体，最多 8 行；手动填写不调用模型。只改内容而未改关系时，旧关系将失效，需重新提取。新记忆留空表示待提取；清空已有关系表示确认无关系。')}
    ${field('memory-category', '类别', `<select id="memory-category" name="category">${Object.entries(categories).map(([value, label]) => `<option value="${e(value)}"${selected(value, draft.category)}>${e(label)}</option>`).join('')}</select>`)}
    ${field('memory-scope', '记忆作用域', `<select id="memory-scope" name="scope"><option value="persona"${selected('persona', draft.scope || 'persona')}>角色专属（仅当前角色陪伴/群聊可读）</option><option value="shared"${selected('shared', draft.scope || 'persona')}>全局共享（普通角色与 Agent 通用）</option><option value="agent"${selected('agent', draft.scope || 'persona')}>Agent 独立工作记忆（仅干活模式可读）</option></select>`, '密室人设自动锁定为密室独立记忆，不与主库互通。')}
    <div class="field-row">${field('memory-importance', '重要性 · 0 至 1', `<input id="memory-importance" name="importance" type="number" min="0" max="1" step="any" required value="${e(draft.importance)}">`)}${field('memory-confidence', '置信度 · 0 至 1', `<input id="memory-confidence" name="confidence" type="number" min="0" max="1" step="any" required value="${e(draft.confidence)}">`)}</div>
    ${field('memory-source', '来源 / 依据（由系统记录）', `<textarea id="memory-source" readonly rows="2">${e(draft.source === 'manual' ? '手动添加' : text(draft.source))}</textarea>`, '来源是原始记录，不会随内容编辑被覆盖。')}
    <label class="checkbox-label"><input id="memory-pinned" name="pinned" type="checkbox"${checked(draft.pinned)}>固定保留，不参与自动遗忘</label>${memory ? notice('保存修改会刷新最近确认时间。归档状态不会因编辑自动改变，可在列表中恢复。') : ''}`, memory ? '保存记忆' : '添加记忆', { type: 'memory', id: memory?.id, personaId: draft.personaId, triplesText, triples: draft.triples || [] });
}
function openTaskEditor(task) {
  const draft = task || { name: '', type: 'reminder', personaId: state.personaId, prompt: '', scheduleType: 'once', intervalMinutes: 60, enabled: true };
  openDialog(task ? '调整任务的节奏' : '给未来安排一件小事', `${field('task-name', '任务名称', `<input id="task-name" name="name" required maxlength="100" value="${e(draft.name)}" placeholder="例如：晚间整理、项目回顾">`)}
    <div class="field-row">${field('task-type', '任务类型', `<select id="task-type" name="type">${Object.entries(TASK_TYPES).map(([value, label]) => `<option value="${e(value)}"${selected(value, draft.type)}>${e(label)}</option>`).join('')}</select>`)}${field('task-personaId', '关联角色', `<select id="task-personaId" name="personaId">${personaOptions(draft.personaId, { blank: true })}</select>`)}</div>
    <div id="task-prompt-field" class="field"><label id="task-prompt-label" for="task-prompt">提醒内容</label><textarea id="task-prompt" name="prompt" rows="3" maxlength="8000" placeholder="写下需要提醒的内容，或交给 AI 的问题…">${e(draft.prompt)}</textarea></div>
    ${field('task-scheduleType', '调度方式', `<select id="task-scheduleType" name="scheduleType"><option value="once"${selected(draft.scheduleType, 'once')}>一次性 · 指定时间</option><option value="interval"${selected(draft.scheduleType, 'interval')}>固定间隔 · 按分钟重复</option></select>`)}
    <div class="field-row">${field('task-nextRunAt', '下次执行时间 · 本地时间', `<input id="task-nextRunAt" name="nextRunAt" type="datetime-local" required value="${e(localDateInput(draft.nextRunAt))}">`)}<div id="task-interval-field" class="field"><label for="task-intervalMinutes">重复间隔 · 分钟</label><input id="task-intervalMinutes" name="intervalMinutes" type="number" min="1" max="525600" step="1" value="${e(draft.intervalMinutes || 60)}"></div></div>
    <label class="checkbox-label"><input id="task-enabled" name="enabled" type="checkbox"${checked(draft.enabled)}>保存后启用此任务</label>${notice('时间会转换为 UTC 保存，并按本地时区显示。1440 分钟是固定 24 小时，不保证夏令时切换后的钟点。总结和 AI 提问会发送相关文本到已配置模型。')}`, task ? '保存任务' : '创建任务', { type: 'task', id: task?.id });
  updateTaskFields();
}
function updateTaskFields() {
  if (dialogState?.type !== 'task') return;
  const type = $('#task-type').value;
  const interval = $('#task-scheduleType').value === 'interval';
  $('#task-interval-field').hidden = !interval;
  $('#task-intervalMinutes').required = interval;
  $('#task-intervalMinutes').disabled = !interval;
  $('#task-personaId').required = type !== 'reminder';
  $('#task-personaId').disabled = type === 'reminder';
  $('#task-prompt-field').hidden = type === 'summarize';
  $('#task-prompt').required = type === 'prompt';
  $('#task-prompt-label').textContent = type === 'prompt' ? '交给 AI 的问题' : '提醒内容（可选，留空使用任务名称）';
}
function openSummaryDialog() {
  const personaId = state.memoryRole === 'all' ? state.personaId : state.memoryRole;
  openDialog('把对话整理为长期记忆', `${notice('将所选角色尚未总结的聊天内容发送至已配置的模型服务。单批最多处理 60 条消息，只有成功后才推进总结游标。')}${field('summary-personaId', '选择需要总结的角色', `<select id="summary-personaId" name="personaId" required>${personaOptions(personaId)}</select>`)}<p class="dialog-description">结果会报告实际处理的消息数与创建的记忆数。没有新消息时不会凭空生成记忆。</p>`, '确认并开始总结', { type: 'summary' });
}
function confirmDelete(type, id) {
  const collections = { document: 'documents', memory: 'memories', task: 'tasks' };
  const item = state.data[collections[type]].find(x => x.id === id);
  if (!item) return;
  const label = { document: '文档', memory: '记忆', task: '任务' }[type];
  const descriptions = {
    document: '删除后，此文档及对应知识分块将从知识库移除，但历史聊天中已保存的引用文字不会被改写。此操作无法撤销，需要时可重新导入。',
    memory: '这是永久删除，不是归档。删除后无法恢复；如果只是暂时不想在对话中引用，可以选择归档。',
    task: '删除后不再安排此任务的后续执行。此操作无法撤销。'
  };
  openDialog(`确认删除这条${label}？`, `<p class="plain-text">${e(type === 'memory' ? item.content : item.name)}</p><p class="dialog-description">${e(descriptions[type])}</p>`, `永久删除${label}`, { type: 'confirm', resource: collections[type], id, label });
}
async function submitDialog() {
  if (!dialogState || dialogSaving) return;
  const config = { ...dialogState };
  const form = $('#editor-form');
  const formData = new FormData(form);
  const values = Object.fromEntries(formData);
  const submit = $('#dialog-submit');
  const originalLabel = submit.textContent;
  dialogSaving = true;
  $('fieldset', form).disabled = true;
  $$('button', dialog).forEach(b => { b.disabled = true; });
  submit.innerHTML = '<span class="spinner" aria-hidden="true"></span>正在处理…';
  $('#dialog-error').hidden = true;
  try {
    let successMessage = '';
    if (config.type === 'quick-model') {
      if (!values.model.trim()) throw new Error('请填写模型 ID。');
      const { settings } = await api('/settings', 'PUT', { baseUrl: values.baseUrl.trim(), model: values.model.trim(), apiKey: values.apiKey });
      state.data.settings = settings;
      state.testResult = null;
      if (!state.settingsDirty) state.settingsDraft = null;
      else Object.assign(state.settingsDraft, { baseUrl: settings.baseUrl, model: settings.model, apiKey: '', clearApiKey: false });
      $('input[type="password"]', form).value = '';
      successMessage = '模型信息已保存。可先测试连接，再继续发送保留的第一句话。';
    } else if (config.type === 'persona') {
      const payload = { name: values.name.trim(), avatar: (values.avatar || '').trim(), description: values.description.trim(), tone: values.tone.trim(), greeting: values.greeting.trim(), systemPrompt: values.systemPrompt.trim(), model: (values.model || '').trim(), voiceId: (values.voiceId || '').trim() };
      if (!payload.name || !payload.systemPrompt) throw new Error('角色名称和系统提示词不能为空。');
      const { persona } = await api(config.id ? `/personas/${endpointId(config.id)}` : '/personas', config.id ? 'PUT' : 'POST', payload);
      if (config.id) state.data.personas = state.data.personas.map(p => p.id === config.id ? persona : p);
      else { state.data.personas.push(persona); if (!state.personaId) state.personaId = persona.id; }
      successMessage = config.id ? '角色已更新。' : `已创建角色「${persona.name}」。`;
    } else if (config.type === 'resumable-run') {
      const resumeLocal = values.resumeAt;
      const resumeIso = resumeLocal ? new Date(resumeLocal).toISOString() : undefined;
      const payload = {
        ...(resumeIso ? { resumeAt: resumeIso } : {}),
        modelOverride: (values.modelOverride || '').trim()
      };
      const res = await api(`/resumable-runs/${endpointId(config.id)}`, 'PUT', payload);
      if (state.data) state.data.resumableRuns = res.resumableRuns || [];
      successMessage = '断点恢复时间与模型设置已更新。';
    } else if (config.type === 'group-chat') {
      const personaIds = formData.getAll('personaIds').map(v => String(v));
      if (personaIds.length < 2) throw new Error('群聊至少需要选择 2 位角色。');
      const payload = {
        kind: 'group',
        title: values.title.trim(),
        personaIds,
        scenePrompt: values.scenePrompt.trim(),
        maxAutoTurns: Number(values.maxAutoTurns || 3)
      };
      const { conversation } = await api(config.id ? `/conversations/${endpointId(config.id)}` : '/conversations', config.id ? 'PUT' : 'POST', payload);
      if (config.id) state.data.conversations = state.data.conversations.map(c => c.id === config.id ? conversation : c);
      else {
        state.data.conversations.unshift(conversation);
        state.messages.set(conversation.id, []);
        state.conversationId = conversation.id;
        try { localStorage.setItem('qiyi-active-conversation', conversation.id); } catch {}
      }
      resetComposerState();
      successMessage = config.id ? '群聊设置已保存。' : `已进入群聊「${conversation.title}」。`;
    } else if (config.type === 'memory') {
      const payload = { personaId: values.personaId || config.personaId, content: values.content.trim(), category: values.category, scope: values.scope || 'persona', importance: Number(values.importance), confidence: Number(values.confidence), pinned: values.pinned === 'on' };
      if (!payload.content) throw new Error('记忆内容不能为空。');
      if (values.triples.trim() !== config.triplesText.trim()) {
        const lines = values.triples.split('\n').filter(line => line.trim());
        if (lines.length > 8) throw new Error('每条记忆最多填写 8 行关系。');
        const knownEntities = config.triples.flatMap(t => [t.subject, t.object]);
        const entity = name => ({ name, type: knownEntities.find(item => item.name === name)?.type || 'other' });
        payload.triples = lines.map(line => {
          const parts = line.split('|').map(part => part.trim());
          if (parts.length !== 3 || parts.some(part => !part)) throw new Error('每行关系请使用：主体 | 关系 | 客体。');
          return { subject: entity(parts[0]), predicate: parts[1], object: entity(parts[2]) };
        });
      }
      const { memory } = await api(config.id ? `/memories/${endpointId(config.id)}` : '/memories', config.id ? 'PUT' : 'POST', payload);
      if (config.id) state.data.memories = state.data.memories.map(m => m.id === config.id ? memory : m);
      else state.data.memories.unshift(memory);
      successMessage = config.id ? '记忆已更新。' : '新的记忆已保存。';
    } else if (config.type === 'task') {
      const nextRun = new Date(values.nextRunAt);
      if (Number.isNaN(nextRun.getTime())) throw new Error('请填写有效的本地执行时间。');
      const payload = { name: values.name.trim(), type: values.type, personaId: values.personaId || null, prompt: values.type === 'summarize' ? '' : values.prompt.trim(), scheduleType: values.scheduleType, intervalMinutes: values.scheduleType === 'interval' ? Number(values.intervalMinutes) : null, nextRunAt: nextRun.toISOString(), enabled: values.enabled === 'on' };
      if (!payload.name) throw new Error('任务名称不能为空。');
      if (payload.type !== 'reminder' && !payload.personaId) throw new Error('总结和 AI 提问任务需要关联一个角色。');
      if (payload.type === 'prompt' && !payload.prompt) throw new Error('请填写交给 AI 的问题。');
      const { task } = await api(config.id ? `/tasks/${endpointId(config.id)}` : '/tasks', config.id ? 'PUT' : 'POST', payload);
      if (config.id) state.data.tasks = state.data.tasks.map(t => t.id === config.id ? task : t);
      else state.data.tasks.unshift(task);
      successMessage = config.id ? '任务已更新。' : '任务已创建，请保持本地服务运行。';
    } else if (config.type === 'graph-extract') {
      const result = await api('/graph/extract', 'POST', { personaId: config.personaId });
      successMessage = `提取完成：处理 ${number(result.processed)} 条记忆，得到 ${number(result.relations)} 条关系，跳过 ${number(result.skipped)} 条，剩余 ${number(result.remaining)} 条待处理。`;
    } else if (config.type === 'summary') {
      const result = await api('/memories/summarize', 'POST', { personaId: values.personaId });
      successMessage = `总结完成：处理 ${number(result.processed)} 条消息，创建 ${number(result.created)} 条记忆。`;
    } else if (config.type === 'vault-unlock') {
      const vaultId = String(values.vaultId || '').trim();
      const password = String(values.password || '');
      if (!vaultId || !password) throw new Error('请输入隐藏空间 ID 和专属密码。');
      const res = await api('/vault/unlock', 'POST', { vaultId, password });
      if (res.needsSeal) {
        dialogSaving = false;
        dialog.close();
        openVaultDialog({ mode: 'seal', presetId: vaultId });
        toast('该隐藏空间尚未设置首次密码，请设置专属密码完成加密封存。', 'info');
        return;
      }
      dialogSaving = false;
      dialog.close();
      await refreshData({ silent: true, draw: false });
      if (res.persona?.id) {
        state.personaId = res.persona.id;
        state.knowledge.scope = res.slotId || 'public';
        selectPersona(res.persona.id);
        if (state.page !== 'chat') { location.hash = 'chat'; navigate('chat'); }
      }
      toast(`密室已解锁，已启动「${res.persona?.name || '隐藏角色'}」及其独立加密知识库。`);
      return;
    } else if (config.type === 'vault-seal') {
      const vaultId = String(values.vaultId || '').trim();
      const password = String(values.password || '');
      const confirmPassword = String(values.confirmPassword || '');
      if (!vaultId || !password) throw new Error('请输入隐藏空间 ID 和密码。');
      if (password !== confirmPassword) throw new Error('两次输入的密码不一致。');
      const res = await api('/vault/seal-staged', 'POST', { vaultId, password, confirmPassword });
      dialogSaving = false;
      dialog.close();
      await refreshData({ silent: true, draw: false });
      if (res.persona?.id) {
        state.personaId = res.persona.id;
        state.knowledge.scope = res.slotId || 'public';
        selectPersona(res.persona.id);
        if (state.page !== 'chat') { location.hash = 'chat'; navigate('chat'); }
      }
      toast(`已使用 AES-256-GCM 加密封存并启动「${res.persona?.name || '隐藏角色'}」，明文暂存已自动擦除。`);
      return;
    } else if (config.type === 'vault-change-password') {
      const vaultId = String(values.vaultId || '').trim();
      const currentPassword = String(values.currentPassword || '');
      const newPassword = String(values.newPassword || '');
      const confirmPassword = String(values.confirmPassword || '');
      if (newPassword !== confirmPassword) throw new Error('两次输入的新密码不一致。');
      await api('/vault/change-password', 'POST', { vaultId, currentPassword, newPassword, confirmPassword });
      successMessage = '密室密码已更新并重新加密落盘。';
    } else if (config.type === 'confirm') {
      await api(`/${config.resource}/${endpointId(config.id)}`, 'DELETE');
      state.data[config.resource] = state.data[config.resource].filter(item => item.id !== config.id);
      if (config.resource === 'documents') state.knowledge.result = null;
      successMessage = `${config.label}已删除。`;
    }
    dialogSaving = false;
    dialog.close();
    toast(successMessage);
    renderPage();
    void refreshData({ silent: true });
  } catch (error) {
    const errorBox = $('#dialog-error');
    errorBox.textContent = error.message;
    errorBox.hidden = false;
    errorBox.scrollIntoView({ block: 'nearest' });
  } finally {
    dialogSaving = false;
    if (dialog.open && $('#editor-form') === form) {
      $('fieldset', form).disabled = false;
      $$('button', dialog).forEach(b => { b.disabled = false; });
      submit.textContent = originalLabel;
      if (config.type === 'task') updateTaskFields();
    }
  }
}

$('#navigation').innerHTML = Object.entries(PAGES).map(([page, [name, symbol, ordinal]]) => `<a class="nav-item" href="#${page}" data-page="${page}" aria-label="${e(name)}" title="${e(name)}">${icon(symbol)}<span class="nav-label">${e(name)}</span><span class="nav-number" aria-hidden="true">${ordinal}</span></a>`).join('');
$('#refresh-button').addEventListener('click', async () => {
  await refreshData();
  if (state.page === 'chat' && state.conversationId && !state.sending) await loadConversation(state.conversationId);
});
window.addEventListener('hashchange', () => navigate(location.hash.slice(1)));
dialog.addEventListener('cancel', event => { if (dialogSaving) event.preventDefault(); });
dialog.addEventListener('close', () => {
  if (!dialog.open) {
    $$('input[type="password"]', dialog).forEach(input => { input.value = ''; });
    dialogState = null;
  }
});

document.addEventListener('click', async event => {
  const statusToggleBtn = event.target.closest('#toggle-chat-status') || event.target.closest('[data-action="toggle-chat-status"]');
  if (statusToggleBtn) {
    state.chatStatusOpen = !state.chatStatusOpen;
    try {
      sessionStorage.setItem('qiyi_chat_status_open', state.chatStatusOpen ? 'true' : 'false');
    } catch {}
    const drawer = document.getElementById('chat-status-drawer');
    const btn = document.getElementById('toggle-chat-status');
    if (drawer) {
      if (state.chatStatusOpen) {
        drawer.removeAttribute('hidden');
        drawer.classList.add('is-open');
      } else {
        drawer.setAttribute('hidden', '');
        drawer.classList.remove('is-open');
      }
    }
    if (btn) {
      btn.setAttribute('aria-expanded', state.chatStatusOpen ? 'true' : 'false');
      if (state.chatStatusOpen) {
        btn.classList.add('active');
      } else {
        btn.classList.remove('active');
      }
    }
    return;
  }

  const pickerDropdown = document.getElementById('persona-picker-dropdown');
  const clickedPickerTrigger = event.target.closest('#persona-picker-trigger');
  const clickedPickerItem = event.target.closest('.persona-picker-item[data-persona-id]');
  const clickedPickerGroupItem = event.target.closest('.persona-picker-item[data-group-conversation-id]');

  if (clickedPickerTrigger) {
    if (pickerDropdown) {
      const active = pickerDropdown.classList.toggle('is-active');
      clickedPickerTrigger.setAttribute('aria-expanded', active ? 'true' : 'false');
    }
    return;
  }

  if (clickedPickerGroupItem) {
    const groupId = clickedPickerGroupItem.dataset.groupConversationId;
    if (pickerDropdown) {
      pickerDropdown.classList.remove('is-active');
      document.getElementById('persona-picker-trigger')?.setAttribute('aria-expanded', 'false');
    }
    if (groupId && groupId !== state.conversationId) await openConversation(groupId);
    return;
  }

  if (clickedPickerItem) {
    const newId = clickedPickerItem.dataset.personaId;
    if (pickerDropdown) {
      pickerDropdown.classList.remove('is-active');
      document.getElementById('persona-picker-trigger')?.setAttribute('aria-expanded', 'false');
    }
    if (newId && (newId !== state.personaId || isGroupConversation())) {
      const select = document.getElementById('chat-persona');
      if (select) select.value = newId;
      selectPersona(newId);
    }
    return;
  }

  if (!event.target.closest('#persona-picker-dropdown')) {
    if (pickerDropdown?.classList.contains('is-active')) {
      pickerDropdown.classList.remove('is-active');
      document.getElementById('persona-picker-trigger')?.setAttribute('aria-expanded', 'false');
    }
  }

  if (!event.target.closest('.artifact-dropdown')) {
    $$('.artifact-menu.is-active').forEach(m => {
      m.classList.remove('is-active');
      m.closest('.artifact-dropdown')?.querySelector('[data-artifact-action="toggle-menu"]')?.setAttribute('aria-expanded', 'false');
    });
  }

  const previewActionBtn = event.target.closest('[data-artifact-preview-action]');
  if (previewActionBtn) {
    const action = previewActionBtn.dataset.artifactPreviewAction;
    const dialog = document.getElementById('artifact-preview-dialog');
    if (action === 'close') {
      dialog?.close();
      return;
    }
    const code = dialog?.dataset.code || '';
    const filename = dialog?.dataset.filename || 'file.txt';
    const ext = dialog?.dataset.ext || 'txt';
    const mime = ARTIFACT_MIME_MAP[ext] || 'text/plain; charset=utf-8';
    if (action === 'copy' && code) {
      try {
        await navigator.clipboard?.writeText(code);
        toast('代码已复制到剪贴板', 'info');
      } catch {
        toast('复制失败，请手动选择复制', 'error');
      }
    } else if (action === 'save' && code) {
      if (window.showSaveFilePicker) {
        try {
          const handle = await window.showSaveFilePicker({ suggestedName: filename });
          const writable = await handle.createWritable();
          await writable.write(code);
          await writable.close();
          toast(`已保存文件：${handle.name || filename}`, 'info');
          return;
        } catch (e) { if (e.name === 'AbortError') return; }
      }
      const blob = new Blob([code], { type: mime });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      toast(`已另存为/下载：${filename}`, 'info');
    }
    return;
  }

  const rwBtn = event.target.closest('[data-rw-action]');
  if (rwBtn) {
    const rwAction = rwBtn.dataset.rwAction;
    if (rwAction === 'submit-form') {
      const formEl = rwBtn.closest('.rw-form');
      if (!formEl || formEl.classList.contains('is-submitted')) return;
      if (state.sending) { toast('当前正在生成回复，请稍候再提交。', 'info'); return; }
      const composed = composeFormSubmission(formEl);
      if (!composed) { toast('请先至少选择一项或填写内容。', 'info'); return; }
      const formKey = formEl.dataset.rwFormKey;
      if (formKey) state.submittedWidgetForms.add(formKey);
      formEl.classList.add('is-submitted');
      rwBtn.disabled = true;
      rwBtn.textContent = '已发送选择';
      formEl.querySelectorAll('input, textarea').forEach(el => { el.disabled = true; });
      void executeChatTurn({ overrideContent: composed });
      return;
    }
    if (rwAction === 'download-svg' || rwAction === 'open-svg') {
      const img = rwBtn.closest('.rw-svg-card')?.querySelector('img.rw-svg-img');
      const src = img?.getAttribute('src') || '';
      const prefix = 'data:image/svg+xml;charset=utf-8,';
      if (!src.startsWith(prefix)) return;
      const svgText = decodeURIComponent(src.slice(prefix.length));
      const blob = new Blob([svgText], { type: 'image/svg+xml;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      if (rwAction === 'download-svg') {
        const a = document.createElement('a');
        a.href = url;
        a.download = 'diagram.svg';
        document.body.appendChild(a);
        a.click();
        a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
        toast('已下载 SVG 示意图', 'info');
      } else {
        window.open(url, '_blank', 'noopener,noreferrer');
        setTimeout(() => URL.revokeObjectURL(url), 60000);
      }
      return;
    }
  }

  const artifactBtn = event.target.closest('[data-artifact-action]');
  if (artifactBtn) {
    const action = artifactBtn.dataset.artifactAction;
    const card = artifactBtn.closest('.artifact-card');
    const code = card?.querySelector('.artifact-code code')?.textContent || '';
    const filename = card?.dataset.filename || 'file.txt';
    const ext = card?.dataset.ext || 'txt';
    const lang = card?.dataset.lang || 'code';
    const mime = ARTIFACT_MIME_MAP[ext] || 'text/plain; charset=utf-8';

    if (action === 'toggle-menu') {
      const dropdown = artifactBtn.closest('.artifact-dropdown');
      const menu = dropdown?.querySelector('.artifact-menu');
      const wasActive = menu?.classList.contains('is-active');
      $$('.artifact-menu.is-active').forEach(m => {
        m.classList.remove('is-active');
        m.closest('.artifact-dropdown')?.querySelector('[data-artifact-action="toggle-menu"]')?.setAttribute('aria-expanded', 'false');
      });
      if (menu && !wasActive) {
        menu.classList.add('is-active');
        artifactBtn.setAttribute('aria-expanded', 'true');
      } else {
        artifactBtn.setAttribute('aria-expanded', 'false');
      }
      return;
    }

    $$('.artifact-menu.is-active').forEach(m => {
      m.classList.remove('is-active');
      m.closest('.artifact-dropdown')?.querySelector('[data-artifact-action="toggle-menu"]')?.setAttribute('aria-expanded', 'false');
    });

    if (action === 'copy') {
      if (code) {
        try {
          if (navigator.clipboard?.writeText) {
            await navigator.clipboard.writeText(code);
          } else {
            const ta = document.createElement('textarea');
            ta.value = code;
            ta.style.position = 'fixed';
            ta.style.opacity = '0';
            document.body.appendChild(ta);
            ta.select();
            document.execCommand('copy');
            ta.remove();
          }
          const span = artifactBtn.querySelector('span');
          const orig = span ? span.textContent : '复制';
          if (span) span.textContent = '已复制！';
          artifactBtn.classList.add('is-copied');
          toast('代码已复制到剪贴板', 'info');
          setTimeout(() => {
            if (span) span.textContent = orig;
            artifactBtn.classList.remove('is-copied');
          }, 1800);
        } catch {
          toast('复制失败，请手动选择复制', 'error');
        }
      }
      return;
    }

    if (action === 'save') {
      if (!code) return;
      if (window.showSaveFilePicker) {
        try {
          const handle = await window.showSaveFilePicker({
            suggestedName: filename,
            types: [{
              description: `${ext.toUpperCase()} 文件 (*.${ext})`,
              accept: { [mime.split(';')[0]]: ['.' + ext] }
            }]
          });
          const writable = await handle.createWritable();
          await writable.write(code);
          await writable.close();
          toast(`文件已成功保存为：${handle.name || filename}`, 'info');
          return;
        } catch (err) {
          if (err.name === 'AbortError') return;
        }
      }
      try {
        const blob = new Blob([code], { type: mime });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = filename;
        document.body.appendChild(a);
        a.click();
        a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
        toast(`已另存为/下载文件：${filename}`, 'info');
      } catch {
        toast('保存文件失败，请尝试复制代码', 'error');
      }
      return;
    }

    if (action === 'open-tab') {
      if (!code) return;
      if (ext === 'html' || ext === 'svg') {
        const rawContent = ext === 'svg'
          ? `<!DOCTYPE html><html lang="zh-CN"><head><meta charset="utf-8"><title>${e(filename)}</title><style>html,body{margin:0;padding:0;width:100%;height:100%;display:flex;align-items:center;justify-content:center;background:#fff;overflow:auto;}svg{max-width:96vw;max-height:96vh;}</style></head><body>${code}</body></html>`
          : code;
        const shellHtml = `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8">
  <title>${e(filename)}</title>
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <style>
    html, body { margin: 0; padding: 0; width: 100%; height: 100%; overflow: hidden; background: #fff; }
    iframe { border: none; width: 100%; height: 100%; display: block; }
  </style>
</head>
<body>
  <iframe sandbox="allow-scripts allow-modals" referrerpolicy="no-referrer"></iframe>
  <script>
    const frame = document.querySelector('iframe');
    frame.srcdoc = ${JSON.stringify(rawContent)};
  <\/script>
</body>
</html>`;
        const blob = new Blob([shellHtml], { type: 'text/html; charset=utf-8' });
        const url = URL.createObjectURL(blob);
        window.open(url, '_blank', 'noopener,noreferrer');
        setTimeout(() => URL.revokeObjectURL(url), 60000);
        return;
      }
      const viewerHtml = `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8">
  <title>${e(filename)}</title>
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <style>
    body { margin: 0; background: #141f18; color: #e4ebd9; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, monospace; height: 100vh; display: flex; flex-direction: column; }
    header { display: flex; align-items: center; justify-content: space-between; padding: 12px 20px; background: #1c2720; border-bottom: 1px solid #2e4235; }
    .meta { display: flex; align-items: center; gap: 10px; font-weight: 600; font-size: 14px; }
    .badge { font-size: 11px; background: rgba(175, 240, 184, 0.15); color: #aff0b8; padding: 2px 8px; border-radius: 4px; font-family: monospace; }
    .btn { background: #26382c; color: #d1ddca; border: 1px solid #364d3d; border-radius: 6px; padding: 6px 14px; font-size: 12px; cursor: pointer; transition: 0.15s; }
    .btn:hover { background: #314738; color: #fff; }
    main { flex: 1; overflow: auto; padding: 20px; }
    pre { margin: 0; font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 13px; line-height: 1.6; white-space: pre; }
  </style>
</head>
<body>
  <header>
    <div class="meta">
      <span>${e(filename)}</span>
      <span class="badge">${e(ext.toUpperCase())}</span>
    </div>
    <div style="display:flex;gap:8px;">
      <button class="btn" onclick="navigator.clipboard.writeText(document.querySelector('code').textContent).then(()=>{this.textContent='已复制！';setTimeout(()=>this.textContent='复制代码',1500)})">复制代码</button>
      <button class="btn" onclick="window.print()">打印 / 另存为 PDF</button>
    </div>
  </header>
  <main>
    <pre><code>${e(code)}</code></pre>
  </main>
</body>
</html>`;
      const blob = new Blob([viewerHtml], { type: 'text/html; charset=utf-8' });
      const url = URL.createObjectURL(blob);
      window.open(url, '_blank', 'noopener,noreferrer');
      setTimeout(() => URL.revokeObjectURL(url), 60000);
      return;
    }

    if (action === 'open-preview') {
      openArtifactPreviewModal({ filename, ext, lang, code });
      return;
    }

    if (action === 'open-canvas') {
      state.activeCanvas = {
        filename,
        ext,
        lang,
        mime,
        code,
        mode: ['html', 'svg', 'md', 'markdown'].includes(ext) ? 'preview' : 'code'
      };
      renderPage();
      return;
    }

    if (action === 'open-share') {
      if (navigator.canShare && navigator.canShare({ files: [new File([code], filename, { type: mime })] })) {
        try {
          const file = new File([code], filename, { type: mime });
          await navigator.share({
            title: filename,
            text: `来自栖忆的文件产物：${filename}`,
            files: [file]
          });
          toast('已唤起系统分享/外部打开', 'info');
        } catch (err) {
          if (err.name !== 'AbortError') toast('分享失败', 'error');
        }
      } else {
        toast('当前浏览器环境不支持直接调用外部程序，可点击“另存为”保存至本地后用本地工具打开', 'info');
      }
      return;
    }
  }

  const control = event.target.closest('[data-action]');
  if (!control || control.disabled) return;
  const action = control.dataset.action;
  const id = control.dataset.id;
  try {
    if (action === 'close-dialog') { if (!dialogSaving) dialog.close(); return; }
    if (action === 'refresh') { await refreshData(); return; }
    if (!state.data) return;
    switch (action) {
      case 'switch-chat-mode': switchChatMode(control.dataset.mode); break;
      case 'toggle-companion-helper': {
        const next = state.data?.settings?.companionHelperEnabled === false;
        const res = await api('/settings', 'PUT', { companionHelperEnabled: next });
        if (state.data && res?.settings) state.data.settings = res.settings;
        toast(next ? '已开启陪伴小助手（支持轻工具与后台只读子代理）' : '已关闭陪伴小助手（恢复 0 工具纯聊）');
        renderPage();
        break;
      }
      case 'new-conversation': await newConversation(); break;
      case 'create-group-chat': {
        const picker = document.getElementById('persona-picker-dropdown');
        if (picker?.classList.contains('is-active')) {
          picker.classList.remove('is-active');
          document.getElementById('persona-picker-trigger')?.setAttribute('aria-expanded', 'false');
        }
        openGroupChatDialog();
        break;
      }
      case 'edit-group-chat': if (isGroupConversation()) openGroupChatDialog(currentConversation()); break;
      case 'toggle-narrator': state.narratorMode = !state.narratorMode; renderPage(); $('#chat-input')?.focus(); break;
      case 'mention-member': {
        const member = personaById(id);
        if (member) {
          if (state.composerHidden) showComposer({ pin: true });
          const input = $('#chat-input');
          if (input) {
            const tag = `@${member.name} `;
            const val = input.value;
            input.value = val ? (val.endsWith(' ') ? val + tag : `${val} ${tag}`) : tag;
            state.drafts.set(currentDraftKey(), input.value);
            state.draftVersions.set(currentDraftKey(), (state.draftVersions.get(currentDraftKey()) || 0) + 1);
            autoResizeTextarea(input);
            input.focus();
          }
        }
        break;
      }
      case 'continue-group-scene': await continueGroupScene(); break;
      case 'continue-group-speaker': await continueGroupScene(id); break;
      case 'conversation-history': showConversationHistory(true); break;
      case 'history-filter': state.historyFilter = id === 'group' ? 'group' : 'current'; historyPage = 0; showConversationHistory(); break;
      case 'history-previous': historyPage--; showConversationHistory(); break;
      case 'history-next': historyPage++; showConversationHistory(); break;
      case 'open-conversation': if (dialogState?.type === 'history') dialog.close(); await openConversation(id); break;
      case 'response-settings': location.hash = 'settings'; requestAnimationFrame(() => $('.response-settings')?.scrollIntoView({ block: 'start' })); break;
      case 'remember-reply': { const message = (state.messages.get(state.conversationId) || []).find(m => String(m.id) === id); if (message) { openMemoryEditor(null, message.speakerPersonaId || ''); $('#memory-content').value = message.content.slice(0,1000); } break; }
      case 'reload-conversation': await loadConversation(state.conversationId); break;
      case 'load-older-messages': await loadOlderMessages(state.conversationId); break;
      case 'export-conversation': exportCurrentConversation(); break;
      case 'regenerate-message': {
        if (state.sending) { toast('正在生成回复，请稍后再试', 'info'); break; }
        const list = state.messages.get(state.conversationId) || [];
        const idx = list.findIndex(m => String(m.id) === id);
        if (idx > 0) {
          let prevUser = null;
          for (let i = idx - 1; i >= 0; i--) {
            if (list[i].role === 'user' && list[i].content) { prevUser = list[i]; break; }
          }
          if (prevUser) {
            const key = currentDraftKey();
            state.drafts.set(key, prevUser.content);
            state.draftVersions.set(key, (state.draftVersions.get(key) || 0) + 1);
            await sendMessage();
          }
        }
        break;
      }
      case 'copy-message': {
        const msg = (state.messages.get(state.conversationId) || []).find(m => String(m.id) === id);
        if (msg) {
          navigator.clipboard.writeText(String(msg.content || '').replace(/\s*\|\|\|\s*/g, '\n'));
          toast('已复制消息全文');
        }
        break;
      }
      case 'quote-message': {
        const msg = (state.messages.get(state.conversationId) || []).find(m => String(m.id) === id);
        if (msg) {
          if (state.composerHidden) showComposer({ pin: true });
          const input = $('#chat-input');
          if (input) {
            const sender = msg.role === 'user' ? (msg.origin === 'narrator' ? '旁白' : '我') : (messagePersona(msg, currentPersona())?.name || '伙伴');
            const lines = msg.content.trim().split('\n').map(l => `> ${l}`).join('\n');
            const quote = `> 【${sender}】\n${lines}\n\n`;
            input.value = quote + (input.value ? input.value : '');
            state.drafts.set(currentDraftKey(), input.value);
            autoResizeTextarea(input);
            input.focus();
            toast('已引用消息');
          }
        }
        break;
      }
      case 'jump-source': {
        const idx = control.dataset.sourceIndex;
        const article = control.closest('article.message');
        const details = article?.querySelector('details.evidence-group[data-detail^="sources-"]');
        if (details) {
          details.open = true;
          const target = details.querySelector(`.evidence-item[data-source-index="${CSS.escape(String(idx || ''))}"]`);
          if (target) {
            target.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
            target.classList.remove('is-highlighted');
            void target.offsetWidth;
            target.classList.add('is-highlighted');
          }
        }
        break;
      }
      case 'scroll-chat-bottom': {
        const list = $('#chat-messages');
        if (list) {
          list.scrollTo({ top: list.scrollHeight, behavior: 'smooth' });
          updateChatScrollButton(list);
        }
        break;
      }
      case 'hide-composer': hideComposer(); break;
      case 'show-composer': showComposer({ pin: true }); break;
      case 'remove-attachment': removeAttachment(id); break;
      case 'decide-approval': {
        const approved = control.dataset.decision === 'approve';
        await api('/chat/approve', 'POST', {
          ticketId: id,
          approved,
          reason: approved ? '用户点击允许执行' : '用户点击拒绝执行'
        });
        if (state.sending?.approvals) {
          const item = state.sending.approvals.find(t => t.id === id);
          if (item) item.status = approved ? 'approved' : 'rejected';
          state.sending.phase = 'thinking';
          state.sending.reasoning += `  ↳ 审批结果: ${approved ? '用户已允许执行' : '用户已拒绝执行'}\n`;
          patchLiveReply(state.sending);
        }
        toast(approved ? '已允许执行该指令' : '已拒绝执行该指令', approved ? 'info' : 'error');
        break;
      }
      case 'preview-attachment': {
        const att = currentAttachments().find(a => a.id === id);
        if (att) previewAttachmentDialog(att);
        break;
      }
      case 'preview-message-attachment': {
        const msgId = control.dataset.msgId;
        const attId = control.dataset.attId;
        const msg = (state.messages.get(state.conversationId) || []).find(m => String(m.id) === msgId);
        const att = msg?.attachments?.find(a => String(a.id || a.name) === attId);
        if (att) previewAttachmentDialog(att);
        break;
      }
      case 'open-global-search':
        openGlobalSearchModal({ api, personas: state.data?.personas || [], onJumpToMessage: jumpToConversationMessage });
        break;
      case 'open-mood-journal':
        openMoodJournalModal({
          api,
          personas: state.data?.personas || [],
          journals: state.data?.journals || [],
          activePersonaId: state.personaId,
          toast,
          onUpdated: list => { if (state.data) state.data.journals = list; }
        });
        break;
      case 'export-persona-card': {
        const persona = state.data?.personas?.find(p => p.id === id);
        if (persona) openPersonaCardExportDialog({ api, persona, toast });
        break;
      }
      case 'export-workspace-backup': {
        const backup = await api('/backup/export');
        const blob = new Blob([JSON.stringify(backup, null, 2)], { type: 'application/json; charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = `qiyi-backup-${new Date().toISOString().slice(0, 10)}.json`;
        a.click();
        setTimeout(() => URL.revokeObjectURL(url), 30000);
        toast('已导出不含密钥的本地工作台备份。');
        break;
      }
      case 'open-relationships':
        openRelationshipDialog({
          api,
          personas: state.data?.personas || [],
          relationships: state.data?.relationships || [],
          focusPersonaId: id || '',
          toast,
          onSaved: rels => {
            if (state.data) state.data.relationships = rels;
          }
        });
        break;
      case 'branch-message': {
        if (!state.conversationId || (state.sending && !state.sending.completed)) { toast('请先进入已创建的对话并等待回复结束后再开启分支', 'info'); break; }
        const res = await api(`/conversations/${endpointId(state.conversationId)}/branch`, 'POST', { upToMessageId: id });
        if (res?.conversation) {
          state.data.conversations = [res.conversation, ...(state.data.conversations || []).filter(c => c.id !== res.conversation.id)];
          if (Array.isArray(res.messages)) {
            markMessagesSeen(res.conversation.id, res.messages);
            state.messages.set(res.conversation.id, res.messages);
          }
          await openConversation(res.conversation.id);
          toast('已从该消息开启新分支');
        }
        break;
      }
      case 'switch-branch-conversation':
        if (id && id !== state.conversationId) await openConversation(id);
        break;
      case 'fetch-settings-models':
      case 'fetch-persona-models': {
        const isPersona = action === 'fetch-persona-models';
        const list = isPersona ? $('#persona-model-list', dialog) : $('#settings-model-list');
        const input = isPersona ? $('#persona-model', dialog) : $('#settings-model');
        control.disabled = true;
        try {
          const res = await api('/models');
          const models = Array.isArray(res.models) ? res.models : [];
          state.availableModels = models;
          if (list) list.innerHTML = models.map(m => `<option value="${e(m)}"></option>`).join('');
          toast(models.length ? `已获取 ${models.length} 个可用模型，点击输入框即可选择。` : '服务未返回模型列表，请手动填写模型 ID。', models.length ? 'success' : 'info');
          input?.focus();
        } finally { control.disabled = false; }
        break;
      }
      case 'create-persona': openPersonaEditor(); break;
      case 'edit-persona': openPersonaEditor(state.data.personas.find(p => p.id === id)); break;
      case 'open-persona-profile':
        pendingHighlight = id ? { selector: `.persona-card[data-persona-card="${CSS.escape(id)}"]`, until: Date.now() + 800 } : null;
        if (state.page !== 'personas') { location.hash = 'personas'; navigate('personas'); }
        else if (pendingHighlight) focusHighlightCard(pendingHighlight.selector);
        break;
      case 'open-vault-dialog': openVaultDialog(); break;
      case 'vault-mode-seal': {
        const curId = $('#vault-id', dialog)?.value?.trim() || '';
        dialog.close();
        openVaultDialog({ mode: 'seal', presetId: curId });
        break;
      }
      case 'vault-mode-unlock': {
        const curId = $('#vault-id', dialog)?.value?.trim() || '';
        dialog.close();
        openVaultDialog({ mode: 'unlock', presetId: curId });
        break;
      }
      case 'vault-enter-chat':
        if (dialog.open) dialog.close();
        if (id) {
          selectPersona(id);
          if (state.page !== 'chat') { location.hash = 'chat'; navigate('chat'); }
        }
        break;
      case 'open-vault-knowledge':
        if (dialog.open) dialog.close();
        state.knowledge.scope = id || 'public';
        state.knowledge.result = null;
        if (state.page !== 'knowledge') { location.hash = 'knowledge'; navigate('knowledge'); }
        else renderPage();
        break;
      case 'switch-knowledge-scope':
        state.knowledge.scope = id || 'public';
        state.knowledge.result = null;
        state.knowledge.error = '';
        renderPage();
        break;
      case 'open-vault-change-password':
        if (dialog.open) dialog.close();
        openVaultChangePasswordDialog(id);
        break;
      case 'lock-vault-slot': await lockVaultScope(id); break;
      case 'lock-vault-all': await lockVaultScope(''); break;
      case 'go-user-settings':
        pendingHighlight = { selector: '#settings-user-avatar', until: Date.now() + 800 };
        if (state.page !== 'settings') { location.hash = 'settings'; navigate('settings'); }
        else focusHighlightCard(pendingHighlight.selector);
        break;
      case 'pick-user-avatar':
        initializeSettingsDraft();
        state.settingsDraft.userAvatar = id || '';
        state.settingsError = '';
        syncUserAvatarSettingsUI();
        break;
      case 'clear-user-avatar':
        initializeSettingsDraft();
        state.settingsDraft.userAvatar = '';
        state.settingsError = '';
        syncUserAvatarSettingsUI();
        break;
      case 'save-user-avatar':
        await saveSettings({ avatarOnly: true });
        break;
      case 'pick-persona-avatar': {
        const input = $('#persona-avatar-input', dialog);
        if (input && dialogState?.type === 'persona') {
          input.value = id || '';
          const err = $('#dialog-error');
          if (err) err.hidden = true;
          syncPersonaAvatarPreview();
        }
        break;
      }
      case 'clear-persona-avatar': {
        const input = $('#persona-avatar-input', dialog);
        if (input && dialogState?.type === 'persona') {
          input.value = '';
          const err = $('#dialog-error');
          if (err) err.hidden = true;
          syncPersonaAvatarPreview();
        }
        break;
      }
      case 'chat-as-persona':
        selectPersona(id);
        if (location.hash !== '#chat') location.hash = 'chat'; else navigate('chat');
        break;
      case 'use-analysis': if (state.analysis.result) openPersonaEditor(null, true); break;
      case 'delete-document': confirmDelete('document', id); break;
      case 'memory-view-list': state.memoryView = 'list'; renderPage(); break;
      case 'memory-view-bookmarks': state.memoryView = 'bookmarks'; renderPage(); break;
      case 'toggle-bookmark': {
        if (!id) break;
        const res = await api('/bookmarks', 'POST', { messageId: Number(id) });
        if (state.data) state.data.bookmarks = res.bookmarks || [];
        toast(res.bookmarked ? '已加入摘录收藏。' : '已取消收藏。');
        renderPage();
        break;
      }
      case 'jump-bookmark': {
        const bm = (state.data?.bookmarks || []).find(b => b.id === id);
        if (bm) await jumpToConversationMessage(bm.conversationId, bm.messageId);
        break;
      }
      case 'edit-bookmark-note': {
        const bm = (state.data?.bookmarks || []).find(b => b.id === id);
        if (bm) {
          openBookmarkNoteDialog({
            bookmark: bm,
            api,
            toast,
            onSaved: list => { if (state.data) state.data.bookmarks = list; renderPage(); }
          });
        }
        break;
      }
      case 'delete-bookmark': {
        const res = await api(`/bookmarks/${endpointId(id)}`, 'DELETE', {});
        if (state.data) state.data.bookmarks = res.bookmarks || [];
        toast('已移出摘录收藏。');
        renderPage();
        break;
      }
      case 'toggle-select-export':
        state.selectingForImage = !state.selectingForImage;
        if (!state.selectingForImage) state.selectedMessageIds.clear();
        renderPage();
        break;
      case 'select-all-messages': {
        const msgs = state.messages.get(state.conversationId) || [];
        state.selectedMessageIds = new Set(msgs.map(m => Number(m.id)));
        renderPage();
        break;
      }
      case 'open-long-image-preview': {
        const msgs = (state.messages.get(state.conversationId) || []).filter(m => state.selectedMessageIds.has(Number(m.id)));
        const activeTheme = document.documentElement.dataset.gardenTheme || 'spring';
        await openLongImageDialog({
          title: currentConversation()?.title || `${currentPersona()?.name || '栖忆'} · 对话摘录`,
          messages: msgs,
          personas: state.data?.personas || [],
          userAvatar: state.data?.settings?.userAvatar || '',
          initialTheme: ['spring', 'autumn', 'night'].includes(activeTheme) ? activeTheme : 'spring',
          toast
        });
        break;
      }
      case 'open-chat-url-clip': {
        const draftKey = currentDraftKey();
        openUrlClipDialog({
          api,
          saveToKnowledge: false,
          toast,
          onClipped: ({ clipped }) => {
            if (!clipped) return;
            const att = {
              id: typeof crypto?.randomUUID === 'function' ? crypto.randomUUID() : `clip-${Date.now()}`,
              name: clipped.fileName,
              format: 'md',
              type: 'text',
              size: new Blob([clipped.markdown]).size,
              lineCount: clipped.markdown.split('\n').length,
              charCount: clipped.markdown.length,
              content: clipped.markdown
            };
            setAttachments([...currentAttachments(draftKey), att], draftKey);
            renderPage();
          }
        });
        break;
      }
      case 'open-knowledge-url-clip': {
        openUrlClipDialog({
          api,
          saveToKnowledge: true,
          toast,
          onClipped: async ({ document: docItem }) => {
            if (docItem && state.data) state.data.documents.unshift(docItem);
            await refreshData({ silent: true });
          }
        });
        break;
      }
      case 'canvas-mode-preview':
        if (state.activeCanvas) { state.activeCanvas.mode = 'preview'; renderPage(); }
        break;
      case 'canvas-mode-code':
        if (state.activeCanvas) { state.activeCanvas.mode = 'code'; renderPage(); }
        break;
      case 'canvas-copy':
        if (state.activeCanvas) {
          navigator.clipboard.writeText(state.activeCanvas.code || '');
          toast('已复制画布内容');
        }
        break;
      case 'canvas-download':
        if (state.activeCanvas) {
          const blob = new Blob([state.activeCanvas.code || ''], { type: state.activeCanvas.mime || 'text/plain; charset=utf-8' });
          const url = URL.createObjectURL(blob);
          const a = document.createElement('a');
          a.href = url;
          a.download = state.activeCanvas.filename || 'canvas.txt';
          a.click();
          setTimeout(() => URL.revokeObjectURL(url), 30000);
          toast(`已下载 ${a.download}`);
        }
        break;
      case 'close-canvas':
        state.activeCanvas = null;
        renderPage();
        break;
      case 'trigger-slash-picker': {
        const input = $('#chat-input');
        if (input) {
          if (!input.value.trimStart().startsWith('/')) {
            input.value = '/';
            const key = currentDraftKey();
            state.drafts.set(key, '/');
            state.draftVersions.set(key, (state.draftVersions.get(key) || 0) + 1);
          }
          state.slashSelectedIndex = 0;
          syncSlashCommandUi();
          input.focus();
          input.setSelectionRange(input.value.length, input.value.length);
        }
        break;
      }
      case 'pick-slash-cmd':
        applySlashCommand(id);
        break;
      case 'close-btw-card':
        state.btwCard = null;
        renderPage();
        break;
      case 'memory-view-graph':
        state.memoryView = 'graph';
        state.graph.personaId = state.memoryRole !== 'all' ? state.memoryRole : state.graph.personaId || state.personaId;
        await loadGraph();
        break;
      case 'refresh-graph': await loadGraph(); break;
      case 'extract-graph': openGraphExtraction(); break;
      case 'create-memory': openMemoryEditor(); break;
      case 'edit-memory': openMemoryEditor(state.data.memories.find(m => m.id === id)); break;
      case 'pin-memory': { const m = state.data.memories.find(item => item.id === id); if (m) await updateMemory(id, { pinned: !m.pinned }); break; }
      case 'archive-memory': { const m = state.data.memories.find(item => item.id === id); if (m) await updateMemory(id, { status: m.status === 'active' ? 'archived' : 'active' }); break; }
      case 'delete-memory': confirmDelete('memory', id); break;
      case 'maintain-memories': await maintainMemories(); break;
      case 'summarize-memories': openSummaryDialog(); break;
      case 'resume-run-now': {
        const busyKey = `resume:${id}`;
        if (state.busy.has(busyKey)) break;
        state.busy.add(busyKey);
        renderPage();
        try {
          const res = await api(`/resumable-runs/${endpointId(id)}/resume`, 'POST', {});
          if (state.data && Array.isArray(res.resumableRuns)) state.data.resumableRuns = res.resumableRuns;
          if (res.status === 'completed') {
            toast('断点任务已恢复并完成。', 'success');
            if (state.conversationId) await loadConversation(state.conversationId);
          } else if (res.status === 'paused_quota') {
            toast(`仍然受限流影响，已延后至 ${date(res.pausedRun?.resumeAt)} 自动继续。`, 'info');
          }
          await refreshData({ silent: true });
        } finally {
          state.busy.delete(busyKey);
          renderPage();
        }
        break;
      }
      case 'edit-resumable-run': {
        const run = (state.data?.resumableRuns || []).find(r => r.id === id);
        if (!run) break;
        openDialog('调整断点恢复计划', `
          ${field('resumable-resumeAt', '自动恢复时间 · 本地时间', `<input id="resumable-resumeAt" name="resumeAt" type="datetime-local" required value="${e(localDateInput(run.resumeAt))}">`)}
          ${field('resumable-modelOverride', '指定续跑模型（选填）', `<input id="resumable-modelOverride" name="modelOverride" maxlength="160" list="resumable-model-list" value="${e(run.modelOverride || '')}" placeholder="留空沿用原模型；可临时切换其他模型继续" autocomplete="off"><datalist id="resumable-model-list">${state.availableModels.map(m => `<option value="${e(m)}"></option>`).join('')}</datalist>`)}
        `, '保存调整', { type: 'resumable-run', id: run.id });
        break;
      }
      case 'cancel-resumable-run': {
        const res = await api(`/resumable-runs/${endpointId(id)}`, 'DELETE', {});
        if (state.data && Array.isArray(res.resumableRuns)) state.data.resumableRuns = res.resumableRuns;
        toast('已取消该断点任务。');
        renderPage();
        break;
      }
      case 'open-conversation-from-run':
        await jumpToConversationMessage(id, null);
        break;
      case 'create-task': openTaskEditor(); break;
      case 'edit-task': openTaskEditor(state.data.tasks.find(t => t.id === id)); break;
      case 'toggle-task': await taskAction(id, 'toggle'); break;
      case 'run-task': await taskAction(id, 'run'); break;
      case 'delete-task': confirmDelete('task', id); break;
      case 'test-settings': await testSettings(); break;
      case 'save-test-settings': await testSettings({saveDraft:true}); break;
      case 'save-model-settings': await saveSettings({modelOnly:true}); break;
      case 'save-tts-settings': await saveTtsSettings(); break;
      case 'test-tts-settings': await testTtsSettings(); break;
      case 'toggle-voice-mode': await toggleVoiceMode(); break;
      case 'play-tts':
        await playTtsSegment({
          key: control.dataset.ttsKey || '',
          text: control.dataset.ttsText || '',
          personaId: control.dataset.personaId || '',
          voiceId: control.dataset.voiceId || ''
        });
        break;
      case 'toggle-voice-text': {
        const key = control.dataset.ttsKey || '';
        if (key) {
          if (ttsState.revealedKeys.has(key)) ttsState.revealedKeys.delete(key);
          else ttsState.revealedKeys.add(key);
          renderPage();
        }
        break;
      }
      case 'stop-chat': if(state.sending && !state.sending.stopping){state.sending.stopping=true;state.sending.controller.abort();renderPage();} break;
      case 'quick-model-setup': if (!state.sending && !state.testBusy) openQuickModelSetup(); break;
      case 'resume-setup-chat': if (!state.testBusy) await sendMessage(); break;
      default: break;
    }
  } catch (error) { toast(error.message || '操作未能完成，请重试。', 'error'); }
});
document.addEventListener('submit', event => {
  const actions = { 'chat-form': sendMessage, 'analysis-form': analyze, 'knowledge-form': searchKnowledge, 'settings-form': saveSettings, 'tts-settings-form': saveTtsSettings, 'editor-form': submitDialog };
  const action = actions[event.target.id];
  if (!action) return;
  event.preventDefault();
  void action().catch(error => toast(error.message || '操作未能完成，请重试。', 'error'));
});
document.addEventListener('toggle',event=>{
  if(!event.target.matches?.('[data-live-reasoning]'))return;
  const reply=state.sending||state.streamFailures.get(currentDraftKey());
  if(reply)reply.reasoningOpen=event.target.open;
},true);

document.addEventListener('input', event => {
  const target = event.target;
  if (target.id === 'canvas-code-editor') {
    if (state.activeCanvas) state.activeCanvas.code = target.value;
    return;
  }
  if (target.id === 'chat-input') {
    const key=currentDraftKey();state.drafts.set(key,target.value);state.draftVersions.set(key,(state.draftVersions.get(key)||0)+1);
    state.slashSelectedIndex = 0;
    syncSlashCommandUi();
  }
  else if (target.id === 'analysis-target') state.analysis.target = target.value;
  else if (target.id === 'persona-name') syncPersonaAvatarPreview();
  else if (target.id === 'analysis-text') state.analysis.text = target.value;
  else if (target.id === 'knowledge-query') state.knowledge.query = target.value;
  else if (target.closest('#settings-form') && target.name) {
    state.settingsDraft[target.name] = target.type === 'checkbox' ? target.checked : target.value;
    state.settingsDirty = true;
    state.settingsDirty=settingsDirtyFromDraft();
    state.testResult=null;
    $('#settings-model-result')?.remove();
    if (target.name === 'clearApiKey') $('#settings-apiKey').disabled = target.checked;
    updateSettingsActions();
  }
});
document.addEventListener('change', event => {
  const target = event.target;
  if (target.id === 'chat-persona') selectPersona(target.value);
  else if (target.id === 'memory-role') { state.memoryRole = target.value; renderPage(); }
  else if (target.id === 'memory-status') { state.memoryStatus = target.value; renderPage(); }
  else if (target.id === 'bookmark-role') { state.bookmarkRole = target.value; renderPage(); }
  else if (target.matches?.('[data-select-message-id]')) {
    const mid = Number(target.dataset.selectMessageId);
    if (target.checked) state.selectedMessageIds.add(mid);
    else state.selectedMessageIds.delete(mid);
    const bar = $('.export-select-bar');
    if (bar) {
      const strong = bar.querySelector('strong');
      if (strong) strong.textContent = String(state.selectedMessageIds.size);
      const previewBtn = bar.querySelector('[data-action="open-long-image-preview"]');
      if (previewBtn) previewBtn.disabled = state.selectedMessageIds.size === 0;
    }
  }
  else if (target.id === 'graph-persona') { state.graph.personaId = target.value; void loadGraph(); }
  else if (target.id === 'graph-archived') { state.graph.includeArchived = target.checked; void loadGraph(); }
  else if (target.id === 'analysis-file') void readAnalysisFile(target.files[0]);
  else if (target.id === 'persona-avatar-file') {
    const file = target.files?.[0];
    target.value = '';
    if (file && dialogState?.type === 'persona') {
      void fileToAvatarDataUrl(file)
        .then(dataUrl => {
          const input = $('#persona-avatar-input', dialog);
          if (input) input.value = dataUrl;
          const err = $('#dialog-error');
          if (err) err.hidden = true;
          syncPersonaAvatarPreview();
        })
        .catch(error => {
          const err = $('#dialog-error');
          if (err) {
            err.textContent = error.message || '图片处理失败。';
            err.hidden = false;
          }
        });
    }
  }
  else if (target.id === 'settings-user-avatar-file') {
    const file = target.files?.[0];
    target.value = '';
    if (file) {
      void fileToAvatarDataUrl(file)
        .then(dataUrl => {
          initializeSettingsDraft();
          state.settingsDraft.userAvatar = dataUrl;
          state.settingsError = '';
          syncUserAvatarSettingsUI();
        })
        .catch(error => toast(error.message || '图片处理失败。', 'error'));
    }
  }
  else if (target.id === 'document-files') void uploadDocuments([...target.files]);
  else if (target.id === 'task-type' || target.id === 'task-scheduleType') updateTaskFields();
  else if (target.id === 'tts-provider') {
    const preset = ttsConfig().presets[target.value] || TTS_PRESET_FALLBACK[target.value];
    if (preset) {
      const urlInput = $('#tts-baseUrl');
      const modelInput = $('#tts-model');
      if (urlInput) urlInput.value = preset.baseUrl;
      if (modelInput) modelInput.value = preset.model;
    }
  }
  else if (target.id === 'tts-clearApiKey') {
    const keyInput = $('#tts-apiKey');
    if (keyInput) keyInput.disabled = target.checked;
  }
});
document.addEventListener('keydown', event => {
  if (event.key === 'Escape') {
    const slashPalette = document.getElementById('slash-palette');
    if (slashPalette && !slashPalette.hidden) {
      slashPalette.hidden = true;
      return;
    }
    if (state.btwCard) {
      state.btwCard = null;
      renderPage();
      return;
    }
    const pickerDropdown = document.getElementById('persona-picker-dropdown');
    if (pickerDropdown?.classList.contains('is-active')) {
      pickerDropdown.classList.remove('is-active');
      const trigger = document.getElementById('persona-picker-trigger');
      trigger?.setAttribute('aria-expanded', 'false');
      trigger?.focus();
      return;
    }
    if (!document.querySelector('dialog[open]') && state.sending && !state.sending.stopping) {
      state.sending.stopping = true;
      state.sending.controller.abort();
      renderPage();
    }
  } else if ((event.ctrlKey || event.metaKey) && !event.shiftKey && event.key.toLowerCase() === 'k') {
    event.preventDefault();
    if (state.data) {
      openGlobalSearchModal({ api, personas: state.data.personas || [], onJumpToMessage: jumpToConversationMessage });
    }
  } else if ((event.ctrlKey || event.metaKey) && event.shiftKey && event.key.toLowerCase() === 'l') {
    event.preventDefault();
    if (state.data && !document.querySelector('dialog[open]')) {
      openVaultDialog();
    }
  } else if ((event.ctrlKey || event.metaKey) && event.shiftKey && event.key.toLowerCase() === 'n') {
    if (state.page === 'chat' && state.personaId && !state.newConversationBusy && !document.querySelector('dialog[open]')) {
      event.preventDefault();
      void newConversation();
    }
  } else if (event.target.closest('.persona-picker-item') && (event.key === 'Enter' || event.key === ' ')) {
    event.preventDefault();
    event.target.closest('.persona-picker-item').click();
  }
  if (event.target.id === 'chat-input') {
    const slashPalette = document.getElementById('slash-palette');
    if (slashPalette && !slashPalette.hidden) {
      const items = [...slashPalette.querySelectorAll('.slash-item')];
      if (items.length && (event.key === 'ArrowDown' || event.key === 'ArrowUp')) {
        event.preventDefault();
        state.slashSelectedIndex = (state.slashSelectedIndex + (event.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length;
        syncSlashCommandUi();
        return;
      }
      if (items.length && (event.key === 'Tab' || (event.key === 'Enter' && !event.shiftKey && !event.isComposing))) {
        event.preventDefault();
        const chosen = items[Math.min(state.slashSelectedIndex, items.length - 1)]?.dataset?.id;
        if (chosen) applySlashCommand(chosen);
        return;
      }
    }
  }
  if (event.target.id === 'chat-input' && event.key === 'Enter' && !window.matchMedia('(pointer: coarse)').matches && !event.shiftKey && !event.isComposing && event.keyCode !== 229 && !event.ctrlKey && !event.metaKey && !event.altKey) {
    event.preventDefault();
    $('#chat-form')?.requestSubmit();
  }
});
main.addEventListener('dragover', event => {
  const zone = event.target.closest('#document-drop');
  if (zone) { event.preventDefault(); if (!state.knowledge.uploading) zone.classList.add('drag-over'); }
});
main.addEventListener('dragleave', event => {
  const zone = event.target.closest('#document-drop');
  if (zone && !zone.contains(event.relatedTarget)) zone.classList.remove('drag-over');
});
main.addEventListener('drop', event => {
  const zone = event.target.closest('#document-drop');
  if (zone) { event.preventDefault(); zone.classList.remove('drag-over'); void uploadDocuments([...event.dataTransfer.files]); }
});
// Only local reads are automatic. No model tests, analysis, or external requests run on load.
setInterval(() => {
  if (document.visibilityState === 'visible' && state.data && !state.refreshing && !dialogSaving && !state.sending && !state.newConversationBusy && !state.settingsSaving && !state.knowledge.uploading && state.busy.size === 0 && !mediaUI.isBusy() && !mailUI.isBusy() && !guidesUI.isBusy() && !petsUI.isBusy() && !chatStateUI.isBusy() && !responseUI.isBusy()) void refreshData({ silent: true, background: true });
}, 60_000);
renderPage();
void refreshData({ silent: true });
autonomyUI.connect();

// Drag and Drop & Paste handling for Chat
document.addEventListener('dragover', event => {
  const panel = document.getElementById('chat-panel');
  if (panel && event.dataTransfer?.types?.includes('Files')) {
    event.preventDefault();
    panel.classList.add('is-drag-over');
  }
});
document.addEventListener('dragleave', event => {
  const panel = document.getElementById('chat-panel');
  if (panel && (!event.relatedTarget || !panel.contains(event.relatedTarget))) {
    panel.classList.remove('is-drag-over');
  }
});
document.addEventListener('drop', event => {
  const panel = document.getElementById('chat-panel');
  if (panel) {
    panel.classList.remove('is-drag-over');
    if (event.dataTransfer?.files?.length && state.page === 'chat') {
      event.preventDefault();
      addFilesToChat(event.dataTransfer.files);
    }
  }
});

document.addEventListener('paste', event => {
  if (state.page !== 'chat') return;
  const target = event.target;
  if (target?.id === 'chat-input' || target?.closest('#chat-form')) {
    if (event.clipboardData?.files?.length) {
      event.preventDefault();
      addFilesToChat(event.clipboardData.files);
    }
  }
});

document.addEventListener('change', event => {
  if (event.target.id === 'chat-file-input' && event.target.files?.length) {
    addFilesToChat(event.target.files);
    event.target.value = '';
  } else if (event.target.id === 'import-persona-card-file' && event.target.files?.[0]) {
    const file = event.target.files[0];
    event.target.value = '';
    void file.text().then(async raw => {
      try {
        const parsed = JSON.parse(raw);
        const res = await api('/personas/import-card', 'POST', parsed);
        toast(`已导入角色「${res.persona?.name || '新角色'}」${res.importedMemories ? `（附带 ${res.importedMemories} 条记忆）` : ''}。`);
        await refreshData({ silent: true });
      } catch (err) {
        toast(err.message || '导入角色卡失败，请检查 JSON 格式。', 'error');
      }
    });
  } else if (event.target.id === 'import-workspace-backup-file' && event.target.files?.[0]) {
    const file = event.target.files[0];
    event.target.value = '';
    void file.text().then(raw => {
      try {
        const parsed = JSON.parse(raw);
        openBackupImportDialog({
          fileJson: parsed,
          api,
          toast,
          onRestored: async () => {
            state.messages.clear();
            state.conversationId = null;
            await refreshData({ silent: false });
          }
        });
      } catch {
        toast('无法解析备份 JSON 文件，请检查文件是否损坏。', 'error');
      }
    });
  }
});

document.addEventListener('input', event => {
  if (event.target.id === 'chat-input') {
    autoResizeTextarea(event.target);
  }
});
