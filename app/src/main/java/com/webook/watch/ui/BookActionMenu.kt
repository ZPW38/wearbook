package com.webook.watch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.webook.watch.data.BookMeta

/**
 * 书架长按一本书弹出的操作菜单：在线更新 / 搜同名书 / 删除 / 取消。
 *
 * 圆屏能放的高度很有限：标题一行、一行书讯、一个主按钮、下面「删除」与「取消」并排，
 * 整块还能上下滚动兜底。不用 Material 的 DropdownMenu —— 它会贴边被圆形表盘裁掉。
 *
 * 本地导入的书没有番茄下载记录，不能直接在线更新 —— 主按钮就变成「搜同名书」：
 * 一键带书名去在线搜书并立刻搜索，选中对应版本下载后走 UpdateOffer（更新保留进度 / 两本都留）。
 */
@Composable
fun BookActionMenu(
    book: BookMeta,
    /** 是否有在线来源（之前在线搜/下过，或书名能对上一本）—— 没有就说明清楚 */
    canUpdateOnline: Boolean,
    onUpdateOnline: () -> Unit,
    onSearchSameName: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.68f)),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.padding(horizontal = 22.dp).fillMaxWidth()
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    book.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${book.author.ifBlank { "佚名" }} · ${book.chapterCount} 章",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )

                if (canUpdateOnline) {
                    Button(
                        onClick = onUpdateOnline,
                        modifier = Modifier.fillMaxWidth().height(34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text("在线更新（只补新章）", style = MaterialTheme.typography.labelMedium)
                    }
                } else {
                    Button(
                        onClick = onSearchSameName,
                        modifier = Modifier.fillMaxWidth().height(34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text("搜同名书", style = MaterialTheme.typography.labelMedium)
                    }
                    Text(
                        "本地导入的书没有在线来源，不能直接更新。点上面一键搜同名书，选中下载可覆盖更新并保留进度。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDelete) {
                        Text(
                            "删除",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text(
                            "取消",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
