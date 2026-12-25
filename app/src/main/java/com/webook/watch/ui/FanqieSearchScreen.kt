package com.webook.watch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.webook.watch.R
import com.webook.watch.fanqie.FanqieClient
import com.webook.watch.fanqie.FanqieHistoryStore
import com.webook.watch.ui.components.M3Card

/**
 * 在线搜书（番茄）。
 *
 * 一个页面里承载：输入 → 结果列表 → 详情（选范围）→ 分组下载 → 历史记录。
 *
 * 下载按章组落盘、补齐后自动按章序合并成一本 EPUB，再走现有的 parseAndStore：
 * 复用已有的 EPUB 解析 / 去重 / 更新书逻辑，阅读、朗读、目录无缝可用。
 */
@Composable
fun FanqieSearchScreen(
    /** 当前阶段：search / list / detail / downloading / done / error / history */
    phase: String,
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<FanqieClient.SearchBook>,
    onSearch: () -> Unit,
    onPick: (FanqieClient.SearchBook) -> Unit,
    /** detail 阶段 */
    selected: FanqieClient.SearchBook?,
    chapters: List<FanqieClient.ChapterRef>,
    selectedFrom: Int,
    selectedTo: Int,
    /** 选中范围里已落盘的章数（>0 表示可续传） */
    cachedChapters: Int,
    onFromChange: (Int) -> Unit,
    onToChange: (Int) -> Unit,
    onDownload: () -> Unit,
    /** downloading 阶段 */
    progressDone: Int,
    progressTotal: Int,
    statusText: String,
    error: String?,
    /** 下载历史（失败/未完成的可点进去接着补） */
    history: List<FanqieHistoryStore.Record>,
    onBack: () -> Unit,
    /** 出错界面的一键重试：按当前选择的书/范围（或当前搜索词）重来 */
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onOpenHistory: () -> Unit,
    /** 打开「发现」页签（按分类/关键词直接找书） */
    onOpenDiscover: () -> Unit = {},
    /** 从「发现」回到搜索页签 */
    onOpenSearchTab: () -> Unit = {},
    /** 在「发现」里点了一个分类关键词 → 立即搜它 */
    onDiscoverPick: (String) -> Unit = {},
    onHistoryPick: (FanqieHistoryStore.Record) -> Unit,
    onHistoryRemove: (FanqieHistoryStore.Record) -> Unit,
    /** true = 这次是书架长按「在线更新」的全屏流程（只补新章；出错时重试/返回走更新专用路径） */
    onlineUpdate: Boolean = false
) {
    Column(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(
                Modifier.fillMaxWidth().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = "返回",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    "在线搜书", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (phase == "discover") {
                    TextButton(onClick = onOpenSearchTab, modifier = Modifier.padding(end = 0.dp)) {
                        Text("搜索", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = onOpenHistory, modifier = Modifier.padding(end = 4.dp)) {
                        Text("记录", style = MaterialTheme.typography.labelSmall)
                    }
                } else if (phase == "search" || phase == "list" || phase == "detail" || phase == "error") {
                    TextButton(onClick = onOpenDiscover, modifier = Modifier.padding(end = 0.dp)) {
                        Text("发现", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = onOpenHistory, modifier = Modifier.padding(end = 4.dp)) {
                        Text("记录", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        when (phase) {
            "search" -> Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    label = { Text("书名 / 作者", style = MaterialTheme.typography.labelSmall) },
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = onSearch,
                    enabled = query.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("搜索", style = MaterialTheme.typography.labelMedium) }
                Text(
                    "搜索结果和正文来自番茄小说公开接口，仅供个人阅读使用。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }

            "discover" -> Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "按分类随便逛逛，点一下直接搜",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val cats = listOf(
                    "都市" to "都市", "悬疑" to "悬疑", "科幻" to "科幻", "历史" to "历史",
                    "言情" to "言情", "玄幻" to "玄幻", "修仙" to "修仙", "系统流" to "系统流",
                    "无限流" to "无限流", "末世" to "末世", "克苏鲁" to "克苏鲁", "游戏" to "游戏"
                )
                cats.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { (label, kw) ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.weight(1f).clickable { onDiscoverPick(kw) }
                            ) {
                                Text(
                                    label, style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp)
                                )
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            "list" -> {
                if (results.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("正在搜索…", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(results, key = { it.bookId + "|" + it.name }) { b ->
                            M3Card(onClick = { onPick(b) }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text(b.name, style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${b.author} · ${if (b.chapterCount > 0) "共 ${b.chapterCount} 章" else "章数以目录为准"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                    if (b.isAudio) {
                                        // 听书条目：正文是语音转写文本，不是原版文字。排在文字书后面，并明确标出来
                                        Text(
                                            "听书（转写）· 非文字原版",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(top = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            "detail" -> {
                val total = chapters.size
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(selected?.name ?: "", style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${selected?.author.orEmpty()} · 共 $total 章",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (selected?.isAudio == true) {
                        Text(
                            "听书（转写）版：正文由语音转写而来，同音错字较多，不是原版文字。点「下载并导入」会先提醒，可选择去搜文字版。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (total > 0) {
                        Text("下载范围（从第 ${selectedFrom + 1} 章 到第 ${selectedTo + 1} 章）",
                            style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RangeStepper("起", selectedFrom + 1, total) { v -> onFromChange(v - 1) }
                            RangeStepper("止", selectedTo + 1, total) { v -> onToChange(v - 1) }
                        }
                        if (cachedChapters > 0) {
                            Text("已有 $cachedChapters 章缓存在本机，点继续只补缺的",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary)
                        }
                        Button(
                            onClick = onDownload,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                        ) {
                            val n = selectedTo - selectedFrom + 1
                            Text(
                                if (cachedChapters >= n) "合并并导入（$n 章）"
                                else if (cachedChapters > 0) "继续下载（还缺 ${n - cachedChapters} 章）"
                                else "下载并导入（$n 章）",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        Text(
                            "缺的章会自动重试；全部齐全才合并成一本。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text("正在拉取目录…", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (error != null) {
                        Text(error, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            "downloading" -> Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(if (onlineUpdate) "正在在线更新" else "正在下载", style = MaterialTheme.typography.titleSmall)
                Text(statusText, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (progressTotal > 0) {
                    LinearProgressIndicator(
                        progress = { (progressDone.toFloat() / progressTotal).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("$progressDone / $progressTotal 章",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    if (onlineUpdate) "只补下书架里还没有的新章；旧章不重下。返回会暂停，已下好的新章不会丢，再长按「在线更新」可继续。"
                    else "返回会暂停；已落盘的章不会丢，可在「记录」里继续。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            "history" -> {
                if (history.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("还没有下载记录", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(history, key = { it.bookId }) { r ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                onClick = { onHistoryPick(r) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    Modifier.padding(start = 12.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(r.title, style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${stateLabel(r)} · ${r.downloaded}/${r.to - r.from + 1} 章",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (r.state == "failed") MaterialTheme.colorScheme.error
                                                    else if (r.state == "done") MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 2.dp)
                                        )
                                        Text(
                                            "第 ${r.from + 1}-${r.to + 1} 章" + if (r.message.isNotBlank()) " · ${r.message}" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(onClick = { onHistoryRemove(r) }, modifier = Modifier.size(34.dp)) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_close),
                                            contentDescription = "删除记录 ${r.title}",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(if (phase == "done") "完成" else "出错了",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (phase == "done") MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error)
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error)
                }
                if (phase == "done" && statusText.isNotBlank()) {
                    Text(statusText, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (phase != "done") {
                    Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                        Text(if (onlineUpdate) "重试更新（只补缺章）"
                             else if (selected != null && chapters.isNotEmpty()) "重试下载（只补缺章）"
                             else if (query.isNotBlank()) "重试搜索"
                             else "重试",
                            style = MaterialTheme.typography.labelMedium)
                    }
                    val hasSelection = selected != null && chapters.isNotEmpty()
                    TextButton(onClick = onDismissError) {
                        Text(if (onlineUpdate) "回书架" else if (hasSelection) "回详情" else "知道了",
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

private fun stateLabel(r: FanqieHistoryStore.Record): String = when (r.state) {
    "done" -> "已导入"
    "failed" -> "缺章，可续传"
    else -> "未完成"
}

/**
 * 范围步进器：标签 + 当前值 + −/+ 两个小按钮。
 * 手表屏太小，不放大输入框；点 − / + 以 1 章为步长调整。
 */
@Composable
private fun RangeStepper(label: String, value: Int, total: Int, onChange: (Int) -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 2.dp))
            Text(
                "−", style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable(enabled = value > 1) { onChange((value - 1).coerceAtLeast(1)) }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Text(
                "$value", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.width(30.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Text(
                "+", style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable(enabled = value < total) { onChange((value + 1).coerceAtMost(total)) }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}
