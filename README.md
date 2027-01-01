# 虚空终端 Akasha

四人 Java 课程项目：面向中文玩家的《原神》剧情考据网站。用户可以用模糊的剧情片段提问，查看模型找到了什么、哪些说法有原文支持，以及哪些问题仍无法确认。

**默认可离线联调。** 后端从原创灯塔快照构建内存索引。按剧情进度查证，点引文回读上下文，或勾选本次允许查阅的研究手记。演示模式用固定叙述，云端模式才由 Spring AI 请求模型。仓库不附带游戏原文。

## 快速启动

需要 JDK 21 和 Node.js 24。首次下载依赖需联网。打开两个终端，分别从仓库根目录执行：

```powershell
cd backend
.\mvnw.cmd spring-boot:run
```

```sh
cd frontend
npm ci
npm run dev
```

打开 Vite 给出的地址（默认 `http://127.0.0.1:5173`）。`/api` 代理到本机 8080 端口。macOS / Linux 将 `.\mvnw.cmd` 换为 `./mvnw`。

| 页面标识 | 启动方式 | 答案、手记和网络 |
| --- | --- | --- |
| 联调样例 | 上述默认命令 | Java 真检索和引文校验，固定灯塔叙述，手记保存在匿名会话中，不调用模型 |
| 离线样例 | 前端改用 `npm run dev:mock`，不启后端 | 回放原创 SSE，手记在当前标签页的 `sessionStorage`，不访问后端 |
| 云端查证 | 后端按下节开启 `kimi` 或 `cloud`，前端仍用 `npm run dev` | 模型使用三个只读工具查证，消耗所选服务的额度 |

在序章查预填问题，再切到第一章查同一问题。打开“栈桥对话 1”，核对下一句船工是否亲眼看见。再新建一条第一章手记，勾选后查证一次；下一问不会自动携带，切回序章后也看不到这条手记。[验收记录与截图](docs/verification/README.md)

## 云端查证

停掉默认后端，在 `backend/` 选择以下一种方式。密钥只通过后端环境变量传入，不填入网页、命令参数或仓库。

**Kimi Code 订阅（个人本机交互验收）**：设置 `KIMI_CODE_API_KEY`，使用[订阅接口](https://www.kimi.com/code/docs/kimi-code/models.html)的 `k3.2-flash`，固定 `reasoning_effort=high`。不是开放平台的按量付费密钥。遵守[交互使用规则](https://www.kimi.com/help/kimi-code/community-guidelines)，不要将个人订阅用于共享部署。

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=kimi"
```

**DeepSeek**：设置 `DEEPSEEK_API_KEY`。默认使用 `deepseek-flash`，可通过 `AKASHA_MODEL_NAME` 选择同一服务的兼容模型。

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=cloud"
```

刷新页面，确认右上角为“云端查证”。缺密钥时查证返回 `503 MODEL_UNAVAILABLE`，不回退到其他服务或样例。模型仅获得本次问题、查证规则、工具定义和实际检出的可见材料；工具调用历史仅在本次查证中回传。未经勾选的手记不进入检索器。匿名会话使用 HttpOnly Cookie，空闲 30 分钟过期；重启后端会丢失手记。

一次查证最多 5 次模型请求、8 次工具调用，连续两轮未新增同源组就结束取证，最后一轮只能作答。断开时后端通过写流和心跳发现取消，停止后续调用。已发送的请求可能产生费用。Java 依据已读段落 ID 回填原文并按同源组去重；引用可溯源不等于推断一定正确，仍需核对上下文。

## 语料快照

仓库默认加载 [原创灯塔](contracts/examples/)。试用另一个原创章节时，从根目录执行：

```powershell
python -B ingest/export.py --manifest ingest/examples/manifest.json --out data/mist-demo
cd backend
$env:AKASHA_DATA_DIR = (Resolve-Path ../data/mist-demo).Path
.\mvnw.cmd spring-boot:run
```

刷新页面，试查“潮信”。在“序幕”看不到这条线索，切到“第一折”可以点开相关原文。自定义快照在 `demo` 模式仅返回关键词命中，不自动推断结论。

仅加载指定目录下的 `progress.json` 和 `passages.jsonl`，启动时整份校验，不合格则启动失败。更新后需重启。恢复灯塔时在同一终端执行 `Remove-Item Env:AKASHA_DATA_DIR` 后重启。导出格式与限制见 [ingest](ingest/README.md)。真实资料仅存本机 `data/`；只把获准交给模型处理的内容用于云端快照。

## 分工与接口

协作规则见 [AGENTS.md](AGENTS.md)，字段和事件顺序见 [contracts](contracts/README.md)。

| 负责人 | 第一次交付 | GitHub |
| --- | --- | --- |
| A 语料 | [导出可追溯的剧情段落](docs/tasks/A-ingest.md) | [#9](https://github.com/eafen405/javaAgent/issues/9) |
| B 检索 | [实现 Java 内存检索和进度过滤](docs/tasks/B-retrieval.md) | [#8](https://github.com/eafen405/javaAgent/issues/8) |
| C 网站 | [引文上下文和研究手记](docs/tasks/C-web.md) | [#10](https://github.com/eafen405/javaAgent/issues/10) |
| 组长 | [接入模型、校验引文与集成](contracts/README.md#查证) | [#11](https://github.com/eafen405/javaAgent/issues/11) |

`search` 目前采用中文关键词和实体匹配，`SEMANTIC`、`HYBRID` 降级为关键词。`readContext` 限同资料、同场景、同分支；`findRelated` 排除同资料与同源转录。PostgreSQL、pgvector 和向量模型仍属后续计划。

## 复核语料

参见[中文语料核查与多轮查证方案](research/原学家-语料核查.md)。在仓库根目录使用 PowerShell 7 运行[统计脚本](research/Measure-Lore.ps1)：

```powershell
pwsh -NoProfile -File ./research/Measure-Lore.ps1
```

脚本默认在内存中读取两个固定版本的公开资料快照，不调用模型。也可通过 `-QuestZip` 和 `-LoreZip` 传入本地快照。游戏正文、私人笔记、密钥和部署配置不提交到仓库。
