package com.tongsheng.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tongsheng.app.AppContainer
import com.tongsheng.app.pipeline.Mode
import com.tongsheng.app.service.TranslateService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 页面。
 *
 * 只有 4 个页面，用状态切换就够，不引 Navigation 组件 ——
 * 引了要多一层路由配置，排查「为什么没跳过去」时更费劲。
 */
sealed interface Screen {
    data object Home : Screen
    data class Conversation(val mode: Mode) : Screen
    data object Settings : Screen
    data object History : Screen
}

/**
 * 应用外壳：管导航、管权限、管首次隐私提示。
 */
@Composable
fun AppRoot(container: AppContainer) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }

    // 用户点了模式但还没拿到麦克风权限时，先记下来，授权成功后再进
    var pendingMode by remember { mutableStateOf<Mode?>(null) }

    val settings by container.settings.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()

    val pipeline = container.pipeline
    val state by pipeline.state.collectAsStateWithLifecycle()

    // 首次启动的隐私提示。用 first() 只读一次，避免每次重组都弹
    var showDisclaimer by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val accepted = container.settingsStore.disclaimerAccepted.first()
        if (!accepted) showDisclaimer = true
    }

    /** 需要的运行时权限：录音是核心，蓝牙是给「中文进耳机」用的 */
    fun requiredPermissions(): Array<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }.toTypedArray()

    fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    /** 进对话页：先起前台服务，再开流水线 */
    fun enterConversation(mode: Mode) {
        ContextCompat.startForegroundService(
            context,
            Intent(context, TranslateService::class.java)
        )
        screen = Screen.Conversation(mode)
        pipeline.start(mode)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val mode = pendingMode ?: return@rememberLauncherForActivityResult
        pendingMode = null

        if (result[Manifest.permission.RECORD_AUDIO] == true) {
            enterConversation(mode)
        } else {
            // 没给录音权限就进不去。留在这个页面，Home 上会显示提示
            pipeline.start(mode) // 这一步会失败并给出「麦克风打开失败」的提示
        }
    }

    fun launchMode(mode: Mode) {
        if (!hasAudioPermission()) {
            pendingMode = mode
            permissionLauncher.launch(requiredPermissions())
        } else {
            enterConversation(mode)
        }
    }

    /** 离开对话页：停流水线 + 停服务，别让麦克风在后台空转 */
    fun leaveConversation() {
        pipeline.stop()
        context.stopService(Intent(context, TranslateService::class.java))
        screen = Screen.Home
    }

    when (val s = screen) {
        Screen.Home -> HomeScreen(
            settings = settings,
            onPickMode = ::launchMode,
            onOpenSettings = { screen = Screen.Settings },
            onOpenHistory = { screen = Screen.History },
        )

        is Screen.Conversation -> ConversationScreen(
            container = container,
            mode = s.mode,
            state = state,
            onBack = ::leaveConversation,
            onOpenHistory = { screen = Screen.History },
        )

        Screen.Settings -> SettingsScreen(
            container = container,
            onBack = { screen = Screen.Home },
        )

        Screen.History -> HistoryScreen(
            container = container,
            onBack = {
                // 从对话页进来的回对话页，否则回首页
                screen = if (state is com.tongsheng.app.pipeline.PipelineState.Running ||
                    state is com.tongsheng.app.pipeline.PipelineState.Paused
                ) {
                    Screen.Conversation(Mode.FACE_TO_FACE)
                } else {
                    Screen.Home
                }
            },
        )
    }

    // ------------------------------------------------------------------
    // 首次使用提示：产品红线，不能删
    // ------------------------------------------------------------------
    if (showDisclaimer) {
        AlertDialog(
            onDismissRequest = { /* 必须点按钮，不允许点外面关掉 */ },
            title = { Text("开始前，先说清楚三件事") },
            text = {
                Text(
                    "1. 翻译不是 100% 准确。签合同、看病这类重要场合，\n" +
                        "   关键信息一定要让对方确认，别完全指望它。\n\n" +
                        "2. 面对面对话时会录到对方的声音。录音只在你手机上\n" +
                        "   转成文字，不会保存音频文件。请礼貌告知对方。\n\n" +
                        "3. API Key 只存在你自己手机里。语音和文字会直接发给\n" +
                        "   你在设置里填的那个服务商，不经过我们。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDisclaimer = false
                    scope.launch { container.settingsStore.acceptDisclaimer() }
                }) { Text("知道了") }
            },
        )
    }
}
