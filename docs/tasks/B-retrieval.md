# B · 实现受剧情进度约束的 Java 检索

你负责 Akasha 的检索模块。请在 `eafen405/javaAgent` 仓库里直接实现并运行测试。先读 `AGENTS.md`、`contracts/README.md` 的“检索”一节和 `backend/src/main/java/akasha/retrieval/EvidenceIndex.java`。基于含本文件的最新工程骨架建分支 `feat/retrieval`，只改 `backend/src/main/java/akasha/retrieval/` 和对应测试目录，不改接口签名、控制器或构建文件。

## 交付

在已有 Java 21 工程实现 `InMemoryEvidenceIndex`。从两个输入流读取 `progress.json` 和 `passages.jsonl`，可用现有 Jackson。Maven 已把 `contracts/examples/` 放到类路径 `examples/`，用它独立测试，无需等 A。

- 实现 `progress()`、`open()` 及 `Reader` 的三个查询方法。按进度表顺序过滤，未知可见进度的段落不参与查询；手记仅限本次传入且可见的集合。
- 第一版用关键词和实体匹配，按同源组去重。需要语义召回的模式可暂时退回关键词，明确记录降级。暂不接数据库、向量模型或真实密钥。
- 通过接口写聚焦的 JUnit 测试，说明组长如何从输入流构造并调用实现。控制器由组长接线。

## 验收

在 `backend/` 运行 `./mvnw test`（Windows：`./mvnw.cmd test`）。查“提前熄了灯”时 `dock.1` 和 `copy.1` 只占一个命中；读 `dock.1` 得到 `dock.1`、`dock.2`，不含 `dock.3`。关联 `BOOK` 时，`start` 无结果，`morning` 有 `log.1`。提交 PR 时附测试结果和仍在模拟的部分。
