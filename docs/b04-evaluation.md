# B-04 视频标注与离线评估

本阶段只建立可复用的标注格式和评估工具。两段录屏仍保留在
`samples/private/`，原始 MP4 不会被脚本修改，也不会上传到网络。

脚本需要 Python 3.10 或更高版本，只使用标准库。

## 文件布局

```text
samples/private/
├─ 屏幕录制 2026-12-26 231226.mp4
├─ 屏幕录制 2026-12-26 232019.mp4
├─ labels/
│  ├─ 屏幕录制 2026-12-26 231226.csv
│  └─ 屏幕录制 2026-12-26 232019.csv
└─ holdout/
```

`labels/` 中保存本地复核标签和同名 `.windows.json` 文件。两段录屏目前只复核了部分片段。调参完成后，把至少三段完整对局复制到 `holdout/`，并为每段建立同名标签。调参时不要读取 holdout 文件。

## 标签格式

CSV 首行固定为：

```text
time_ms,event,opponent,chakra_ratio,confidence,notes
```

- `time_ms` 是从视频开始算起的整数毫秒。
- `event` 可取 `substitution`、`chakra_drop`、`opponent_seen` 或 `chakra_sample`。辅助标签 `hit` 与 `effect_occlusion` 单独计数，API 回放会跳过它们。
- `opponent` 在 `opponent_seen` 行填写识别到的忍者名称。
- `chakra_ratio` 是画面中可见查克拉条的填充比例，范围为 0 到 1。无法可靠读取时留空。
- `confidence` 可记录人工复核或模型置信度，范围为 0 到 1，人工标签可以留空。
- `notes` 记录遮挡、高特效、受击、其他技能或画面切换等干扰。

示例：

```csv
time_ms,event,opponent,chakra_ratio,confidence,notes
0,opponent_seen,宇智波鼬,,,
12340,substitution,宇智波鼬,,,替身特效开始
12890,chakra_drop,宇智波鼬,0.51,,查克拉明显下降
12920,chakra_sample,宇智波鼬,0.51,,下降后的读数
```

替身和查克拉下降要标记开始时间。连续帧只标记一次事件。查克拉条的正常缓慢变化使用 `chakra_sample` 记录，明显下降另加一行 `chakra_drop`。

## 部分片段评估

当 `demo.csv` 旁有 `demo.windows.json` 时，脚本仅统计复核范围内的预测。文件内容示例为 `[[0,500],[13500,13900]]`，起止时间均含在内，单位为毫秒。区间按时间排序，间隔须大于匹配与重复触发窗口之和，避免边界容差跨越未复核片段。窗口外但距离同类标签不超过匹配容差的预测仍会保留用于边界匹配，其他窗口外预测会被排除。扩充标签后要同步扩大区间，超出范围的标签会报错。只有整片复核完成后才移除该文件。标有 `candidate_only` 的行不能当真值。

当前录屏以对手四颗菱形的亮格数除以 4 作为资源比例。使用[四格模式](candidate-extractor.md)时只解读 `chakra_sample` 和 `chakra_drop`。此模式不输出姓名或替身预测。稀疏抽查点之外的额外读数不代表误报。

## 评估识别输出

识别器输出的 CSV 使用同一列格式。`docs/evaluate_recognition.py` 会按事件类型在时间窗口内做一对一匹配，输出：

- 真阳性、误报、漏报和重复触发数
- 精确率、召回率和 F1
- 匹配事件的平均、 中位数和 P95 触发延迟
- `chakra_sample` 的查克拉比例平均绝对误差
- `opponent_seen` 的名称匹配与名称不匹配数

默认匹配窗口为 1000 ms。重复触发默认按匹配预测附近 1000 ms 内多出的预测计算。需要按视频帧率调整时显式传参。

```powershell
# 先验证脚本本身
python docs/evaluate_recognition.py --self-test

# 单个视频
python docs/evaluate_recognition.py `
  --labels "samples/private/labels/屏幕录制 2026-12-26 231226.csv" `
  --predictions "samples/private/review/candidates/屏幕录制 2026-12-26 231226.csv" `
  --json-out "samples/private/review/report.json"

# 整个目录，标签文件名必须与识别输出文件名相同
python docs/evaluate_recognition.py `
  --labels samples/private/labels `
  --predictions samples/private/review/candidates `
  --tolerance-ms 200 `
  --duplicate-window-ms 1000 `
  --json-out samples/private/review/report.json
```

报告中的延迟定义为 `预测时间 - 标签时间`。负值表示提前触发，正值表示延迟触发。没有匹配事件时统计值显示为 `n/a`。脚本不会把查克拉下降直接当成替身触发，二者分别统计，融合阈值需要完成视频标注后再决定。

## 当前限制

- 已复核两段视频的 24 个短片段，包含 39 个四格读数、18 次掉格和 11 处有替身视觉证据的片段。其余掉格未标为替身，不能直接视为负样本。
- 100 ms 采样、200 ms 匹配窗口下，39 个抽查读数吻合，18 次掉格均匹配，平均确认延迟约 137 ms。多数片段按候选挑选，仅用于调试。全片漏报率和实际替身识别效果仍未知，需独立样本验收。
- 脚本评估时间和结构化比例，不能替代不同分辨率、压缩质量和高特效场景的视觉验收。

## 本地 API 回放

`docs/replay_observations.py` 可以把模型输出 CSV 按时间顺序发送到现有本机会话 API。它只允许 `127.0.0.1` 或 `localhost`，不会上传视频或访问远程服务。

先运行后端，再用 dry-run 检查请求内容：

```powershell
python docs/replay_observations.py `
  --labels "samples/private/labels/屏幕录制 2026-12-26 231226.csv" `
  --dry-run
```

连接本机服务并按 CSV 时间回放：

```powershell
python docs/replay_observations.py `
  --labels samples/private/review/candidates.csv `
  --speed 1
```

`--speed 0` 或 `--no-wait` 会立即发送全部帧，适合接口烟测。每个 `substitution` 事件默认扩展为两帧，满足当前离线协调器的连续帧去抖要求，可以用 `--substitution-frames` 和 `--frame-step-ms` 调整。服务端以收到请求的时刻计时，所以无等待回放只验证顺序和响应，不代表视频中的真实触发延迟。

## 融合候选回放记录

`tools/scan_fusion.py` 已对两段本地录屏执行完整逐帧回放，并将结果保存到
`samples/private/review/fusion/`。在现有 24 个已复核短窗口内，按边界容差修正后的融合输出在 200 ms 匹配容差下命中 10/11 个替身标签，0 个误报，平均延迟 26.8 ms。使用 500 ms 匹配容差时为 11/11。该变化只修正窗口边缘预测的统计方式，没有增加模型输出。
只看中心画面变化的基线为 3/11 命中，说明查克拉下降在当前样本中能明显减少候选，
但它仍可能来自受击、其他技能或遮挡。

上述数字只用于调参和回归。两段录屏的窗口由候选片段构成，尚未完成全片人工标注，也没有
独立 holdout 对局。因此 B-04 仍保持“进行中”，不能据此宣称识别准确率或实机可用性。
