package com.tongsheng.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.util.Log
import com.tongsheng.app.pipeline.OutputTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * 双路音频路由 —— 本项目的技术地基。
 *
 * 要解决的问题：中文译文要进「我」的蓝牙耳机，英文译文要从手机外放给「对方」听，
 * 两路并行、互不干扰。
 *
 * 实现原理：Android 从 6.0 起，`MediaPlayer.setPreferredDevice(AudioDeviceInfo)`
 * 可以指定这一个播放器走哪个输出设备。所以给中文播报挂上蓝牙耳机、
 * 给英文播报挂上内置扬声器，两路就分开了。
 *
 * ## ⚠️ 已知风险（必须真机验证）
 * 部分国产 ROM（尤其带「音频策略」定制的）会忽略 setPreferredDevice，
 * 强制把音频送默认设备。表现是：中文也从外放出来了。
 * 检测方法看 [routeReport]，降级方案是全部走耳机（见 [resolveTarget]）。
 */
class AudioRouter(private val context: Context) {

    companion object {
        private const val TAG = "AudioRouter"
    }

    private val am: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /** 当前正在播的播放器，用于打断 */
    @Volatile
    private var current: MediaPlayer? = null

    /** 所有可用的输出设备，诊断用 */
    fun outputDevices(): List<AudioDeviceInfo> =
        am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.toList() ?: emptyList()

    /** 是否连着蓝牙耳机（含 TWS / 头戴 / BLE） */
    fun hasBluetoothOutput(): Boolean = outputDevices().any { it.isBluetooth() }

    /** 是否连着有线耳机 */
    fun hasWiredOutput(): Boolean = outputDevices().any {
        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
    }

    /** 有没有「只给我听」的私密通道（蓝牙或有线） */
    fun hasPrivateOutput(): Boolean = hasBluetoothOutput() || hasWiredOutput()

    /**
     * 找目标设备。
     *
     * 耳机优先蓝牙（面对面场景用户戴的就是蓝牙耳机），没蓝牙就退到有线。
     * 都找不到时返回 null，调用方应改用外放并在 UI 上提示。
     */
    private fun findDevice(target: OutputTarget): AudioDeviceInfo? {
        val devices = outputDevices()
        return when (target) {
            OutputTarget.HEADPHONE ->
                devices.firstOrNull { it.isBluetooth() }
                    ?: devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }

            OutputTarget.SPEAKER ->
                devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

            /** 跟随系统默认，不干预路由 */
            OutputTarget.AUTO -> null
        }
    }

    /**
     * 最终决定往哪儿播。
     *
     * 关键降级逻辑：要播「给我听」但没有任何私密设备时，
     * 只能外放（否则用户啥也听不到），这时候 [PlaybackRoute.degraded] 为 true，
     * UI 应该提示「没连耳机，中文也会外放」。
     */
    fun resolveTarget(target: OutputTarget): PlaybackRoute {
        if (target == OutputTarget.AUTO) {
            return PlaybackRoute(OutputTarget.AUTO, null, degraded = false)
        }
        val device = findDevice(target)
        if (device != null) {
            return PlaybackRoute(target, device, degraded = false)
        }
        // 耳机找不到 → 降级外放
        if (target == OutputTarget.HEADPHONE) {
            val spk = findDevice(OutputTarget.SPEAKER)
            return PlaybackRoute(OutputTarget.SPEAKER, spk, degraded = true)
        }
        return PlaybackRoute(target, null, degraded = false)
    }

    /**
     * 播放音频文件到指定通道，**等播完才返回**。
     *
     * 「等播完才返回」很重要：上层靠返回时机来决定何时解除闭麦，
     * 提前返回会导致回声防护失效、自己把自己的话再听一遍。
     *
     * @return 是否成功播完
     */
    suspend fun play(file: File, target: OutputTarget): Boolean =
        withContext(Dispatchers.Main) {
            val route = resolveTarget(target)
            suspendCancellableCoroutine { cont ->
                val mp = MediaPlayer()
                var settled = false

                fun finish(ok: Boolean) {
                    if (settled) return
                    settled = true
                    runCatching { mp.release() }
                    if (current === mp) current = null
                    if (cont.isActive) cont.resume(ok)
                }

                try {
                    mp.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    mp.setDataSource(file.absolutePath)
                    mp.prepare()

                    // 关键一步：指定输出设备
                    route.device?.let { dev ->
                        val ok = mp.setPreferredDevice(dev)
                        if (!ok) {
                            Log.w(TAG, "setPreferredDevice 被拒绝，目标=${dev.productName}；改走默认设备")
                        }
                    }

                    mp.setOnCompletionListener { finish(true) }
                    mp.setOnErrorListener { _, what, extra ->
                        Log.e(TAG, "播放出错 what=$what extra=$extra")
                        finish(false)
                        true
                    }

                    current = mp
                    mp.start()

                    cont.invokeOnCancellation {
                        runCatching { mp.stop() }
                        finish(false)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "播放失败", e)
                    finish(false)
                }
            }
        }

    /** 播放一段音频字节（云端 TTS 返回的通常是 mp3/wav，MediaPlayer 自己认） */
    suspend fun playBytes(bytes: ByteArray, target: OutputTarget): Boolean {
        val f = File.createTempFile("tts_", ".audio", context.cacheDir)
        return try {
            f.writeBytes(bytes)
            play(f, target)
        } catch (e: Exception) {
            Log.e(TAG, "写临时文件失败", e)
            false
        } finally {
            runCatching { f.delete() }
        }
    }

    /** 打断当前播放（比如用户点了暂停） */
    fun stopCurrent() {
        current?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        current = null
    }

    /** 诊断信息，设置页「测试连接」旁边可以显示，排障时非常有用 */
    fun routeReport(): String {
        val devices = outputDevices()
        if (devices.isEmpty()) return "未检测到任何输出设备"
        val sb = StringBuilder()
        for (d in devices) {
            val tag = when {
                d.isBluetooth() -> "蓝牙"
                d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "外放"
                d.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "听筒"
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> "有线"
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
                else -> "其他"
            }
            sb.append("[$tag] ${d.productName}\n")
        }
        return sb.toString().trimEnd()
    }

    private fun AudioDeviceInfo.isBluetooth(): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        ) return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                type == AudioDeviceInfo.TYPE_BLE_BROADCAST ||
                // 助听器也走 BLE，对这类用户同样算「耳机侧」
                type == AudioDeviceInfo.TYPE_HEARING_AID
        } else false
    }
}

/**
 * 一次播放的实际落点。
 * @param requested 上层想播到哪
 * @param device   实际选中的设备，null 表示跟随系统默认
 * @param degraded 是否发生了降级（想播耳机但没有耳机 → 外放）
 */
data class PlaybackRoute(
    val requested: OutputTarget,
    val device: AudioDeviceInfo?,
    val degraded: Boolean,
) {
    val deviceName: String
        get() = when {
            device != null -> device.productName.toString()
            else -> "系统默认"
        }
}
