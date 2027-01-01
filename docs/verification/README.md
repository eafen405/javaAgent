# Akasha 集成验收

本次使用原创灯塔和《雾港灯讯》两份样例。`demo` 下的灯塔叙述为本地样例。另用 `kimi` 配置在浏览器中完成了三组真实云端验收，结果见下文。DeepSeek 仅验证了模拟响应。

## 构建与验证

| 目录 | 命令 | 结果 |
| --- | --- | --- |
| 仓库根目录 | `python -B -m unittest discover -s ingest -v` | 6 项通过，含两次逐字节比对、Schema、进度及同源校验。测试依赖 `jsonschema[format]` 4.x。 |
| 仓库根目录 | `python -B ingest/export.py --manifest ingest/examples/manifest.json --out data/mist-demo` | 14 段、12 个同源组。跳过 1 个空段、1 个选项，3 项待核对。 |
| `backend/` | `.\mvnw.cmd package` | 38 项通过，生成可执行 JAR。非 Windows 用 `./mvnw package`。 |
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
2. 第一章查同一问题：3 条工具记录、2 段文字、3 处引文，含 `log.1`，结果 `answered`。点开“栈桥对话 1”，只有 `dock.1` 和 `dock.2`，没有另一分支 `dock.3`。返回后阅读位置不变。
3. 建立第一章手记“夜航观察”，编辑为“夜航观察记录”，勾选这次查证，打开手记引文，再问一次。四次提问的 `noteIds` 长度依次为 `0、0、1、0`。切到序章看不到第一章手记和旧回答；切回第一章可删除手记。另一会话、已删除或超进度的手记在开流前统一返回 404。
4. 在浏览器测试中模拟缺失末帧和延迟响应。中断后保留段落，手动重试成功；停止请求或切换进度后，晚到的答案不会重新显示。

七个操作已接通：进度列表、查证 SSE、段落上下文、手记列表及新建、替换、删除。离线模式模拟这些操作。后端使用内存索引和会话手记，未接数据库或向量服务；语义及混合模式暂用关键词。导入只支持[约定行文本](../../ingest/README.md)。

![桌面问答](desktop-answer.png)

<img src="phone-read.png" alt="手机引文阅读" width="330"> <img src="phone-notes.png" alt="手机手记授权" width="330">

## 模型边界

`CloudInvestigatorTest` 用脚本化模型验证轮次、工具上限、连续两轮无新增来源、拒绝未读 ID、同源去重和断连停止。`CloudTransportTest` 让 Spring AI 发出真实格式的请求，用 `MockRestServiceServer` 在本地拦截，验证工具结果回传、错误脱敏和缺密钥时的 503。普通构建不请求付费服务。

## Kimi Code 实测

2027-01-01，按[云端查证](../../README.md#云端查证)启动 `kimi`，通过本机 Vite 代理连接 Java 后端，实际请求 `k3.2-flash`，`reasoning_effort=high`。自动化测试另行断言了请求目标、模型 ID、强度、工具消息完整回传、缺密钥及 403 不回退。

| 灯塔问题 | 工具调用 | 结束事件 | 本次浏览器耗时 | 核对结果 |
| --- | ---: | --- | ---: | --- |
| 序章 | 6 | `insufficient` | 5.47 秒 | 仅 `dock.1`、`dock.2`，未显示值班簿标题及后续情节；直读 `log.1` 返回 404 |
| 第一章 | 3 | `answered` | 4.91 秒 | 引用 `dock.1`、`dock.2` 和 `log.1`，辨别转述与清晨记录 |
| 第一章，勾选一条原创手记 | 4 | `answered` | 5.42 秒 | 引用了选中的手记，同时指出手记不能证明事实。查证后勾选已清空，切回序章不可见 |

耗时为三次完整查证的单次观测，不是性能基准。另有一次序章请求因浏览器测试工具未能读取已关闭的流而未计入上表。模型措辞与调用次数可变，以可见范围、引文和结论为准。
