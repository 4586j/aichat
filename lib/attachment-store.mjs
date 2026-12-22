import { mkdirSync, writeFileSync, readFileSync, existsSync, unlinkSync } from 'node:fs';
import { join, resolve, sep } from 'node:path';
import { randomUUID } from 'node:crypto';
import { AppError } from './model.mjs';

const MIME_BY_EXT = {
  png: 'image/png',
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  webp: 'image/webp',
  gif: 'image/gif',
};

const EXT_BY_MIME = {
  'image/png': 'png',
  'image/jpeg': 'jpg',
  'image/jpg': 'jpg',
  'image/webp': 'webp',
  'image/gif': 'gif',
};

const SAFE_KEY_RE = /^[a-zA-Z0-9_-]{4,80}\.(png|jpg|jpeg|webp|gif)$/;

export function createAttachmentStore(baseDir = null) {
  const rootDir = baseDir ? resolve(baseDir) : null;
  if (rootDir) mkdirSync(rootDir, { recursive: true });

  function safeResolve(key) {
    if (!rootDir) return null;
    const clean = String(key || '').trim();
    if (!SAFE_KEY_RE.test(clean)) return null;
    const target = resolve(rootDir, clean);
    if (!target.startsWith(rootDir + sep)) return null;
    return target;
  }

  return {
    get enabled() {
      return Boolean(rootDir);
    },
    saveImageDataUrl(dataUrl, { id = randomUUID(), format = 'png' } = {}) {
      if (!rootDir) return null;
      const raw = String(dataUrl || '').trim();
      const match = raw.match(/^data:(image\/(?:png|jpeg|jpg|webp|gif));base64,([A-Za-z0-9+/=]+)$/i);
      if (!match) return null;
      const mime = match[1].toLowerCase();
      const ext = EXT_BY_MIME[mime] || (MIME_BY_EXT[String(format).toLowerCase()] ? String(format).toLowerCase() : 'png');
      const safeId = String(id || randomUUID()).replace(/[^a-zA-Z0-9_-]/g, '').slice(0, 64) || randomUUID();
      const storageKey = `${safeId}.${ext}`;
      const target = safeResolve(storageKey);
      if (!target) throw new AppError('附件存储键无效。', 400);
      const buffer = Buffer.from(match[2], 'base64');
      writeFileSync(target, buffer);
      return {
        storageKey,
        url: `/api/attachments/${storageKey}`,
        mime: MIME_BY_EXT[ext] || mime,
        size: buffer.length,
      };
    },
    read(storageKey) {
      const target = safeResolve(storageKey);
      if (!target || !existsSync(target)) return null;
      const ext = storageKey.split('.').pop().toLowerCase();
      return {
        mime: MIME_BY_EXT[ext] || 'application/octet-stream',
        buffer: readFileSync(target),
      };
    },
    remove(storageKey) {
      const target = safeResolve(storageKey);
      if (!target || !existsSync(target)) return false;
      unlinkSync(target);
      return true;
    },
  };
}
