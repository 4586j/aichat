package com.qiyi.companion.data.agent.overlay

import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.qiyi.companion.MainActivity
import com.qiyi.companion.QiYiApplication
import com.qiyi.companion.data.agent.a11y.QiYiAccessibilityService
import com.qiyi.companion.data.prefs.GardenThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal data class OrbThemePalette(
    val panelBg: Int,
    val panelStroke: Int,
    val scrollBg: Int,
    val inputBg: Int,
    val inputStroke: Int,
    val inkColor: Int,
    val textColor: Int,
    val mutedColor: Int,
    val primaryBtnBg: Int,
    val primaryBtnFg: Int,
    val secondaryBtnBg: Int,
    val secondaryBtnFg: Int,
    val neutralBtnBg: Int,
    val neutralBtnFg: Int,
    val warnBtnBg: Int,
    val warnBtnFg: Int,
    val dangerBtnBg: Int,
    val dangerBtnFg: Int,
    val orbStart: Int,
    val orbEnd: Int,
    val orbStroke: Int,
    val orbText: Int
)

internal fun resolveOrbPalette(mode: GardenThemeMode): OrbThemePalette = when (mode) {
    GardenThemeMode.SPRING -> OrbThemePalette(
        panelBg = 0xFFFCFAF4.toInt(),
        panelStroke = 0xFFCABFA9.toInt(),
        scrollBg = 0xFFF4F1E8.toInt(),
        inputBg = 0xFFF4F1E8.toInt(),
        inputStroke = 0xFFCABFA9.toInt(),
        inkColor = 0xFF17221E.toInt(),
        textColor = 0xFF22302B.toInt(),
        mutedColor = 0xFF5A6961.toInt(),
        primaryBtnBg = 0xFF284D3B.toInt(),
        primaryBtnFg = 0xFFFCFAF4.toInt(),
        secondaryBtnBg = 0xFFE3ECE5.toInt(),
        secondaryBtnFg = 0xFF1B3629.toInt(),
        neutralBtnBg = 0xFFE9E3D4.toInt(),
        neutralBtnFg = 0xFF22302B.toInt(),
        warnBtnBg = 0xFFF6EEDC.toInt(),
        warnBtnFg = 0xFF947034.toInt(),
        dangerBtnBg = 0xFFFAECE9.toInt(),
        dangerBtnFg = 0xFFA33227.toInt(),
        orbStart = 0xFF284D3B.toInt(),
        orbEnd = 0xFF1B3629.toInt(),
        orbStroke = 0xFFDFD8C8.toInt(),
        orbText = 0xFFFCFAF4.toInt()
    )
    GardenThemeMode.AUTUMN -> OrbThemePalette(
        panelBg = 0xFFFDF9F0.toInt(),
        panelStroke = 0xFFCBBBA2.toInt(),
        scrollBg = 0xFFF3EDE0.toInt(),
        inputBg = 0xFFF3EDE0.toInt(),
        inputStroke = 0xFFCBBBA2.toInt(),
        inkColor = 0xFF241C15.toInt(),
        textColor = 0xFF332920.toInt(),
        mutedColor = 0xFF6E5E4E.toInt(),
        primaryBtnBg = 0xFF634627.toInt(),
        primaryBtnFg = 0xFFFDF9F0.toInt(),
        secondaryBtnBg = 0xFFEFE5D4.toInt(),
        secondaryBtnFg = 0xFF473119.toInt(),
        neutralBtnBg = 0xFFE6DCC7.toInt(),
        neutralBtnFg = 0xFF332920.toInt(),
        warnBtnBg = 0xFFF7ECD2.toInt(),
        warnBtnFg = 0xFFAD7B26.toInt(),
        dangerBtnBg = 0xFFFAECE7.toInt(),
        dangerBtnFg = 0xFFA83625.toInt(),
        orbStart = 0xFF634627.toInt(),
        orbEnd = 0xFF473119.toInt(),
        orbStroke = 0xFFE3D6C0.toInt(),
        orbText = 0xFFFDF9F0.toInt()
    )
    GardenThemeMode.NIGHT -> OrbThemePalette(
        panelBg = 0xFF1D2925.toInt(),
        panelStroke = 0xFF354740.toInt(),
        scrollBg = 0xFF151E1B.toInt(),
        inputBg = 0xFF23322D.toInt(),
        inputStroke = 0xFF354740.toInt(),
        inkColor = 0xFFF2EEE4.toInt(),
        textColor = 0xFFE2DDD0.toInt(),
        mutedColor = 0xFF96A69E.toInt(),
        primaryBtnBg = 0xFF396650.toInt(),
        primaryBtnFg = 0xFFF2EEE4.toInt(),
        secondaryBtnBg = 0xFF263B33.toInt(),
        secondaryBtnFg = 0xFFE2DDD0.toInt(),
        neutralBtnBg = 0xFF23322D.toInt(),
        neutralBtnFg = 0xFFE2DDD0.toInt(),
        warnBtnBg = 0xFF362E1F.toInt(),
        warnBtnFg = 0xFFD4AE66.toInt(),
        dangerBtnBg = 0xFF3D2320.toInt(),
        dangerBtnFg = 0xFFE58C82.toInt(),
        orbStart = 0xFF396650.toInt(),
        orbEnd = 0xFF284A39.toInt(),
        orbStroke = 0xFF4D695D.toInt(),
        orbText = 0xFFF2EEE4.toInt()
    )
}

/**
 * Classical Garden jade-seal floating orb overlay for Phase 2.
 * - Starts ONLY when user explicitly enables the floating orb & grants SYSTEM_ALERT_WINDOW.
 * - Adapts seamlessly to Spring / Autumn / Night garden palettes (zero pure-white leak).
 * - Syncs with the active persona and writes every screen/fill operation into Room agent_audit_logs.
 */
class QiYiFloatingOrbService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private var orbView: View? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var lastAiOutput: String = ""
    private var pendingStrictFillConfirmed: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先在系统设置中授予栖忆「悬浮窗」权限。", Toast.LENGTH_SHORT).show()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        showOrbIfNeeded()
        return START_STICKY
    }

    override fun onDestroy() {
        removePanel()
        removeOrb()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    private fun currentPalette(): OrbThemePalette {
        val mode = (application as QiYiApplication).repository.settings.value.themeMode
        return resolveOrbPalette(mode)
    }

    private fun showOrbIfNeeded() {
        if (orbView != null) return
        val palette = currentPalette()
        val sizePx = dp(48)
        val badge = TextView(this).apply {
            text = "栖"
            setTextColor(palette.orbText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.SERIF
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(palette.orbStart, palette.orbEnd)
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(1), palette.orbStroke)
            }
            elevation = dp(6).toFloat()
            alpha = 0.88f
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - sizePx - dp(10)
            y = resources.displayMetrics.heightPixels / 3
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        badge.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    badge.alpha = 1f
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) moved = true
                    params.x = (startX + dx).coerceIn(0, resources.displayMetrics.widthPixels - sizePx)
                    params.y = (startY + dy).coerceIn(dp(40), resources.displayMetrics.heightPixels - sizePx - dp(60))
                    runCatching { windowManager.updateViewLayout(badge, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    badge.alpha = 0.88f
                    if (!moved) {
                        togglePanel()
                    } else {
                        val screenW = resources.displayMetrics.widthPixels
                        params.x = if (params.x + sizePx / 2 < screenW / 2) dp(8) else screenW - sizePx - dp(8)
                        runCatching { windowManager.updateViewLayout(badge, params) }
                    }
                    true
                }
                else -> false
            }
        }

        orbView = badge
        orbParams = params
        runCatching { windowManager.addView(badge, params) }
    }

    private fun removeOrb() {
        orbView?.let { v -> runCatching { windowManager.removeView(v) } }
        orbView = null
        orbParams = null
    }

    private fun togglePanel() {
        if (panelView != null) {
            removePanel()
            return
        }
        showQuickPanel()
    }

    private fun removePanel() {
        pendingStrictFillConfirmed = false
        panelView?.let { v -> runCatching { windowManager.removeView(v) } }
        panelView = null
        panelParams = null
    }

    private fun showQuickPanel() {
        val app = application as QiYiApplication
        val repo = app.repository
        val settingsNow = repo.settings.value
        val palette = resolveOrbPalette(settingsNow.themeMode)
        pendingStrictFillConfirmed = false

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(palette.panelBg)
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), palette.panelStroke)
            }
            elevation = dp(10).toFloat()
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_OUTSIDE) {
                    removePanel()
                    true
                } else {
                    false
                }
            }
        }

        // Header Row
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(this).apply {
            text = "🌿 栖忆 · 随行助手"
            setTextColor(palette.inkColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val openAppBtn = pillButton("回栖忆", palette.secondaryBtnBg, palette.secondaryBtnFg) {
            removePanel()
            val launch = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(launch)
        }
        val closeBtn = pillButton("收起", palette.neutralBtnBg, palette.mutedColor) {
            removePanel()
        }
        header.addView(titleView)
        header.addView(openAppBtn)
        header.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        header.addView(closeBtn)
        container.addView(header)

        // Status / Result Area
        val strictNotice = if (settingsNow.deviceSecurityMode == "strict") {
            "\n严格模式：读屏与填草稿将全程记录审计，填入输入框需二次点击确认。"
        } else {
            ""
        }
        val resultText = TextView(this).apply {
            text = if (QiYiAccessibilityService.instance != null) {
                "已连接无障碍读屏（自动屏蔽支付/密码页）。点下方按钮即可总结当前屏幕或拟回复草稿。$strictNotice"
            } else {
                "提示：尚未开启无障碍读屏服务。仍可直接快速提问，或在「设置 → 04 手机助理」中开启读屏。$strictNotice"
            }
            setTextColor(palette.textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val resultScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(130)
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
            background = GradientDrawable().apply {
                setColor(palette.scrollBg)
                cornerRadius = dp(14).toFloat()
            }
            addView(resultText)
        }
        container.addView(resultScroll)

        // Action Buttons Row 1
        val actionsRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val summarizeBtn = pillButton("读屏总结", palette.primaryBtnBg, palette.primaryBtnFg) {
            pendingStrictFillConfirmed = false
            runScreenAction(resultText, "screen_read_current", "请用简洁清晰的中文要点总结以下当前手机屏幕内容：")
        }
        val draftReplyBtn = pillButton("帮拟回复", palette.primaryBtnBg, palette.primaryBtnFg) {
            pendingStrictFillConfirmed = false
            runScreenAction(
                resultText,
                "screen_read_current",
                "请结合当前聊天屏幕上下文，帮我拟一条自然得体、可直接发送的简短中文回复（只输出回复正文，不要多余解释）："
            )
        }
        val saveKnowledgeBtn = pillButton("记入书阁", palette.secondaryBtnBg, palette.secondaryBtnFg) {
            val svc = QiYiAccessibilityService.instance
            if (svc == null) {
                resultText.text = "请先在「设置 → 04 手机助理」中开启无障碍服务再摘录屏幕。"
                return@pillButton
            }
            val snapRes = svc.captureCurrentOrLastExternalSnapshot()
            snapRes.onFailure {
                resultText.text = it.message ?: "未能读取屏幕。"
            }.onSuccess { snap ->
                resultText.text = "正在保存到本地书阁…"
                serviceScope.launch {
                    runCatching {
                        val doc = withContext(Dispatchers.IO) {
                            repo.importKnowledgeDocument(
                                title = "屏幕摘录 · ${snap.packageName.substringAfterLast('.')}",
                                rawContent = snap.formatForModel(4000),
                                sourceName = "floating_orb:${snap.packageName}"
                            )
                        }
                        withContext(Dispatchers.IO) {
                            repo.recordExternalAuditLog(
                                toolName = "orb_save_knowledge",
                                riskLevel = "SAFE",
                                decision = "auto",
                                resultSummary = "摘录 ${snap.packageName} 至《${doc.title}》"
                            )
                        }
                        doc
                    }.onSuccess { doc ->
                        resultText.text = "已将屏幕内容保存至本地书阁《${doc.title}》（${doc.chunkCount} 个分段）。"
                    }.onFailure { err ->
                        resultText.text = "保存失败：${err.message}"
                    }
                }
            }
        }
        actionsRow1.addView(summarizeBtn)
        actionsRow1.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        actionsRow1.addView(draftReplyBtn)
        actionsRow1.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        actionsRow1.addView(saveKnowledgeBtn)
        container.addView(actionsRow1)

        // Action Buttons Row 2 (Fill Draft / Copy / Stop Orb)
        val actionsRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        lateinit var fillBtn: TextView
        fillBtn = pillButton("填入输入框(不代发)", palette.warnBtnBg, palette.warnBtnFg) {
            if (lastAiOutput.isBlank()) {
                Toast.makeText(this, "请先生成回复草稿。", Toast.LENGTH_SHORT).show()
                return@pillButton
            }
            val isStrict = repo.settings.value.deviceSecurityMode == "strict"
            if (isStrict && !pendingStrictFillConfirmed) {
                pendingStrictFillConfirmed = true
                fillBtn.text = "确认填入草稿"
                resultText.text = "严格模式提示：再次轻触「确认填入草稿」即可写入当前输入框（仅填草稿，绝不点击发送）。"
                return@pillButton
            }
            pendingStrictFillConfirmed = false
            fillBtn.text = "填入输入框(不代发)"

            val svc = QiYiAccessibilityService.instance
            if (svc != null) {
                removePanel()
                runCatching { svc.fillDraftIntoActiveInput(lastAiOutput) }
                    .onSuccess { msg ->
                        serviceScope.launch(Dispatchers.IO) {
                            repo.recordExternalAuditLog(
                                toolName = "screen_fill_draft",
                                riskLevel = "SENSITIVE",
                                decision = if (isStrict) "approved" else "auto",
                                resultSummary = msg
                            )
                        }
                    }
                    .onFailure { Toast.makeText(this, it.message ?: "填入失败", Toast.LENGTH_SHORT).show() }
            } else {
                copyText(lastAiOutput)
                Toast.makeText(this, "已复制到剪贴板，请手动粘贴发送。", Toast.LENGTH_SHORT).show()
            }
        }
        val copyBtn = pillButton("复制结果", palette.neutralBtnBg, palette.neutralBtnFg) {
            val content = lastAiOutput.ifBlank { resultText.text.toString() }
            copyText(content)
            Toast.makeText(this, "已复制到剪贴板。", Toast.LENGTH_SHORT).show()
        }
        val stopOrbBtn = pillButton("关悬浮球", palette.dangerBtnBg, palette.dangerBtnFg) {
            repo.setDeviceAgentSettings(floatingOrbEnabled = false)
            stopSelf()
        }
        actionsRow2.addView(fillBtn)
        actionsRow2.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        actionsRow2.addView(copyBtn)
        actionsRow2.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        actionsRow2.addView(stopOrbBtn)
        container.addView(actionsRow2)

        // Quick Prompt Input Row
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        val promptInput = EditText(this).apply {
            hint = "针对当前屏幕快速提问…"
            setHintTextColor(palette.mutedColor)
            setTextColor(palette.inkColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(palette.inputBg)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), palette.inputStroke)
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val askBtn = pillButton("问", palette.primaryBtnBg, palette.primaryBtnFg) {
            val q = promptInput.text.toString().trim()
            if (q.isEmpty()) return@pillButton
            promptInput.setText("")
            val screenText = QiYiAccessibilityService.instance
                ?.captureCurrentOrLastExternalSnapshot()
                ?.getOrNull()
                ?.formatForModel(2400)
                .orEmpty()
            resultText.text = "正在思考…"
            serviceScope.launch {
                runCatching {
                    val persona = withContext(Dispatchers.IO) { repo.getActiveOrDefaultPersona() }
                    val answer = withContext(Dispatchers.IO) { repo.quickScreenAssist(persona, q, screenText) }
                    withContext(Dispatchers.IO) {
                        repo.recordExternalAuditLog(
                            toolName = "orb_quick_ask",
                            riskLevel = "SAFE",
                            decision = "auto",
                            resultSummary = "角色「${persona.name}」回答：${answer.take(120)}"
                        )
                    }
                    answer
                }.onSuccess { answer ->
                    lastAiOutput = answer
                    pendingStrictFillConfirmed = false
                    resultText.text = answer
                }.onFailure { err ->
                    resultText.text = "请求失败：${err.message ?: "请检查模型配置"}"
                }
            }
        }
        inputRow.addView(promptInput)
        inputRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        inputRow.addView(askBtn)
        container.addView(inputRow)

        serviceScope.launch {
            val activePersona = withContext(Dispatchers.IO) { repo.getActiveOrDefaultPersona() }
            titleView.text = "🌿 ${activePersona.name} · 随行助手"
            promptInput.hint = "问${activePersona.name}一句，或针对当前屏幕提问…"
        }

        val panelWidth = (resources.displayMetrics.widthPixels * 0.9f).toInt()
        val params = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            @Suppress("DEPRECATION")
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        panelView = container
        panelParams = params
        runCatching { windowManager.addView(container, params) }
    }

    private fun runScreenAction(resultText: TextView, auditToolName: String, instruction: String) {
        val svc = QiYiAccessibilityService.instance
        if (svc == null) {
            resultText.text = "请先前往栖忆「设置 → 04 手机助理」开启无障碍读屏服务。"
            return
        }
        val snapRes = svc.captureCurrentOrLastExternalSnapshot()
        snapRes.onFailure { err ->
            resultText.text = err.message ?: "读取当前屏幕失败。"
        }.onSuccess { snap ->
            resultText.text = "已读取「${snap.packageName.substringAfterLast('.')}」，正在生成…"
            val app = application as QiYiApplication
            val repo = app.repository
            serviceScope.launch {
                runCatching {
                    val persona = withContext(Dispatchers.IO) { repo.getActiveOrDefaultPersona() }
                    val answer = withContext(Dispatchers.IO) {
                        repo.quickScreenAssist(persona, instruction, snap.formatForModel(2800))
                    }
                    withContext(Dispatchers.IO) {
                        repo.recordExternalAuditLog(
                            toolName = auditToolName,
                            riskLevel = if (repo.settings.value.deviceSecurityMode == "strict") "SENSITIVE" else "SAFE",
                            decision = "auto",
                            resultSummary = "悬浮球读取 ${snap.packageName}（角色：${persona.name}）"
                        )
                    }
                    answer
                }.onSuccess { answer ->
                    lastAiOutput = answer
                    resultText.text = answer
                }.onFailure { err ->
                    resultText.text = "生成失败：${err.message ?: "请检查网络或模型配置"}"
                }
            }
        }
    }

    private fun pillButton(label: String, bgColor: Int, textColor: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(11), dp(7), dp(11), dp(7))
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(999).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun copyText(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("QiYi Orb", text))
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    companion object {
        const val ACTION_START = "com.qiyi.companion.action.START_FLOATING_ORB"
        const val ACTION_STOP = "com.qiyi.companion.action.STOP_FLOATING_ORB"

        fun start(context: Context) {
            val intent = Intent(context, QiYiFloatingOrbService::class.java).apply { action = ACTION_START }
            context.startService(intent)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, QiYiFloatingOrbService::class.java))
            }
        }
    }
}
