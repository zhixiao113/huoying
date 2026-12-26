# 用命令行验证端侧逻辑

先在项目根目录完成相应版本的 Gradle `:lite:installDist` 或 `:full:installDist` 任务。下面的命令适用于 PowerShell 和 JDK 17。两个入口都使用同一套本地计时逻辑，无须运行服务端。

```powershell
# 演示己方事件被忽略、对方事件触发计时，输出一次快照后退出
.\lite\build\install\lite\bin\lite.bat --demo

# 手动启动 15 秒倒计时，约每秒显示一次状态，归零退出
.\lite\build\install\lite\bin\lite.bat --countdown

# 将本次进程的冷却时长改为 1200 毫秒，快速验证计时
.\full\build\install\full\bin\full.bat --duration-ms 1200 --countdown

# 不传模式参数时进入交互
.\lite\build\install\lite\bin\lite.bat
```

在交互模式逐行输入下面的指令。每次事件的时间取自收到该行时的本机单调时钟，置信度由输入提供。程序当前没有读取屏幕。

| 指令 | 预期效果 |
| --- | --- |
| `name Ninja A` | 设置本回合对方名称，未识别时显示 `?` |
| `self 1` | 忽略己方事件 |
| `opponent 0.1` | 默认规则下忽略低置信度事件 |
| `opponent 0.98` | 拟真输入对方替身，成功时输出 `STARTED` |
| `status` | 查看回合、对手、剩余毫秒和计时状态 |
| `set 3000` | 手动把剩余时间改为 3 秒，取值须在 0 与本次冷却时长之间 |
| `watch` | 持续显示状态直到归零，这期间暂停接收命令 |
| `clear` | 取消计时，保留对方名称 |
| `round` | 开始下一回合，清除对手和计时 |
| `quit` | 退出 |

完整版额外支持两个独立命令。

```powershell
# 用合成的手势和文字框预览映射后的动作，不操作设备
.\full\build\install\full\bin\full.bat --automation-demo

# 启动服务端后，读取本地已入库的资讯并打印 JSON
.\full\build\install\full\bin\full.bat --news
```

`--news` 只请求 `http://127.0.0.1:18766/api/v1/games/huoying/news`。未启动服务、请求超时或响应异常时会显示错误并以状态码 1 退出。其他命令可以离线使用。
