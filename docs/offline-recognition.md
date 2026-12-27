# 离线屏幕识别开发记录

## 当前能力

`recognition-core` 是不依赖网络和 Android API 的 Java 模块，接收平台层或本地模型已经处理好的帧结果。

- `FrameObservation` 接收回合、单调时钟采集时间、对方忍者名称置信度和替身置信度。
- `RecognitionCoordinator` 用连续高分帧过滤单帧噪声，满足帧数后向现有计时器提交对方替身事件。同一段连续动画只提交一次，信号跌破阈值后重新布防。
- `ChakraTracker` 接收查克拉条填充比例，输出初始化、普通变化、明显下降、低置信度和过期样本等结果。
- 这些组件本身没有图像识别能力。OCR、模板匹配或端侧模型仍需通过视频样本开发与校验。

替身表现和查克拉条目前分别输出结果。查克拉下降可能来自其他技能、受击或采样误差，所以没有未经样本验证就把它设成独立触发器。收集标注视频后，再验证特效信号与查克拉下降的时间关系，确定融合规则和阈值。

## 离线融合回放

`tools/scan_fusion.py` 将中心画面中的白烟候选与连续两帧确认的查克拉下降交给
`RecognitionCoordinator.fused(...)`，只输出替身计时器真正接受的融合事件。它不访问网络，
也不会修改原始视频。所有生成的 CSV 都带有 `candidate_only`，必须继续人工复核。

先构建 Java 类文件并运行工具自测：

```powershell
gradle :recognition-core:classes :timer-core:classes :game-huoying:classes --offline
python tools/scan_fusion.py --self-test
```

对单段录屏执行回放：

```powershell
python tools/scan_fusion.py `
  "samples/private/屏幕录制 2026-12-26 231226.mp4" `
  --output-dir samples/private/review/fusion `
  --sample-ms 33
```

`visual/` 是只看画面变化的基线，`fused/` 是要求画面与资源变化在时间窗内配对的结果。
当前两段录屏只统计已人工复核的窗口。在这组窗口上，融合结果命中 9/11 个替身标签，
没有误报，平均触发延迟约 22 ms。样本按候选片段挑选，不能当作全片准确率或手机实机表现。
`--sample-ms` 控制分析帧的最小间隔。33 ms 接近当前 30 fps 录屏，增大间隔会跳过短暂
白烟并改变检测结果，必须重新校准，不能直接与现有基线比较。

## 本地样本

把录屏和标签放在 `samples/private/`。该目录已从 Git 排除，避免把游戏画面和账号信息提交到仓库。

- `raw/` 建议先放 12 段完整对局。
- 再增加 8 段高特效、查克拉遮挡或替身难判断的片段。
- `holdout/` 放至少 3 段复测对局，调参过程中不使用。
- `labels/` 为视频保存同名 CSV。标记对方忍者、替身发生时刻、查克拉填充比例、明显下降时刻和干扰情况。

录屏保持原始分辨率和帧率。不同分辨率、UI布局或游戏画质应注明，后续确认是否需要独立配置识别区域。

## 运行验证

```powershell
$env:GRADLE_USER_HOME = Join-Path (Get-Location) '.local\gradle'
gradle :recognition-core:compileJava :full:compileJava --offline
```

测试依赖已缓存时可运行：

```powershell
gradle :recognition-core:test --offline
```

## Android 接入边界

`android-capture` 已提供一个纯 Java 的平台边界，负责接收用户授权后的投影句柄、校验帧尺寸和单调时间戳，并输出 `FrameObservation` 与可选的 `ChakraObservation`。真实 Android 桥接仍需在后续 APK 中实现，包含 `MediaProjectionManager`、`ImageReader`、横屏坐标和系统悬浮提示。离线识别模型和配置随 APK 安装或通过用户本地导入。连接网络不应成为对局计时和识别的前提。首期只显示识别结果和倒计时，不向游戏注入触控。
