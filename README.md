# 虚空终端 Akasha

四人 Java 课程项目：面向中文玩家的《原神》剧情考据网站。用户可以用模糊的剧情片段提问，查看模型找到了什么、哪些说法有原文支持，以及哪些问题仍无法确认。

**当前进度：语料和首版接口已整理。** 可以用原创样例分别开发四个模块。网站、数据库和模型调用尚未实现。

## 领取任务

先看[仓库协作规则与分工](AGENTS.md)，再读自己负责的接口。交给 AI 时可直接说：“按 AGENTS.md 做模块 B，只完成检索一节的样例验收，汇报改动、验证命令和仍在模拟的依赖。”将模块和验收项替换成自己的任务即可。

| 负责人 | 第一次交付 | 开发依据 |
| --- | --- | --- |
| A 语料 | 将一段原创样例或本地任务资料导出为可按场景、分支、说话人追溯的段落 | [导入](contracts/README.md#导入) · [JSON Schema](contracts/passage.schema.json) |
| B 检索 | 用样例跑通查询、上下文、关联查证和进度过滤 | [检索](contracts/README.md#检索) · [Java 接口](backend/src/main/java/akasha/retrieval/EvidenceIndex.java) |
| 组长 | 用样例替代云端模型，跑通一次从提交问题到返回带引文回答的流程 | [查证](contracts/README.md#查证) · [问题样例](contracts/examples/question.json) |
| C 网站 | 用本地事件流展示查证记录、逐段回答和可展开的出处 | [网页](contracts/README.md#网页) · [OpenAPI](contracts/openapi.yaml) · [事件样例](contracts/examples/answer.sse) |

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
