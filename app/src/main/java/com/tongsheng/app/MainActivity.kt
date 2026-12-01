package com.tongsheng.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.tongsheng.app.ui.AppRoot
import com.tongsheng.app.ui.theme.TongShengTheme

/**
 * 唯一的 Activity。
 *
 * 界面全部用 Compose，导航靠内部状态切换，不引 Navigation 组件
 * —— 只有 4 个页面，加一层导航库是给自己找麻烦。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as TongShengApp).container

        // 进界面先问通知权限（Android 13+）。前台服务的通知没有它就不显示，
        // 但服务本身还能跑，所以拒绝了也不拦着用户用。
        requestNotificationPermissionIfNeeded()

        setContent {
            TongShengTheme {
                AppRoot(container = container)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return

        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* 拒了就算了 */ }
            .launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopService(Intent(this, com.tongsheng.app.service.TranslateService::class.java))
    }
}
