package com.qiyi.companion.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.qiyi.companion.data.update.AppUpdateState
import com.qiyi.companion.data.update.UpdateManifest
import com.qiyi.companion.data.update.UpdateValidator
import com.qiyi.companion.ui.theme.GardenTagPill
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.IosSquircleShape
import com.qiyi.companion.ui.theme.LocalGardenColors
import java.io.File

@Composable
fun AppUpdateStatusBanner(
    state: AppUpdateState,
    onOpenDialog: () -> Unit,
    onInstallApk: (File) -> Unit,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    val bannerSpec: Triple<String, String, () -> Unit>? = when (state) {
        is AppUpdateState.Downloading -> if (state.inBackground) {
            val pct = state.progress?.let { "${(it * 100f).toInt()}%" } ?: "…"
            Triple("正在后台下载栖忆 v${state.manifest.latestVersionName} · $pct", "查看", onOpenDialog)
        } else null
        is AppUpdateState.Verifying -> if (state.inBackground) {
            Triple("正在校验栖忆 v${state.manifest.latestVersionName} 安装包安全性…", "查看", onOpenDialog)
        } else null
        is AppUpdateState.ReadyToInstall -> if (state.inBackground) {
            Triple("栖忆 v${state.manifest.latestVersionName} 已就绪（已通过安全校验）", "立即安装") {
                onInstallApk(state.apkFile)
            }
        } else null
        else -> null
    }
    if (bannerSpec == null) return

    val (message, actionLabel, onAction) = bannerSpec
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = IosSquircleShape(14.dp),
        color = garden.bambooSoft,
        border = BorderStroke(0.8.dp, garden.bamboo)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = garden.ink,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = garden.bamboo,
                modifier = Modifier
                    .clickable(onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
fun AppUpdateDialog(
    state: AppUpdateState,
    currentVersionName: String,
    currentVersionCode: Long,
    onStartDownload: (background: Boolean) -> Unit,
    onMoveToBackground: () -> Unit,
    onCancelDownload: () -> Unit,
    onIgnoreVersion: () -> Unit,
    onDismiss: () -> Unit,
    onInstallApk: (File) -> Unit
) {
    val garden = LocalGardenColors.current
    val shouldShow = when (state) {
        is AppUpdateState.Available -> true
        is AppUpdateState.Downloading -> !state.inBackground
        is AppUpdateState.Verifying -> !state.inBackground
        is AppUpdateState.ReadyToInstall -> !state.inBackground
        is AppUpdateState.Error -> state.manual || state.forced
        else -> false
    }
    if (!shouldShow) return

    val forced = when (state) {
        is AppUpdateState.Available -> state.forced
        is AppUpdateState.Downloading -> state.forced
        is AppUpdateState.Verifying -> state.forced
        is AppUpdateState.ReadyToInstall -> state.forced
        is AppUpdateState.Error -> state.forced
        else -> false
    }

    val titleText = when (state) {
        is AppUpdateState.Available -> if (forced) "发现重要安全更新" else "发现栖忆新版本"
        is AppUpdateState.Downloading -> "正在下载更新包"
        is AppUpdateState.Verifying -> "正在校验更新包"
        is AppUpdateState.ReadyToInstall -> "新版本已就绪"
        is AppUpdateState.Error -> "更新未完成"
        else -> ""
    }

    val manifest: UpdateManifest? = when (state) {
        is AppUpdateState.Available -> state.manifest
        is AppUpdateState.Downloading -> state.manifest
        is AppUpdateState.Verifying -> state.manifest
        is AppUpdateState.ReadyToInstall -> state.manifest
        is AppUpdateState.Error -> state.manifest
        else -> null
    }

    AlertDialog(
        onDismissRequest = { if (!forced) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !forced,
            dismissOnClickOutside = !forced
        ),
        containerColor = garden.paperCard,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = titleText,
                    fontFamily = FontFamily.Serif,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = garden.ink
                )
                if (manifest != null) {
                    val channelLabel = if (manifest.channel.equals("companionVault", ignoreCase = true)) {
                        "私园版"
                    } else {
                        "标准版"
                    }
                    GardenTagPill(
                        text = "$channelLabel · v${manifest.latestVersionName}",
                        accent = if (forced) garden.cinnabar else garden.bamboo,
                        background = if (forced) garden.cinnabarSoft else garden.bambooSoft
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (manifest != null) {
                    Text(
                        text = "当前 v$currentVersionName (#$currentVersionCode)  →  新版 v${manifest.latestVersionName} (#${manifest.latestVersionCode}) · ${UpdateValidator.formatByteSize(manifest.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted
                    )
                    if (forced) {
                        Text(
                            text = "此版本包含必要修复或数据协议升级，需更新后继续使用。",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.cinnabarDark,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (manifest.releaseNotes.isNotBlank() && state !is AppUpdateState.Error) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = IosSquircleShape(14.dp),
                            color = garden.paper,
                            border = BorderStroke(0.6.dp, garden.lineSoft)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 180.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = manifest.releaseNotes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = garden.text,
                                    lineHeight = 19.sp
                                )
                            }
                        }
                    }
                }

                when (state) {
                    is AppUpdateState.Downloading -> {
                        val pctText = state.progress?.let { "${(it * 100f).toInt()}%" } ?: "计算中"
                        if (state.progress != null) {
                            LinearProgressIndicator(
                                progress = { state.progress },
                                modifier = Modifier.fillMaxWidth(),
                                color = garden.bamboo,
                                trackColor = garden.lineSoft
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = garden.bamboo,
                                trackColor = garden.lineSoft
                            )
                        }
                        Text(
                            text = "已下载 ${UpdateValidator.formatByteSize(state.downloadedBytes)} / ${UpdateValidator.formatByteSize(state.totalBytes)}（$pctText）",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted
                        )
                    }
                    is AppUpdateState.Verifying -> {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = garden.bamboo,
                            trackColor = garden.lineSoft
                        )
                        Text(
                            text = "正在核验 SHA-256 哈希、包标识与签名证书，请稍候…",
                            style = MaterialTheme.typography.labelSmall,
                            color = garden.muted
                        )
                    }
                    is AppUpdateState.ReadyToInstall -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = IosSquircleShape(14.dp),
                            color = garden.bambooSoft,
                            border = BorderStroke(0.6.dp, garden.bamboo)
                        ) {
                            Text(
                                text = "✓ 安装包已通过 SHA-256 与同源签名校验，覆盖安装将完整保留本地聊天、书阁与密室数据。",
                                style = MaterialTheme.typography.labelSmall,
                                color = garden.ink,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    is AppUpdateState.Error -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = IosSquircleShape(14.dp),
                            color = garden.cinnabarSoft,
                            border = BorderStroke(0.6.dp, garden.cinnabar)
                        ) {
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = garden.cinnabarDark,
                                lineHeight = 19.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            when (state) {
                is AppUpdateState.Available -> {
                    GardenWindowButton(
                        text = "立即更新",
                        primary = true,
                        onClick = { onStartDownload(false) }
                    )
                }
                is AppUpdateState.Downloading -> {
                    if (!forced) {
                        GardenWindowButton(
                            text = "后台下载",
                            primary = true,
                            onClick = onMoveToBackground
                        )
                    }
                }
                is AppUpdateState.ReadyToInstall -> {
                    GardenWindowButton(
                        text = "立即安装",
                        primary = true,
                        onClick = { onInstallApk(state.apkFile) }
                    )
                }
                is AppUpdateState.Error -> {
                    if (state.manifest != null) {
                        GardenWindowButton(
                            text = "重试下载",
                            primary = true,
                            onClick = { onStartDownload(false) }
                        )
                    } else if (!forced) {
                        GardenWindowButton(
                            text = "知道了",
                            primary = true,
                            onClick = onDismiss
                        )
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (state) {
                    is AppUpdateState.Available -> {
                        if (!forced) {
                            TextButton(onClick = onIgnoreVersion) {
                                Text("忽略此版", color = garden.muted, style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(onClick = { onStartDownload(true) }) {
                                Text("后台下载", color = garden.bamboo, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    is AppUpdateState.Downloading, is AppUpdateState.Verifying -> {
                        if (!forced) {
                            TextButton(onClick = onCancelDownload) {
                                Text("取消", color = garden.cinnabar, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    is AppUpdateState.ReadyToInstall -> {
                        if (!forced) {
                            TextButton(onClick = onDismiss) {
                                Text("稍后安装", color = garden.muted, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    is AppUpdateState.Error -> {
                        if (!forced && state.manifest != null) {
                            TextButton(onClick = onDismiss) {
                                Text("暂不更新", color = garden.muted, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
    )
}
