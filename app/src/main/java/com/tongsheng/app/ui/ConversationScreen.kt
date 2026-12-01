package com.tongsheng.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tongsheng.app.AppContainer
import com.tongsheng.app.pipeline.Mode
import com.tongsheng.app.pipeline.PipelineState
import com.tongsheng.app.pipeline.Speaker
import com.tongsheng.app.pipeline.Utterance

/**
 * 对话页：气泡字幕 + 状态条 + 底部暂停键。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationScreen(
    container: AppContainer,
    mode: Mode,
    state: PipelineState,
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    val pipeline = container.pipeline

    val utterances by pipeline.utterances.collectAsStateWithLifecycle()
    val status by pipeline.status.collectAsStateWithLifecycle()
    val notice by pipeline.notice.collectAsStateWithLifecycle()
    val settings by container.settings.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }

    // 新气泡进来就滚到底，用户不用手动滑
    LaunchedEffect(utterances.size) {
        if (utterances.isNotEmpty()) {
            listState.animateScrollToItem(utterances.lastIndex)
        }
    }

    // 一次性提示走 Snackbar，比弹窗温和
    LaunchedEffect(notice) {
        val msg = notice ?: return@LaunchedEffect
        pipeline.consumeNotice()
        snackbar.showSnackbar(msg)
    }

    val isPaused = state is PipelineState.Paused

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = if (mode == Mode.LISTEN) "连续听英文" else "实时翻译",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    // 手动纠正「谁在说话」。判错率约 10%，这个按钮是兜底
                    IconButton(onClick = { pipeline.toggleNextSpeaker() }) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = "切换说话人")
                    }
                    IconButton(onClick = onOpenHistory) {
                        Icon(Icons.Default.History, contentDescription = "历史记录")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
            )
        },
        bottomBar = {
            BottomBar(
                isPaused = isPaused,
                onToggle = {
                    if (isPaused) pipeline.resume() else pipeline.pause()
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (utterances.isEmpty()) {
                EmptyHint(mode = mode)
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item { Spacer(Modifier.height(6.dp)) }

                    // 不用 key：本次会话的 Utterance 还没落库，id 都是 0，
                    // 用它当 key 会撞成重复键直接崩。列表最多 200 条，重建开销可忽略。
                    items(utterances) { u ->
                        Bubble(utterance = u, subtitleSize = settings.subtitleSize)
                    }

                    item { Spacer(Modifier.height(10.dp)) }
                }
            }
        }
    }
}

@Composable
private fun BottomBar(isPaused: Boolean, onToggle: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Button(
                onClick = onToggle,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(
                    imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = null,
                )
                Spacer(Modifier.width(8.dp))
                Text(if (isPaused) "继续" else "暂停")
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (isPaused) "点一下继续" else "暂停后不再收音，也不产生费用",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * 一句话的气泡。
 *
 * 我（中文）靠右，对方（英文）靠左 —— 这是聊天软件养成的习惯，
 * 用户不用学就知道谁说的。
 */
@Composable
private fun Bubble(utterance: Utterance, subtitleSize: Int) {
    val isMe = utterance.speaker == Speaker.ME
    val alignment = if (isMe) Alignment.End else Alignment.Start

    val containerColor = when {
        utterance.failed -> MaterialTheme.colorScheme.errorContainer
        isMe -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val contentColor = when {
        utterance.failed -> MaterialTheme.colorScheme.onErrorContainer
        isMe -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment,
    ) {
        Text(
            text = if (isMe) "我说 · 中文" else "对方说 · English",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 3.dp),
        )

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = containerColor),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth(0.9f),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                Text(
                    text = utterance.sourceText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.65f),
                )

                if (utterance.translatedText.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = utterance.translatedText,
                        fontSize = subtitleSize.sp,
                        fontWeight = FontWeight.Medium,
                        color = contentColor,
                    )
                }

                if (utterance.failed && !utterance.errorMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = utterance.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor,
                    )
                }
            }
        }
    }
}

/**
 * 空态：给操作要点。
 *
 * 这几条是从实战里总结的（原版 App 的文案），比如「一次只说一个人」
 * ——两个人都说话时麦克风收到的是一团混合音频，谁都识别不准，
 * 提前说清楚比事后解释省钱。
 */
@Composable
private fun EmptyHint(mode: Mode) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 22.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.SwapHoriz,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }

        Spacer(Modifier.height(18.dp))

        Text(
            text = if (mode == Mode.LISTEN) {
                "把英文内容放出来\n中文会一句句念给你听"
            } else {
                "手机放桌上，直接说话就行\n对方说英文会翻成中文念给你听"
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )

        Spacer(Modifier.height(22.dp))

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "小提示",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "• 说话正常语速、一句一句说，翻得最快最准\n" +
                        "• 一次只说一个人，两个人同时说会互相盖住\n" +
                        "• 每句约有 1~3 秒延迟，这是网络决定的，慢半拍属正常\n" +
                        "• 重要场合（签约、看病）请让对方确认关键信息，别完全依赖翻译",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
