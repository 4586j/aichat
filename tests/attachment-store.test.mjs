import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createAttachmentStore } from '../lib/attachment-store.mjs';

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
