# 离线候选提取器

`tools/extract_huoying_candidates.py` 用 OpenCV 从本地录屏生成 B-04 CSV 候选。它只读取视频，不访问网络，也不会调用后端接口。

工具使用 [huoying-screen-layout.md](huoying-screen-layout.md) 中的相对 ROI。

- 读取四个菱形中心和三个间隙的颜色中位数。深蓝为空格，亮蓝为已亮，金色满格。混色、非连续亮格、全屏同色或无法判断时跳过读数并重置基线。候选比例为亮格数除以 4，置信度为 0.45。
- 基线和新读数都需连续两次相同。下降记录在第二次确认时，时间包含采样延迟。使用 `--diamonds-only` 可只输出 `chakra_sample` 和 `chakra_drop`。
- 替身候选比较中心画面相邻采样帧的差异，使用上升沿和最小间隔抑制连续重复候选。
- 所有输出行都带 `candidate_only`，不能直接作为人工标签或计时器触发依据。

先运行自测：

```powershell
python tools/extract_huoying_candidates.py --self-test
```

处理一段录屏：

```powershell
python tools/extract_huoying_candidates.py `
  "samples/private/屏幕录制 2026-12-26 231226.mp4" `
  --output "samples/private/review/candidates/屏幕录制 2026-12-26 231226.csv" `
  --sample-ms 100 `
  --diamonds-only
```

已有输出文件默认不会被覆盖。确认要替换候选文件时再加 `--force`，不要把它用于人工标签文件。

当前 ROI 只来自少量录屏的初勘。颜色、特效、菜单、战报和受击动作都会产生候选，必须人工检查后再写入正式标签。OpenCV 依赖建议安装在本地环境，运行命令为 `python -m pip install opencv-python`。候选 CSV 不应覆盖人工标签文件。

省略 `--diamonds-only` 时还会输出画面差异候选。使用 `--change-threshold` 调整帧差阈值。默认采样间隔 500 ms 可能跳过短暂变化。
