# Akasha 离线语料导出

在仓库根目录运行原创《雾港灯讯》样例（Python 3.8+，CLI 只用标准库）：

```sh
python -B ingest/export.py --manifest ingest/examples/manifest.json --out ingest/out-demo
```

按清单和原文顺序写出 [导入契约](../contracts/README.md#导入) 的 `progress.json` 与 `passages.jsonl`，均为 UTF-8、无 BOM、LF 换行。先解析全部输入，再在输出目录逐文件替换；两文件不是联合原子更新。只在命令成功后交接快照。真实语料只放本地 `data/`，仅导出已获准交给云端处理的内容。

## 输入

见 [清单](examples/manifest.json) 和 [文本](examples/mist-harbor.txt)。两者使用 UTF-8，可带 BOM。

- `progress`：按开放顺序列出非空 `label` 和唯一 `progressId`，标签不得剧透。所有 ID 匹配 `[a-z0-9][a-z0-9._-]*`，进度 ID 保留 `null` 不可用。
- `documents`：每项给出唯一 `documentId`、相对清单的 `file`、[Schema](../contracts/passage.schema.json) 中的 `sourceType` 和非空 `revision`。可选 `gameVersion`、`title`、`sourceUrl` 和 `defaultProgressId`。无默认进度时，未分级段落只存档。
- 可选 `entities`：正文包含人工指定的关键词时关联相应实体 ID，去重排序。

每行一段，支持中英文冒号。空行忽略；空台词、空旁白和仅含同源标记的行跳过并报告。

| 写法 | 含义 |
| --- | --- |
| `# 章节名` | 优先于清单标题，正文前必须有标题 |
| `来源：https://example.org/a` | 仅影响后文。只接受简单主机名的 ASCII HTTPS URI；非法值清空当前来源并记待核对 |
| `场景：渡口 {id:pier} {progress:start}` | 新场景从文档默认进度开始，分支重置为 `main` |
| `分支：追问 {id:ask} {progress:low-tide}` | 无进度标签时继承场景，不继承上一分支 |
| `进度：dawn` | 更新后文进度；主线上也更新后续分支的继承值，分支内只影响当前分支 |
| `船工：起雾了。` | 第一个冒号前为说话人；无前缀或 `旁白：` 省略 `speaker` |
| `选项：追问` | 仅计数，不导出 |
| `<!-- origin:signal -->` | 仅可置于正文行尾；人工核实的同源转录共享此 ID |

场景和分支的两个标签均可省略。未指定 ID 时按名称生成稳定哈希 ID，符合 ID 规则的分支名直接用作 ID。`passageId` 为 `文档ID.场景ID.分支ID.position`，位置在组内从 0 递增。无同源标记时 `originId` 等于自身 `passageId`，不按文字合并。

按标题、定位和正文中最晚可见的内容定级。`null` 或 `未知` 导出为 JSON `null`，任何进度都不可检索。显式未知的场景或分支不能在内部改成已知；子级不得早于已知父级。花括号和 HTML 注释保留给上述标记。标签残缺、重复、错位或进度引用非法，退出码为 2，不发布快照。

## 验证

```sh
python -B -m unittest discover -s ingest -v
```

测试用 `jsonschema[format]` 4.x。真实调用 CLI 两次逐字节比对，逐行校验 Schema、进度引用与位置；用内存过滤演示可见性，不依赖后端。样例导出 14 段，`start` 可见 9 段，`dawn` 可见 13 段。标准输出为 JSON 报告：跳过 1 个空段、1 个选项，待核对 3 项。明细仅有错误类型、资料编号和行号（0 表示清单）。

仅支持手工整理的 gi-text 风格行文本，不解析网页、嵌套选项或合流图，不自动判断授权、剧透或同源。
