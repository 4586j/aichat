import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { allowedReadScopes, resolveWriteScope, parseRememberScopePrefix } from '../lib/memory-logic.mjs';
import { parseSlashCommand } from '../lib/companion-mode.mjs';

const loadFixture = name => JSON.parse(readFileSync(resolve('contracts/fixtures', name), 'utf8'));

test('C08 shared contract: memory-cases.json matches PC memory-logic', () => {
  const data = loadFixture('memory-cases.json');

  for (const c of data.allowedReadScopes) {
    assert.deepEqual(
      allowedReadScopes({ isVault: c.isVault, conversationMode: c.conversationMode, isGroup: c.isGroup }),
      c.expected
    );
  }

  for (const c of data.resolveWriteScope) {
    assert.equal(
      resolveWriteScope({ isVault: c.isVault, conversationMode: c.conversationMode, requestedScope: c.requestedScope }),
      c.expected
    );
  }

  for (const c of data.parseRememberScopePrefix) {
    const res = parseRememberScopePrefix(c.input, { isVault: c.isVault, conversationMode: c.conversationMode });
    assert.equal(res.scope, c.expectedScope);
    assert.equal(res.content, c.expectedContent);
    assert.equal(res.blockedVaultShared, c.blockedVaultShared);
  }
});

test('C08 shared contract: command-cases.json matches PC parseSlashCommand', () => {
  const data = loadFixture('command-cases.json');

  for (const c of data.parseSlashCommand) {
    const res = parseSlashCommand(c.input);
    if (c.expectedId === null) {
      assert.equal(res, null, `expected null for ${c.input}`);
    } else {
      assert.ok(res, `expected match for ${c.input}`);
      assert.equal(res.id, c.expectedId);
      assert.equal(res.arg, c.expectedArg);
      assert.deepEqual(res.branches, c.expectedBranches);
    }
  }
});
