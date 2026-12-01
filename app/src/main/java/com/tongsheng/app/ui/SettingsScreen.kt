package com.tongsheng.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tongsheng.app.AppContainer
import com.tongsheng.app.data.FREE_ASR_MODEL
import com.tongsheng.app.data.FREE_BASE_URL
import com.tongsheng.app.data.FREE_CHAT_MODEL
import com.tongsheng.app.data.Settings
import com.tongsheng.app.data.TranslateStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 设置页。
 *
 * 交互设计上做了一个关键取舍：**改任何一项都自动保存**，不给「保存」按钮设门槛。
 * 理由是用户是非程序员，很容易改完不点保存就退出去，然后发现「怎么没生效」，
 * 这种问题排查起来最耗时间。自动保存 + 底部「保存并返回」兜底，两头都照顾到。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val saved by container.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var draft by remember(saved) { mutableStateOf(saved) }

    // 改动后 400ms 自动落盘，避免每敲一个字就写一次
    LaunchedEffect(draft) {
        delay(400)
        container.saveSettings(draft)
    }

    var showKey by remember { mutableStateOf(false) }
    var probeText by remember { mutableStateOf<String?>(null) }
    var probing by remember { mutableStateOf(false) }

    val btConnected = remember { container.router.hasBluetoothOutput() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = { Text("设置") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp),
        ) {

            // ---------------- 蓝牙状态 ----------------
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = if (btConnected) "蓝牙耳机已连接" else "未检测到蓝牙耳机",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!btConnected) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "点这里去连接（不连也能用，中文会从手机外放）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            SectionTitle("接口地址 baseUrl")
            OutlinedTextField(
                value = draft.baseUrl,
                onValueChange = { draft = draft.copy(baseUrl = it) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(FREE_BASE_URL) },
            )

            Spacer(Modifier.height(16.dp))

            SectionTitle("API Key")
            OutlinedTextField(
                value = draft.apiKey,
                onValueChange = { draft = draft.copy(apiKey = it) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = if (showKey) {
                    androidx.compose.ui.text.input.VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                placeholder = { Text("粘贴你的 Key") },
                trailingIcon = {
                    TextButton(onClick = { showKey = !showKey }) {
                        Text(if (showKey) "隐藏" else "显示")
                    }
                },
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = "API Key 只存在你自己手机里，不会上传到任何第三方服务器 " +
                    "—— 语音和文字是直接发给上面填的那个服务商的。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(18.dp))

            SectionTitle("模型")
            OutlinedTextField(
                value = draft.chatModel,
                onValueChange = { draft = draft.copy(chatModel = it) },
                label = { Text("翻译模型") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(FREE_CHAT_MODEL) },
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = draft.asrModel,
                onValueChange = { draft = draft.copy(asrModel = it) },
                label = { Text("识别模型") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(FREE_ASR_MODEL) },
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = draft.ttsModel,
                onValueChange = { draft = draft.copy(ttsModel = it) },
                label = { Text("语音合成模型") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = draft.cloudTts,
            )

            Spacer(Modifier.height(14.dp))

            OutlinedButton(
                onClick = {
                    container.fillFreeDefaults()
                    // 本地 draft 也要同步，否则界面上还显示旧值
                    draft = draft.copy(
                        baseUrl = FREE_BASE_URL,
                        chatModel = FREE_CHAT_MODEL,
                        asrModel = FREE_ASR_MODEL,
                        cloudTts = false,
                    )
                    probeText = "已填入免费配置。API Key 保留你原来填的。"
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("一键填入免费配置（保留已填的 Key）")
            }

            Spacer(Modifier.height(10.dp))

            OutlinedButton(
                onClick = {
                    probing = true
                    probeText = "正在测试…"
                    scope.launch {
                        val r = container.apiProbe.testChat(draft)
                        probeText = r.message
                        probing = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                enabled = !probing,
            ) {
                Text(if (probing) "正在测试…" else "测试连接（只发一句话，不录音）")
            }

            probeText?.let { t ->
                Spacer(Modifier.height(10.dp))
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = t,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(20.dp))

            // ---------------- 翻译风格 ----------------
            SectionTitle("翻译风格")
            Spacer(Modifier.height(4.dp))
            TranslateStyle.entries.forEach { style ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = draft.style == style,
                            onClick = { draft = draft.copy(style = style) },
                        )
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = draft.style == style,
                        onClick = { draft = draft.copy(style = style) },
                    )
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(style.label, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            style.instruction,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // ---------------- 播报 ----------------
            SwitchRow(
                title = "翻译出来自动念出来",
                subtitle = "关掉就只出字幕，不出声",
                checked = draft.speakEnabled,
                onCheckedChange = { draft = draft.copy(speakEnabled = it) },
            )

            SwitchRow(
                title = "用云端语音（音质更好，按字数收费）",
                subtitle = "关掉用手机自带语音，免费但机器味重",
                checked = draft.cloudTts,
                onCheckedChange = { draft = draft.copy(cloudTts = it) },
            )

            Spacer(Modifier.height(10.dp))

            // ---------------- 语速 ----------------
            SectionTitle("语速  ${String.format("%.1f", draft.ttsSpeed)} 倍速")
            Slider(
                value = draft.ttsSpeed,
                onValueChange = { draft = draft.copy(ttsSpeed = it) },
                valueRange = 0.7f..1.6f,
                steps = 8,
                enabled = draft.speakEnabled,
            )

            Spacer(Modifier.height(6.dp))

            // ---------------- 字幕字号 ----------------
            SectionTitle("字幕   ${draft.subtitleSize} 号字")
            Slider(
                value = draft.subtitleSize.toFloat(),
                onValueChange = { draft = draft.copy(subtitleSize = it.roundToInt()) },
                valueRange = 14f..26f,
                steps = 11,
            )

            Spacer(Modifier.height(26.dp))

            Button(
                onClick = {
                    container.saveSettings(draft)
                    onBack()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("保存并返回")
            }

            Spacer(Modifier.height(18.dp))

            Text(
                text = "当前是免费方案：\n" +
                    "接口地址 $FREE_BASE_URL\n" +
                    "翻译 tencent/Hunyuan-MT-7B（免费）\n" +
                    "识别 FunAudioLLM/SenseVoiceSmall（免费）\n" +
                    "想换 OpenAI：地址改 https://api.openai.com/v1，模型填 gpt-4o-mini / whisper-1。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(10.dp))

            Text(
                text = "免费模型需要先在 siliconflow.cn 完成实名认证，否则会返回 403。" +
                    "免费额度有固定速率上限，充值也不会提高。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(30.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
