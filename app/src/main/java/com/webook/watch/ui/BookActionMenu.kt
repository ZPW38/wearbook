package com.webook.watch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.webook.watch.data.BookMeta

/**
 * 书架长按一本书弹出的操作菜单：在线更新 / 删除 / 取消。
 *
 * 用小屏自己的卡片 + 竖排按钮（和 UpdateDialog 一个套路），不用 Material 的 DropdownMenu ——
 * 后者在圆形表盘上会贴边被裁，按钮也容易被弧线切掉。
 */
@Composable
fun BookActionMenu(
    book: BookMeta,
    /** 是否有在线来源（之前在线搜/下过，或书名能对上一本）—— 没有就说明清楚 */
    canUpdateOnline: Boolean,
    onUpdateOnline: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.66f)),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.padding(horizontal = 14.dp).fillMaxWidth()
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState())
                    .padding(start = 15.dp, end = 15.dp, top = 13.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "《${book.title}》",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${book.author.ifBlank { "佚名" }} · ${book.chapterCount} 章",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = onUpdateOnline,
                    enabled = canUpdateOnline,
                    modifier = Modifier.fillMaxWidth().height(38.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Text("在线更新", style = MaterialTheme.typography.labelMedium)
                }
                if (!canUpdateOnline) {
                    Text(
                        "这本书不是在腕上书的在线搜书里下的，没法自动在线更新。可先到在线搜书搜同名书下载，之后就能一键更新。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4, overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.fillMaxWidth().height(38.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Text(
                        "删除",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = onDismiss) {
                        Text("取消", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
