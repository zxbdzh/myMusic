package com.github.mytv.music.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.github.mytv.music.data.ai.AiSettings
import com.github.mytv.music.data.ai.AiWebSearchMode
import com.github.mytv.music.ui.MusicActions
import com.github.mytv.music.ui.components.ConnectedToggleGroup
import kotlinx.coroutines.launch

@Composable
internal fun AiSettingsScreen(
    settings: AiSettings,
    actions: MusicActions,
    onBack: () -> Unit,
    embedded: Boolean = false,
) {
    var draft by remember { mutableStateOf(settings) }
    var saved by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun edit(next: AiSettings) {
        draft = next
        saved = false
    }

    SettingsPage(SettingsSection.Ai, embedded, onBack) {
        item(key = "aiNote", contentType = "note") {
            SettingsNote(
                "点「AI 推荐」时才会请求模型；开启「收藏时自动分类」后，每次收藏还会额外调用一次。" +
                    "歌曲名、艺人、专辑、歌单名和少量样本会发送到你填写的地址；API Key 只保存在本机设置里。",
            )
        }
        item(key = "aiForm", contentType = "settingRow") {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("启用 AI 推荐", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "在「加到歌单」里显示推荐按钮",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = draft.enabled, onCheckedChange = { edit(draft.copy(enabled = it)) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("收藏时自动分类", style = MaterialTheme.typography.titleMedium)
                        Text(
                            when {
                                !draft.enabled -> "先开启 AI 推荐"
                                !draft.configured -> "先填写 Base URL 和 Model"
                                else -> "收藏后从该平台已有歌单里选一张归入；没有合适的就只保留收藏"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = draft.autoClassifyOnFavorite,
                        onCheckedChange = { edit(draft.copy(autoClassifyOnFavorite = it)) },
                        enabled = draft.enabled && draft.configured,
                    )
                }
                OutlinedTextField(
                    value = draft.baseUrl,
                    onValueChange = { edit(draft.copy(baseUrl = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL") },
                    placeholder = { Text("https://api.openai.com/v1") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draft.model,
                    onValueChange = { edit(draft.copy(model = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Model") },
                    placeholder = { Text("gpt-4o-mini") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draft.apiKey,
                    onValueChange = { edit(draft.copy(apiKey = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("API Key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draft.promptTemplate,
                    onValueChange = { edit(draft.copy(promptTemplate = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("分类规则（可选）") },
                    placeholder = { Text("例如：优先归入语言或年代歌单；现场版归入现场。") },
                    minLines = 3,
                    maxLines = 6,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { edit(draft.copy(promptTemplate = "")) }) { Text("清空样板") }
                }
                Text("网页搜索", style = MaterialTheme.typography.titleMedium)
                ConnectedToggleGroup(
                    options = AiWebSearchMode.entries,
                    selected = draft.webSearch,
                    onSelect = { edit(draft.copy(webSearch = it)) },
                    label = {
                        when (it) {
                            AiWebSearchMode.Off -> "关闭"
                            AiWebSearchMode.Native -> "服务自带"
                            AiWebSearchMode.Tavily -> "Tavily"
                            AiWebSearchMode.AnySearch -> "AnySearch"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                when (draft.webSearch) {
                    AiWebSearchMode.Tavily -> OutlinedTextField(
                        value = draft.tavilyApiKey,
                        onValueChange = { edit(draft.copy(tavilyApiKey = it)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Tavily API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    AiWebSearchMode.AnySearch -> OutlinedTextField(
                        value = draft.anySearchApiKey,
                        onValueChange = { edit(draft.copy(anySearchApiKey = it)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("AnySearch API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    else -> Unit
                }
                Button(
                    onClick = {
                        scope.launch {
                            actions.saveAiSettings(draft)
                            saved = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (saved) "已保存" else "保存 AI 设置") }
            }
        }
        item(key = "aiPrivacy", contentType = "note") {
            SettingsNote("网页搜索会把歌曲名和艺人发给搜索服务；不需要时可以选「关闭」。分类样板只追加规则，固定的 JSON 输出契约不会被改坏。")
        }
    }
}
