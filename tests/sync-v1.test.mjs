import test from 'node:test';
import assert from 'node:assert/strict';
import { fixture } from './helpers.mjs';

test('A07 sync-v1 snapshot excludes settings/conversations/messages and exposes minimal sync sets', async t => {
  const { api } = fixture(t, []);
  const caps = api.syncCapabilities();
  assert.equal(caps.version, 1);
  assert.deepEqual(caps.scopes, ['shared', 'persona', 'agent']);

  const snap = api.syncSnapshot();
  assert.equal(snap.format, 'qiyi-sync-v1');
  assert.ok(Array.isArray(snap.data.documents));
  assert.ok(Array.isArray(snap.data.memories));
  assert.ok(Array.isArray(snap.data.journals));
  assert.equal('settings' in snap.data, false);
  assert.equal('conversations' in snap.data, false);
  assert.equal('messages' in snap.data, false);
});

test('A07 sync-v1 document and memory imports preserve scopes, normalize importance, dedupe, and reject unknown scopes', async t => {
  const { api, personaId } = fixture(t, []);

  const doc1 = await api.syncImportDocument({ name: 'sync-note.md', data: Buffer.from('hello sync world', 'utf8').toString('base64') });
  assert.equal(doc1.status, 'created');
  const docDup = await api.syncImportDocument({ title: 'sync-note', content: 'duplicate body' });
  assert.equal(docDup.status, 'duplicate');

  const mem1 = api.syncImportMemory({
    personaId,
    content: '工作偏好：输出简洁',
    category: 'preference',
    importance: 4,
    scope: 'agent',
    validFrom: '2026-01-01T00:00:00.000Z',
    validUntil: '2027-01-01T00:00:00.000Z',
  });
  assert.equal(mem1.status, 'created');
  assert.equal(mem1.memory.scope, 'agent');
  assert.equal(mem1.memory.importance, 0.8);
  assert.equal(mem1.memory.validUntil, '2027-01-01T00:00:00.000Z');

  const memDup = api.syncImportMemory({
    personaId,
    content: '工作偏好：输出简洁',
    scope: 'agent',
  });
  assert.equal(memDup.status, 'duplicate');

  // Same text in a different scope must NOT collide with agent memory.
  const memPersona = api.syncImportMemory({
    personaId,
    content: '工作偏好：输出简洁',
    scope: 'persona',
  });
  assert.equal(memPersona.status, 'created');
  assert.equal(memPersona.memory.scope, 'persona');

  // Unknown scope MUST be rejected with 400 rather than coerced to 'shared'.
  assert.throws(
    () => api.syncImportMemory({ personaId, content: '非法作用域', scope: 'secret_other' }),
    err => err?.status === 400
  );
});
