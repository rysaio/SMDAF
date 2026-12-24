package com.smdaf.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.FavoriteRemoveRedDark
import com.smdaf.app.ui.theme.FavoriteRemoveRedLight

@Composable
fun FavoriteCategorySheet(
    currentCategory: String,
    categories: List<String>,
    onSelectCategory: (String) -> Unit,
    onCreateCategory: (String) -> Unit,
    onRemoveFavorite: () -> Unit,
    onDismiss: () -> Unit,
    bilibiliFolders: List<BilibiliFavoriteFolder> = emptyList(),
    foldersLoading: Boolean = false,
    onToggleBilibiliFolder: ((BilibiliFavoriteFolder) -> Unit)? = null,
) {
    var newCategory by remember { mutableStateOf("") }
    val useRemoteFolders = onToggleBilibiliFolder != null && (foldersLoading || bilibiliFolders.isNotEmpty())
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val removeFavoriteColor = if (isDark) FavoriteRemoveRedDark else FavoriteRemoveRedLight

    SmdafBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, bottom = 26.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (useRemoteFolders) "选择收藏夹" else "选择收藏分类",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(
                    onClick = {
                        onRemoveFavorite()
                        onDismiss()
                    },
                ) {
                    Text("取消收藏", color = removeFavoriteColor)
                }
            }

            Spacer(Modifier.height(6.dp))
            if (useRemoteFolders) {
                if (foldersLoading && bilibiliFolders.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                } else {
                    bilibiliFolders.forEach { folder ->
                        CategorySelectRow(
                            label = if (folder.mediaCount > 0) "${folder.title}（${folder.mediaCount}）" else folder.title,
                            selected = folder.isFavorited,
                            onClick = { onToggleBilibiliFolder(folder) },
                        )
                    }
                }
            } else {
                CategorySelectRow(
                    label = "默认收藏",
                    selected = currentCategory.isBlank(),
                    onClick = {
                        onSelectCategory("")
                        onDismiss()
                    },
                )
                categories.forEach { cat ->
                    CategorySelectRow(
                        label = cat,
                        selected = currentCategory == cat,
                        onClick = {
                            onSelectCategory(cat)
                            onDismiss()
                        },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newCategory,
                    onValueChange = { newCategory = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(if (useRemoteFolders) "新建收藏夹" else "新建分类名称", fontSize = 13.sp) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            val trimmed = newCategory.trim()
                            if (trimmed.isNotEmpty()) {
                                onCreateCategory(trimmed)
                                onDismiss()
                            }
                        },
                    ),
                    shape = RoundedCornerShape(12.dp),
                )
                Button(
                    onClick = {
                        val trimmed = newCategory.trim()
                        if (trimmed.isNotEmpty()) {
                            onCreateCategory(trimmed)
                            onDismiss()
                        }
                    },
                    enabled = newCategory.trim().isNotEmpty(),
                    modifier = Modifier.height(50.dp),
                ) {
                    Icon(SmdafIcons.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("创建")
                }
            }
        }
    }
}

@Composable
private fun CategorySelectRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 14.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        if (selected) {
            Icon(
                imageVector = SmdafIcons.Check,
                contentDescription = "已选中",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
