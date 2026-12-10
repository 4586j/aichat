package com.qiyi.companion.data.workshop

import com.qiyi.companion.data.db.MiniAppEntity
import com.qiyi.companion.data.db.MiniAppKvEntity
import com.qiyi.companion.data.db.QiYiDatabase
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import com.qiyi.companion.data.prefs.SecurePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import java.util.UUID

/**
 * Manages user & AI created single-file HTML/CSS/JS Mini-Apps,
 * strict CSP + theme-variable injection, and per-app isolated SQLite KV persistence.
 */
class MiniAppManager(
    private val db: QiYiDatabase,
    private val prefs: SecurePreferences,
    private val revisionManager: ExtensionRevisionManager
) {
    val miniApps: Flow<List<MiniAppEntity>> = db.miniAppDao().observeAll()

    suspend fun ensureStarterMiniAppsSeeded() = withContext(Dispatchers.IO) {
        if (prefs.hasSeededStarterMiniApps()) return@withContext
        val existing = db.miniAppDao().listAll()
        if (existing.isEmpty()) {
            val now = System.currentTimeMillis()
            db.miniAppDao().upsert(starterPomodoroMiniApp(now))
        }
        prefs.markStarterMiniAppsSeeded()
    }

    suspend fun saveMiniApp(
        existingId: String?,
        slugInput: String,
        name: String,
        description: String,
        icon: String,
        htmlContent: String,
        permissions: List<String> = listOf("kv", "ai", "kb"),
        enabled: Boolean = true,
        revisionSummary: String = "更新小应用"
    ): MiniAppEntity = withContext(Dispatchers.IO) {
        val cleanName = name.trim().take(60)
        require(cleanName.isNotEmpty()) { "小应用名称不能为空。" }
        val cleanHtml = htmlContent.trim()
        require(cleanHtml.isNotEmpty()) { "小应用 HTML 内容不能为空。" }

        val baseSlug = SkillMarkdownCodec.normalizeSlug(slugInput.ifBlank { cleanName }, "mini-app")
        val existing = existingId?.let { db.miniAppDao().getById(it) }
            ?: db.miniAppDao().getBySlug(baseSlug)

        if (existing != null) {
            revisionManager.recordRevision(
                assetType = ExtensionRevisionManager.TYPE_MINI_APP,
                assetId = existing.id,
                assetSlug = existing.slug,
                summary = revisionSummary,
                snapshotJson = ExtensionRevisionManager.encodeMiniAppSnapshot(existing)
            )
        }

        val all = db.miniAppDao().listAll()
        var finalSlug = existing?.slug ?: baseSlug
        if (existing == null && all.any { it.slug.equals(finalSlug, ignoreCase = true) }) {
            var idx = 2
            while (all.any { it.slug.equals(finalSlug, ignoreCase = true) }) {
                finalSlug = "${baseSlug.take(34)}-$idx"
                idx++
            }
        }

        val cleanPerms = permissions
            .map { it.trim().lowercase(Locale.US) }
            .filter { it in setOf("kv", "ai", "kb", "tools") }
            .distinct()
            .ifEmpty { listOf("kv") }

        val now = System.currentTimeMillis()
        val entity = MiniAppEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            slug = finalSlug,
            name = cleanName,
            description = description.trim().ifEmpty { "栖忆园林微应用：$cleanName" }.take(240),
            icon = icon.trim().ifEmpty { "🪴" }.take(8),
            htmlContent = cleanHtml.take(250_000),
            permissionsJson = SkillMarkdownCodec.encodeStringList(cleanPerms),
            enabled = enabled,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        db.miniAppDao().upsert(entity)
        entity
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        db.miniAppDao().setEnabled(id, enabled, System.currentTimeMillis())
    }

    suspend fun deleteMiniApp(id: String) = withContext(Dispatchers.IO) {
        val existing = db.miniAppDao().getById(id)
        if (existing != null) {
            db.miniAppKvDao().clearByApp(existing.slug)
        }
        db.miniAppDao().deleteById(id)
    }

    suspend fun getKv(appSlug: String, key: String): String? = withContext(Dispatchers.IO) {
        val cleanKey = key.trim().take(120)
        if (cleanKey.isEmpty()) return@withContext null
        db.miniAppKvDao().getById("${appSlug.trim()}:$cleanKey")?.entryValue
    }

    suspend fun setKv(appSlug: String, key: String, value: String) = withContext(Dispatchers.IO) {
        val cleanSlug = appSlug.trim()
        val cleanKey = key.trim().take(120)
        require(cleanSlug.isNotEmpty() && cleanKey.isNotEmpty()) { "KV 键名不能为空。" }
        db.miniAppKvDao().upsert(
            MiniAppKvEntity(
                id = "$cleanSlug:$cleanKey",
                appSlug = cleanSlug,
                entryKey = cleanKey,
                entryValue = value.take(64_000),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteKv(appSlug: String, key: String) = withContext(Dispatchers.IO) {
        val cleanKey = key.trim().take(120)
        if (cleanKey.isEmpty()) return@withContext
        db.miniAppKvDao().deleteById("${appSlug.trim()}:$cleanKey")
    }

    suspend fun listKv(appSlug: String): Map<String, String> = withContext(Dispatchers.IO) {
        db.miniAppKvDao().listByApp(appSlug.trim()).associate { it.entryKey to it.entryValue }
    }

    suspend fun clearKv(appSlug: String) = withContext(Dispatchers.IO) {
        db.miniAppKvDao().clearByApp(appSlug.trim())
    }

    companion object {
        const val VIRTUAL_HOST = "miniapp.qiyi.local"

        fun virtualUrlFor(slug: String): String = "https://$VIRTUAL_HOST/${slug.trim()}/index.html"

        /**
         * Wraps / injects strict CSP (`connect-src 'none'`), Garden theme CSS variables,
         * and the Promise-based `window.QiYi` JS bridge into user/AI Mini-App HTML.
         */
        fun buildSandboxedHtml(
            rawHtml: String,
            themeCssVars: String,
            appSlug: String
        ): String {
            val sanitizedRaw = rawHtml.trim()
            val cspTag = """<meta http-equiv="Content-Security-Policy" content="default-src 'self' 'unsafe-inline' 'unsafe-eval' data: blob:; connect-src 'none'; img-src 'self' data: blob:; font-src 'self' data:;">"""
            val headInjection = """
                $cspTag
                <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
                <style id="qiyi-theme-vars">
                * { box-sizing: border-box; }
                body { margin: 0; padding: 14px; background: var(--paper); color: var(--text); }
                $themeCssVars
                </style>
                <script>
                (function() {
                  if (window.QiYi && window.QiYi.__initialized) return;
                  var pending = {};
                  var seq = 1;
                  window.__qiyiResolve = function(id, ok, payloadJson) {
                    var item = pending[id];
                    if (!item) return;
                    delete pending[id];
                    try {
                      var data = payloadJson ? JSON.parse(payloadJson) : null;
                      if (ok) item.resolve(data);
                      else item.reject(new Error((data && data.message) || String(data || 'Bridge error')));
                    } catch (e) {
                      if (ok) item.resolve(payloadJson);
                      else item.reject(e);
                    }
                  };
                  function callHost(action, params) {
                    return new Promise(function(resolve, reject) {
                      if (!window.QiYiNative || typeof window.QiYiNative.invoke !== 'function') {
                        reject(new Error('宿主桥接不可用'));
                        return;
                      }
                      var id = 'cb_' + (seq++);
                      pending[id] = { resolve: resolve, reject: reject };
                      try {
                        window.QiYiNative.invoke(id, action, JSON.stringify(params || {}));
                      } catch (err) {
                        delete pending[id];
                        reject(err);
                      }
                    });
                  }
                  window.QiYi = {
                    __initialized: true,
                    appSlug: ${JsonPrimitive(appSlug)},
                    kv: {
                      get: function(key) { return callHost('kv.get', { key: String(key || '') }); },
                      set: function(key, value) { return callHost('kv.set', { key: String(key || ''), value: value }); },
                      delete: function(key) { return callHost('kv.delete', { key: String(key || '') }); },
                      list: function() { return callHost('kv.list', {}); }
                    },
                    ai: {
                      ask: function(prompt) { return callHost('ai.ask', { prompt: String(prompt || '') }); }
                    },
                    kb: {
                      search: function(query, topK) { return callHost('kb.search', { query: String(query || ''), topK: topK || 5 }); }
                    },
                    tool: {
                      invoke: function(name, args) { return callHost('tool.invoke', { name: String(name || ''), args: args || {} }); }
                    },
                    ui: {
                      toast: function(message) { return callHost('ui.toast', { message: String(message || '') }); },
                      copy: function(text) { return callHost('ui.copy', { text: String(text || '') }); },
                      close: function() { return callHost('ui.close', {}); }
                    },
                    theme: {
                      get: function() { return callHost('theme.get', {}); }
                    }
                  };
                  function reportHostError(msg) {
                    try {
                      if (window.QiYiNative && typeof window.QiYiNative.reportError === 'function') {
                        window.QiYiNative.reportError(String(msg || '').slice(0, 600));
                      }
                    } catch (_) {}
                  }
                  window.addEventListener('error', function(ev) {
                    var loc = ev && ev.lineno ? (' (行 ' + ev.lineno + ')') : '';
                    reportHostError((ev && ev.message ? ev.message : 'Uncaught Error') + loc);
                  });
                  window.addEventListener('unhandledrejection', function(ev) {
                    var r = ev && ev.reason ? (ev.reason.message || String(ev.reason)) : 'Unhandled Promise Rejection';
                    reportHostError('Promise异常: ' + r);
                  });
                  var origConsoleError = console.error;
                  console.error = function() {
                    try {
                      var parts = [];
                      for (var i = 0; i < arguments.length; i++) {
                        var a = arguments[i];
                        parts.push(typeof a === 'object' ? (a && a.message ? a.message : JSON.stringify(a)) : String(a));
                      }
                      reportHostError('console.error: ' + parts.join(' '));
                    } catch (_) {}
                    if (origConsoleError) return origConsoleError.apply(console, arguments);
                  };
                })();
                </script>
            """.trimIndent()

            // Inject CSP + theme CSS + QiYi bridge at the VERY START of <head> (outside comments)
            // so CSP takes effect before any user <script> inside <head> can execute.
            val headOpenMatch = Regex("""<head(?:\s[^>]*)?>""", RegexOption.IGNORE_CASE).find(sanitizedRaw)
            val htmlOpenMatch = Regex("""<html(?:\s[^>]*)?>""", RegexOption.IGNORE_CASE).find(sanitizedRaw)
            return when {
                headOpenMatch != null -> {
                    val insertPos = headOpenMatch.range.last + 1
                    sanitizedRaw.substring(0, insertPos) + "\n$headInjection\n" + sanitizedRaw.substring(insertPos)
                }
                htmlOpenMatch != null -> {
                    val insertPos = htmlOpenMatch.range.last + 1
                    sanitizedRaw.substring(0, insertPos) + "\n<head>\n$headInjection\n</head>\n" + sanitizedRaw.substring(insertPos)
                }
                else -> "<!DOCTYPE html><html><head>\n$headInjection\n</head><body>\n$sanitizedRaw\n</body></html>"
            }
        }

        fun formatRuntimeErrorsForAiFix(appName: String, appSlug: String, errors: List<String>): String {
            val cleanErrors = errors.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(8)
            val errBlock = cleanErrors.mapIndexed { idx, line -> "${idx + 1}. $line" }.joinToString("\n")
            return buildString {
                append("我运行 Mini-App「").append(appName).append("」（slug: `").append(appSlug).append("`）时出现以下脚本报错，请先调用 `workshop_get_asset` 读取它的完整现有源码，定位根因并修复，保留原有全部数据与功能：\n\n")
                append("```text\n").append(errBlock).append("\n```")
            }
        }

        private fun starterPomodoroMiniApp(now: Long): MiniAppEntity = MiniAppEntity(
            id = UUID.randomUUID().toString(),
            slug = "garden-pomodoro",
            name = "竹影专注计时",
            description = "自带园林配色与本地记录的番茄专注钟，展示 window.QiYi.kv 与主题联动范例。",
            icon = "🎋",
            permissionsJson = """["kv"]""",
            enabled = true,
            createdAt = now,
            updatedAt = now,
            htmlContent = """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                  <meta charset="utf-8">
                  <title>竹影专注计时</title>
                  <style>
                    .card {
                      background: var(--paper-card);
                      border: 1px solid var(--line);
                      border-radius: 20px;
                      padding: 18px;
                      margin-bottom: 12px;
                    }
                    h1 { margin: 0 0 6px; font-size: 20px; color: var(--ink); }
                    .sub { margin: 0; font-size: 12px; color: var(--muted); }
                    .timer {
                      font-size: 52px;
                      font-weight: 700;
                      text-align: center;
                      color: var(--bamboo);
                      letter-spacing: 2px;
                      margin: 22px 0;
                    }
                    .row { display: flex; gap: 10px; justify-content: center; flex-wrap: wrap; }
                    button {
                      border: 1px solid var(--line);
                      background: var(--paper-tint);
                      color: var(--ink);
                      border-radius: 999px;
                      padding: 10px 18px;
                      font-size: 14px;
                      font-weight: 600;
                    }
                    button.primary {
                      background: var(--bamboo);
                      border-color: var(--bamboo-dark);
                      color: #FCFAF4;
                    }
                    .stat {
                      margin-top: 14px;
                      padding: 10px 12px;
                      border-radius: 14px;
                      background: var(--gold-soft);
                      color: var(--ink);
                      font-size: 13px;
                      display: flex;
                      justify-content: space-between;
                    }
                    input {
                      width: 100%;
                      padding: 10px 12px;
                      border-radius: 12px;
                      border: 1px solid var(--line);
                      background: var(--paper);
                      color: var(--text);
                      font-size: 14px;
                      margin-top: 10px;
                    }
                  </style>
                </head>
                <body>
                  <div class="card">
                    <h1>🎋 竹影专注计时</h1>
                    <p class="sub">随栖忆当前园林主题自动换肤 · 完成次数持久化在本地 KV</p>
                    <input id="taskInput" placeholder="输入此刻想专注的小目标（如：精读论文）" />
                    <div class="timer" id="display">25:00</div>
                    <div class="row">
                      <button class="primary" id="toggleBtn">开始专注</button>
                      <button id="resetBtn">重置</button>
                      <button id="doneBtn">记一次完成</button>
                    </div>
                    <div class="stat">
                      <span>累计专注完成</span>
                      <strong id="countVal">0 次</strong>
                    </div>
                  </div>
                  <script>
                    var totalSec = 25 * 60;
                    var remain = totalSec;
                    var timerId = null;
                    var count = 0;

                    function fmt(s) {
                      var m = String(Math.floor(s / 60)).padStart(2, '0');
                      var sec = String(s % 60).padStart(2, '0');
                      return m + ':' + sec;
                    }
                    function render() {
                      document.getElementById('display').textContent = fmt(remain);
                      document.getElementById('toggleBtn').textContent = timerId ? '暂停' : '开始专注';
                      document.getElementById('countVal').textContent = count + ' 次';
                    }
                    async function init() {
                      try {
                        var saved = await window.QiYi.kv.get('completed_count');
                        if (saved) count = parseInt(saved, 10) || 0;
                        var note = await window.QiYi.kv.get('focus_goal');
                        if (note) document.getElementById('taskInput').value = note;
                      } catch (e) {}
                      render();
                    }
                    document.getElementById('taskInput').addEventListener('change', function(e) {
                      window.QiYi.kv.set('focus_goal', e.target.value);
                    });
                    document.getElementById('toggleBtn').onclick = function() {
                      if (timerId) {
                        clearInterval(timerId);
                        timerId = null;
                      } else {
                        timerId = setInterval(async function() {
                          remain--;
                          if (remain <= 0) {
                            clearInterval(timerId);
                            timerId = null;
                            remain = totalSec;
                            count++;
                            await window.QiYi.kv.set('completed_count', String(count));
                            window.QiYi.ui.toast('恭喜完成一轮 25 分钟专注！');
                          }
                          render();
                        }, 1000);
                      }
                      render();
                    };
                    document.getElementById('resetBtn').onclick = function() {
                      if (timerId) { clearInterval(timerId); timerId = null; }
                      remain = totalSec;
                      render();
                    };
                    document.getElementById('doneBtn').onclick = async function() {
                      count++;
                      await window.QiYi.kv.set('completed_count', String(count));
                      window.QiYi.ui.toast('已记录一次专注');
                      render();
                    };
                    init();
                  </script>
                </body>
                </html>
            """.trimIndent()
        )
    }
}
