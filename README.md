# Huoying · 多游戏助手

先把端侧计时与官网资讯跑通。目标设备是小米 15 和电脑，当前交付 Java 17 内核、联调命令行及独立 Spring Boot 服务。命令行接收模拟事件，尚未接入屏幕采集、忍者识别、系统点击、安卓 APK 或桌面 UI。

| 组件 | 现在可以验证的能力 | 运行条件 |
| --- | --- | --- |
| Lite | 对方替身倒计时、回合隔离、手动校正 | 本地离线 |
| Full | Lite 的能力、触点序列与 OCR 点击候选预览、资讯查询 | 仅查资讯时需要后端 |
| Backend | 游戏目录、手游官网公告、按标题筛出的活动线索、失败后继续读取缓存 | 仅同步时访问官网 |

## 本机快速开始

在仓库根目录用 PowerShell 执行。需要 JDK 17、Gradle 8.9 和已经存在的 Maven 依赖缓存。脚本强制离线，Gradle 用户目录和临时目录放在项目的 `.local` 下。按本机仓库位置修改 `-LocalRepo`。

```powershell
.\Build.ps1 -Target all -LocalRepo D:\maven\repository
.\lite\build\install\lite\bin\lite.bat --demo
.\lite\build\install\lite\bin\lite.bat --countdown
.\full\build\install\full\bin\full.bat --automation-demo
```

需要官网资讯时，在第一个终端启动服务，第二个终端执行查询。首次启动时等待一轮同步，按 Ctrl+C 关闭服务。

```powershell
.\backend\build\install\backend\bin\backend.bat
```

```powershell
Invoke-RestMethod http://127.0.0.1:18766/api/v1/health
.\full\build\install\full\bin\full.bat --news
```

## 单独构建

单独修改完整版时使用 `-Target full`，只改资讯来源时使用 `-Target backend`。轻量版专用命令为 `.\Build.ps1 -Target lite -LocalRepo D:\maven\repository`。各自的 ZIP 位于 `<模块>/build/distributions/`。解压后运行 `bin` 里的同名程序，保留旁边的 `lib` 目录。

在可联网的干净构建机上使用仓库自带的 Gradle Wrapper。首次运行会拉取 Gradle 与缺失依赖。下面示例把 Gradle 缓存指定到工作区。

```powershell
$env:GRADLE_USER_HOME = Join-Path (Get-Location) '.local\gradle'
.\gradlew.bat check :lite:distZip :full:distZip :backend:distZip
```

GitHub 的三个工作流按变更目录独立触发。轻量版的自动触发范围仅包括 `timer-core/`、`game-huoying/`、`timer-cli/` 和 `lite/`。只改文档、完整版、手势、OCR 或资讯服务不会自动打轻量包。共享工具链变更可手动在 Actions 中选择相应工作流。执行全量构建时 Gradle 自行跳过未变的产物。

## 继续开发

- [架构、模块依赖与下一阶段验收](docs/architecture.md)
- [命令行、模拟事件和手动纠错](docs/cli.md)
- [资讯接口、数据来源与离线策略](docs/api.md)
- [手势、坐标和 OCR 候选点击](automation-core/README.md)

实战样本统一放在 `samples/private/`，该目录已排除出 Git。请用单独的测试录屏验证误报率与漏报率，保留一部分未参与调参的录像。
