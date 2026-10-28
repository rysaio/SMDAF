package com.smdaf.app.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.feature.settings.SettingsViewModel
import com.smdaf.app.ui.components.MessagePanel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onLogin: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var endpoint by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf("") }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var portText by rememberSaveable { mutableStateOf(state.settings.agentPort.toString()) }

    LaunchedEffect(state.settings.aiEndpoint, state.settings.aiModel, state.settings.agentPort) {
        endpoint = state.settings.aiEndpoint
        model = state.settings.aiModel
        portText = state.settings.agentPort.toString()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            state.message?.let { message ->
                item {
                    MessagePanel(
                        title = "设置已更新",
                        detail = message,
                        actionLabel = "关闭",
                        onAction = viewModel::clearMessage,
                    )
                }
            }
            item {
                SettingsSection("账号") {
                    Text(
                        text = if (state.loggedIn) {
                            "已登录：${state.accountName}"
                        } else {
                            "登录后才能读取关注更新"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.loggedIn) {
                            OutlinedButton(onClick = viewModel::logout) {
                                Text("退出本机登录")
                            }
                        } else {
                            Button(onClick = onLogin) {
                                Text("登录 B 站")
                            }
                        }
                    }
                    Text(
                        text = "Cookie 保存在系统 WebView，不进入 Agent API，也不写入项目配置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
            item {
                SettingsSection("AI 讨论提炼") {
                    Text(
                        text = "使用 OpenAI 兼容的 Chat Completions 接口。只有主动点击“提炼讨论”或调用对应工具时，才会发送已经筛选的评论。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = { endpoint = it },
                        label = { Text("API 地址或 /v1 基址") },
                        placeholder = { Text("https://api.example.com/v1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(9.dp))
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("模型名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(9.dp))
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = {
                            Text(if (state.hasAiKey) "API Key（已保存，留空则不修改）" else "API Key")
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                viewModel.saveAi(endpoint, model, apiKey)
                                apiKey = ""
                            },
                        ) {
                            Text("保存 AI 配置")
                        }
                        if (state.hasAiKey) {
                            TextButton(onClick = viewModel::clearAiKey) {
                                Text("清除密钥")
                            }
                        }
                    }
                }
            }
            item {
                SettingsSection("Agent Gateway") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (state.agentStatus.running) {
                                    "运行中 · 127.0.0.1:${state.agentStatus.port}"
                                } else {
                                    "未启动"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = if (state.agentStatus.running) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            Text(
                                text = "MCP Streamable HTTP + REST，仅本机回环地址",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.settings.agentEnabled,
                            onCheckedChange = viewModel::setAgentEnabled,
                        )
                    }
                    if (state.agentStatus.error != null) {
                        Text(
                            text = state.agentStatus.error.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { portText = it.filter(Char::isDigit) },
                            label = { Text("端口") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = { viewModel.setAgentPort(portText) }) {
                            Text("应用端口")
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Token",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = state.revealedAgentToken ?: "••••••••••••••••",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 5.dp),
                    )
                    Row(
                        modifier = Modifier.padding(top = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        TextButton(onClick = viewModel::revealToken) { Text("显示") }
                        TextButton(onClick = viewModel::hideToken) { Text("隐藏") }
                        TextButton(onClick = viewModel::rotateToken) { Text("轮换") }
                    }
                    OutlinedButton(
                        onClick = {
                            state.revealedAgentToken?.let {
                                copyToClipboard(context, "SMDAF Agent Token", it)
                            }
                        },
                        enabled = state.revealedAgentToken != null,
                    ) {
                        Text("复制 Token")
                    }
                    Text(
                        text = "电脑端通过 adb forward tcp:${state.settings.agentPort} " +
                            "tcp:${state.settings.agentPort} 连接。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Text(
                        text = "MCP: http://127.0.0.1:${state.settings.agentPort}/mcp\n" +
                            "REST 列表: GET /v1/tools",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            item {
                SettingsSection("产品边界") {
                    BoundaryLine("关注更新是首页唯一内容来源")
                    BoundaryLine("搜索只在提交后请求")
                    BoundaryLine("播放器不加载弹幕、广告和相关推荐")
                    BoundaryLine("评论只在显式操作后读取并筛选")
                    BoundaryLine("Agent 只能调用白名单语义工具")
                }
            }
            item {
                Text(
                    text = "SMDAF 0.1.0 · 非哔哩哔哩官方客户端",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        content()
    }
}

@Composable
private fun BoundaryLine(text: String) {
    Row(
        modifier = Modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = "—",
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(end = 9.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun copyToClipboard(context: Context, label: String, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
}

