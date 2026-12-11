# Adaptive Agent Runtime

这是一个记录 Agent 研究与学习过程的项目。当前实现了一个面向本地项目的 **Java 命令行 Agent**。你可以在同一会话里阅读代码、追问实现细节，并逐次授权文件写入、预设命令和内置 MCP 调用。

这个项目想弄清楚，一个 Agent 怎样把模型的下一步决策变成真正的工具操作，以及怎样把执行结果交回模型。Spring AI 负责调用 DeepSeek 和适配消息，Java 运行时负责工具执行、模型调用预算与进度保存。会话层负责多轮历史、活动轮恢复和归档。

## 当前能做什么

- 用自然语言询问代码结构、程序入口或某个流程的实现。
- 按需执行 `list_files` 和 `read_file`，列出目录的直接子项或读取 UTF-8 文本。文件访问范围是启动时指定的工作区。
- 将文件不存在、参数无效等可预期的失败回传给模型，模型可以在同一轮修正工具参数。
- 开启多轮会话时，每轮最多调用模型八次。达到请求大小上限时，按完整轮次选取历史并保留本轮消息。
- 将会话历史和轮次进度保存到本地。重启后使用会话 ID 续聊，并从保存的进度恢复活动轮次。
- 在工作区内写入已有文件，在隔离环境中执行预设命令，或查询内置 MCP 项目规则。终端会在这些操作前请求授权。

## 快速开始

需要 **JDK 21+、Maven 和 DeepSeek API Key**。在仓库根目录创建 `model.local.ini`，在等号后填入自己的密钥。Git 会忽略这个文件。

```ini
api_key =
```

在仓库根目录打包。

```sh
mvn package
```

在 Windows PowerShell 中运行以下命令，以本仓库的 Java 源码目录为工作区开启会话。

```powershell
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
java '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -jar target/adaptive-agent-runtime.jar chat 'src/main/java/study/agent/runtime'
```

可以输入「先列出文件，再阅读执行循环的类，说明它在什么条件下停止」。输入第一条消息后，终端会显示会话 ID。可以继续追问，输入 `/exit` 退出。重新打开终端后，从仓库根目录执行下面的命令，并替换示例 ID。

```powershell
java '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -jar target/adaptive-agent-runtime.jar chat --session '00000000-0000-0000-0000-000000000000'
```

### 工具授权与隔离

| 工具 | 执行方式 |
| --- | --- |
| `list_files`、`read_file` | 直接访问已选工作区内的目录和文本文件。 |
| `write_file` | 用户批准后覆盖工作区里已有的普通文件。 |
| `run_command` | 用户批准后在 Linux 沙箱中执行 `java_version` 或 `maven_test`。 |
| `get_project_rule` | 用户批准后调用内置的本地 stdio MCP 服务，可查询 `commit` 主题。 |

终端会显示待授权的操作与参数。输入 `y` 只批准本次调用。拒绝会作为工具结果交回当前轮的模型。

Windows 上的命令沙箱使用默认 WSL 2 发行版中的系统 Java 和 Maven。`maven_test` 在临时工作区副本内离线运行，依赖和插件可以放在工作区的 `.mvn/repository`。沙箱无法启动时会拒绝执行命令。

### 会话恢复

同一会话同一时刻执行一轮。会话历史、轮次快照、工具审计和模型用量分别保存在用户目录下 `.adaptive-agent-runtime` 的 `sessions`、`checkpoints/sessions`、`audit` 和 `model-usage`。

重开会话时，运行时从最近的检查点继续，沿用剩余的模型调用预算。写入或命令获批后，运行时在执行前先保存待核对状态。如果在保存工具结果前中断，重开会话会提示先核对工作区。核对后可输入 `/abandon <任务ID>` 结束该轮并继续对话。

## 执行流程

```mermaid
flowchart LR
    A["工作区和用户任务"] --> B["运行时请求模型"]
    B --> C{"模型回复"}
    C -->|"工具请求且还有下一轮"| D["检查工具授权并执行"]
    D --> E["按调用 ID 保存结果和进度"]
    E --> B
    C -->|"有效文本且无工具请求"| G["保存并输出回答"]
    C -->|"预算耗尽仍请求工具"| F["报告轮数超限"]
```

工作区工具在本地执行。运行时把每条工具结果与原调用 ID 关联后加入消息历史。同一轮调用两个同名工具时，模型在下一轮也能区分各自的结果。

源码可以从 [AgentRuntime](src/main/java/study/agent/runtime/AgentRuntime.java) 的执行循环读起，再看 [会话编排](src/main/java/study/agent/runtime/app/SessionService.java)、[工具注册](src/main/java/study/agent/runtime/tool/ToolRegistryFactory.java)、[模型消息适配](src/main/java/study/agent/runtime/model/SpringAiModelGateway.java) 和 [工作区工具](src/main/java/study/agent/runtime/tool/workspace/WorkspaceToolExecutor.java)。

## 后续方向

- 收敛轮次结果与恢复状态的契约。
- 在执行循环上探索动态规划和子任务委派。
