package com.webook.watch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.webook.watch.fanqie.FanqieBackupSource
import com.webook.watch.fanqie.FanqieBatchUpdater
import com.webook.watch.fanqie.FanqieCache
import com.webook.watch.fanqie.FanqieExtraPrefs
import com.webook.watch.fanqie.FanqieSourceHealth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 设置页里的「在线书源」自检面板（自包含：不需要 MainActivity 传状态）。
 *
 * 功能：
 *   1. 显示上次检测结果（持久化在 FanqieExtraPrefs，退出重进还在）；
 *   2. 「开始检测」验证 密钥 / 搜索 / 目录 / 正文（走真实的检索与正文链路，可自动刷新密钥、可降级到备用正文源）；
 *   3. 可选备用正文接口的基地址输入 / 保存 / 清空；
 *   4. 清除检测结果；
 *   5. 下载缓存占用（大小 / 书数 / 组数）与清理（清理前二次确认；正在下载/更新时拒绝清理）。
 *
 * 接线（Lead 在 SettingsScreen 的滚动 Column 里加一行即可）：
 *   `FanqieSourceStatusPanel()`    —— 放在「每组下载章数」说明文字之后、主题卡片之前最合适。
 *
 * 注意：
 *   - 检测是阻塞网络请求，面板自己在 IO 上串行执行，不会卡主线程，也不会自动跑；只有点按钮才发请求。
 *   - 检测会调用 registerkey（刷新 secret_key），和正在进行的下载共用 device.json；
 *     若正在下载，建议等下载结束再点（面板不阻止，但可能多一次密钥签发）。
 *   - 清理缓存只删 `filesDir/fanqie/` 下的工作区子目录，不会动 device.json / history.json / 书架 / 进度。
 */
@Composable
fun FanqieSourceStatusPanel(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val prefs = remember { FanqieExtraPrefs(ctx) }
    val scope = rememberCoroutineScope()
    val fanqieDir = remember { File(ctx.filesDir, "fanqie") }

    var backupInput by remember { mutableStateOf(prefs.backupBaseUrl) }
    var savedBackup by remember { mutableStateOf(prefs.backupBaseUrl) }
    var last by remember { mutableStateOf(prefs.loadHealthResult()) }
    var checking by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    var cache by remember { mutableStateOf(FanqieCache.Stats()) }
    var cacheLoaded by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        cache = withContext(Dispatchers.IO) { FanqieCache.stats(fanqieDir) }
        cacheLoaded = true
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                "在线书源",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "检测密钥、搜索、目录、正文是否都可用；可按需配置备用正文源。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            /* ---------- 上次检测状态 ---------- */
            val statusColor = when {
                last == null -> MaterialTheme.colorScheme.onSurfaceVariant
                last?.degraded == true -> MaterialTheme.colorScheme.tertiary
                last?.ok == true -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.error
            }
            Text(
                last?.summary ?: "尚未检测",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = statusColor
            )
            last?.let { r ->
                Text(
                    "上次检测：${formatHealthTime(r.checkedAt)} · 备用正文" +
                        when {
                            r.backupUsed -> "已启用"
                            r.backupConfigured -> "已配置（本次未用上）"
                            else -> "未配置"
                        },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(Modifier.fillMaxWidth()) {
                    HealthStepCell("密钥", r.step(FanqieSourceHealth.Stage.KEY), Modifier.weight(1f))
                    HealthStepCell("搜索", r.step(FanqieSourceHealth.Stage.SEARCH), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth()) {
                    HealthStepCell("目录", r.step(FanqieSourceHealth.Stage.DIRECTORY), Modifier.weight(1f))
                    HealthStepCell("正文", r.step(FanqieSourceHealth.Stage.CONTENT), Modifier.weight(1f))
                }
                // 失败的阶段给出原因（最多两行，太长就省略）
                val firstBad = r.steps.firstOrNull { !it.ok && it.detail.isNotBlank() }
                if (firstBad != null) {
                    Text(
                        "${firstBad.label}：${if (firstBad.skipped) firstBad.detail + "（未测）" else firstBad.detail}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val contentStep = r.step(FanqieSourceHealth.Stage.CONTENT)
                if (contentStep != null && contentStep.ok && contentStep.viaBackup) {
                    Text(
                        "正文：${contentStep.detail}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            /* ---------- 检测按钮 ---------- */
            Button(
                onClick = {
                    if (checking) return@Button
                    checking = true
                    message = ""
                    progressText = "准备检测…"
                    val base = prefs.backupBaseUrl
                    scope.launch {
                        try {
                            val result = FanqieSourceHealth.check(fanqieDir, base) { p ->
                                // 回调来自 IO 线程：切回主线程写 Compose 状态
                                scope.launch(Dispatchers.Main.immediate) {
                                    if (checking) progressText = p
                                }
                            }
                            prefs.saveHealthResult(result)
                            last = result
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            message = "检测失败：${e.message ?: e.javaClass.simpleName}"
                        } finally {
                            checking = false
                            progressText = ""
                        }
                    }
                },
                enabled = !checking,
                modifier = Modifier.fillMaxWidth().height(36.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                if (checking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("检测中…", style = MaterialTheme.typography.labelMedium)
                } else {
                    Text("开始检测", style = MaterialTheme.typography.labelMedium)
                }
            }
            if (checking) {
                Text(
                    progressText.ifBlank { "检测中…" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (last != null && !checking) {
                TextButton(
                    onClick = {
                        prefs.clearHealthResult()
                        last = null
                        message = "检测结果已清除"
                    },
                    modifier = Modifier.height(28.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("清除检测结果", style = MaterialTheme.typography.labelSmall)
                }
            }

            /* ---------- 备用正文源 ---------- */
            Spacer(Modifier.height(2.dp))
            Text(
                "备用正文源（可选）",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                if (savedBackup.isBlank()) "未配置：只用官方源。"
                else "当前端点：${FanqieBackupSource.batchUrl(savedBackup) ?: "未配置"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "只在官方正文刷新密钥后仍无效时尝试；填兼容 batch_full 的基地址（留空=关闭）。只走正文，搜索/目录仍用官方。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = backupInput,
                onValueChange = { backupInput = it },
                enabled = !checking,
                singleLine = false,
                maxLines = 2,
                placeholder = { Text("https://备用地址（可带路径前缀）", style = MaterialTheme.typography.labelSmall) },
                textStyle = MaterialTheme.typography.labelSmall,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        try {
                            val norm = FanqieBackupSource.normalizeBase(backupInput)
                            val changed = norm != prefs.backupBaseUrl
                            prefs.saveBackupBase(norm)
                            savedBackup = norm
                            backupInput = norm // 回显规范化后的结果（空 = 已清空）
                            if (changed) {
                                // 备用配置变了，旧的自检结论不再代表当前配置
                                prefs.clearHealthResult()
                                last = null
                            }
                            message = if (norm.isEmpty()) "已关闭备用正文源（只用官方源）"
                            else "备用地址已保存，可点「开始检测」验证"
                        } catch (e: IllegalArgumentException) {
                            message = "地址无效：${e.message ?: "格式不对"}"
                        }
                    },
                    enabled = !checking,
                    modifier = Modifier.height(32.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                ) {
                    Text(if (savedBackup.isBlank()) "保存备用地址" else "更新备用地址", style = MaterialTheme.typography.labelSmall)
                }
                if (savedBackup.isNotBlank()) {
                    TextButton(
                        onClick = {
                            backupInput = ""
                            try {
                                prefs.saveBackupBase("")
                                savedBackup = ""
                                prefs.clearHealthResult()
                                last = null
                                message = "已关闭备用正文源（只用官方源）"
                            } catch (e: IllegalArgumentException) {
                                message = "清空失败：${e.message}"
                            }
                        },
                        enabled = !checking,
                        modifier = Modifier.height(32.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Text("清空", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            /* ---------- 下载缓存 ---------- */
            Spacer(Modifier.height(2.dp))
            Text(
                "下载缓存",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                when {
                    !cacheLoaded -> "正在统计缓存占用…"
                    cache.isEmpty -> "暂无未完成的下载缓存"
                    else -> "占用 ${FanqieCache.formatSize(cache.bytes)} · ${cache.books} 本书 · ${cache.groups} 组"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "只含未合并的断点章组；已导入书架的书和阅读进度不受影响。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (confirmClear) {
                Text(
                    "确认清理全部下载缓存？未完成的下载断点会丢失，下次需从缺章重新开始；已导入的书不受影响。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            confirmClear = false
                            if (FanqieCache.isBusyNow()) {
                                message = "正在下载/更新中，暂时不能清理缓存"
                            } else {
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) { FanqieCache.clearAll(fanqieDir) }
                                    cache = withContext(Dispatchers.IO) { FanqieCache.stats(fanqieDir) }
                                    cacheLoaded = true
                                    message = when {
                                        res.blocked -> "正在下载/更新中，暂时不能清理缓存"
                                        res.failedBooks > 0 -> "已清理 ${FanqieCache.formatSize(res.freedBytes)}，有 ${res.failedBooks} 个目录没删掉"
                                        res.freedBytes == 0L && res.removedBooks == 0 -> "没有可清理的下载缓存"
                                        else -> "已清理 ${FanqieCache.formatSize(res.freedBytes)}（${res.removedBooks} 本 · ${res.removedGroups} 组）"
                                    }
                                }
                            }
                        },
                        modifier = Modifier.height(32.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                    ) { Text("确认清理", style = MaterialTheme.typography.labelSmall) }
                    TextButton(
                        onClick = { confirmClear = false },
                        modifier = Modifier.height(32.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) { Text("取消", style = MaterialTheme.typography.labelSmall) }
                }
            } else {
                Button(
                    onClick = {
                        if (cache.isEmpty) {
                            message = "没有可清理的下载缓存"
                        } else if (FanqieCache.isBusyNow()) {
                            message = "正在下载/更新中，暂时不能清理缓存"
                        } else {
                            confirmClear = true
                        }
                    },
                    enabled = cacheLoaded && !checking,
                    modifier = Modifier.height(32.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                ) { Text("清理下载缓存", style = MaterialTheme.typography.labelSmall) }
            }

            if (message.isNotBlank()) {
                Text(
                    message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
        }
    }
}

@Composable
private fun HealthStepCell(label: String, step: FanqieSourceHealth.Step?, modifier: Modifier = Modifier) {
    val color = when {
        step == null -> MaterialTheme.colorScheme.onSurfaceVariant
        step.ok -> MaterialTheme.colorScheme.primary
        step.skipped -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.error
    }
    Text(
        "$label：${step?.statusText ?: "无记录"}",
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

private fun formatHealthTime(ms: Long): String {
    if (ms <= 0L) return "未知"
    return try {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
    } catch (e: Throwable) {
        ""
    }
}

/**
 * 书架底部的在线更新浮条（由 MainActivity 在 LibraryScreen 之上叠加，不需要改 LibraryScreen）。
 *
 * 两种状态：
 *   - [progress] != null：批量更新进行中，显示「第几本 / 共几本 · 书名」、细状态和总进度条；**点一下请求停止**（调用方弹确认后取消任务）。
 *   - [progress] == null 且 [pendingUpdates] > 0：自动检查发现书架有 N 本书可更新；**点一下开始全部更新（只补新章）**。
 * 两者都没有时什么都不画（不占位、不拦截触摸）。
 */
@Composable
fun FanqieLibraryUpdateBanner(
    progress: FanqieBatchUpdater.Progress?,
    pendingUpdates: Int,
    onStartAll: () -> Unit,
    onCancelBatch: () -> Unit
) {
    if (progress == null && pendingUpdates <= 0) return
    Box(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            tonalElevation = 2.dp,
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { if (progress != null) onCancelBatch() else onStartAll() }
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 7.dp)) {
                if (progress != null) {
                    Text(
                        "批量更新 ${progress.bookIndex}/${progress.bookTotal} · 点此停止",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        progress.title,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (progress.detail.isNotBlank()) {
                        Text(
                            progress.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress.fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        trackColor = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.22f)
                    )
                } else {
                    Text(
                        "有 $pendingUpdates 本书可更新",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "点此全部更新（只补新章）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}
