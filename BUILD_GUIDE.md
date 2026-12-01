# 构建与打包指南

> 面向不是程序员的人。每一步都写了「为什么」和「失败了怎么看」。
> 全程不需要懂 Gradle 是什么。

---

## 目录

1. [装环境（三条路线选一条）](#一装环境)
2. [第一次编译](#二第一次编译)
3. [装到手机上](#三装到手机上)
4. [打正式版 APK（要签名）](#四打正式版-apk)
5. [常见报错怎么修](#五常见报错)
6. [真机验证清单（最重要）](#六真机验证清单)
7. [调参指南](#七调参指南)

---

## 一、装环境

### 路线 A：装 Android Studio（推荐，最省心）

一次性装齐 JDK、SDK、Gradle，不用自己拼。

1. **下载**：官网 `developer.android.com/studio`（国内直连很慢，见下面「下载提速」）
2. 安装时一路下一步，装到默认位置
3. 首次启动会问你 SDK 装哪，用默认的就行
4. 打开 SDK Manager（右上角齿轮 → SDK Manager），确认装了：
   - **Android SDK Platform 34**
   - **Android SDK Build-Tools 34.0.0**
   - **Android SDK Command-line Tools**（这个不装会报 `cmdline-tools not found`）

### 路线 B：只装命令行环境（硬盘紧张时用）

```powershell
# 1) JDK 17（清华 Adoptium 镜像，比官网快很多）
#    下载 jdk-17 的 zip 解压到 C:\Users\你的用户名\jdks\jdk-17
#    然后设环境变量：
[Environment]::SetEnvironmentVariable("JAVA_HOME", "C:\Users\你的用户名\jdks\jdk-17", "User")

# 2) Android SDK：下 commandline-tools，解压到
#    C:\Users\你的用户名\AppData\Local\Android\Sdk\cmdline-tools\latest
#    然后装组件：
sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"

# 3) Gradle 8.7：下 zip 解压到 C:\Users\你的用户名\gradle\gradle-8.7
#    把 C:\Users\你的用户名\gradle\gradle-8.7\bin 加进 PATH
```

### 路线 C：项目里已经有 gradlew

如果项目根目录能看到 `gradlew.bat`，那 Gradle 都不用单独装，
直接跳到第二步。**本仓库默认没有带 gradlew**，原因见下面「关于 wrapper」。

### ⚠️ 关于 Gradle Wrapper

本仓库带了 `gradle/wrapper/gradle-wrapper.properties`，但**没带
`gradle-wrapper.jar`**（二进制文件，需要联网下载）。补上的两种办法：

```powershell
# 办法一：装好 Gradle 8.7 后，在项目根目录执行一次
gradle wrapper --gradle-version 8.7

# 办法二：Android Studio 打开项目后会自动问你要不要用本地 Gradle，
#        选「Use local Gradle distribution」指向 Gradle 8.7 即可
```

生成之后 `build.bat` 就能用了。

### 下载提速（国内必备）

| 东西 | 换哪个源 | 实测速度 |
|---|---|---|
| Gradle 发行包 | `mirrors.cloud.tencent.com/gradle/` | 1.6 MB/s |
| Maven 依赖 | 阿里云（本项目 `settings.gradle.kts` 已配好） | 快 |
| JDK | 清华 Adoptium 镜像 | 快 |
| Android SDK | `mirrors.cloud.tencent.com/AndroidSDK/` | 快 |

Google 官方源在国内实测 **26 KB/s**，1.5GB 的 Studio 要下 16 小时。别硬等。

**下大包的建议**：用 4 线程分段下载再合并，比单线程断点续传稳
（单线程容易中途被掐断，前面的白下）。

---

## 二、第一次编译

### 方式 1：双击 `build.bat`

脚本会自动找 JDK 17、生成 `local.properties`、调 Gradle 编译。

### 方式 2：手动

```powershell
$env:JAVA_HOME = "C:\Users\你的用户名\jdks\jdk-17"
cd 项目目录
.\gradlew.bat assembleDebug
# 没有 wrapper 就用：gradle assembleDebug
```

### 方式 3：Android Studio

File → Open → 选项目文件夹 → 等右下角进度条跑完 → 菜单 Build → Build APK(s)

### 关键前置：两个文件必须对

**1. `local.properties`**（不提交到 git，每台机器不一样）

```properties
sdk.dir=C\:\\Users\\你的用户名\\AppData\\Local\\Android\\Sdk
```

**2. `gradle.properties` 里的 JDK 锁定**（最容易卡人的坑）

Android Studio 2026 自带 **JDK 25**，而 Gradle 8.7 跑不了 JDK 25，会报：

```
Unsupported class file major version 65
```

解法：在 `gradle.properties` 里加一行（注意反斜杠要双写加转义）

```properties
org.gradle.java.home=C\:\\Users\\你的用户名\\jdks\\jdk-17
```

### 产物在哪

```
app\build\outputs\apk\debug\app-debug.apk    约 17 MB
```

参考耗时：首次约 12 分钟（要下依赖），之后改代码增量约 1 分钟。

---

## 三、装到手机上

**方式 1（最简单）**：把 APK 拷到手机，用文件管理器点开安装。
会提示「未知来源」，允许一次即可。

**方式 2（开发者模式）**：

1. 手机设置 → 关于手机 → 连点「版本号」7 次 → 开启开发者选项
2. 开发者选项 → 打开「USB 调试」
3. 数据线连电脑，手机弹窗选「允许」
4. 电脑执行：

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

---

## 四、打正式版 APK

debug 版能用，但**装的时候会显示「调试版」、体积也大**。要给别人用，打个 release。

### 1. 生成签名文件（只需一次，**务必保管好**）

```powershell
& "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -v `
  -keystore tongsheng-release.jks `
  -alias tongsheng `
  -keyalg RSA -keysize 2048 -validity 10000
```

会问你密码、名字、单位，随便填，**密码一定要记住**。
丢了签名文件，以后就没法给同一个 App 升级了（只能卸载重装）。

### 2. 配置签名

项目根目录新建 `keystore.properties`（已在 `.gitignore` 里，不会传到 GitHub）：

```properties
storeFile=tongsheng-release.jks
storePassword=你刚设的密码
keyAlias=tongsheng
keyPassword=你刚设的密码
```

然后在 `app/build.gradle.kts` 的 `android {}` 块**前面**加：

```kotlin
val keystoreProps = java.util.Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
```

在 `android {}` 里的 `buildTypes` 中给 `release` 加：

```kotlin
release {
    isMinifyEnabled = false
    proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    signingConfig = signingConfigs.create("release") {
        storeFile = file(keystoreProps.getProperty("storeFile") ?: "")
        storePassword = keystoreProps.getProperty("storePassword")
        keyAlias = keystoreProps.getProperty("keyAlias")
        keyPassword = keystoreProps.getProperty("keyPassword")
    }
}
```

### 3. 打包

```powershell
.\gradlew.bat assembleRelease
```

产物：`app\build\outputs\apk\release\app-release.apk`

### 关于 iOS

**明确不做。** 这个 App 的架构依赖安卓特有的
`setPreferredDevice` 双路音频路由，iOS 上没有对应能力，UI 和音频层都要重写。
业务逻辑（流水线、prompt、断句）可以照搬。

---

## 五、常见报错

| 报错 | 原因 | 解法 |
|---|---|---|
| `Unsupported class file major version 65` | 用了 JDK 25 | `gradle.properties` 里锁 `org.gradle.java.home` 到 JDK 17 |
| `SDK location not found` | 没有 `local.properties` | 新建，写 `sdk.dir=...` |
| `cmdline-tools component is missing` | SDK 没装命令行工具 | SDK Manager 里勾上 Command-line Tools |
| `Observed package id ... in inconsistent location` | 手工改过 SDK 目录名 | 删掉 `platforms/android-34/package.xml` |
| `CocoaPods not installed` | 这是 iOS 的报错 | 本项目不做 iOS，忽略 |
| `Gradle build failed` 且没有具体原因 | 缓存脏了 | `gradle clean` 再编；还不行删 `~/.gradle/caches` |
| `Plugin [id: 'com.google.devtools.ksp'] was not found` | 镜像缺 KSP | 确认 `settings.gradle.kts` 里 `gradle-plugin` 仓库在 |
| 编译过了但装不上，提示「与已安装应用签名不同」 | 之前装过别人打的包 | 先卸载旧版再装 |
| Bash 里 `JAVA_HOME=...` 不生效 | 少了 `export` | 用 `export JAVA_HOME=...`，或改用 PowerShell 的 `$env:JAVA_HOME` |

---

## 六、真机验证清单

**这是最重要的一节。** 这套代码的逻辑是完整的，但**没有在任何手机上跑过**。
下面 8 项必须逐条实测，打勾或打叉。别急着加功能。

| # | 验证项 | 怎么验 | 结果 |
|---|---|---|---|
| 1 | **延迟到底几秒** | 掐表：对方说完 → 你听到中文。目标 < 2s | ☐ |
| 2 | **双路音频是否真分离** | 戴耳机让对方说英文，中文有没有从外放漏出来？ | ☐ |
| 3 | **回声自激防护够不够** | 外放英文时，App 会不会把自己的英文再识别一遍、再翻成中文？ | ☐ |
| 4 | **断句 420ms 合不合适** | 说话中间稍微停顿，会不会被切成两句？（切碎了调大） | ☐ |
| 5 | **SenseVoice 认不认多余参数** | 看日志有没有 400。有就把 `EXTRA_PARAMS_ENABLED` 改 `false` | ☐ |
| 6 | **Hunyuan 听不听风格指令** | 三种风格各翻一句，结果是不是一个样？ | ☐ |
| 7 | **系统 TTS 中文包在不在** | 播报有没有声音。没声音就是缺语音包 | ☐ |
| 8 | **Android 14 前台服务** | 息屏 5 分钟再亮屏，还在收音吗？ | ☐ |

### 每项不合格怎么修

**#2 中文从外放漏出来**
部分国产 ROM（带音频策略定制的）会忽略 `setPreferredDevice`。
检查办法：设置页看蓝牙状态，再听中文从哪出来。
修法：短期降级「全部走耳机」，长期要按机型做适配。
代码位置：`audio/AudioRouter.kt` 的 `resolveTarget()`。

**#3 还会自激（听到自己刚说的话被再翻一遍）**
把 `PipelineManager.kt` 里的 `ECHO_TAIL_MS` 从 `250` 调到 `400` 或 `600`。

**#4 句子被切碎**
把 `audio/SpeechSegmenter.kt` 构造参数的 `silenceHoldMs` 从 `420` 调到 `600`。
反过来，觉得反应慢就调到 `300`。

**#5 识别一直 400**
把 `asr/OpenAiAsrEngine.kt` 的 `EXTRA_PARAMS_ENABLED` 改成 `false`。
官方协议只公开了 `file` 和 `model` 两个字段，我们多发的那两个是赌它忽略。

**#6 三种风格翻出来一样**
Hunyuan-MT-7B 是翻译专用模型，很可能压根不读 system prompt。两个改法：
1. 把 `translate/LlmTranslateEngine.kt` 的 `STYLE_IN_USER_MESSAGE` 改成 `true`
   （把风格指令塞进 user message，MT 模型通常只看 user）
2. 换 `XingChenAGI/Xing4.0-29B`（免费、通用模型、听得懂指令，但更慢）

**#7 没声音**
手机设置里装中文语音包（设置 → 语言与输入 → 文字转语音 → 装中文）。
或者设置页打开「用云端语音」（花钱但省事）。

---

## 七、调参指南

按「对体验影响从大到小」排：

| 参数 | 位置 | 当前值 | 调大的效果 |
|---|---|---|---|
| `silenceHoldMs` | `SpeechSegmenter` 构造参数 | 420 | 断句更保守，延迟↑，不易切碎 |
| `ECHO_TAIL_MS` | `PipelineManager` | 250 | 回声防护更强，但停顿感更明显 |
| `energyThreshold` | `SpeechSegmenter` | 500 | 抗噪更强，但小声说话收不到 |
| `READ_TIMEOUT_S` | `net/Api.kt` | 10 | 弱网更宽容，但卡住时等更久 |
| `speed` | 设置页 | 1.0 | 播报更快 |
| `subtitleSize` | 设置页 | 18 | 字幕更大 |

**两个最影响手感的**：`silenceHoldMs` 和翻译的 system prompt
（`LlmTranslateEngine.systemPrompt()`）。

---

## 八、这个项目后续要做什么

1. **先做真机验证**（第六节），别急着加功能
2. 按实测结果调参
3. 再考虑 V2：
   - 术语表（行业词固定译法）
   - 生词本（听到不会的词自动记下来）
   - 连续听课模式的逐句回看
4. 想上应用商店：需要营业执照、软件著作权、应用备案。这是另一件事，
   跟这份代码无关，但时间要提前规划（备案通常要 2~4 周）
