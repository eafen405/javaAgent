# Akasha 集成验收

本次使用原创灯塔和《雾港灯讯》两份样例。浏览器连接真实 Java 后端的 `demo` 模式，叙述为本地样例；Spring AI 适配器使用本地模拟的供应商响应。**尚未验证真实云端回答。**

## 构建与验证

| 目录 | 命令 | 结果 |
| --- | --- | --- |
| 仓库根目录 | `python -B -m unittest discover -s ingest -v` | 6 项通过，含两次逐字节比对、Schema、进度及同源校验。测试依赖 `jsonschema[format]` 4.x。 |
| 仓库根目录 | `python -B ingest/export.py --manifest ingest/examples/manifest.json --out data/mist-demo` | 14 段、12 个同源组。跳过 1 个空段、1 个选项，3 项待核对。 |
| `backend/` | `.\mvnw.cmd package` | 36 项通过，生成可执行 JAR。非 Windows 用 `./mvnw package`。 |
| `frontend/` | `npm ci`、`npm run build` | TypeScript 和生产构建通过。 |
| `frontend/` | `npm run dev`、`npm run dev:mock` | 分别验证 Java 联调和浏览器离线回放。 |

第一条原创导出记录：

```json
{"passageId":"mist-harbor.pier.main.0","originId":"mist-lamp-signal","documentId":"mist-harbor","sourceType":"QUEST","revision":"demo-v1","title":"雾港灯讯","location":"渡口夜雾 · 主线 · 第1段","sceneId":"pier","branchId":"main","position":0,"requiredProgressId":"start","text":"雾灯又闪了三下，像是有人在海那边回话。","entities":["mist-lamp"],"sourceUrl":"https://example.org/original/mist-harbor","gameVersion":"demo-1","speaker":"船工"}
```

Java 读取导出文件后，逐条请求 14 个段落的三个进度，共 42 次。`start`、`low-tide`、`dawn` 分别可见 9、13、13 段。未分级段落始终返回 404。网页查“潮信”，序幕无引文，第一折有两处引文，阅读时不会带出未分级原文。

## 浏览器复现

按[启动说明](../../README.md#快速启动)打开网页。Playwright 在 Edge 上用 1440 × 1024、390 × 844、320 × 660 三种尺寸验证 Java 联调；另在前两种尺寸核对离线样例。

1. 序章查“守灯人昨晚真的提前熄灯了吗？”：只引用船工的说法和转述说明，结果 `insufficient`。直接访问 `GET /api/v1/passages/log.1?progressId=start` 返回 404。
2. 第一章查同一问题：3 条工具记录、2 段文字、3 处引文，含 `log.1`，结果 `answered`。点开第一条引文，只有 `dock.1` 和 `dock.2`，没有另一分支 `dock.3`。返回后阅读位置不变。
3. 建立第一章手记“夜航观察”，编辑为“夜航观察记录”，勾选这次查证，打开手记引文，再问一次。四次提问的 `noteIds` 长度依次为 `0、0、1、0`。切到序章看不到第一章手记和旧回答；切回第一章可删除手记。另一会话、已删除或超进度的手记在开流前统一返回 404。
4. 在浏览器测试中模拟缺失末帧和延迟响应。中断后保留段落，手动重试成功；停止请求或切换进度后，晚到的答案不会重新显示。

七个操作已接通：进度列表、查证 SSE、段落上下文、手记列表及新建、替换、删除。离线模式模拟这些操作。后端使用内存索引和会话手记，未接数据库或向量服务；语义及混合模式暂用关键词。导入只支持[约定行文本](../../ingest/README.md)。

![桌面问答](desktop-answer.png)

<img src="phone-read.png" alt="手机引文阅读" width="330"> <img src="phone-notes.png" alt="手机手记授权" width="330">

## 模型边界

`CloudInvestigatorTest` 用脚本化模型验证轮次、工具上限、连续两轮无新增来源、拒绝未读 ID、同源去重和断连停止。`CloudTransportTest` 让 Spring AI 发出真实格式的请求，用 `MockRestServiceServer` 在本地拦截，验证工具结果回传、错误脱敏和缺密钥时的 503。普通构建不请求付费服务。

真实云端验收需单独开启 `cloud`。仅用原创材料重复前述序章、第一章及附手记三次查证，核对引文、结论和可见范围，不以逐字匹配样例为准。
