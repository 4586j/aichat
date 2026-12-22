import test from 'node:test';
import assert from 'node:assert/strict';
import { createRunContext } from '../lib/run-context.mjs';

test('B01/B05: RunContext enforces shared model/tool budgets across parent and child sub-agents', () => {
  const controller = new AbortController();
  const root = createRunContext({
    conversationId: 'c1',
    personaId: 'p1',
    conversationMode: 'agent',
    maxModelCalls: 3,
    maxToolCalls: 2,
    signal: controller.signal,
  });
  const child = root.childContext({ agentType: 'subagent' });
  assert.equal(child.parentRunId, root.runId);
  assert.equal(child.signal, controller.signal);

  root.consumeModelCall();
  child.consumeModelCall();
  child.consumeModelCall();
  assert.equal(root.modelCalls, 3);
  assert.equal(root.remainingModelCalls, 0);
  assert.throws(() => root.consumeModelCall(), err => err?.status === 429);

  root.consumeToolCall();
  child.consumeToolCall();
  assert.throws(() => child.consumeToolCall(), err => err?.status === 429);

  controller.abort();
  assert.throws(() => root.checkActive(), err => err?.status === 499);
});

test('B01/B05: RunContext rejects calls after deadline expires', async () => {
  const ctx = createRunContext({ timeoutMs: 15, maxModelCalls: 5 });
  await new Promise(r => setTimeout(r, 30));
  assert.throws(() => ctx.consumeModelCall(), err => err?.status === 408);
});
