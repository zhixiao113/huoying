# Android 屏幕采集诊断 APK

`android-capture-app/` 是首个真实 Android 桥接验证包。它只申请用户授权的
`MediaProjection`，由媒体投影前台服务创建 `VirtualDisplay` 和 `ImageReader`，显示帧数、分辨率与平均帧率。
它不调用游戏、不注入点击、不做 OCR，也不上传图像。用于确认小米 15 的授权、横屏尺寸和帧流。

## 构建

本机需要 Android SDK 35、Build Tools 35 和 Android Gradle Plugin 8.8.1。仓库不提交 SDK 路径，
Android 工程自带 Gradle 8.10.2 wrapper。在 PowerShell 中按实际位置设置 SDK，并把 Gradle 缓存放在工作区：

```powershell
$env:ANDROID_HOME = 'D:\soft\android202422\sdk_home'
$env:GRADLE_USER_HOME = (Join-Path (Get-Location) '.local\gradle')
.\android-capture-app\gradlew.bat -p android-capture-app assembleDebug lintDebug --offline --no-daemon --console plain
```

APK 位于 `android-capture-app/app/build/outputs/apk/debug/app-debug.apk`。

## GitHub Actions 构建与发布

推送到 `main` 或创建 Pull Request 时，`ci.yml` 会自动运行 Java/Gradle 检查、前端测试、Android
SDK 35 构建和 lint。Android debug APK 会作为 Actions artifact 保存 14 天。

要发布给用户，从 `main` 创建带 `v` 前缀的 tag，例如：

```powershell
git tag v0.1.0
git push origin v0.1.0
```

`release.yml` 会构建签名 release APK，生成同名 `.apk.sha256` 校验文件，并创建 GitHub Release。Release tag
会注入 `versionName` 和单调的 `versionCode`，因此安装后的版本会跟随 tag 变化。
Release workflow 需要在仓库 Settings 的 Actions secrets 中配置以下四项：

- `ANDROID_RELEASE_KEYSTORE_BASE64`，release keystore 的 Base64 内容
- `ANDROID_RELEASE_STORE_PASSWORD`
- `ANDROID_RELEASE_KEY_ALIAS`
- `ANDROID_RELEASE_KEY_PASSWORD`

keystore 和密码不能提交到仓库。用户可以从 GitHub Release 的 Assets 下载 APK 和 SHA-256 文件，
校验通过后手动安装。应用内的“检查更新”会读取 GitHub Releases API 的 latest release，要求发布 tag
使用 `vMAJOR.MINOR.PATCH` 格式且版本高于当前版本，按 APK 文件名匹配 `.apk.sha256`，校验摘要后再
交给 Android 系统安装确认。当前诊断包没有静默安装能力，也不会绕过系统确认。摘要校验用于发现传输
损坏，发布包的真实性仍由 Android APK 签名和 GitHub Actions 的签名 Secrets 保证。

首次安装可以使用 debug APK。debug 签名与 Release 签名不同，之后要使用应用内更新，必须先安装同一
Release 签名生成的版本，不能直接用 debug 包覆盖 Release 包。

当前仓库是私有仓库，因此 GitHub Release 只对有仓库访问权限的用户可见。若要让普通用户无需登录下载，
需要在 GitHub 仓库设置中改为公开，或提供一个公开的发布分发地址。

## 安装与验证

连接手机并开启 USB 调试后：

```powershell
adb install -r android-capture-app/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.huoying.captureapp/.MainActivity
```

在手机上点击“开始采集”。小米系统的授权页默认显示“共享一个应用”，先打开“应用范围”，
选择“共享整个屏幕”，再点击“下一步”完成授权，回到诊断页确认帧数持续增加。
该步骤是 `MediaProjection` 的系统授权，与无障碍权限无关。诊断包没有声明或使用无障碍服务。

已在设备 `387ab169`（Android 17，`24129PN74C`）完成实机验证。横屏采集尺寸为
`2670×1200`，一次持续约 232.2 秒采集到 20,305 帧，页面显示平均 `87.5 fps`，顶部显示“屏幕共享中”。
手动停止后 `dumpsys media_projection` 为 `null`，前台服务不再运行，释放生命周期正常。

当前诊断包还增加了采样桥接。每约 67 ms 最多抽取一帧，通过 `RgbaFrameCopier` 去除 Android
`ImageReader` 的行跨度和像素跨度填充，再送入 `MediaProjectionCaptureAdapter`。像素拷贝运行在
独立桥接线程，采集回调只负责获取最新图像和计数，上一帧仍在拷贝时会丢弃新的桥接样本。RGBA
四通道路径按行读取，避免逐像素 `ByteBuffer` 调用。桥接当前使用实验性低置信度候选识别器，样本会
经过 `RecognitionCoordinator`。只有烟雾候选与查克拉明显下降在时间窗内同时出现时才尝试启动本地倒计时，页面显示候选、识别状态、查克拉状态和倒计时剩余时间。该识别器尚未通过完整标注或 holdout 验收，受击烟雾、技能遮挡和其他机型画面都可能误判。

同步桥接版本曾在小米 15 上从启动瞬间的 60 多 fps 下降到约 20 fps，根因是像素拷贝阻塞了
`ImageReader` 回调线程。异步桥接版本已在同一设备持续约 240.7 秒，采集 `22,611` 帧，页面
显示平均 `94.0 fps`，停止后 `dumpsys media_projection` 无活跃会话。

## 其他机型

该 APK 可以作为其他 Android 手机的采集探针。换机后重复安装和授权，记录设备型号、Android 版本、横竖屏尺寸、
平均帧率、授权页面文案以及锁屏、切后台和停止后的行为。不同品牌可能改变授权页面、前台服务限制、电池优化策略和可用帧率，
所以每个目标机型都应单独做一次兼容性记录。通过本探针只代表系统屏幕帧能稳定送到应用，后续还要验证该机型上的本地识别速度和游戏画面布局。
