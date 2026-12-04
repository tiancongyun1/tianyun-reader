# 书源扩展接口（预留）

## 边界（先说清楚）

本 App **只做通用的书源引擎，不内置任何第三方小说站/漫画站的域名、规则或爬虫**。
原因不是技术难度，是工具中立：APK 在公开仓库，内置站点规则等于把 App 变成盗版分发工具。
将来仓库转私人后，若你决定接入自己的源，按下面这个扩展点接即可——**接口现在就留好，规则由你提供**。

## 现有扩展点（已实现，代码在 `data/store/`）

| 扩展点 | 文件 | 能力 |
|---|---|---|
| `StoreSource` | `StoreSource.kt` | 书源统一接口：`search(key, tab)` / `detail(id)` / `download(url)` |
| `LegadoSource` | `LegadoSource.kt` | 用户自填 Legado 规则 JSON，CSS 选择器 + JSONPath 子集；**不执行 JS** |
| `OpdsSource` | `OpdsSource.kt` | 标准 OPDS 目录协议，用户自填地址 |
| `GutenbergSource` | `GutenbergSource.kt` | 内置公版书源（合法、开箱即用） |
| `SearchAggregator` | `SearchAggregator.kt` | 多源按优先级排队，失败/超时自动切下一个，全失败给明确原因 |
| `BookSourceStore` | `BookSourceStore.kt` | 书源增删改、启用/停用、优先级排序，全部存本地 |

## 规则 JSON 结构（中立，不含站点信息）

```json
{
  "name": "我的书源",
  "type": "legado",
  "baseUrl": "https://<由使用者填写>",
  "search": {
    "path": "/search?kw={{key}}",
    "method": "GET",
    "list": "CSS选择器",
    "title": "CSS选择器",
    "author": "CSS选择器",
    "intro": "CSS选择器",
    "cover": "CSS选择器@src",
    "detailLink": "CSS选择器@href"
  },
  "detail": {
    "path": "{{link}}",
    "intro": "CSS选择器",
    "downloadLink": "CSS选择器@href"
  },
  "headers": { "User-Agent": "可自定义" },
  "timeoutMs": 10000
}
```

`{{key}}` / `{{link}}` 为占位符。`Net.kt` 统一处理超时、UA、重定向、编码检测。

## 将来接私人源要补什么（不用改引擎）

1. 在 `BookSourceStore` 里新增一条 type=`legado` 的书源（导入上面的 JSON）
2. 若需要 JSON API 而非 HTML：给 `LegadoSource` 加一个 `responseType: "json"` 分支，复用已有 JSONPath 子集
3. 若需要多域名回退：在 rule 里加 `backupUrls: []`，由 `SearchAggregator` 按顺序试（机制已有，只加字段）
4. 若需要自定义请求头/Cookie：填 `headers`，`Net.kt` 已支持

## 明确不做

- 不内置任何具体站点域名清单
- 不执行规则里的 JavaScript（防止恶意源跑代码）
- 不用隐藏 WebView 绕过 token 墙
- 不落地任何可执行文件；下载文件做魔数 + SHA-256 校验

这些限制与"是否私人仓库"无关——它们是安全边界，不是合规姿态。
