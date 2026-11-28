package com.smdaf.app.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smdaf.app.data.feed.CreatorGroup
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.designsystem.SmdafIcons

/**
 * 关注页聚合 UP 分类管理弹窗（Material 3 默认 `ModalBottomSheet`）：
 * - 列表态：新建分类、重命名、删除、点击进入成员勾选；
 * - 成员勾选态：按关键字筛选已加载的关注 UP、复选即时保存归属、支持底部加载更多关注 UP。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreatorGroupSheet(
    groups: List<CreatorGroup>,
    creators: List<FollowedCreator>,
    followingHasMore: Boolean,
    loadingMoreFollowing: Boolean,
    initialEditingGroupId: Long? = null,
    onCreateGroup: (String) -> Unit,
    onRenameGroup: (Long, String) -> Unit,
    onDeleteGroup: (Long) -> Unit,
    onToggleMember: (Long, Long) -> Unit,
    onLoadMoreFollowing: () -> Unit,
    onDismiss: () -> Unit,
) {
    var editingGroupId by remember(initialEditingGroupId) { mutableStateOf(initialEditingGroupId) }
    var newGroupName by remember { mutableStateOf("") }
    var creatorFilter by remember { mutableStateOf("") }
    var renamingGroup by remember { mutableStateOf<CreatorGroup?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    val activeEditingGroup = editingGroupId?.let { id -> groups.firstOrNull { it.id == id } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, bottom = 26.dp),
        ) {
            if (activeEditingGroup == null) {
                Text(
                    text = "管理聚合分类",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newGroupName,
                        onValueChange = { newGroupName = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("输入新分类名称（如：科技、播客）") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                val trimmed = newGroupName.trim()
                                if (trimmed.isNotEmpty()) {
                                    onCreateGroup(trimmed)
                                    newGroupName = ""
                                }
                            },
                        ),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Button(
                        onClick = {
                            val trimmed = newGroupName.trim()
                            if (trimmed.isNotEmpty()) {
                                onCreateGroup(trimmed)
                                newGroupName = ""
                            }
                        },
                        enabled = newGroupName.trim().isNotEmpty(),
                        modifier = Modifier.height(50.dp),
                    ) {
                        Icon(SmdafIcons.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新建")
                    }
                }

                Spacer(Modifier.height(12.dp))
                if (groups.isEmpty()) {
                    Text(
                        text = "还没有自定义分类，新建后可将多位常看 UP 聚合到同一频道。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                    ) {
                        items(groups, key = { it.id }) { group ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        creatorFilter = ""
                                        editingGroupId = group.id
                                    }
                                    .padding(horizontal = 6.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = group.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${group.memberMids.size} 位 UP 主 · 点击勾选成员",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        renamingGroup = group
                                        renameDraft = group.name
                                    },
                                ) {
                                    Text("改名")
                                }
                                IconButton(
                                    onClick = { onDeleteGroup(group.id) },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = SmdafIcons.Trash,
                                        contentDescription = "删除分类",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = { editingGroupId = null },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.Back,
                            contentDescription = "返回分类列表",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeEditingGroup.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "已选 ${activeEditingGroup.memberMids.size} 位 UP 主",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("完成")
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = creatorFilter,
                    onValueChange = { creatorFilter = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("筛选关注 UP 主") },
                    shape = RoundedCornerShape(12.dp),
                )
                Spacer(Modifier.height(8.dp))

                val memberSet = remember(activeEditingGroup.memberMids) {
                    activeEditingGroup.memberMids.toHashSet()
                }
                val filteredCreators = remember(creators, creatorFilter) {
                    val q = creatorFilter.trim()
                    if (q.isBlank()) creators
                    else creators.filter { it.name.contains(q, ignoreCase = true) }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                ) {
                    items(filteredCreators, key = { it.mid }) { creator ->
                        val checked = creator.mid in memberSet
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onToggleMember(activeEditingGroup.id, creator.mid) }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            AuthorAvatar(avatarUrl = creator.avatarUrl, size = 34.dp)
                            Text(
                                text = creator.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { onToggleMember(activeEditingGroup.id, creator.mid) },
                            )
                        }
                    }

                    if (followingHasMore || loadingMoreFollowing) {
                        item(key = "load-more-creators") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (loadingMoreFollowing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    TextButton(onClick = onLoadMoreFollowing) {
                                        Text("加载更多关注 UP")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val targetRename = renamingGroup
    if (targetRename != null) {
        AlertDialog(
            onDismissRequest = { renamingGroup = null },
            title = { Text("重命名分类") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    placeholder = { Text("分类名称") },
                    shape = RoundedCornerShape(10.dp),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = renameDraft.trim()
                        if (trimmed.isNotEmpty()) {
                            onRenameGroup(targetRename.id, trimmed)
                        }
                        renamingGroup = null
                    },
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingGroup = null }) {
                    Text("取消")
                }
            },
        )
    }
}
