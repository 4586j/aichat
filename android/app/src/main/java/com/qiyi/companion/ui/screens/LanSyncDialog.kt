package com.qiyi.companion.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.LocalGardenColors
import kotlinx.coroutines.launch

@Composable
fun LanSyncDialog(
    viewModel: QiYiViewModel,
    onDismiss: () -> Unit
) {
    val garden = LocalGardenColors.current
    val scope = rememberCoroutineScope()

    var pcUrl by remember { mutableStateOf(viewModel.getSavedLanSyncUrl()) }
    var pairingToken by remember { mutableStateOf(viewModel.getSavedLanSyncToken()) }
    var isBusy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = garden.paperCard,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Sync, contentDescription = null, tint = garden.bamboo, modifier = Modifier.size(20.dp))
                Text("局域网双端同步 · 电脑端联动", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = garden.ink)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = garden.bambooSoft,
                    border = BorderStroke(0.6.dp, garden.bamboo.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "同 Wi-Fi 下通过 /api/sync/v1/ 与电脑版栖忆（server.mjs:4317）安全增量同步书阁文档、长期记忆与日记，自动去重且绝不传输 API Key 或聊天记录。\n电脑端启动命令：QIYI_SYNC_TOKEN=<配对码> HOST=0.0.0.0 node server.mjs",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.ink,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                OutlinedTextField(
                    value = pcUrl,
                    onValueChange = { pcUrl = it },
                    label = { Text("电脑端地址（如 http://192.168.1.8:4317）") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = pairingToken,
                    onValueChange = { pairingToken = it },
                    label = { Text("配对码（QIYI_SYNC_TOKEN，可留空用于本机）") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedButton(
                    enabled = !isBusy && pcUrl.isNotBlank(),
                    onClick = {
                        viewModel.saveLanSyncToken(pairingToken)
                        isBusy = true
                        statusText = "正在检测电脑端连通性…"
                        statusIsError = false
                        scope.launch {
                            val res = viewModel.probeLanSync(pcUrl)
                            statusText = res.message
                            statusIsError = !res.reachable
                            isBusy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.6.dp)
                    } else {
                        Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("测试局域网连通", style = MaterialTheme.typography.labelSmall)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GardenWindowButton(
                        text = "从电脑拉取",
                        primary = true,
                        enabled = !isBusy && pcUrl.isNotBlank(),
                        onClick = {
                            viewModel.saveLanSyncToken(pairingToken)
                            isBusy = true
                            statusText = "正在从电脑端增量拉取书阁、记忆与日记…"
                            statusIsError = false
                            scope.launch {
                                viewModel.pullFromPcLan(pcUrl)
                                    .onSuccess { s ->
                                        statusText = s.message
                                        statusIsError = false
                                    }
                                    .onFailure { err ->
                                        statusText = err.message ?: "拉取失败。"
                                        statusIsError = true
                                    }
                                isBusy = false
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    GardenWindowButton(
                        text = "推送到电脑",
                        primary = false,
                        enabled = !isBusy && pcUrl.isNotBlank(),
                        onClick = {
                            viewModel.saveLanSyncToken(pairingToken)
                            isBusy = true
                            statusText = "正在向电脑端增量推送书阁与记忆…"
                            statusIsError = false
                            scope.launch {
                                viewModel.pushToPcLan(pcUrl)
                                    .onSuccess { s ->
                                        statusText = s.message
                                        statusIsError = false
                                    }
                                    .onFailure { err ->
                                        statusText = err.message ?: "推送失败。"
                                        statusIsError = true
                                    }
                                isBusy = false
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                statusText?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (statusIsError) garden.cinnabar.copy(alpha = 0.1f) else garden.paper,
                        border = BorderStroke(0.7.dp, if (statusIsError) garden.cinnabar.copy(alpha = 0.4f) else garden.line),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (statusIsError) garden.cinnabar else garden.ink,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}
