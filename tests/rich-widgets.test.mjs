import test from 'node:test';
import assert from 'node:assert/strict';

import {
  normalizeWidgetLang,
  isRichWidgetLang,
  isSafeHttpUrl,
  sanitizeInlineSvg,
  renderRichWidgetBlock,
  composeFormSubmission,
  hashWidgetKey,
} from '../public/rich-widgets.js';
import { DEFAULT_AGENT_SYSTEM_PROMPT } from '../lib/companion-mode.mjs';

test('normalizeWidgetLang and isRichWidgetLang match supported widget fences', () => {
  assert.equal(normalizeWidgetLang('svg'), 'svg');
  assert.equal(normalizeWidgetLang('SVG title="arch"'), 'svg');
  assert.equal(normalizeWidgetLang('image/svg+xml'), 'svg');
  assert.equal(normalizeWidgetLang('qiyi-form'), 'qiyi-form');
  assert.equal(normalizeWidgetLang('qiyi-card'), 'qiyi-card');
  assert.equal(normalizeWidgetLang('qiyi-status'), 'qiyi-status');
  assert.equal(normalizeWidgetLang('javascript'), '');
  assert.equal(isRichWidgetLang('python'), false);
  assert.equal(isRichWidgetLang('qiyi-form'), true);
});

test('isSafeHttpUrl only allows http and https URLs', () => {
  assert.equal(isSafeHttpUrl('https://dash.cloudflare.com/login'), true);
  assert.equal(isSafeHttpUrl('http://127.0.0.1:4317'), true);
  assert.equal(isSafeHttpUrl('javascript:alert(1)'), false);
  assert.equal(isSafeHttpUrl('data:text/html,<script>alert(1)</script>'), false);
  assert.equal(isSafeHttpUrl('vbscript:msgbox(1)'), false);
  assert.equal(isSafeHttpUrl('/relative/path'), false);
  assert.equal(isSafeHttpUrl(''), false);
});

test('sanitizeInlineSvg strips dangerous tags, handlers, and external refs while preserving safe diagram primitives', () => {
  const dirty = `
    <?xml version="1.0"?>
    <!DOCTYPE svg [<!ENTITY xxe "bad">]>
    <svg viewBox="0 0 320 120" onload="alert(1)">
      <title>架构图</title>
      <defs><linearGradient id="g1"><stop offset="0%" stop-color="#315c47"/></linearGradient></defs>
      <script>alert('xss')</script>
      <foreignObject><div>evil</div></foreignObject>
      <style>@import url("https://evil.example/x.css");</style>
      <rect x="10" y="10" width="100" height="40" fill="url(#g1)" stroke="#263e34" onclick="evil()" />
      <path d="M110 30 H210" stroke="#315c47" stroke-dasharray="5 3" filter="url(https://evil.example/f.svg#x)" />
      <a href="javascript:alert(1)"><text x="20" y="35">客户端</text></a>
      <use xlink:href="#g1" />
      <use href="https://evil.example/a.svg#x" />
    </svg>
  `;
  const res = sanitizeInlineSvg(dirty);
  assert.equal(res.ok, true);
  assert.match(res.svg, /xmlns="http:\/\/www\.w3\.org\/2000\/svg"/);
  assert.match(res.svg, /stroke-dasharray="5 3"/);
  assert.match(res.svg, /url\(#g1\)/);
  assert.match(res.svg, /xlink:href="#g1"/);
  assert.doesNotMatch(res.svg, /<script/i);
  assert.doesNotMatch(res.svg, /foreignObject/i);
  assert.doesNotMatch(res.svg, /<style/i);
  assert.doesNotMatch(res.svg, /<!DOCTYPE/i);
  assert.doesNotMatch(res.svg, /\bonload=/i);
  assert.doesNotMatch(res.svg, /\bonclick=/i);
  assert.doesNotMatch(res.svg, /javascript:/i);
  assert.doesNotMatch(res.svg, /evil\.example/i);
});

test('sanitizeInlineSvg rejects empty, non-svg, and oversized inputs', () => {
  assert.equal(sanitizeInlineSvg('').ok, false);
  assert.equal(sanitizeInlineSvg('<div>not svg</div>').ok, false);
  assert.equal(sanitizeInlineSvg('<svg>' + 'a'.repeat(210_000) + '</svg>').ok, false);
});

test('renderRichWidgetBlock returns streaming skeleton while unclosed', () => {
  for (const lang of ['svg', 'qiyi-form', 'qiyi-card', 'qiyi-status']) {
    const html = renderRichWidgetBlock({ info: lang, code: '{"partial":', closed: false });
    assert.ok(html, `expected skeleton for ${lang}`);
    assert.match(html, /rw-loading/);
    assert.match(html, /aria-busy="true"/);
  }
});

test('renderRichWidgetBlock renders safe inline SVG img data URI', () => {
  const html = renderRichWidgetBlock({
    info: 'svg',
    code: '<svg viewBox="0 0 100 40"><title>Tunnel</title><rect width="100" height="40" fill="#eee"/></svg>',
    closed: true,
  });
  assert.match(html, /class="rw-card rw-svg-card"/);
  assert.match(html, /<img class="rw-svg-img" src="data:image\/svg\+xml;charset=utf-8,/);
  assert.match(html, /data-rw-action="download-svg"/);
  assert.match(html, /data-rw-action="open-svg"/);
  assert.doesNotMatch(html, /<script/i);
});

test('renderRichWidgetBlock renders qiyi-form with defaults, escaping, and submitted lock state', () => {
  const payload = {
    title: '确认部署条件',
    submitLabel: '生成方案',
    fields: [
      {
        label: '使用环境',
        type: 'radio',
        options: [
          { label: '中国大陆', value: '中国大陆' },
          { label: '海外 <script>x</script>', value: '海外' },
        ],
      },
      {
        label: '备注',
        type: 'textarea',
        placeholder: '可选',
      },
    ],
  };
  const openHtml = renderRichWidgetBlock({
    info: 'qiyi-form',
    code: JSON.stringify(payload),
    closed: true,
  });
  assert.match(openHtml, /class="rw-card rw-form"/);
  assert.match(openHtml, /checked/);
  assert.match(openHtml, /&lt;script&gt;x&lt;\/script&gt;/);
  assert.doesNotMatch(openHtml, /<script>x<\/script>/);
  assert.match(openHtml, /生成方案/);

  const key = hashWidgetKey(JSON.stringify({
    title: payload.title,
    fields: payload.fields.map(f => [f.label, f.type]),
  }));
  const lockedHtml = renderRichWidgetBlock({
    info: 'qiyi-form',
    code: JSON.stringify(payload),
    closed: true,
    submittedKeys: new Set([key]),
  });
  assert.match(lockedHtml, /is-submitted/);
  assert.match(lockedHtml, /已发送选择/);
  assert.match(lockedHtml, /disabled/);
});

test('renderRichWidgetBlock renders qiyi-card and filters unsafe action URLs', () => {
  const html = renderRichWidgetBlock({
    info: 'qiyi-card',
    code: JSON.stringify({
      title: 'Cloudflare Workers Free',
      badge: { text: '免费', tone: 'success' },
      hero: { value: '$0/月', label: '入门额度' },
      metrics: [
        { value: '100,000', label: '每日请求' },
        { value: '128 MB', label: '内存' },
      ],
      rows: [
        { label: 'WebSocket', value: '支持', tone: 'success' },
        { label: '出站 UDP', value: '不支持', tone: 'danger' },
      ],
      actions: [
        { label: '打开控制台', url: 'https://dash.cloudflare.com' },
        { label: '恶意链接', url: 'javascript:alert(1)' },
      ],
    }),
    closed: true,
  });
  assert.match(html, /\$0\/月/);
  assert.match(html, /rw-metrics-grid/);
  assert.match(html, /https:\/\/dash\.cloudflare\.com/);
  assert.doesNotMatch(html, /恶意链接/);
  assert.doesNotMatch(html, /javascript:/i);
});

test('renderRichWidgetBlock renders qiyi-status and falls back gracefully on bad JSON', () => {
  const html = renderRichWidgetBlock({
    info: 'qiyi-status',
    code: JSON.stringify({
      title: '连通性检查',
      badge: { text: '1/2 通过', tone: 'warning' },
      items: [
        { status: 'ok', title: 'ISP TCP OK', description: '连接正常', meta: '23ms' },
        { status: 'fail', title: 'UDP FAILED', description: '不支持出站 UDP' },
      ],
    }),
    closed: true,
  });
  assert.match(html, /is-ok/);
  assert.match(html, /is-fail/);
  assert.match(html, /ISP TCP OK/);
  assert.match(html, /23ms/);

  assert.equal(renderRichWidgetBlock({ info: 'qiyi-card', code: '{broken json', closed: true }), null);
  assert.equal(renderRichWidgetBlock({ info: 'qiyi-form', code: '{"fields":[]}', closed: true }), null);
  assert.equal(renderRichWidgetBlock({ info: 'qiyi-status', code: '{"items":[]}', closed: true }), null);
  assert.equal(renderRichWidgetBlock({ info: 'js', code: 'const a = 1;', closed: true }), null);
});

test('composeFormSubmission builds clean Chinese summary from mock form DOM', () => {
  const fakeForm = {
    querySelectorAll(sel) {
      if (sel === '.rw-form-group') {
        return [
          {
            dataset: { rwFieldLabel: '使用环境', rwFieldType: 'radio' },
            querySelectorAll: () => [{ value: '中国大陆' }],
          },
          {
            dataset: { rwFieldLabel: '目标', rwFieldType: 'checkbox' },
            querySelectorAll: () => [{ value: '手机' }, { value: '电脑' }],
          },
          {
            dataset: { rwFieldLabel: '备注', rwFieldType: 'textarea' },
            querySelector: () => ({ value: '优先免费方案' }),
          },
        ];
      }
      return [];
    },
  };
  assert.equal(composeFormSubmission(fakeForm), '使用环境：中国大陆；目标：手机、电脑；备注：优先免费方案');
});

test('DEFAULT_AGENT_SYSTEM_PROMPT documents optional inline rich widgets', () => {
  assert.match(DEFAULT_AGENT_SYSTEM_PROMPT, /```svg/);
  assert.match(DEFAULT_AGENT_SYSTEM_PROMPT, /```qiyi-form/);
  assert.match(DEFAULT_AGENT_SYSTEM_PROMPT, /```qiyi-card/);
  assert.match(DEFAULT_AGENT_SYSTEM_PROMPT, /```qiyi-status/);
});
