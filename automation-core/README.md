# 完整版的手势与 OCR 规划

这是纯 Java 模块，只接收外部提供的触点或 OCR 结果。输出是可预览的事件时间轴。目前没有录屏、全局触摸监听、识别模型或系统输入注入。

```java
import dev.huoying.automation.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

// 每个触点只提交本次有变化的动作。时间来自同一个单调时钟，单位为毫秒。
var source = new ContentRect(60, 20, 1920, 1080);
var recorder = new GestureRecorder(source);
recorder.record(1000, 0, Gesture.Action.DOWN, 300, 200);
recorder.record(1080, 0, Gesture.Action.MOVE, 350, 240);
recorder.record(1140, 0, Gesture.Action.UP, 370, 250);
var gesture = recorder.finish();

// 目标窗口只包含游戏内容的区域。左、上使用像素坐标，宽、高使用像素数量。
var target = new ContentRect(0, 48, 1280, 720);
var stop = new AtomicBoolean();
int count = DryRun.play(gesture, target, stop::get, System.out::println);

// 传入的文字框与目标内容矩形使用相同坐标系。
var match = new OcrClick.Match("确认", 0.98, new ContentRect(240, 170, 60, 32));
var candidate = OcrClick.plan("确认", 0.9, target, List.of(match));
candidate.ifPresent(tap -> DryRun.play(tap, target, stop::get, System.out::println));
```

- 录制时去掉边框和黑边。每个轴的首尾像素对应 0 和 1，单像素轴对应 0.5。桌面副屏允许负坐标。画面旋转或布局变化需要平台层重新标定。
- 每段录制新建一个 `GestureRecorder`。输入按时间顺序提交，每个手指使用稳定的触点 ID。首个动作的偏移量为 0，同时发生的动作保留输入顺序。越界时抛出异常。结束时仍有按下的触点、非法状态转换或时间倒序都会导致 `finish()` 拒绝生成计划。遇到系统取消事件时丢弃当前录制。
- `gesture.events()` 是不可变的归一化数据，`gesture.mapTo(target)` 提供像素坐标与相对时间。`DryRun.play` 按虚拟时间顺序立即输出，不实际等待。每步之前检查取消标志，返回已输出的步数。未来真实执行器需要单独调度事件，在失去目标窗口或中止时释放活动指针。
- `OcrClick.plan` 去除两端空白后精确匹配。阈值范围为 (0, 1]。只有一个达标且完整位于内容区的框时，才生成在框中心停留 60 毫秒的候选点击。没有匹配、多个达标目标、部分越界均返回空。平台接入时应使用当前帧的内容区域，画面变化后重新识别。
