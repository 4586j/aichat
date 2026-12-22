const SAFE_IMAGE_SRC_RE = /^(\/api\/attachments\/[a-zA-Z0-9._-]+$|data:image\/(?:png|jpeg|jpg|webp|gif|svg\+xml);base64,[A-Za-z0-9+/=]+$|blob:|https?:\/\/)/i;

export function imageAttachmentSrc(att) {
  if (!att || att.type !== 'image') return '';
  if (typeof att.url === 'string' && att.url.trim()) return att.url.trim();
  if (typeof att.content === 'string' && att.content.trim()) return att.content.trim();
  return '';
}

export function isSafeImageAttachment(att) {
  const src = imageAttachmentSrc(att);
  return Boolean(src && SAFE_IMAGE_SRC_RE.test(src));
}

export function hydrateDeferredImages(msg, draftAttById) {
  if (!msg || !Array.isArray(msg.attachments) || !draftAttById) return msg;
  return {
    ...msg,
    attachments: msg.attachments.map(a => {
      if (a?.type === 'image' && a?.deferredPreview && draftAttById.has(a.id)) {
        return { ...a, content: draftAttById.get(a.id).content, deferredPreview: false };
      }
      return a;
    }),
  };
}

export function renderAttachmentChipsHTML(attachments, { escapeHTML, formatNumber, renderIcon }) {
  if (!attachments || !attachments.length) return '';
  return attachments.map(a => {
    const safeImg = isSafeImageAttachment(a);
    const src = safeImg ? imageAttachmentSrc(a) : '';
    return `
    <div class="attachment-chip${safeImg ? ' is-image' : ''}" data-id="${escapeHTML(a.id)}">
      ${safeImg ? `<img class="attachment-thumb" src="${escapeHTML(src)}" alt="${escapeHTML(a.name)}" loading="lazy">` : ''}
      <span class="attachment-format">${escapeHTML((a.format || 'file').toUpperCase())}</span>
      <span class="attachment-name" title="${escapeHTML(a.name)}">${escapeHTML(a.name)}</span>
      <span class="attachment-size">${a.lineCount ? `${a.lineCount} 行 · ` : ''}${formatNumber(a.size)} B</span>
      <button type="button" class="attachment-btn" data-action="preview-attachment" data-id="${escapeHTML(a.id)}" title="预览文件内容">${renderIcon('eye')}</button>
      <button type="button" class="attachment-btn" data-action="remove-attachment" data-id="${escapeHTML(a.id)}" title="移除附件">${renderIcon('close')}</button>
    </div>
  `;
  }).join('');
}
