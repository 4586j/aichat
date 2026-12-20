package com.qiyi.companion.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.vault.VaultUnlockOutcome
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.LocalGardenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class VaultDialogMode {
    UNLOCK,
    SEAL,
    CHANGE_PASSWORD
}

@Composable
fun HiddenVaultDialog(
    viewModel: QiYiViewModel,
    onDismiss: () -> Unit,
    onEnterPersonaChat: (personaId: String) -> Unit,
    onOpenVaultKnowledge: (slotId: String) -> Unit
) {
    val context = LocalContext.current
    val garden = LocalGardenColors.current
    val scope = rememberCoroutineScope()
    val unlockedVaults by viewModel.unlockedVaults.collectAsStateWithLifecycle()

    var mode by remember { mutableStateOf(VaultDialogMode.UNLOCK) }
    var vaultId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }

    fun clearSecrets() {
        password = ""
        newPassword = ""
        confirmPassword = ""
    }

    DisposableEffect(Unit) {
        onDispose { clearSecrets() }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            statusText = "正在校验并导入密室文件…"
            isError = false
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        val data = input.readBytes()
                        require(data.size <= 120 * 1024 * 1024) { "密室文件超过 120MB 上限。" }
                        data
                    } ?: throw IllegalStateException("无法读取所选文件。")
                    bytes
                }.fold(
                    onSuccess = { bytes -> viewModel.importVaultFileBytes(bytes) },
                    onFailure = { Result.failure(it) }
                )
            }
            busy = false
            res.onSuccess { msg ->
                statusText = msg
                isError = false
            }.onFailure { err ->
                statusText = err.message ?: "导入密室文件失败。"
                isError = true
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val bytes = pendingExportBytes
        pendingExportBytes = null
        if (uri == null || bytes == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val res = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("无法写入密室文件。")
            }
            withContext(Dispatchers.Main) {
                res.onSuccess {
                    statusText = "加密密室文件已导出，可直接拷贝到电脑端或新设备解锁。"
                    isError = false
                }.onFailure { err ->
                    statusText = err.message ?: "导出失败。"
                    isError = true
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!busy) {
                clearSecrets()
                onDismiss()
            }
        },
        containerColor = garden.paperCard,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (unlockedVaults.isNotEmpty()) Icons.Default.LockOpen else Icons.Default.Lock,
                    contentDescription = null,
                    tint = garden.bamboo,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = when (mode) {
                            VaultDialogMode.UNLOCK -> "独立加密空间"
                            VaultDialogMode.SEAL -> "首次加密封存"
                            VaultDialogMode.CHANGE_PASSWORD -> "修改独立密码"
                        },
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                        color = garden.ink
                    )
                    Text(
                        text = "AES-256-GCM 本地静态加密 · 零入主库 · 与电脑端互通",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (unlockedVaults.isNotEmpty()) {
                    Text(
                        text = "已解锁空间（仅驻留内存，锁定即清除）",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = garden.bamboo
                    )
                    unlockedVaults.forEach { vault ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = garden.paper,
                            border = BorderStroke(0.8.dp, garden.line)
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = vault.personaName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = garden.ink
                                        )
                                        Text(
                                            text = "专属知识库 ${vault.docCount} 篇 · 专属表情 ${vault.stickerCount} 个",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = garden.muted
                                        )
                                    }
                                    TextButton(
                                        enabled = !busy,
                                        onClick = { viewModel.lockVault(vault.slotId) }
                                    ) {
                                        Text("锁定", color = garden.cinnabar)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Button(
                                        enabled = !busy,
                                        onClick = {
                                            clearSecrets()
                                            onEnterPersonaChat(vault.personaId)
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("进入对话", style = MaterialTheme.typography.labelMedium)
                                    }
                                    OutlinedButton(
                                        enabled = !busy,
                                        onClick = {
                                            clearSecrets()
                                            onOpenVaultKnowledge(vault.slotId)
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("专属书阁", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        enabled = !busy,
                                        onClick = {
                                            viewModel.exportUnlockedVault(vault.slotId) { fileName, bytes ->
                                                pendingExportBytes = bytes
                                                exportLauncher.launch(fileName)
                                            }
                                        }
                                    ) {
                                        Text("导出 .vault.enc", style = MaterialTheme.typography.labelSmall, color = garden.bamboo)
                                    }
                                    TextButton(
                                        enabled = !busy,
                                        onClick = {
                                            clearSecrets()
                                            statusText = null
                                            isError = false
                                            mode = VaultDialogMode.CHANGE_PASSWORD
                                        }
                                    ) {
                                        Text("修改密码", style = MaterialTheme.typography.labelSmall, color = garden.ink)
                                    }
                                }
                            }
                        }
                    }
                    if (unlockedVaults.size > 1) {
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { viewModel.lockVault(null) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp), tint = garden.cinnabar)
                            Spacer(Modifier.size(6.dp))
                            Text("锁定全部隐藏空间", color = garden.cinnabar)
                        }
                    }
                    HorizontalDivider(color = garden.lineSoft)
                }

                when (mode) {
                    VaultDialogMode.UNLOCK -> {
                        OutlinedTextField(
                            value = vaultId,
                            onValueChange = { vaultId = it },
                            label = { Text("空间 ID") },
                            placeholder = { Text("输入专属 ID") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("独立密码") },
                            placeholder = { Text("首次启用可随便填或直接点解锁进入设密") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                enabled = !busy,
                                onClick = { importLauncher.launch(arrayOf("*/*")) }
                            ) {
                                Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp), tint = garden.bamboo)
                                Spacer(Modifier.size(4.dp))
                                Text("导入 .vault.enc / .staged.json", style = MaterialTheme.typography.labelSmall, color = garden.bamboo)
                            }
                            if (viewModel.hasStagedVaults()) {
                                TextButton(
                                    enabled = !busy,
                                    onClick = {
                                        clearSecrets()
                                        statusText = "请输入待封存空间 ID，并为其设置独立加密密码。"
                                        isError = false
                                        mode = VaultDialogMode.SEAL
                                    }
                                ) {
                                    Text("首次设密", style = MaterialTheme.typography.labelSmall, color = garden.gold)
                                }
                            }
                        }
                    }

                    VaultDialogMode.SEAL -> {
                        Text(
                            text = "首次封存将使用你设定的独立密码对数据进行 AES-256-GCM 静态加密，并立即覆写销毁原始待封存明文包。",
                            style = MaterialTheme.typography.bodySmall,
                            color = garden.muted
                        )
                        OutlinedTextField(
                            value = vaultId,
                            onValueChange = { vaultId = it },
                            label = { Text("待封存空间 ID") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = newPassword,
                            onValueChange = { newPassword = it },
                            label = { Text("设置独立密码（4~128 位）") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it },
                            label = { Text("确认独立密码") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                clearSecrets()
                                statusText = null
                                isError = false
                                mode = VaultDialogMode.UNLOCK
                            }
                        ) {
                            Text("返回普通解锁", color = garden.muted)
                        }
                    }

                    VaultDialogMode.CHANGE_PASSWORD -> {
                        OutlinedTextField(
                            value = vaultId,
                            onValueChange = { vaultId = it },
                            label = { Text("要改密的空间 ID") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("原密码") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = newPassword,
                            onValueChange = { newPassword = it },
                            label = { Text("新密码（4~128 位）") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = { confirmPassword = it },
                            label = { Text("确认新密码") },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                clearSecrets()
                                statusText = null
                                isError = false
                                mode = VaultDialogMode.UNLOCK
                            }
                        ) {
                            Text("返回", color = garden.muted)
                        }
                    }
                }

                if (busy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = garden.bamboo)
                        Text("正在执行高强度密钥派生与加解密…", style = MaterialTheme.typography.labelSmall, color = garden.muted)
                    }
                }

                if (!statusText.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = if (isError) garden.cinnabarSoft else garden.bambooSoft,
                        border = BorderStroke(0.7.dp, if (isError) garden.cinnabar else garden.bamboo)
                    ) {
                        Text(
                            text = statusText.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) garden.cinnabarDark else garden.ink,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && vaultId.isNotBlank(),
                onClick = {
                    scope.launch {
                        busy = true
                        statusText = null
                        isError = false
                        when (mode) {
                            VaultDialogMode.UNLOCK -> {
                                val res = viewModel.unlockVault(vaultId, password)
                                busy = false
                                res.onSuccess { outcome ->
                                    when (outcome) {
                                        is VaultUnlockOutcome.Unlocked -> {
                                            clearSecrets()
                                            viewModel.notify("已解锁「${outcome.persona.name}」与专属加密知识库。")
                                            onEnterPersonaChat(outcome.persona.id)
                                        }
                                        is VaultUnlockOutcome.NeedsSeal -> {
                                            clearSecrets()
                                            mode = VaultDialogMode.SEAL
                                            statusText = outcome.message
                                            isError = false
                                        }
                                    }
                                }.onFailure { err ->
                                    password = ""
                                    statusText = err.message ?: "ID 或密码不正确。"
                                    isError = true
                                }
                            }

                            VaultDialogMode.SEAL -> {
                                val res = viewModel.sealStagedVault(vaultId, newPassword, confirmPassword)
                                busy = false
                                res.onSuccess { unlocked ->
                                    clearSecrets()
                                    viewModel.notify("已加密封存并解锁「${unlocked.persona.name}」，明文包已销毁。")
                                    onEnterPersonaChat(unlocked.persona.id)
                                }.onFailure { err ->
                                    statusText = err.message ?: "首次加密封存失败。"
                                    isError = true
                                }
                            }

                            VaultDialogMode.CHANGE_PASSWORD -> {
                                val res = viewModel.changeVaultPassword(vaultId, password, newPassword, confirmPassword)
                                busy = false
                                res.onSuccess {
                                    clearSecrets()
                                    mode = VaultDialogMode.UNLOCK
                                    statusText = "独立密码已更新，本地加密文件已重新加密保存。"
                                    isError = false
                                }.onFailure { err ->
                                    statusText = err.message ?: "修改密码失败。"
                                    isError = true
                                }
                            }
                        }
                    }
                }
            ) {
                Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(
                    when (mode) {
                        VaultDialogMode.UNLOCK -> "解锁"
                        VaultDialogMode.SEAL -> "加密封存"
                        VaultDialogMode.CHANGE_PASSWORD -> "确认改密"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    clearSecrets()
                    onDismiss()
                }
            ) {
                Text("关闭", color = garden.muted)
            }
        }
    )
}
