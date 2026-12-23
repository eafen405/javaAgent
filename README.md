# 虚空终端 Akasha

四人 Java 课程项目：面向中文玩家的《原神》剧情考据网站。用户可以用模糊的剧情片段提问，查看模型找到了什么、哪些说法有原文支持，以及哪些问题仍无法确认。

**当前进度：可运行的联调骨架。** React 和 Spring Boot 共用原创灯塔样例，已接通剧情进度和查证事件流。当前回放固定结果，不调用模型，不读真实游戏语料；数据库、检索和研究手记仍待实现。

## 领取任务

克隆仓库后，打开对应任务说明，把全文交给自己的编码助手即可。分支和修改范围见 [AGENTS.md](AGENTS.md)，首版接口见 [contracts](contracts/README.md)。

| 负责人 | 第一次交付 | GitHub |
| --- | --- | --- |
| A 语料 | [导出可追溯的剧情段落](docs/tasks/A-ingest.md) | [#9](https://github.com/eafen405/javaAgent/issues/9) |
| B 检索 | [实现 Java 内存检索和进度过滤](docs/tasks/B-retrieval.md) | [#8](https://github.com/eafen405/javaAgent/issues/8) |
| C 网站 | [引文上下文和研究手记](docs/tasks/C-web.md) | [#10](https://github.com/eafen405/javaAgent/issues/10) |
| 组长 | [接入模型、校验引文与集成](contracts/README.md#查证) | [#11](https://github.com/eafen405/javaAgent/issues/11) |

## 启动样例

仅看网页：安装 Node.js 24，在仓库根目录运行以下命令，打开终端显示的本地地址。第一次安装依赖需要联网，回放本身不依赖后端。

```sh
cd frontend
npm ci
npm run dev:mock
```

前后端联调：用 JDK 21，在 `backend/` 运行 `./mvnw spring-boot:run`（Windows 使用 `./mvnw.cmd spring-boot:run`）。另开终端进入 `frontend/`，第一次运行 `npm ci`，再运行 `npm run dev`。Vite 将 `/api` 转发到本机 8080 端口。两种启动方式选一种即可。

保留预填问题，选择“序章”查证应得到“证据不足”，切换至“第一章”再查应出现值班簿引文。其他问题返回澄清。联调模式下只开放 `GET /api/v1/progress` 和 `POST /api/v1/inquiries`，对应后端 `demo` 配置。

验证：在 `backend/` 执行 `./mvnw test`，在 `frontend/` 执行 `npm run build`。

## 一次查证

> 散兵以前那个朋友真的丢下他跑了吗？

1. 模型保留原问，调用 `search` 查找候选人物和事件。线索不足时先追问。
2. 用 `readContext` 核实说话人、场景和前后文，区分角色听到的说法与实际发生的事。
3. 用 `findRelated` 查找其他任务、角色故事及获准使用的小组笔记，主动核对反证。同一场景的不同转录只算一份证据。
4. 网站展示结论、可展开的出处和查证记录。找不到依据时标明未决之处，不用猜测补齐剧情。

## 首版设计

- **后端**：Java 21 + Spring Boot 3 + Spring AI。云端大模型决定下一步查什么，Java 执行只读工具，限制剧情进度、笔记权限和调用次数，校验引文是否来自本次取得的可见段落。
- **检索**：PostgreSQL + pgvector，组合关键词和语义检索。云端向量模型首选 `qwen3.7-text-embedding`，不在网站服务器部署大模型。
- **前端**：React + TypeScript + Vite。重点是口语提问、进度选择、查证过程和原文阅读。GPT-SoVITS 仅作为可选的本地朗读功能。

## 复核语料

参见[中文语料核查与多轮查证方案](research/原学家-语料核查.md)。在仓库根目录使用 PowerShell 7 运行[统计脚本](research/Measure-Lore.ps1)：

```powershell
pwsh -NoProfile -File ./research/Measure-Lore.ps1
```

脚本默认在内存中读取两个固定版本的公开资料快照，不调用模型。也可通过 `-QuestZip` 和 `-LoreZip` 传入本地快照。游戏正文、私人笔记、密钥和部署配置不提交到仓库。
