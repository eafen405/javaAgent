# 确认 Harness 的 Java 协议与成本观测契约

- 工单：[eafen405/javaAgent#3](https://github.com/eafen405/javaAgent/issues/3)
- 研究日期：2026-12-16
- 后继验证：[eafen405/javaAgent#4](https://github.com/eafen405/javaAgent/issues/4)
- 范围：只确认官方 DeepSeek Harness 子进程、stdio JSON-RPC、Java 业务工具桥接与 DeepSeek 成本观测契约；不实现复习业务。

## 结论

1. **原型建议锁定 `@deepseek-ai/dsh@0.3.0-rc.2`**，对应 tag `dsh-v0.3.0-rc.2`、提交 `3c8592f5417a5cb74e52832ac656260f3a3b58ee`。这是研究时的最新发布，但仍被官方标记为 pre-release；Harness 整体处于开发者预览，不能把协议号 `0.0.1` 当成兼容承诺。[S1][S2][S3]
2. **Java 按自定义 JSON-RPC 2.0 客户端接入**。该版本官方文档列出 TypeScript 与 Python 客户端，没有列出 Java 客户端。传输是 stdout/stdin 上按 `\n` 分帧的 JSON-RPC 2.0；stdout 不得混入日志，诊断走 stderr。[S3][S4]
3. **最小普通提示路径是 `initialize` → `session/prompt` → 持续读取通知 → `session/wait`**。`messageId` 只是持久入队回执，不是模型结果；`session/wait` 等待已有根会话及其受管理后代停稳，通知先于等待响应到达。[S3][S4]
4. **业务工具通过 MCP 暴露给 Harness**。SDK JSON-RPC 的 `approval/request` 只负责审批，`user-question/ask` 只负责结构化问答，均不是“请 Java 执行工具”的回调。Java 可提供独立 MCP stdio 子进程或 Streamable HTTP 服务，工具以 `mcp__<serverName>__<tool>` 进入模型工具列表。[S3][S12][S13]
5. **成本必须按模型尝试而不是按 Java 提示计量**。一个提示可以产生多个 step、工具回合、重试、子 Agent 和压缩摘要请求。成功尝试的用量在 `assistant/message`，未进入对话历史的已结算尝试在 `assistant/attempt`；压缩摘要另有 `compaction/summary.usage`。缓存、推理和路由字段都在事件内，协议没有直接返回币种或金额。[S6][S7][S8][S10][S11]
6. **协议只能给出可证明的已计量请求数，不能保证还原服务端实际发出的全部 HTTP 请求数**。没有 usage 的失败、进程硬中断前的请求和 Java 离线期间遗漏的事件都可能留下观测缺口；实际请求日志和 DeepSeek 账户扣费必须在原型中另行对账。[S6][S8][S9]
7. **没有逐提示取消或逐会话关闭 RPC**。本地超时不会撤销运行时工作；要停止工作必须关闭整个 Harness 运行时。恢复使用相同持久化存储中的 `sessionId`，不会重放历史通知，也不能证明有副作用的工具已经或尚未执行。[S3][S4][S5][S6]

## 证据口径

- **文档保证**：下文标为“契约”的内容来自锁定提交中的官方 README 或公开类型定义。它们是该版本应实现的行为，本次研究没有启动 Harness，也没有用 Java 或真实模型做运行验证。
- **接入建议**：为 Java 侧选择的具体进程、事件归并和记账方式，是为了满足 ADR-0001 与地图 Notes 的本地集成及真实成本要求。
- **原型必验**：协议明确未保证的语义，以及 Java 全双工调度、进程退出、MCP 生命周期、真实缓存/推理用量和价格对账，集中在文末清单中。

## 1. 版本与运行时

### 1.1 锁定单元

| 项目 | 本次建议 | 依据 |
|---|---|---|
| Harness npm 包 | `@deepseek-ai/dsh@0.3.0-rc.2`，版本号精确匹配，不使用 `latest` 或范围版本 | CLI 包版本与 tag 一致 [S1][S2] |
| 源码审计基线 | `3c8592f5417a5cb74e52832ac656260f3a3b58ee` | tag 对应提交 [S1] |
| Node.js | 原型固定 `24.22.3`；官方接受 `^24.22.3 \|\| >=26.13.1` | 根包与 CLI engines [S2][S14] |
| 源码构建包管理器 | `pnpm@11.28.5`；仅 npm 运行路径不需要按源码仓库构建 | 根包 `packageManager` [S14] |
| SDK 协议 | `serverInfo.name = deepseek-harness-sdk-runtime`，当前 `serverInfo.version = 0.0.1` | 协议类型与限制 [S3][S5] |
| 模型路由 | `provider = deepseek-official`，`model = deepseek-flash` | 当前 DeepSeek 文档模型名及 Harness 路由 [S15][S16] |

协议没有版本协商，TypeScript 客户端也不校验 `serverInfo.version`。因此 Java 应校验稳定的 `serverInfo.name`、记录返回值，同时以 **Harness 包精确版本 + 提交 + Node 版本 + profile/patch 摘要** 作为真实兼容基线；升级时重跑契约原型。[S3]

建议的启动形态：

```sh
DSH_HOME=/absolute/path/to/isolated-dsh-home \
DEEPSEEK_API_KEY=... \
npx --yes @deepseek-ai/dsh@0.3.0-rc.2 --profile sdk
```

`sdk` profile 提供完整运行时、JSON-RPC server、持久化、压缩和 MCP manager；默认 `startupWaitMs = 5000`，用于等待受管 MCP 服务器的首次连接尝试。每次部署使用独立、绝对的 `DSH_HOME`，避免共享 profile 变更影响其他实例。凭据通过受控子进程环境注入，不写入研究资产或日志。[S4][S10]

`sdk` 与 `sdk-minimal` 都带有通用 coding 工具；后者默认还提供可修改进程可访问路径的持久 shell。ADR-0001 明确不向复习督学 Agent 暴露 Shell 和通用文件写入，因此任何 stock profile 都必须经显式 patch/限制后才能进入业务使用；原型应断言最终工具清单，而不能仅因 MCP 配置成功就认定权限边界正确。[S10][S17]

## 2. Java stdio JSON-RPC 最小契约

### 2.1 帧与全双工分发

**契约：** 每个以换行结尾的行是一条 JSON-RPC 2.0 消息；带 `id` 和 `method` 的是请求，只有 `id` 的是响应，只有 `method` 的是通知。未知方法得到 `-32601`，处理器失败得到 `-32603`。stdio server 的 stdout 只承载协议帧。[S3][S4]

Java 侧最低要求：

- 单一 stdout 读取循环持续运行，同时分发响应、通知以及 server→client 请求；禁止在等待 `session/wait` 时停止读取。
- 写 stdin 时按完整行序列化并 flush；以 JSON-RPC `id` 匹配响应，server 与 client 两个方向的 id 命名空间分别管理。
- stdout 出现非 JSON、未知事件或未知必需字段时保留原始诊断并使对应观察区间失败；不要静默丢弃可能含成本的事件。
- stderr 独立、有界地收集，供握手和进程死亡诊断使用；不得把 stderr 合并进 stdout。
- 即使只实现普通提示，也要能响应已声明能力对应的 `approval/request` 与 `user-question/ask`；未实现的能力不要在初始化中声明。[S3][S4][S5]

### 2.2 初始化

最小请求示例：

```json
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"cwd":"/absolute/path/to/workspace","provider":"deepseek-official","model":"deepseek-flash","reasoningEffort":"high","maxTokens":4096,"approvalRequests":true,"capabilities":{"userQuestions":true}}}
```

**契约：**

- `cwd`、`provider`、`model` 是进程级初始化字段；`reasoningEffort` 是适配器自有标识，`maxTokens` 是可选正安全整数，限制 SDK 创建的根 Agent 及进程内后代的每次对话模型输出。[S5]
- `approvalRequests: true` 才启用 server→client 审批请求；`capabilities.userQuestions: true` 才声明宿主问答能力。[S3][S5]
- server 在握手成功前解析确切模型路由和推理强度；握手成功前的 `session/prompt` 会被拒绝。`initialize` 还是插件加载与首提示工具发现的就绪边界。[S4][S5]
- 成功结果为 `{ serverInfo: { name, version } }`。没有协议版本协商或预发布兼容承诺。[S3][S5]

### 2.3 提示与完成边界

普通文本提示使用：

```json
{"jsonrpc":"2.0","id":2,"method":"session/prompt","params":{"sessionId":"java-generated-session-id","contentBlocks":[{"type":"text","text":"请回答一个用于协议验证的问题。"}],"timeZone":"Asia/Shanghai"}}
```

随后发送：

```json
{"jsonrpc":"2.0","id":3,"method":"session/wait","params":{"sessionId":"java-generated-session-id"}}
```

**契约：**

- 未知 `sessionId` 会惰性创建会话；`contentBlocks` 保留顺序，空数组或纯空白输入被拒绝。`timeZone` 可省略，但省略时使用 Harness 进程时区，所以 Java 应显式传用户时区。[S3][S4]
- `session/prompt` 返回 `{ messageId }`，表示用户消息已持久入队；它不标识助手消息、turn 结束、模型结果或请求数量。该入口不路由 slash command。[S3][S4][S5]
- `session/wait` 只接受已有 SDK 会话，不会创建会话；它等待根 Agent 持续空闲且受管理后代工作结束。等待期间提交的通知先于响应到达。[S3][S4]
- `session.status` 的 `running`/`idle` 是整个 Agent 的状态转换，不是某条提示的独占边界。并发 prompt、steering、注入和排队工作都可能进入同一观察区间；`finalResponse` 也不能因果归因于某个 `messageId`。[S4][S5]

**接入建议：** 最小原型对同一 Session 串行提交提示，先安装事件订阅再 prompt，最后 wait；需要严格成本归因时使用独立 Session，最好每个被测提示使用独立运行时。不要把首次 idle 解释为“该提示只产生了一次模型请求”。

`session/query` 是普通输入与受支持 slash command 的高层入口，普通输入返回 `{ kind: "prompt", messageId }`，命令另有 `session.query.completed`。本最小普通提示路径不需要它；选择它时必须额外实现命令生命周期，且命令超时不是回滚。[S3][S4]

### 2.4 通知与事件词汇

`session.event` 载荷为 `{ sessionId, event }`，`event` 至少含 `type`、会话内连续 `seq`、`time` 和 `data`。server 转发运行时内所有会话的事件，不按当前 Java 调用过滤；`subagent.started` 提供父子关系，客户端需自行限定会话树。[S5][S6]

| 事件/通知 | 文档化含义 | Java 用途 |
|---|---|---|
| `turn/start` / `turn/end` | 打开/关闭编号 turn；结束原因包括 `completed`、`aborted`、`blocked`、`error`、`max-tokens`、`interrupted` 等 | 判断轮次是否完整；不是请求计数 [S6] |
| `step/start` / `step/end` | 一个 step 的语义是一次模型调用及其请求的工具执行；重试在同一 step 内重跑 | 工具回合与生命周期归并，不等于一次 HTTP 请求 [S6][S8] |
| `request/header` / `request/context` | 记录 provider/model/推理与输出配置、工具 schema、路由和上下文容量；未变化的 header 可跨 step/重试继承 | 确定计费路由，不可按事件条数计请求 [S6][S7] |
| `assistant/message` | 一个成功进入对话历史的模型尝试；`data.usage` 为可选提供方用量，内嵌 stream 也保留精确用量样本 | 成功尝试成本 [S6][S7] |
| `assistant/attempt` | 失败、重试、取消或流错误等未产生 surface message 的已结算尝试，含紧凑 stream | 尝试成本与失败诊断；硬中断可能根本没有此事件 [S6] |
| `tool/call` / `tool/result` | 以 `callId` 配对，含 turn/step、工具名、原始 JSON 参数、结果及可选错误 | 工具调用数、结果配对、副作用恢复 [S6] |
| `llm/retry` | 在退避前持久记录计划重试，含 retryId、turn/step、provider、策略、次数、延迟和 failure | 重试计划，不证明新请求已经发出 [S8][S9] |
| `llm/retry-started` | 退避完成后、下一次请求尝试前记录 | 标记新尝试开始，仍不证明服务端已收到请求 [S8][S9] |
| `compaction/summary` | 记录摘要路由、`llmStreamCall`、原始输出和可选 `usage` | 独立的辅助摘要模型成本 [S11] |
| `session.status` | 某 Agent 的 `running`/`idle` 转换 | 活动展示，不作成本汇总依据 [S5] |
| `subagent.started` / `subagent.finished` | 进程内子 Agent 的创建与完成；完成通知只覆盖进程内运行 | 扩展成本观察树，不能代替子会话事件 [S3][S5] |

## 3. 工具桥接、审批与恢复

### 3.1 Java 业务工具

**契约：** MCP 客户端支持 stdio 与 Streamable HTTP。stdio 配置包含 `command`、`args`、`env`、`cwd`，默认每次工具调用超时 60 秒；工具公开名为 `mcp__<serverName>__<rawName>`。`sdk` profile 通过 MCP manager 配置服务器，初始化最多等待首次连接 5 秒；更晚才连上的服务器不会 retroactively 出现在更早的模型请求中。[S10][S12][S13]

**接入建议：** 让 Java 以独立进程模式提供 MCP stdio server，或提供仅监听受控地址的 Streamable HTTP server。Harness 的 stdout JSON-RPC 与 Java MCP stdio 应是两条不同通道，不能共享同一组标准流。只注册复习业务需要的只读或受控写工具，并在 prototype 中断言无 Shell、通用文件写入、插件管理等越权能力。

MCP stdio 协商会先启动临时探测进程，再启动实际服务进程；断线会自动重连。被服务器明确拒绝且未执行的调用可在新会话重发一次，断线时已等待应答的调用会失败且不会自动重发；超时和连接关闭仍可能留下未知执行结果。[S13]

因此 Java 工具必须具备：

- 参数 schema 校验、超时与取消处理、结构化错误和审计日志；
- 对写操作使用业务幂等键或可查询的外部状态，不能仅凭“没有收到结果”就重试；
- 工具名、参数、Harness `callId`、MCP 请求 id 与业务操作 id 的关联记录。是否能在 Java MCP 服务端直接观察到 Harness `callId` 未被该 SDK 契约保证，需原型验证。

### 3.2 审批与问答不是工具执行回调

启用后，`approval/request` 参数为 `sessionId`、`toolName`、可选 `callId` 和 `reason`；Java 只能返回 `allowed-once`、`rejected` 或 `cancelled`，只有第一项允许本次操作。等待 Agent 完成期间仍须读取并回答这些请求；shutdown、断开或取消后，迟到响应不能授权操作。[S3][S4][S5]

声明用户问答能力后，Java 处理 `user-question/ask`，按每个问题 id 返回恰好一项答案，或返回 `{ cancelled: true }`。`user-question.cancelled` 表示运行时停止等待，Java 应取消自己的 UI 工作并忽略迟到答案。问题 requestId 只在当前进程有效，重启后不能继续回答。[S3]

### 3.3 恢复

**契约：**

- 初始化完成后调用 `session/resume { sessionId, permissionMode? }`，使用原 `DSH_HOME`/持久化存储；它只加载并修复会话，不发送新输入。缺失、不可读、不兼容或已占用的会话会失败，不会创建替代会话。[S3][S4]
- 保留历史、起始目录与有效目录；历史事件不会因 resume 作为新通知重放，通知只报告新提交事件。[S3][S4]
- 最后一个被中断 turn 会被补写合成结束事件。缺少工具启动记录时生成 `TOOL_NOT_STARTED`；已有 `tool/call` 而无持久结果时生成 `TOOL_OUTCOME_UNKNOWN`，明确要求只读/幂等操作才可重试，有副作用者先核查外部状态或询问用户。[S6]
- 不恢复 shell、浏览器或其他外部进程。已完成的工具结果走普通 Session 持久化，问题等待 id 不跨进程。[S3][S4]

**成本后果：** Java 必须自己持久保存原始事件或已验证的累计值及每个会话最后 `seq`。resume 不会补发 Java 离线期间的历史通知，SDK 协议也没有历史事件读取 RPC；因此只靠 resume 后的通知无法补齐全量成本。直接读取 Harness 私有存储格式属于另一项兼容依赖，不应在未验证前当作 Java 成本账本。

### 3.4 停止与超时

**契约：**

- 没有 prompt 取消或 Session 关闭 RPC。RPC 超时、Java 放弃等待或观察回调失败不会停止运行时工作，也不授权自动重试。[S3][S4]
- `shutdown` 应答后 dispose 根运行时，排空 Agent、订阅和持久化并以 0 退出；stdin EOF、SIGINT、SIGTERM 也进入应用关闭/dispose 路径。[S4][S10]
- 官方 TypeScript 客户端的关闭阶梯是 `shutdown`（默认 1 秒上限）→ stdin EOF → SIGTERM → SIGKILL，直到进程确实退出；这是可复用的官方客户端行为，不是 Java 传输自动获得的能力。[S4]
- 若已领取的提示在步骤开始前失败，它可能回到队首并在下一次提示到达时执行，协议没有删除队列项的方法。因此超时后盲目重发可能重复业务工作和模型费用。[S4]

Java 应实现有界、幂等的进程关闭和子进程回收，记录退出码及 stderr 尾部。需要“取消当前提示”的产品语义时，原型应验证独立可取消运行时/Session 的隔离方案；不能向用户承诺协议中存在单提示取消。

## 4. 成本观测契约

### 4.1 一次 Java 提示与服务端请求的关系

定义三个不同标识：

1. `clientPromptId`：Java 为一次用户操作生成并持久化的业务观测 id；
2. `messageId`：Harness 返回的持久入队用户消息 id；
3. 模型尝试：由 Session 的 `turn/step`、重试生命周期和事件 `seq` 共同定位。

一次 `session/prompt` 可以对应零个、一个或多个模型请求：提示可能尚未被领取；普通回答通常至少一步；工具结果会推动后续 step；重试在同一 step 增加尝试；自动压缩直接发起独立摘要请求；子 Agent 在其他 sessionId 中产生自己的请求。[S4][S6][S8][S11]

因此：

- **Java 可见提示数**按 `clientPromptId` 计，`messageId` 只证明入队。
- **可证明的已计量请求数**按具有有效提供方 usage 的独立已结算尝试计，并加上带 usage 的压缩摘要调用。
- **服务端实际请求数**必须另以受控 HTTP 端点/网关日志或提供方记录验证。`llm/retry` 是计划，`llm/retry-started` 是本地开始边界，`request/header` 是配置快照，三者都不能单独作为服务端接收并计费请求的证明。[S6][S8][S11]

### 4.2 每次尝试的用量字段

`TokenUsage` 的公开结构为：[S7]

```text
inputTokens: number
outputTokens: number
totalTokens?: number
cacheReadTokens?: number
cacheWriteTokens?: number
reasoningTokens?: number
```

语义如下：

- `inputTokens` 是**未缓存输入**，与 `cacheReadTokens`、`cacheWriteTokens` 互斥；计费输入总量是三者之和。`totalTokens` 是完整调用的聚合输入加输出，前提是其存在且与分项一致。[S7][S11]
- `cacheReadTokens` 是缓存命中输入；`cacheWriteTokens` 是缓存写入输入。DeepSeek Anthropic 兼容文档当前说明 `cache_creation_input_tokens` 为 0，但 Harness 类型仍保留该桶，聚合时不能把缺省当作 0。[S7][S15]
- `reasoningTokens` 是 `outputTokens` 的子集，不能在输出 token 之外再次相加。官方 `deriveTurnTokenUsage` 会拒绝推理数大于输出数等矛盾样本。[S7][S9]
- 成功 assistant 的 `message.source.provider/model` 提供路由；压缩摘要事件另带 provider/model。可选桶只有在参与聚合的每次尝试都报告时，精确汇总才可出现。[S9][S11]
- DeepSeek 的真实响应 usage 是 token 计量的权威来源；token-meter 的字符启发式和 `contextBreakdown` 是上下文压力估算，不是账单。[S9][S16]

### 4.3 Java 折叠规则

不要累加每个流式 usage chunk。官方 `deriveTurnTokenUsage` 的折叠语义应作为 Java 契约测试的参考：[S9]

1. 只对一个完整 `turn/start` … `turn/end` 给出精确 turn 总量；缺边界、计数不安全或总量矛盾时返回“不可用”。
2. 同一尝试中，最终 `assistant/message.data.usage` 替换内嵌 stream 的样本；`assistant/attempt` 取 stream 中最后 usage 或此前样本，避免同一次响应重复累计。
3. `llm/retry` 结束上一失败尝试的替换范围，`llm/retry-started` 打开下一尝试；每次有效 usage 独立计入，因为每次重试都是另一次提供方请求，可能重复支付输入 token。[S8][S9]
4. `step/end` 关闭当前尝试。若某参与尝试没有完整 usage，整个“精确”汇总必须标为不完整，不能把缺失桶补零。
5. `compaction/summary` 的辅助请求不包在普通 turn 用量里，应单独累计。观察子 Agent 时按会话树纳入其子 Session 事件，并防止根/子通知重复计数。[S5][S11]
6. 原始事件按 `(sessionId, seq)` 去重并持久化；进行中的尝试只展示暂定值，只有完整生命周期才形成精确小计。

建议每次尝试保存：`clientPromptId`、`sessionId`、`turn`、`step`、尝试序号、事件 seq 范围、provider/model、开始/结束时间、全部 usage 字段、完成状态、重试 id、价格版本和估算金额。这样才能区分真实模型调用、工具执行、重试和辅助调用。

### 4.4 费用估算

Harness 事件不含金额。DeepSeek 官方按输入/输出 token 计费，缓存命中与未命中输入价格不同；价格为每 100 万 token 的美元价格。[S18]

对每条具有完整缓存分项的 DeepSeek 模型尝试，建议：

```text
uncached = inputTokens + cacheWriteTokens
cacheRead = cacheReadTokens
inputTotal = uncached + cacheRead
estimatedUsd =
  (uncached * cacheMissPriceUsdPerMillion
   + cacheRead * cacheHitPriceUsdPerMillion
   + outputTokens * outputPriceUsdPerMillion) / 1_000_000
```

`reasoningTokens` 已包含在 `outputTokens` 内，只单列观测，不重复计费。若任一尝试缺少影响价格的缓存字段，则把精确汇总标记为不可用；不能用 `totalTokens` 反推出缓存价格。[S7][S9][S18]

研究时 `deepseek-flash` 的官方价格快照如下，单位为 USD / 100 万 token：[S18]

| 时段 | 缓存命中输入 | 缓存未命中输入 | 输出 |
|---|---:|---:|---:|
| 峰时 | 0.006 | 0.30 | 1.20 |
| 非峰时 | 0.003 | 0.15 | 0.60 |

峰时为周一至周五 01:00–04:00、06:00–10:00 UTC，排除中国公共节假日；其余时间为非峰时。价格可能调整，Java 应使用带生效时间和时区规则的外部价格配置，保存每次估算所用价格，不把本快照硬编码为长期事实。峰谷边界按请求哪个时间点计价、节假日账单划分以及实际扣费尾差，需要在真实原型中对账。[S18]

DeepSeek 的上下文缓存自动启用，前缀匹配是 best-effort，缓存构造和清理有时延；不能假定第二个相同前缀请求一定命中。以响应 usage 的缓存字段为准。[S15][S19]

### 4.5 观测边界与缺口

以下内容是当前协议不能被当作保证的部分：

- **实际金额**：没有货币/扣费字段，只有 token usage；需要价格配置与账户侧对账。
- **全部服务端 HTTP 请求数**：硬中断前可能没有 `assistant/attempt`，失败请求也可能没有 usage；协议只能给出可证明的已计量尝试。
- **Java 离线期间的事件**：resume 不重放历史；必须持久化本地事件账本，或另做经验证的存储读取/对账方案。
- **一次提示的独占归因**：idle、turn/end 和最终文本都可能包含同会话其他工作；需串行或隔离 Session。
- **工具副作用**：`tool/call` 已持久而结果缺失时，执行结果未知；MCP 超时也不能证明未执行。
- **真实缓存与推理分布**：字段是可选的，必须在选定模型、思考强度和工具配置下用真实请求验证。

## 5. 后续最小原型检查清单

以下全部交给 #4，不在本研究工单实现：

### A. 启动与协议

- [ ] 在 Node `24.22.3`、Harness `0.3.0-rc.2`、隔离 `DSH_HOME` 下启动；记录实际包版本、提交、Node、profile 和 patch 摘要。
- [ ] 验证 stdout 只有换行分帧 JSON-RPC，stderr 独立；错误凭据、未知模型和不支持的 reasoningEffort 在初始化/请求中的失败位置符合文档。
- [ ] 校验 `serverInfo.name`，记录 `0.0.1`；验证 initialize 完成前 prompt 被拒绝，完成后才允许 prompt。
- [ ] 用慢审批和慢用户问题验证 Java 在 `session/wait` 待决时仍能处理 server→client 请求，响应 id 不串线。
- [ ] 验证普通文本、空白输入、显式 `Asia/Shanghai` 时区，以及 `messageId` 入队与助手结果之间没有错误等同。

### B. Java 工具回路

- [ ] 以独立 Java MCP stdio 进程或受控 HTTP 服务注册一个只读工具；覆盖先探测后实际启动的两次进程生命周期。
- [ ] 断言模型看到 `mcp__<server>__<tool>`，一次 `tool/call` 对应一个 `tool/result`，随后产生下一模型 step，最终回答使用工具结果。
- [ ] 断言最终工具清单不含 Shell、通用文件写入和插件管理；验证审批允许一次、拒绝、取消与迟到响应。
- [ ] 覆盖 MCP 超时、断线、重连、服务器拒绝后的一次重发，记录 Harness callId、MCP id 和业务操作 id 的实际关联能力。
- [ ] 对写工具分别在“执行前崩溃、执行后结果前崩溃、结果持久后崩溃”验证幂等/状态核查，不盲目重试 `TOOL_OUTCOME_UNKNOWN`。

### C. 停止、恢复与事件完整性

- [ ] 验证本地 RPC 超时后模型仍可能继续；验证 shutdown → EOF → SIGTERM → SIGKILL 阶梯能回收进程，且关闭期间审批/问答被拒绝或取消。
- [ ] 验证无逐提示取消、无逐 Session 关闭；明确产品停止按钮需要隔离整个运行时时的行为。
- [ ] 在流式输出、工具执行和退避期间崩溃，使用相同 `DSH_HOME` resume；检查 `interrupted` 修复、工具未知结果和不重放历史通知。
- [ ] Java 与 Harness 分别故障一次，验证 `(sessionId, seq)` 去重、本地账本恢复和无法补发事件的缺口被显式报告。
- [ ] 同 Session 并发两个 prompt，证明 idle/最终文本不能提供独占归因；成本基线改用串行独立 Session。

### D. 真实用量与成本

- [ ] 无工具普通提示：确认一次 Java prompt、turn/step 数、已计量模型尝试数和 usage 可分别读取。
- [ ] 单工具回路：确认至少两个模型 step/尝试与一对工具事件，Java 聚合值等于逐尝试之和。
- [ ] 用受控兼容端点注入可重试失败，区分 retry 计划、retry-started、实际 HTTP 请求和 usage；优先 normal 有界策略，禁止用 always 做无成本上限试验。
- [ ] 真实 DeepSeek 请求覆盖思考开启/关闭，验证 `reasoningTokens <= outputTokens` 且聚合不重复计费；字段缺失时结果为“不完整”。
- [ ] 连续两个具有稳定前缀的真实请求观察缓存命中，同时接受不命中；记录 cache read/write、输入分项与 `totalTokens` 一致性。
- [ ] 触发一次自动或手动压缩，确认 `compaction/summary.usage` 被作为独立模型请求累计；如启用子 Agent，确认子会话成本只计一次。
- [ ] 用受控端点日志核对实际请求数，用 DeepSeek 官方账户扣费记录核对 token 与估算金额；覆盖峰/非峰价格配置并记录任何边界假设。
- [ ] 产出每次 `clientPromptId` 的请求数、输入/输出 token、缓存命中、推理 token、工具回合、重试数、估算费用及完整性标志，作为地图要求的真实成本基线。

## 官方来源

所有 Harness 链接均固定到提交 `3c8592f5417a5cb74e52832ac656260f3a3b58ee`；DeepSeek 文档为 2026-12-16 读取的当前页面。

[S1]: https://github.com/deepseek-ai/deepseek-harness/releases/tag/dsh-v0.3.0-rc.2
[S2]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/apps/cli/package.json
[S3]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/sdk/protocol/README.zh.md
[S4]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/sdk/server/README.zh.md
[S5]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/sdk/protocol/src/types.ts
[S6]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/core/session/src/types.ts
[S7]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/llm/llm/src/types.ts
[S8]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/llm/llm-retry/README.zh.md
[S9]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/llm/token-meter/src/turn-usage.ts
[S10]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/bundle/sdk-app/README.zh.md
[S11]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/docs/subsystems/compaction.zh.md
[S12]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/mcp/mcp-manager/README.zh.md
[S13]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/mcp/mcp-client/README.zh.md
[S14]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/package.json
[S15]: https://api-docs.deepseek.com/guides/anthropic_api
[S16]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/llm/llm-deepseek/README.zh.md
[S17]: https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/bundle/sdk-minimal/README.zh.md
[S18]: https://api-docs.deepseek.com/quick_start/pricing
[S19]: https://api-docs.deepseek.com/guides/kv_cache

补充官方语义来源：

- Session 工具恢复与历史通知约束：[Session README](https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/core/session/README.zh.md)。
- 重试事件精确字段：[llm-retry 类型](https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/llm/llm-retry/src/types.ts)。
- 官方客户端活动区间、关闭阶梯与恢复 API：[TypeScript SDK client](https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/sdk/client/README.zh.md)。
- token-meter 的估算与提供方用量边界：[token-meter README](https://github.com/deepseek-ai/deepseek-harness/blob/3c8592f5417a5cb74e52832ac656260f3a3b58ee/packages/llm/token-meter/README.zh.md)。
- DeepSeek 思考强度与工具历史：[Thinking Mode](https://api-docs.deepseek.com/guides/thinking_mode)。
