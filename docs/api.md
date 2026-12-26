# 游戏与资讯 API v1

默认地址为 `http://127.0.0.1:18766`，仅监听本机。当前接口只读，无账号和远程操作入口。用于本机联调，手机访问部署服务的地址与身份验证留到部署阶段确定。

| GET 路径 | 返回内容 |
| --- | --- |
| `/api/v1/health` | HTTP 服务存活状态，官网同步状态单独查看 |
| `/api/v1/games` | 游戏 ID、名称、官网、资讯页、默认计时规则 |
| `/api/v1/games/huoying/news` | 按发布时间倒序排列的缓存资讯、各来源同步状态 |
| `/api/v1/games/huoying/news?category=announcement&limit=5` | 最近 5 条公告 |
| `/api/v1/games/huoying/news?category=activity` | 标题包含活动关键词的条目，可能与公告重叠 |

`category` 默认 `all`，`limit` 默认 20，允许 1 到 100。未知游戏返回 404，非法参数返回 400。时间统一输出 ISO 8601 UTC。以下是示例响应，示例标题未取自官网。

```json
{
  "gameId": "huoying",
  "syncEnabled": true,
  "sources": [
    {
      "sourceId": "official",
      "lastAttempt": "2026-01-01T01:00:00Z",
      "lastSuccess": "2026-01-01T01:00:00Z",
      "lastOk": true
    }
  ],
  "items": [
    {
      "sourceId": "official",
      "id": "123",
      "title": "演示公告",
      "publishedAt": "2026-01-01T00:00:00Z",
      "url": "https://example.org/123",
      "announcement": true,
      "activityHint": false
    }
  ]
}
```

## 数据来源和失效处理

- [火影忍者手游官网资讯页](https://hyrz.qq.com/web202003/newsList.html) 的公告和最新列表分别使用标签 18812 和 18807。每轮各取首页 10 条，组合键为游戏、来源和原文 ID。更新原文时会覆盖标题等元数据。只存公开标题、时间、链接和分类，不镜像全文。
- 官网的赛事栏目也出现过“活动”标签，故当前 `activityHint` 仅按标题中的活动、限时、福利、庆典、签到、招募、返场筛选。可能漏报或误报，请以原文和[官网活动页](https://hyrz.qq.com/)为准。首次同步不会补齐历史消息。
- 默认启动后立即同步，此后每轮结束再等 30 分钟。可传 `--news.sync.enabled=false` 禁止联网，或用 `--news.sync.delay-ms=3600000` 将间隔改成 1 小时。查询只读数据库，客户端请求不触发官网访问。
- 未同步过时 `sources` 和 `items` 可能为空。若某一路失败或个别记录有误，仍保存有效记录，`lastOk` 为 false，`lastSuccess` 保留上次完整成功时间。首次就失败时它为 null。两个列表都失败时，继续返回上次缓存。官网改版时优先检查 `HuoyingNews` 与其解析测试。
- H2 文件默认位于启动目录下的 `data/huoying.mv.db`。切换工作目录会使用不同的数据库。请在同一目录启动，并且每个数据库只运行一个进程。
