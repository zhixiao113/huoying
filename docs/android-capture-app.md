# Android 屏幕采集诊断 APK

`android-capture-app/` 是首个真实 Android 桥接验证包。它只申请用户授权的
`MediaProjection`，由媒体投影前台服务创建 `VirtualDisplay` 和 `ImageReader`，显示帧数、分辨率与平均帧率。
它不调用游戏、不注入点击、不做 OCR，也不上传图像。用于确认小米 15 的授权、横屏尺寸和帧流。

## 构建

本机需要 Android SDK 35、Build Tools 35 和 Android Gradle Plugin 8.8.1。仓库不提交 SDK 路径，
Android 工程自带 Gradle 8.10.2 wrapper。离线构建前，确认缓存中已有对应的 Gradle 发行包及依赖。Wrapper 在缺少发行包时仍会尝试下载。下面的命令复用本机已有缓存。

```powershell
$env:ANDROID_HOME = 'D:\soft\android202422\sdk_home'
$env:GRADLE_USER_HOME = Join-Path $HOME '.gradle'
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

### 火影阵营计时独立测试包

在仓库根目录执行以下命令，环境变量沿用上面的 Android SDK 和 Gradle 配置。独立测试包使用
`dev.huoying.captureapp.arena`，首页会显示应用 ID 和版本号，便于确认没有打开旧诊断包。

```powershell
.\android-capture-app\gradlew.bat -p android-capture-app assembleArena lintArena '-PversionName=0.2.9' '-PversionCode=2009' --offline
adb install -r android-capture-app/app/build/outputs/apk/arena/app-arena.apk
adb shell am start -n dev.huoying.captureapp.arena/dev.huoying.captureapp.MainActivity
```

独立包可与旧版共存，不启用在线更新。开始前先停止旧版的屏幕共享。

1. 在竖屏首页填写游戏用户名，只填昵称，省略称号、等级、忍者名和括号。建议使用默认黑体，避免花体和特殊符号。两种模式都必须填写昵称，空白不能启动采集。昵称仅保存在本机。
2. 点“震动提醒”，在“剩余 [数字] 秒时震动”中填写 0～15 的整数并保存。默认剩余 1 秒，填 2 代表剩余 2 秒，填 0 在倒计时结束时提醒，填 15 在计时开始时提醒。两种模式共用设置，重启后保留。点“测试震动”可立即试震。没感觉时可从“声音与振动”检查系统振动、勿扰和游戏中的提醒限制。
3. 悬浮窗默认开启，需要允许“显示在其他应用上层”。关闭后仅震动提醒，无需悬浮窗权限，也无法手动换边。应用会记住选择。切换模式前先停止采集。点“开始采集”，共享整个屏幕，在 VS 页出现前进入横屏游戏。采集使用长边作宽、短边作高。
4. 填写昵称后悬浮窗默认只显示“自动选边中 · 点此手选”。应用约每 200 毫秒检查一次，优先匹配 VS 加载页底部的白色昵称。若未选边，看到双方橙色血条后会继续比对上方圆括号内的昵称。连续两次唯一匹配同一侧后自动选为我方，悬浮窗收起按钮，显示对方位置“敌右”或“敌左”。无需点击确认。若双方重名、血条过短、昵称被遮挡或字体差异大，可轻点悬浮窗按我方血条位置手选。回到首页查看“选边”行可区分自动、手选和最近一次匹配的进度。
5. 拖动悬浮窗标题可移动，轻点可换边。选定后对战画面不会改边或重置计时。离开 VS 页至少 3 秒后，下一次确认进入 VS 页可重新选边。换边或识别到新一局时重置旧计时、格数和阵营统计。不要遮住两侧昵称和四格。
6. 对手稳定下降一格后开始 15 秒倒计时。在设定的剩余秒数请求一次 220 毫秒的通知类振动。停止采集或切换阵营后，原计时不再提醒。修改提醒时间前先停止采集。
7. 零格显示“没豆”，有倒计时时同时显示秒数。连续两帧在对方出战大头像检测到蓝叉或橙红叉时，停止该角色计时、取消尚未发送的震动并显示“准备中”。我方头像和替补小头像的叉不参与判断。叉消失、四格恢复可读后建立新基准，保留本阵营累计次数。
8. 退出战斗后，应用会清除计时和选边，继续采集。下一局即使跳过 VS 页也会重新匹配昵称。回到诊断页可以查看上一局的统计。结束使用时请点“停止”关闭屏幕共享。

倒计时按系统经过时间计算，悬浮窗和诊断页在画面静止时也会刷新。诊断页的“等待触发”表示本阵营还没启动过计时，“已结束”表示已有一轮计时走完。可结合“本阵营触发”和“最近掉格”核对。

昵称比对使用随应用打包的 ArenaReference 字体，来自 Android 35 的 Noto Sans CJK SC 2.004 常规字重，保留 GB2312 的 6763 个汉字。字体和许可文件位于 `app/src/main/assets/arena-reference.otf` 与 `arena-reference-OFL.txt`。其余字符使用系统字形。更换系统字体不改变内置汉字参考字形。

### 常规调试包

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

## 替身识别诊断

新版标题含“单格触发 / 33 ms”。每隔至少 33 ms 尝试分析一个样本，处理线程忙时跳过该帧。
在采集回调获取图像时使用 `SystemClock.elapsedRealtime()` 标记时间，倒计时也用同一时钟，
避免将图像来源的时间戳与系统经过时间直接相减。线程排队耗时仍计入事件过期检查。

`CandidateCaptureSession` 从原始 RGBA 图像的四个菱形及间隙取样，跳过白烟和其他战斗特效分析。
手机采集优先检查小米 15 新对战截图中的位置。2670×1200 下，左侧从 (447,138) 向左采样，右侧从 (2221,138) 向右采样，间距 34 px。也检查左右各偏移 4 px 的位置，其他分辨率按宽高缩放。
全暗时检查连续暗蓝格和较亮的格间边缘。前三格清楚、最外格无法判断时暂停更新，避免移到头像上。满格时检查至少三个亮芯，排除渐变血条。
保留旧布局，右侧从 (2173,136) 向右采样，左侧从 (505,154) 向左采样。
两段电脑录屏仅用于回归测试，不按分辨率或屏幕比例套用电脑录屏布局。
横屏首次读不到四格或连续失去读数超过 350 ms 时，最多每 200 ms 搜索一次对手所在侧的上方区域。
搜索要求四格等距、亮格靠近外侧且格间有对比，候选位置连续 3 帧可读后才启用。
重新定位前的空档超过 250 ms 的有效读数比较窗口，避免把布局切换当成消耗。
上述预设位置支持全空起步。其他未知位置的全域搜索仍需至少一个亮格。其他设备和游戏模式仍需实测。
悬浮窗只显示连续两帧确认的格数，500 ms 没有确认读数且没有倒计时时显示“准备中”。
进入战斗后，如果新画面同时缺少原位置附近的四格、双方血条和敌方阵亡叉，立即暂缓震动。若持续 1.2 秒仍未恢复，按退出战斗处理。没有收到新帧时沿用最后一帧的判断。长时间全屏遮挡也可能触发退出，短暂遮挡恢复后继续原倒计时。

默认保留蓝色和金色读数规则，其他颜色结合最亮通道、通道间差值、暗格颜色一致性和格间对比判断。
同一格数连续出现两帧才确认。比较前后两次确认的读数，恰好下降一格（4→3、3→2、2→1、1→0）
时启动 15 秒倒计时。回升、不变、一次减少多格或比较间隔超过 250 ms 均不触发。
冷却期间再次掉格只增加统计，不延长倒计时。消耗一格强化技能也会被计为替身，特殊角色留待后续处理。
不同颜色仅做了部分样本和模拟测试，手机实战识别效果仍需验证。

切回诊断页或按停止可查看本次采集的累计统计。下一次开始采集会清零。

- “查克拉有效”一直为零时，先核对共享范围和战斗画面的四格位置。“最近”保留最后一次有效读数。
- “最长连续”显示本次采集连续读到四格的最大帧数，读数缺失或样本间隔超过 250 ms 会打断连续记录。
  先在四格可见时观察几秒，核对最近的格数、首格坐标和间距。零星有效帧不足以证明已稳定定位。
- “单格下降”统计有效的一格变化，“最近掉格”保留最后一次变化，“冷却内跳过”统计未重启计时的次数。
- “时间异常”表示时间超前的帧或过期事件被拒绝。“本阵营触发”只统计实际启动，冷却结束后仍保留。
- 统计约每 250 ms 刷新一次。应用不保存或上传屏幕图像。

同步桥接版本曾在小米 15 上从启动瞬间的 60 多 fps 下降到约 20 fps，根因是像素拷贝阻塞了
`ImageReader` 回调线程。异步桥接版本已在同一设备持续约 240.7 秒，采集 `22,611` 帧，页面
显示平均 `94.0 fps`，停止后 `dumpsys media_projection` 无活跃会话。

## 其他机型

该 APK 可以作为其他 Android 手机的采集探针。换机后重复安装和授权，记录设备型号、Android 版本、横竖屏尺寸、
平均帧率、授权页面文案以及锁屏、切后台和停止后的行为。不同品牌可能改变授权页面、前台服务限制、电池优化策略和可用帧率，
所以每个目标机型都应单独做一次兼容性记录。通过本探针只代表系统屏幕帧能稳定送到应用，后续还要验证该机型上的本地识别速度和游戏画面布局。
