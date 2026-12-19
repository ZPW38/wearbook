package com.webook.watch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.webook.watch.R
import com.webook.watch.fanqie.FanqieClient
import com.webook.watch.ui.components.M3Card

/**
 * 在线搜书（番茄）。
 *
 * 三个状态在一个页面里：
 *   输入 → 搜索中 → 结果列表 → 选书 → 下载进度 → 完成（导入书架）
 *
 * 下载做成"整章下载到本地 EPUB"再走现有的 parseAndStore：
 *   - 复用已有的 EPUB 解析 / 去重 / 更新书逻辑
 *   - 阅读器、进度、朗读、目录全部无缝可用
 */
@Composable
fun FanqieSearchScreen(
    /** 当前阶段：search / list / detail / downloading / done / error */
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
    onFromChange: (Int) -> Unit,
    onToChange: (Int) -> Unit,
    onDownload: () -> Unit,
    /** downloading 阶段 */
    progressDone: Int,
    progressTotal: Int,
    statusText: String,
    error: String?,
    onBack: () -> Unit,
    onDismissError: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(
                Modifier.fillMaxWidth().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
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
            }
        }

        when (phase) {
            "search" -> Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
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

            "list" -> {
                if (results.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("没搜到，换个词试试", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(results) { b ->
                            M3Card(onClick = { onPick(b) }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text(b.name, style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${b.author} · ${b.wordCount / 10000} 万字",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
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
                    if (total > 0) {
                        Text("下载范围（从第 ${selectedFrom + 1} 章 到第 ${selectedTo + 1} 章）",
                            style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RangeStepper("起", selectedFrom + 1, total) { v -> onFromChange(v - 1) }
                            RangeStepper("止", selectedTo + 1, total) { v -> onToChange(v - 1) }
                        }
                        Button(
                            onClick = onDownload,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                        ) {
                            Text("下载并导入（${selectedTo - selectedFrom + 1} 章）",
                                style = MaterialTheme.typography.labelMedium)
                        }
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
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("正在下载", style = MaterialTheme.typography.titleSmall)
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
            }

            else -> Column(
                Modifier.fillMaxWidth().padding(16.dp),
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
                if (phase != "done") {
                    Button(onClick = onDismissError) { Text("知道了", style = MaterialTheme.typography.labelMedium) }
                }
            }
        }
    }
}

/**
 * 范围步进器：标签 + 当前值 + −/+ 两个小按钮。
 * 手表屏太小，不放大输入框；点 − / + 以 1 章为步长调整（长按不加速，简单可靠）。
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
