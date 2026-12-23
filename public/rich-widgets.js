/**
 * QiYi Rich Widgets Renderer (zero-build native ESM).
 * Supports declarative fenced blocks inside chat messages:
 *   - ```svg          -> sanitized <img src="data:image/svg+xml;..."> inline diagram
 *   - ```qiyi-form    -> interactive radio / checkbox / textarea follow-up card
 *   - ```qiyi-card    -> summary / quota / pricing / metrics grid card
 *   - ```qiyi-status  -> status comparison / test report card
 *
 * Security invariants:
 *   - No eval(), no new Function(), no raw innerHTML injection from untrusted JSON/SVG.
 *   - SVG is rendered via <img> data URI after strict tag/attribute/URL sanitization.
 *   - External action URLs allow only http:// and https://.
 *   - Malformed or unvalidated JSON gracefully returns null so callers fall back to code blocks.
 */

const RICH_WIDGET_LANGS = new Set(['svg', 'qiyi-form', 'qiyi-card', 'qiyi-status']);

const escapeHTML = value => String(value ?? '').replace(/[&<>"']/g, char => ({
  '&': '&amp;',
  '<': '&lt;',
  '>': '&gt;',
  '"': '&quot;',
  "'": '&#39;',
}[char]));

const ALLOWED_TONES = new Set(['neutral', 'success', 'warning', 'danger', 'info']);
const ALLOWED_STATUS = new Set(['ok', 'fail', 'warn', 'info']);

export function normalizeWidgetLang(info) {
  const token = String(info || '').trim().split(/\s+/)[0].toLowerCase();
  if (token === 'xml+svg' || token === 'image/svg+xml') return 'svg';
  return RICH_WIDGET_LANGS.has(token) ? token : '';
}

export function isRichWidgetLang(info) {
  return Boolean(normalizeWidgetLang(info));
}

export function isSafeHttpUrl(raw) {
  if (typeof raw !== 'string') return false;
  const trimmed = raw.trim();
  if (!trimmed || trimmed.length > 2048) return false;
  try {
    const parsed = new URL(trimmed);
    return parsed.protocol === 'https:' || parsed.protocol === 'http:';
  } catch {
    return false;
  }
}

export function hashWidgetKey(input) {
  const str = String(input || '');
  let hash = 0x811c9dc5;
  for (let i = 0; i < str.length; i++) {
    hash ^= str.charCodeAt(i);
    hash = Math.imul(hash, 0x01000193);
  }
  return 'rw-' + (hash >>> 0).toString(16).padStart(8, '0');
}

function normalizeTone(tone, fallback = 'neutral') {
  const t = String(tone || '').trim().toLowerCase();
  if (t === 'ok' || t === 'pass' || t === 'passed' || t === 'free') return 'success';
  if (t === 'warn' || t === 'caution') return 'warning';
  if (t === 'error' || t === 'fail' || t === 'failed') return 'danger';
  return ALLOWED_TONES.has(t) ? t : fallback;
}

function normalizeStatus(status) {
  const s = String(status || '').trim().toLowerCase();
  if (s === 'success' || s === 'pass' || s === 'passed' || s === 'true') return 'ok';
  if (s === 'error' || s === 'failed' || s === 'danger' || s === 'false') return 'fail';
  if (s === 'warning' || s === 'pending' || s === 'skip' || s === 'skipped') return 'warn';
  return ALLOWED_STATUS.has(s) ? s : 'info';
}

function statusIconSvg(status) {
  if (status === 'ok') {
    return '<svg class="rw-status-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="m8.5 12.5 2.4 2.4 4.8-5.2"/></svg>';
  }
  if (status === 'fail') {
    return '<svg class="rw-status-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="m9 9 6 6m0-6-6 6"/></svg>';
  }
  if (status === 'warn') {
    return '<svg class="rw-status-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M10.3 3.9 2.4 18a2 2 0 0 0 1.7 3h15.8a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0Z"/><path d="M12 9v4m0 4h.01"/></svg>';
  }
  return '<svg class="rw-status-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 10v6m0-8h.01"/></svg>';
}

/**
 * Strictly sanitize an inline SVG string for safe static rendering via <img> data URI.
 * Rejects scripts, foreignObject, external resources, and inline event handlers.
 */
export function sanitizeInlineSvg(raw) {
  const input = String(raw || '').trim();
  if (!input) return { ok: false, reason: 'empty', svg: '' };
  if (input.length > 200_000) return { ok: false, reason: 'too_large', svg: '' };

  let s = input
    // Strip XML declarations, doctypes, comments
    .replace(/<\?xml[\s\S]*?\?>/gi, '')
    .replace(/<!DOCTYPE[\s\S]*?>/gi, '')
    .replace(/<!ENTITY[\s\S]*?>/gi, '')
    .replace(/<!--[\s\S]*?-->/g, '');

  const start = s.search(/<svg[\s>]/i);
  const end = s.toLowerCase().lastIndexOf('</svg>');
  if (start === -1 || end === -1 || end < start) {
    return { ok: false, reason: 'missing_svg_root', svg: '' };
  }
  s = s.slice(start, end + 6).trim();

  // Remove dangerous elements (paired and self-closing)
  const bannedTags = ['script', 'foreignobject', 'iframe', 'object', 'embed', 'link', 'meta', 'style', 'audio', 'video', 'image', 'use'];
  for (const tag of bannedTags) {
    if (tag === 'use') {
      // Allow local fragment <use href="#id"> only; strip external use refs below.
      continue;
    }
    const paired = new RegExp(`<\\s*${tag}\\b[\\s\\S]*?<\\s*\\/\\s*${tag}\\s*>`, 'gi');
    const single = new RegExp(`<\\s*${tag}\\b[^>]*\\/?>`, 'gi');
    s = s.replace(paired, '').replace(single, '');
  }

  // Strip all inline event handlers (on*="...", on*='...', on*=value)
  s = s.replace(/\s+on[a-z0-9_-]+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/gi, '');

  // Restrict href / xlink:href / src / data attributes to local #fragment only
  s = s.replace(/\s+((?:xlink:)?href|src|data|action|formaction)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/gi, (match, attr, dVal, sVal, uVal) => {
    const val = String(dVal ?? sVal ?? uVal ?? '').trim();
    const isRefAttr = /^(?:xlink:)?href$/i.test(attr);
    if (isRefAttr && /^#[a-zA-Z0-9._:-]+$/.test(val)) {
      return ` ${attr}="${val}"`;
    }
    return '';
  });

  // Neutralize any url(...) that doesn't point to a local fragment #id
  s = s.replace(/url\(\s*(?:"([^"]*)"|'([^']*)'|([^)]*))\s*\)/gi, (match, dVal, sVal, uVal) => {
    const val = String(dVal ?? sVal ?? uVal ?? '').trim();
    if (/^#[a-zA-Z0-9._:-]+$/.test(val)) return `url(${val})`;
    return 'none';
  });

  // Strip inline style attributes containing expression/import/javascript
  s = s.replace(/\s+style\s*=\s*(?:"([^"]*)"|'([^']*)')/gi, (match, dVal, sVal) => {
    const val = String(dVal ?? sVal ?? '');
    if (/javascript:|vbscript:|expression\s*\(|@import|url\s*\(\s*['"]?(?!#)/i.test(val)) {
      return '';
    }
    return match;
  });

  // Ensure xmlns is declared on the root <svg>
  s = s.replace(/^<svg\b([^>]*)>/i, (full, attrs) => {
    if (/\bxmlns\s*=/i.test(attrs)) return full;
    return `<svg xmlns="http://www.w3.org/2000/svg"${attrs}>`;
  });

  return { ok: true, reason: '', svg: s };
}

export function svgToDataUri(safeSvg) {
  return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(safeSvg);
}

function safeJsonParse(raw) {
  const trimmed = String(raw || '').trim();
  if (!trimmed) return null;
  try {
    const parsed = JSON.parse(trimmed);
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : null;
  } catch {
    return null;
  }
}

function renderLoadingPlaceholder(lang) {
  const labels = {
    svg: '正在绘制架构图…',
    'qiyi-form': '正在生成交互选项…',
    'qiyi-card': '正在生成摘要卡片…',
    'qiyi-status': '正在生成状态卡片…',
  };
  return (
    `<section class="rw-card rw-loading" data-rw-type="${escapeHTML(lang)}" aria-busy="true">` +
      '<div class="rw-loading-row">' +
        '<span class="rw-loading-dot" aria-hidden="true"></span>' +
        `<span>${escapeHTML(labels[lang] || '正在生成组件…')}</span>` +
      '</div>' +
      '<div class="rw-loading-bar" aria-hidden="true"></div>' +
      '<div class="rw-loading-bar is-short" aria-hidden="true"></div>' +
    '</section>'
  );
}

function renderBadge(badge) {
  if (!badge) return '';
  if (typeof badge === 'string') {
    const text = badge.trim();
    if (!text) return '';
    return `<span class="rw-badge rw-tone-neutral">${escapeHTML(text)}</span>`;
  }
  if (typeof badge === 'object' && badge.text) {
    const tone = normalizeTone(badge.tone, 'neutral');
    return `<span class="rw-badge rw-tone-${tone}">${escapeHTML(String(badge.text).trim())}</span>`;
  }
  return '';
}

function renderSvgWidget(code) {
  const result = sanitizeInlineSvg(code);
  if (!result.ok) return null;
  const dataUri = svgToDataUri(result.svg);
  const titleMatch = result.svg.match(/<title\b[^>]*>([\s\S]*?)<\/title>/i);
  const title = titleMatch ? titleMatch[1].replace(/\s+/g, ' ').trim().slice(0, 80) : '示意图';
  const key = hashWidgetKey(result.svg);
  return (
    `<figure class="rw-card rw-svg-card" data-rw-type="svg" data-rw-key="${key}">` +
      '<figcaption class="rw-svg-head">' +
        `<span class="rw-svg-title">${escapeHTML(title)}</span>` +
        '<div class="rw-svg-actions">' +
          '<button type="button" class="rw-mini-btn" data-rw-action="download-svg" title="下载 SVG 图片">下载</button>' +
          '<button type="button" class="rw-mini-btn" data-rw-action="open-svg" title="新标签查看原图">放大</button>' +
        '</div>' +
      '</figcaption>' +
      '<div class="rw-svg-stage">' +
        `<img class="rw-svg-img" src="${escapeHTML(dataUri)}" alt="${escapeHTML(title)}" loading="lazy">` +
      '</div>' +
    '</figure>'
  );
}

function normalizeFormOption(opt) {
  if (typeof opt === 'string') {
    const label = opt.trim();
    return label ? { label, value: label, description: '', checked: false } : null;
  }
  if (opt && typeof opt === 'object') {
    const label = String(opt.label ?? opt.value ?? '').trim();
    if (!label) return null;
    const value = String(opt.value ?? label).trim() || label;
    const description = String(opt.description || '').trim();
    return { label, value, description, checked: Boolean(opt.checked) };
  }
  return null;
}

function renderFormWidget(data, submittedKeys) {
  const rawFields = Array.isArray(data.fields) ? data.fields : [];
  const fields = rawFields.slice(0, 8).map((f, idx) => {
    if (!f || typeof f !== 'object') return null;
    const label = String(f.label || f.question || '').trim();
    if (!label) return null;
    const rawType = String(f.type || 'radio').toLowerCase();
    const type = rawType === 'checkbox' || rawType === 'multi' ? 'checkbox' : rawType === 'textarea' || rawType === 'text' ? 'textarea' : 'radio';
    if (type === 'textarea') {
      return {
        id: String(f.id || `field-${idx}`).replace(/[^a-zA-Z0-9_-]/g, ''),
        label,
        type,
        placeholder: String(f.placeholder || '请输入内容…').slice(0, 120),
        defaultValue: String(f.defaultValue || '').slice(0, 1000),
      };
    }
    const options = (Array.isArray(f.options) ? f.options : []).slice(0, 10).map(normalizeFormOption).filter(Boolean);
    if (!options.length) return null;
    if (type === 'radio' && !options.some(o => o.checked)) {
      options[0].checked = true;
    }
    return {
      id: String(f.id || `field-${idx}`).replace(/[^a-zA-Z0-9_-]/g, ''),
      label,
      type,
      options,
    };
  }).filter(Boolean);

  if (!fields.length) return null;

  const key = hashWidgetKey(JSON.stringify({ title: data.title || '', fields: fields.map(f => [f.label, f.type]) }));
  const isSubmitted = submittedKeys && typeof submittedKeys.has === 'function' ? submittedKeys.has(key) : false;
  const title = String(data.title || '').trim();
  const description = String(data.description || '').trim();
  const submitLabel = String(data.submitLabel || '继续').trim().slice(0, 40) || '继续';
  const disabledAttr = isSubmitted ? ' disabled' : '';

  const fieldsHtml = fields.map((f, fIdx) => {
    const groupName = `${key}-${fIdx}`;
    if (f.type === 'textarea') {
      return (
        `<div class="rw-form-group" data-rw-field-label="${escapeHTML(f.label)}" data-rw-field-type="textarea">` +
          `<label class="rw-form-label" for="${escapeHTML(groupName)}">${escapeHTML(f.label)}</label>` +
          `<textarea id="${escapeHTML(groupName)}" class="rw-form-textarea" rows="3" placeholder="${escapeHTML(f.placeholder)}"${disabledAttr}>${escapeHTML(f.defaultValue)}</textarea>` +
        '</div>'
      );
    }
    const role = f.type === 'radio' ? 'radiogroup' : 'group';
    const optsHtml = f.options.map((opt, oIdx) => {
      const checkedAttr = opt.checked ? ' checked' : '';
      return (
        `<label class="rw-choice">` +
          `<input type="${f.type}" name="${escapeHTML(groupName)}" value="${escapeHTML(opt.value)}"${checkedAttr}${disabledAttr}>` +
          '<span class="rw-choice-text">' +
            `<span class="rw-choice-label">${escapeHTML(opt.label)}</span>` +
            (opt.description ? `<span class="rw-choice-desc">${escapeHTML(opt.description)}</span>` : '') +
          '</span>' +
        '</label>'
      );
    }).join('');
    return (
      `<div class="rw-form-group" role="${role}" aria-label="${escapeHTML(f.label)}" data-rw-field-label="${escapeHTML(f.label)}" data-rw-field-type="${f.type}">` +
        `<div class="rw-form-label">${escapeHTML(f.label)}</div>` +
        `<div class="rw-choice-list">${optsHtml}</div>` +
      '</div>'
    );
  }).join('<div class="rw-divider"></div>');

  return (
    `<section class="rw-card rw-form${isSubmitted ? ' is-submitted' : ''}" data-rw-type="qiyi-form" data-rw-form-key="${key}">` +
      (title || description
        ? '<header class="rw-card-head">' +
            '<div class="rw-card-head-main">' +
              (title ? `<h4 class="rw-card-title">${escapeHTML(title)}</h4>` : '') +
              (description ? `<p class="rw-card-subtitle">${escapeHTML(description)}</p>` : '') +
            '</div>' +
            (isSubmitted ? '<span class="rw-badge rw-tone-success">已提交</span>' : '') +
          '</header>'
        : '') +
      `<div class="rw-form-body">${fieldsHtml}</div>` +
      '<div class="rw-form-footer">' +
        `<button type="button" class="rw-submit-btn" data-rw-action="submit-form"${disabledAttr}>${escapeHTML(isSubmitted ? '已发送选择' : submitLabel)}</button>` +
      '</div>' +
    '</section>'
  );
}

function renderCardWidget(data) {
  const title = String(data.title || '').trim();
  const rows = (Array.isArray(data.rows) ? data.rows : []).slice(0, 16).filter(r => r && (r.label != null || r.value != null));
  const metrics = (Array.isArray(data.metrics) ? data.metrics : []).slice(0, 8).filter(m => m && (m.label != null || m.value != null));
  const hero = data.hero && typeof data.hero === 'object' && data.hero.value != null
    ? { value: String(data.hero.value).trim(), label: String(data.hero.label || '').trim() }
    : null;
  if (!title && !rows.length && !metrics.length && !hero) return null;

  const subtitle = String(data.subtitle || '').trim();
  const note = String(data.note || '').trim();
  const actions = (Array.isArray(data.actions) ? data.actions : [])
    .slice(0, 3)
    .filter(a => a && a.label && isSafeHttpUrl(a.url));

  const heroHtml = hero
    ? `<div class="rw-hero"><span class="rw-hero-value">${escapeHTML(hero.value)}</span>${hero.label ? `<span class="rw-hero-label">${escapeHTML(hero.label)}</span>` : ''}</div>`
    : '';

  const metricsHtml = metrics.length
    ? `<div class="rw-metrics-grid" style="--rw-cols:${Math.min(4, Math.max(2, metrics.length))}">` +
      metrics.map(m =>
        '<div class="rw-metric">' +
          `<div class="rw-metric-value">${escapeHTML(String(m.value ?? ''))}</div>` +
          `<div class="rw-metric-label">${escapeHTML(String(m.label ?? ''))}</div>` +
        '</div>'
      ).join('') +
      '</div>'
    : '';

  const rowsHtml = rows.length
    ? '<div class="rw-kv-list">' +
      rows.map(r => {
        const tone = r.tone ? ` rw-tone-text-${normalizeTone(r.tone, 'neutral')}` : '';
        return (
          '<div class="rw-kv-row">' +
            `<span class="rw-kv-label">${escapeHTML(String(r.label ?? ''))}</span>` +
            `<span class="rw-kv-value${tone}">${escapeHTML(String(r.value ?? ''))}</span>` +
          '</div>'
        );
      }).join('') +
      '</div>'
    : '';

  const actionsHtml = actions.length
    ? '<div class="rw-card-actions">' +
      actions.map((a, idx) =>
        `<a class="rw-action-link${idx === 0 ? ' is-primary' : ''}" href="${escapeHTML(a.url.trim())}" target="_blank" rel="noopener noreferrer">${escapeHTML(String(a.label).trim())}</a>`
      ).join('') +
      '</div>'
    : '';

  return (
    '<section class="rw-card rw-summary" data-rw-type="qiyi-card">' +
      '<header class="rw-card-head">' +
        '<div class="rw-card-head-main">' +
          (title ? `<h4 class="rw-card-title">${escapeHTML(title)}</h4>` : '') +
          (subtitle ? `<p class="rw-card-subtitle">${escapeHTML(subtitle)}</p>` : '') +
        '</div>' +
        renderBadge(data.badge) +
      '</header>' +
      heroHtml +
      metricsHtml +
      rowsHtml +
      (note ? `<p class="rw-card-note">${escapeHTML(note)}</p>` : '') +
      actionsHtml +
    '</section>'
  );
}

function renderStatusWidget(data) {
  const items = (Array.isArray(data.items) ? data.items : []).slice(0, 16).filter(it => it && typeof it === 'object' && (it.title || it.label));
  if (!items.length) return null;
  const title = String(data.title || '').trim();
  const summary = String(data.summary || '').trim();
  const note = String(data.note || '').trim();

  const itemsHtml = items.map(it => {
    const status = normalizeStatus(it.status);
    const label = String(it.title || it.label || '').trim();
    const desc = String(it.description || '').trim();
    const meta = String(it.meta || '').trim();
    return (
      `<div class="rw-status-item is-${status}">` +
        statusIconSvg(status) +
        '<div class="rw-status-content">' +
          '<div class="rw-status-line">' +
            `<span class="rw-status-title">${escapeHTML(label)}</span>` +
            (meta ? `<span class="rw-status-meta">${escapeHTML(meta)}</span>` : '') +
          '</div>' +
          (desc ? `<p class="rw-status-desc">${escapeHTML(desc)}</p>` : '') +
        '</div>' +
      '</div>'
    );
  }).join('<div class="rw-divider"></div>');

  return (
    '<section class="rw-card rw-status" data-rw-type="qiyi-status">' +
      (title || summary || data.badge
        ? '<header class="rw-card-head">' +
            '<div class="rw-card-head-main">' +
              (title ? `<h4 class="rw-card-title">${escapeHTML(title)}</h4>` : '') +
              (summary ? `<p class="rw-card-subtitle">${escapeHTML(summary)}</p>` : '') +
            '</div>' +
            renderBadge(data.badge) +
          '</header>'
        : '') +
      `<div class="rw-status-list">${itemsHtml}</div>` +
      (note ? `<p class="rw-card-note">${escapeHTML(note)}</p>` : '') +
    '</section>'
  );
}

/**
 * Render a fenced block if it matches a QiYi rich widget language.
 * Returns null if not a rich widget or if parsing/validation fails (caller should fall back to code block).
 */
export function renderRichWidgetBlock({ info, code, closed = true, submittedKeys = null }) {
  const lang = normalizeWidgetLang(info);
  if (!lang) return null;
  if (!closed) {
    return renderLoadingPlaceholder(lang);
  }
  if (lang === 'svg') {
    return renderSvgWidget(code);
  }
  const data = safeJsonParse(code);
  if (!data) return null;
  if (lang === 'qiyi-form') return renderFormWidget(data, submittedKeys);
  if (lang === 'qiyi-card') return renderCardWidget(data);
  if (lang === 'qiyi-status') return renderStatusWidget(data);
  return null;
}

/**
 * Compose a structured plain-text user message from an interactive .rw-form element.
 */
export function composeFormSubmission(formEl) {
  if (!formEl) return '';
  const groups = [...formEl.querySelectorAll('.rw-form-group')];
  const parts = [];
  for (const group of groups) {
    const label = String(group.dataset.rwFieldLabel || '').trim();
    const type = String(group.dataset.rwFieldType || 'radio');
    if (type === 'textarea') {
      const val = String(group.querySelector('textarea')?.value || '').trim();
      if (val) parts.push(label ? `${label}：${val}` : val);
      continue;
    }
    const checked = [...group.querySelectorAll(`input[type="${type}"]:checked`)];
    const values = checked.map(el => String(el.value || '').trim()).filter(Boolean);
    if (values.length) {
      parts.push(label ? `${label}：${values.join('、')}` : values.join('、'));
    }
  }
  return parts.join('；');
}
