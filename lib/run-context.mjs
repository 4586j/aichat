import { randomUUID } from 'node:crypto';
import { AppError } from './model.mjs';

/**
 * Unified execution context shared across main agent turns and isolated sub-agents.
 * Tracks lineage (runId/parentRunId), abort signal, deadline, and shared call budgets.
 */
export function createRunContext({
  runId = randomUUID(),
  parentRunId = null,
  agentType = 'main',
  conversationId = null,
  personaId = null,
  conversationMode = 'agent',
  isGroup = false,
  isVault = false,
  signal = undefined,
  maxModelCalls = 30,
  maxToolCalls = 40,
  timeoutMs = null,
  sharedBudget = null,
} = {}) {
  const startedAt = Date.now();
  const budget = sharedBudget || {
    modelCalls: 0,
    toolCalls: 0,
    maxModelCalls: Math.max(1, Number(maxModelCalls) || 30),
    maxToolCalls: Math.max(0, Number(maxToolCalls) ?? 40),
    deadlineAt: Number.isFinite(Number(timeoutMs)) && Number(timeoutMs) > 0
      ? startedAt + Number(timeoutMs)
      : null,
  };

  function checkActive() {
    if (signal?.aborted) throw new AppError('本次回复已取消。', 499);
    if (budget.deadlineAt !== null && Date.now() > budget.deadlineAt) {
      throw new AppError('本轮执行超时，已自动停止。', 408);
    }
  }

  return {
    runId,
    parentRunId,
    agentType,
    conversationId,
    personaId,
    conversationMode,
    isGroup,
    isVault,
    signal,
    startedAt,
    get modelCalls() { return budget.modelCalls; },
    get toolCalls() { return budget.toolCalls; },
    get remainingModelCalls() { return Math.max(0, budget.maxModelCalls - budget.modelCalls); },
    get remainingToolCalls() { return Math.max(0, budget.maxToolCalls - budget.toolCalls); },
    checkActive,
    consumeModelCall(count = 1) {
      checkActive();
      const next = budget.modelCalls + count;
      if (next > budget.maxModelCalls) {
        throw new AppError(`本轮模型调用已达预算上限（${budget.maxModelCalls} 次）。`, 429);
      }
      budget.modelCalls = next;
      return budget.modelCalls;
    },
    consumeToolCall(count = 1) {
      checkActive();
      const next = budget.toolCalls + count;
      if (next > budget.maxToolCalls) {
        throw new AppError(`本轮工具调用已达预算上限（${budget.maxToolCalls} 次）。`, 429);
      }
      budget.toolCalls = next;
      return budget.toolCalls;
    },
    childContext(overrides = {}) {
      return createRunContext({
        runId: overrides.runId || randomUUID(),
        parentRunId: runId,
        agentType: overrides.agentType || 'subagent',
        conversationId: overrides.conversationId ?? conversationId,
        personaId: overrides.personaId ?? personaId,
        conversationMode: overrides.conversationMode ?? conversationMode,
        isGroup: overrides.isGroup ?? isGroup,
        isVault: overrides.isVault ?? isVault,
        signal: overrides.signal ?? signal,
        sharedBudget: budget,
      });
    },
  };
}
