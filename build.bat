@echo off
REM ============================================================
REM  随身同传 一键构建脚本
REM  用法：双击本文件，或在项目目录执行 build.bat
REM ============================================================
setlocal

REM ---- 1. 定位 JDK 17 ----
REM Gradle 8.7 必须用 JDK 17。用 Android Studio 自带的 JDK 25 会报
REM "Unsupported class file major version 65"。这里按优先级找。
if defined JAVA_HOME (
    echo [1/4] 使用环境变量 JAVA_HOME = %JAVA_HOME%
    goto :jdk_ok
)

set "CANDIDATE=%USERPROFILE%\jdks\jdk-17"
if exist "%CANDIDATE%\bin\java.exe" (
    set "JAVA_HOME=%CANDIDATE%"
    echo [1/4] 找到 JDK 17: %JAVA_HOME%
    goto :jdk_ok
)

set "CANDIDATE=C:\Program Files\Java\jdk-17"
if exist "%CANDIDATE%\bin\java.exe" (
    set "JAVA_HOME=%CANDIDATE%"
    echo [1/4] 找到 JDK 17: %JAVA_HOME%
    goto :jdk_ok
)

echo [错误] 没找到 JDK 17。
echo        请安装 JDK 17（推荐清华 Adoptium 镜像），
echo        或设置环境变量 JAVA_HOME 指向 JDK 17 目录。
goto :fail

:jdk_ok

REM ---- 2. 检查 Android SDK ----
if not exist "local.properties" (
    if defined ANDROID_HOME (
        echo sdk.dir=%ANDROID_HOME:\=\\%> local.properties
        echo [2/4] 已根据 ANDROID_HOME 生成 local.properties
    ) else (
        echo [警告] 没有 local.properties 也没有 ANDROID_HOME。
        echo        请在项目根目录新建 local.properties，写一行：
        echo        sdk.dir=C\:\\Users\\你的用户名\\AppData\\Local\\Android\\Sdk
    )
) else (
    echo [2/4] local.properties 已存在
)

REM ---- 3. 选择构建器 ----
if exist "gradlew.bat" (
    set "BUILDER=gradlew.bat"
    echo [3/4] 使用项目自带的 Gradle Wrapper
) else (
    where gradle >nul 2>nul
    if errorlevel 1 (
        echo [错误] 既没有 gradlew.bat，PATH 里也没有 gradle。
        echo        两个办法：
        echo          A. 在项目目录执行一次：gradle wrapper --gradle-version 8.7
        echo          B. 直接用 Android Studio 打开项目（推荐）
        goto :fail
    )
    set "BUILDER=gradle"
    echo [3/4] 使用系统安装的 Gradle
)

REM ---- 4. 编译 ----
echo [4/4] 开始编译 assembleDebug ...
call %BUILDER% assembleDebug
if errorlevel 1 (
    echo.
    echo [失败] 编译没通过。常见原因见 BUILD_GUIDE.md 的「排错」一节。
    goto :fail
)

echo.
echo ============================================================
echo  编译成功
echo  APK 位置：app\build\outputs\apk\debug\app-debug.apk
echo ============================================================
goto :end

:fail
echo.
pause
exit /b 1

:end
pause
endlocal
