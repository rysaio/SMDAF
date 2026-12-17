package com.smdaf.app.feature.feedback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.smdaf.app.ui.components.*
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.SettingsBackgroundDark
import com.smdaf.app.ui.theme.SettingsBackgroundLight

@Composable
fun FeedbackDialog(onDismiss: () -> Unit) {
    val appContext = LocalContext.current.applicationContext
    val autoInfo = remember(appContext) { feedbackAutoInfo(appContext) }
    val api = remember { FeedbackApi() }
    val viewModel: FeedbackViewModel = viewModel { FeedbackViewModel(api::submit, autoInfo) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val background = if (colors.background.luminance() < 0.5f) SettingsBackgroundDark else SettingsBackgroundLight

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(background).systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(SmdafIcons.Back, contentDescription = "返回", tint = colors.onSurface) }
                Text("应用内反馈", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp)) {
                item {
                    FeedbackForm(
                        state, viewModel::selectType, viewModel::selectCategory, viewModel::selectSubcategory,
                        viewModel::updateContent, viewModel::updateContact, viewModel::submit,
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedbackForm(
    state: FeedbackUiState,
    onTypeSelected: (String) -> Unit,
    onCategorySelected: (String?) -> Unit,
    onSubcategorySelected: (String?) -> Unit,
    onContentChange: (String) -> Unit,
    onContactChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    Column(Modifier.fillMaxWidth()) {
        state.message?.let { message ->
            val success = state.succeeded
            val container = if (success) {
                if (isDark) Color(0xFF2E7D32).copy(alpha = 0.35f) else Color(0xFFE6F4EA)
            } else if (isDark) colors.error.copy(alpha = 0.25f) else colors.error.copy(alpha = 0.12f)
            val contentColor = if (success) {
                if (isDark) Color(0xFFA5D6A7) else Color(0xFF1B5E20)
            } else if (isDark) Color(0xFFFFB4AB) else colors.error
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                shape = RoundedCornerShape(12.dp), color = container,
            ) {
                Text(message, fontSize = 13.5.sp, color = contentColor, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
        FieldLabel("反馈类型")
        ChoiceRow(FEEDBACK_TYPES, state.type, !state.submitting) { onTypeSelected(it ?: state.type) }
        FieldLabel("一级分类（可选）")
        ChoiceRow(FEEDBACK_CATEGORIES, state.category, !state.submitting, onCategorySelected)
        FEEDBACK_SUBCATEGORIES[state.category].orEmpty().takeIf { it.isNotEmpty() }?.let { subs ->
            FieldLabel("二级分类（可选）")
            ChoiceRow(subs, state.subcategory, !state.submitting, onSubcategorySelected)
        }
        FieldLabel("反馈内容")
        OutlinedTextField(
            value = state.content, onValueChange = onContentChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            enabled = !state.submitting, placeholder = { Text("请描述你遇到的问题或建议…") },
            supportingText = { Text("${state.content.trim().length}/$MAX_CONTENT_CHARS") },
            minLines = 5, maxLines = 8, shape = RoundedCornerShape(12.dp),
            colors = smdafNeutralOutlinedTextFieldColors(),
        )
        FieldLabel("联系方式（可选）")
        OutlinedTextField(
            value = state.contact, onValueChange = onContactChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            enabled = !state.submitting, placeholder = { Text("邮箱、QQ 等，便于我们回复你") },
            supportingText = { Text("${state.contact.length}/$MAX_CONTACT_CHARS") },
            singleLine = true, shape = RoundedCornerShape(12.dp),
            colors = smdafNeutralOutlinedTextFieldColors(),
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onSubmit, enabled = !state.submitting,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(48.dp),
            shape = RoundedCornerShape(12.dp), colors = smdafNeutralButtonColors(),
        ) { Text(if (state.submitting) "正在提交…" else "提交反馈") }
        Text(
            "请勿在反馈中填写密码、验证码等敏感信息；联系方式仅用于回复本次反馈。",
            fontSize = 12.sp, lineHeight = 17.sp, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp).padding(top = 10.dp, bottom = 8.dp),
        )
    }
}

@Composable
private fun FieldLabel(text: String) = Text(
    text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceRow(options: List<FeedbackChoice>, selected: String?, enabled: Boolean, onSelect: (String?) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            val isSelected = option.code == selected
            SmdafChoiceChip(option.label, isSelected, { onSelect(if (isSelected) null else option.code) }, enabled = enabled)
        }
    }
}
