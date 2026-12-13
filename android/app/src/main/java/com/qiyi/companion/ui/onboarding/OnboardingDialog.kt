package com.qiyi.companion.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.GardenSealAvatar
import com.qiyi.companion.ui.theme.IosSquircleShape
import com.qiyi.companion.ui.theme.LocalGardenColors

private data class OnboardingProviderPreset(
    val label: String,
    val baseUrl: String,
    val modelId: String
)

private val QuickProviderPresets = listOf(
    OnboardingProviderPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
    OnboardingProviderPreset("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"),
    OnboardingProviderPreset("火山方舟", "https://ark.cn-beijing.volces.com/api/v3", ""),
    OnboardingProviderPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini")
)

/**
 * Concise 3-step first-run onboarding wizard:
 * 1. How QiYi should address the user
 * 2. Direct model connection & quick test (skippable)
 * 3. Pick first companion persona
 */
@Composable
fun OnboardingWizardDialog(
    viewModel: QiYiViewModel,
    personas: List<PersonaEntity>,
    onFinish: () -> Unit
) {
    val garden = LocalGardenColors.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTestingConnection.collectAsStateWithLifecycle()

    var step by rememberSaveable { mutableIntStateOf(0) }
    var nickname by rememberSaveable { mutableStateOf(settings.userNickname) }
    var baseUrl by rememberSaveable { mutableStateOf(settings.baseUrl.ifBlank { QuickProviderPresets.first().baseUrl }) }
    var apiKey by remember { mutableStateOf("") }
    var modelId by rememberSaveable { mutableStateOf(settings.defaultModel.ifBlank { QuickProviderPresets.first().modelId }) }
    var selectedPersonaId by rememberSaveable { mutableStateOf(personas.firstOrNull()?.id.orEmpty()) }

    Dialog(
        onDismissRequest = {
            viewModel.completeOnboarding(nickname)
            onFinish()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = IosSquircleShape(24.dp),
            color = garden.paperCard,
            border = BorderStroke(0.8.dp, garden.lineSoft),
            shadowElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "第 ${step + 1} / 3 步",
                        style = MaterialTheme.typography.labelMedium,
                        color = garden.bamboo,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(
                        onClick = {
                            viewModel.completeOnboarding(nickname)
                            onFinish()
                        }
                    ) {
                        Text("跳过", style = MaterialTheme.typography.labelMedium, color = garden.muted)
                    }
                }

                when (step) {
                    0 -> {
                        Text(
                            text = "初见栖忆",
                            fontFamily = FontFamily.Serif,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = garden.ink
                        )
                        Text(
                            text = "聊天记录、记忆与书阁全部保存在你的本机，API Key 仅存于系统加密 Keystore。",
                            style = MaterialTheme.typography.bodySmall,
                            color = garden.muted
                        )
                        OutlinedTextField(
                            value = nickname,
                            onValueChange = { nickname = it.take(24) },
                            label = { Text("希望伙伴怎么称呼你？（可选）") },
                            placeholder = { Text("例如：阿舟、小陈，或留空") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    1 -> {
                        Text(
                            text = "连接大模型",
                            fontFamily = FontFamily.Serif,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = garden.ink
                        )
                        Text(
                            text = "选择兼容 OpenAI 协议的服务商并填写凭据，也可先跳过稍后在设置里配置。",
                            style = MaterialTheme.typography.bodySmall,
                            color = garden.muted
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            QuickProviderPresets.forEach { preset ->
                                FilterChip(
                                    selected = baseUrl.trim().trimEnd('/') == preset.baseUrl,
                                    onClick = {
                                        baseUrl = preset.baseUrl
                                        if (preset.modelId.isNotBlank()) modelId = preset.modelId
                                    },
                                    label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            label = { Text("API Base URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("API Key（仅存本机 Keystore）") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = modelId,
                            onValueChange = { modelId = it },
                            label = { Text("默认模型 ID") },
                            placeholder = { Text("例如：deepseek-chat / qwen-plus") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            OutlinedButton(
                                enabled = !isTesting && baseUrl.isNotBlank() && modelId.isNotBlank(),
                                onClick = {
                                    viewModel.saveModelSettings(
                                        baseUrl = baseUrl,
                                        defaultModel = modelId,
                                        embeddingModel = settings.embeddingModel,
                                        newApiKey = apiKey.trim().ifEmpty { null },
                                        clearApiKey = false
                                    )
                                    viewModel.testModelConnection(
                                        baseUrl = baseUrl,
                                        apiKey = apiKey.trim().ifEmpty { null },
                                        model = modelId
                                    )
                                }
                            ) {
                                Text(if (isTesting) "测试中…" else "保存并测试连接")
                            }
                        }
                    }

                    else -> {
                        Text(
                            text = "选择首位伙伴",
                            fontFamily = FontFamily.Serif,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = garden.ink
                        )
                        Text(
                            text = "选一位伙伴开始第一段对话，后续随时可以新建或导入更多角色卡。",
                            style = MaterialTheme.typography.bodySmall,
                            color = garden.muted
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            personas.take(5).forEach { role ->
                                val picked = selectedPersonaId == role.id ||
                                    (selectedPersonaId.isBlank() && role.id == personas.firstOrNull()?.id)
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { selectedPersonaId = role.id },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (picked) garden.bambooSoft else garden.paper,
                                    border = BorderStroke(if (picked) 1.2.dp else 0.7.dp, if (picked) garden.bamboo else garden.lineSoft)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        GardenSealAvatar(
                                            label = role.avatar.ifBlank { role.name.take(1) },
                                            size = 34.dp
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = role.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = garden.ink
                                            )
                                            if (role.description.isNotBlank()) {
                                                Text(
                                                    text = role.description,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = garden.muted,
                                                    maxLines = 2
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (step > 0) {
                        TextButton(onClick = { step-- }) {
                            Text("上一步", color = garden.muted)
                        }
                    } else {
                        Spacer(Modifier.height(1.dp))
                    }

                    Button(
                        onClick = {
                            when (step) {
                                0 -> step = 1
                                1 -> {
                                    if (baseUrl.isNotBlank() && (apiKey.isNotBlank() || modelId.isNotBlank())) {
                                        viewModel.saveModelSettings(
                                            baseUrl = baseUrl,
                                            defaultModel = modelId,
                                            embeddingModel = settings.embeddingModel,
                                            newApiKey = apiKey.trim().ifEmpty { null },
                                            clearApiKey = false
                                        )
                                    }
                                    step = 2
                                }
                                else -> {
                                    val chosenId = selectedPersonaId.ifBlank { personas.firstOrNull()?.id.orEmpty() }
                                    if (chosenId.isNotBlank()) {
                                        viewModel.selectPersona(chosenId)
                                    }
                                    viewModel.completeOnboarding(nickname)
                                    onFinish()
                                }
                            }
                        }
                    ) {
                        Text(if (step < 2) "下一步" else "开始聊天")
                    }
                }
            }
        }
    }
}
