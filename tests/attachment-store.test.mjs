import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createAttachmentStore } from '../lib/attachment-store.mjs';
import { isSafeImageAttachment, imageAttachmentSrc, hydrateDeferredImages } from '../public/attachments.js';

test('C03: attachmentStore saves, reads, removes images and blocks path traversal', () => {
  const dir = mkdtempSync(join(tmpdir(), 'qiyi-att-'));
  try {
    const store = createAttachmentStore(dir);
    assert.equal(store.enabled, true);

    const pngBytes = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
    const dataUrl = `data:image/png;base64,${pngBytes.toString('base64')}`;
    const saved = store.saveImageDataUrl(dataUrl, { id: 'img_test_01', format: 'png' });
    assert.ok(saved);
    assert.equal(saved.storageKey, 'img_test_01.png');
    assert.equal(saved.url, '/api/attachments/img_test_01.png');

    const loaded = store.read(saved.storageKey);
    assert.ok(loaded);
    assert.equal(loaded.mime, 'image/png');
    assert.deepEqual(loaded.buffer, pngBytes);

    // Block traversal and malformed keys
    assert.equal(store.read('../secret.png'), null);
    assert.equal(store.read('..\\secret.png'), null);
    assert.equal(store.read('bad.txt'), null);
    assert.equal(store.remove('../secret.png'), false);

    assert.equal(store.remove(saved.storageKey), true);
    assert.equal(store.read(saved.storageKey), null);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('C05-a: public/attachments.js validates URL/dataURL sources and hydrates deferred previews', () => {
  assert.equal(isSafeImageAttachment({ type: 'image', url: '/api/attachments/img_1.png' }), true);
  assert.equal(isSafeImageAttachment({ type: 'image', content: 'data:image/png;base64,AAAA' }), true);
  assert.equal(isSafeImageAttachment({ type: 'image', content: 'javascript:alert(1)' }), false);
  assert.equal(imageAttachmentSrc({ type: 'image', url: '/api/attachments/a.png', content: 'data:image/png;base64,BBBB' }), '/api/attachments/a.png');

  const draftMap = new Map([['img-1', { id: 'img-1', content: 'data:image/png;base64,PREVIEW' }]]);
  const hydrated = hydrateDeferredImages({
    attachments: [{ id: 'img-1', type: 'image', content: '', deferredPreview: true }],
  }, draftMap);
  assert.equal(hydrated.attachments[0].content, 'data:image/png;base64,PREVIEW');
  assert.equal(hydrated.attachments[0].deferredPreview, false);
});
