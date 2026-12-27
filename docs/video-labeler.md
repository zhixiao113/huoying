# 本地视频人工标注器

`tools/label_huoying_video.py` 用于给 `samples/private/` 中的录屏建立人工标签。它只读本地视频和 CSV，不调用后端，也不需要网络。标注结果保存在被 Git 忽略的 `samples/private/labels/`。

## 运行

先检查工具本身：

```powershell
python tools/label_huoying_video.py --self-test
```

对放在 `samples/private/` 或其 `raw/` 子目录的视频启动交互标注：

```powershell
python tools/label_huoying_video.py "samples/private/屏幕录制 2026-12-26 231226.mp4"
```

默认输出为 `samples/private/labels/<视频名>.csv`。部分复核的 CSV 旁若有同名 `.windows.json`，录入新片段后须同步更新[复核范围](b04-evaluation.md)。已有文件会被加载，但保存时需要显式 `--force` 才允许覆盖：

```powershell
python tools/label_huoying_video.py "samples/private/raw/屏幕录制 2026-12-26 231226.mp4" --force
```

这项保护用于避免把人工标签误写成候选结果。需要重新开始时，先把旧 CSV 复制到别处或明确使用 `--force`。

## 交互命令

| 命令 | 用途 |
|---|---|
| `next [帧数]` / `prev [帧数]` | 前后移动，默认一帧 |
| `goto 毫秒` | 跳到指定时间 |
| `show [预览.jpg]` | 导出当前帧，方便在无 GUI 环境查看 |
| `label 事件 [key=value ...]` | 在当前时间添加标签 |
| `list` | 查看已添加标签 |
| `delete 序号` | 删除一条标签 |
| `save` | 原子写入 CSV |
| `quit` | 退出交互 |

常用标签示例：

```text
label opponent_seen opponent=宇智波鼬 confidence=0.95
label substitution notes=替身开始
label chakra_sample chakra_ratio=0.72 confidence=0.9
label chakra_drop notes=查克拉明显下降
label hit notes=受击
label effect_occlusion notes=高特效遮挡，替身难判断
```

事件类型包括核心评估事件 `substitution`、`chakra_drop`、`opponent_seen`、`chakra_sample`，以及记录干扰上下文的辅助事件 `hit`、`effect_occlusion`。当前 `docs/evaluate_recognition.py` 只统计四种核心事件，辅助事件保留在标签文件中，供后续融合规则和误报分析使用。

`chakra_sample` 必须提供 `chakra_ratio`，`opponent_seen` 必须提供 `opponent`。比例和置信度都在 0 到 1 之间。时间戳单位是毫秒。

## 依赖和安全边界

视频导航和 `show` 需要本机已有的 OpenCV：

```powershell
python -m pip install opencv-python
```

工具不会下载模型、连接网络、调用游戏、注入触控，也不会把视频或标签写入 Git。没有 OpenCV 时仍可运行 `--self-test`，并验证 CSV 格式和覆盖保护。
