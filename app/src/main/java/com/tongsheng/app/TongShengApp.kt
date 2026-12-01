package com.tongsheng.app

import android.app.Application

/**
 * Application。
 *
 * 只做一件事：把依赖容器建起来。容器里持有麦克风、TTS、流水线，
 * 都是全局单例 —— 这样前台服务（息屏保活）和界面用的是同一套东西，
 * 不会出现「界面上显示在收音，服务那边其实已经停了」这种鬼问题。
 */
class TongShengApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
