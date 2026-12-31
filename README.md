# Huoying · 多游戏助手

[下载最新正式版 APK](https://github.com/zhixiao113/huoying/releases/latest) · [全部版本](https://github.com/zhixiao113/huoying/releases) · Android 12 及以上

**旧版升级**　已安装 v0.2.10～v0.2.12 正式版的用户，请从上方链接下载新版 APK 并覆盖安装一次。旧版的检查更新地址已停用。升级后即可在首页检查更新。二阶段测试版使用独立包名，不能直接覆盖正式版。

目标设备是小米 15 和电脑。Android 诊断包与本机会话 API 以对手查克拉恰好减少一格作为替身计时条件，白烟和其他特效不参与判定。手机端连续两帧确认格数，计时期间不会重复启动。消耗一格强化技能的角色也可能触发。小米 15 已验证屏幕采集，单格规则仍需手机实战验证。

| 组件 | 现在可以验证的能力 | 运行条件 |
| --- | --- | --- |
| Lite | 对方替身倒计时、回合隔离、手动校正 | 本地离线 |
| Full | Lite 的能力、触点序列与 OCR 点击候选预览、资讯查询 | 仅查资讯时需要后端 |
| Recognition Core | 离线识别事件过滤、忍者名称接收、查克拉单格下降计时 | 本地离线，保留历史算法供离线对照 |
| Android Capture | 用户授权采集、可拖动悬浮窗选边、对手四格定位、掉格计时和震动提醒 | [阵营测试版使用说明](docs/android-capture-app.md)，手机实战效果待验证 |
| Frontend | 本机会话、替身倒计时、查克拉状态、采集状态、手动纠错 | 本地静态页面，不需要 npm |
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

启动后端后，可以用任意静态服务器打开 `frontend/`，例如：

```powershell
python -m http.server 4173 --bind 127.0.0.1 --directory frontend
```

然后访问 `http://127.0.0.1:4173/`。识别会话、倒计时和查克拉状态都通过本机 API 完成，断网仍可用。计时卡支持按游戏配置手动启动和清零。录入对手亮起的菱形数量时，选择“未知”会跳过本帧读数，0 格表示确实为空。前后端契约和任务归属在被 Git 忽略的 `collaboration/` 目录中。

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

GitHub 的模块工作流按变更目录独立触发。轻量版的自动触发范围仅包括 `timer-core/`、`game-huoying/`、`timer-cli/` 和 `lite/`。只改文档、完整版、手势、OCR 或资讯服务不会自动打轻量包。共享工具链变更可手动在 Actions 中选择相应工作流。`ci.yml` 会在主分支和 Pull Request 上运行全项目检查、前端测试和 Android 诊断包构建。推送 `vMAJOR.MINOR.PATCH` tag 后，`release.yml` 会构建签名 APK、上传 SHA-256 并创建 GitHub Release。[阵营计时正式版](https://github.com/zhixiao113/huoying/releases/latest)的“检查更新”按钮会读取公开仓库 latest Release，校验摘要、包名、版本和签名后交给系统安装确认。

## 继续开发

- [阵营计时 · 忍者机制资料库与验收计划](docs/ninja-rules.md)（已接入离线读名、对局时间、血条和可选弹窗。读名覆盖有限，正式角色 0 名，继续按单格判定）
- [架构、模块依赖与下一阶段验收](docs/architecture.md)
- [命令行、模拟事件和手动纠错](docs/cli.md)
- [资讯接口、数据来源与离线策略](docs/api.md)
- [手势、坐标和 OCR 候选点击](automation-core/README.md)
- [离线屏幕识别和训练素材准备](docs/offline-recognition.md)
- [Android 屏幕采集诊断 APK](docs/android-capture-app.md)
- [前端操作与浏览器联调](frontend/README.md)
- [录屏标注](docs/video-labeler.md) · [四格候选提取](docs/candidate-extractor.md) · [分段评估](docs/b04-evaluation.md)

实战样本统一放在 `samples/private/`，该目录已排除出 Git。请用单独的测试录屏验证误报率与漏报率，保留一部分未参与调参的录像。
