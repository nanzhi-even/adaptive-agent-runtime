# Adaptive Agent Runtime

这是一个记录 Agent 研究与学习过程的项目。当前实现了一个面向本地项目的 **Java 命令行 Agent**。它默认以只读方式工作。按任务授权后，它可以修改工作区文件、运行预设命令或调用本地 MCP 工具。

这个项目想弄清楚，一个 Agent 怎样把模型的下一步决策变成真正的工具操作，以及怎样把执行结果交回模型。Spring AI 负责调用 DeepSeek 和适配消息，Java 运行时负责执行工具、维护本轮任务的历史和限制调用次数。

## 当前能做什么

- 用自然语言询问代码结构、程序入口或某个流程的实现。
- 按需执行 `list_files` 和 `read_file`，列出目录的直接子项或读取 UTF-8 文本。文件访问范围是启动时指定的工作区。
- 文件不存在时，将 `FILE_NOT_FOUND` 作为工具结果回传。模型可以在同一次任务中改用列目录或读取其他路径。
- 每次运行处理一个任务，最多调用模型八轮。
- 将任务历史、工具结果和已用轮数保存到本地，进程重启后可以用同一个任务 ID 继续。
- 按任务开启文件写入、预设命令和本地 MCP 工具。工具调用的结果和耗时会写入本地审计记录。

## 快速开始

需要 **JDK 21+、Maven 和 DeepSeek API Key**。在仓库根目录创建 `model.local.ini`，在等号后填入自己的密钥。Git 会忽略这个文件。

```ini
api_key =
```

在仓库根目录打包。

```sh
mvn package
```

下面的例子把本仓库的 Java 源码目录作为工作区，可以直接用来体验代码阅读。

### Windows PowerShell

```powershell
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
java '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -jar target/adaptive-agent-runtime.jar 'src/main/java/study/agent/runtime' '请先列出文件，再读取负责执行循环的类，说明它在什么条件下停止。'
```

### 按任务启用工具

| 参数 | 开启的能力 |
| --- | --- |
| `--allow-write` | 使用 `write_file` 修改工作区里已有的普通文件。 |
| `--allow-command` | 使用 `run_command` 执行预设的 `java_version`，或在 Maven 位于 `PATH` 时执行 `maven_test`。 |
| `--allow-mcp` | 启动内置的本地 stdio MCP 服务，使用 `get_project_rule` 查询项目规则。 |

```powershell
java '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -jar target/adaptive-agent-runtime.jar --allow-mcp '.' '请查询 commit 主题的项目规则。'
```

测试项目时可以同时启用写入和命令。把下面的路径换成你准备好的测试项目副本。Maven 会以当前用户权限运行项目构建和测试，请选择你信任的项目。

```powershell
java '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -jar target/adaptive-agent-runtime.jar --allow-write --allow-command 'D:/work/sample-project' '检查项目中的问题，做出最小修改，然后运行 Maven 测试并汇报结果。'
```

每个任务的审计记录保存在用户目录的 `.adaptive-agent-runtime/audit/<任务ID>.jsonl`。

### 恢复任务

新任务启动时会输出任务 ID。进程中断后，从仓库根目录运行以下命令，将示例 UUID 换成实际任务 ID。

```powershell
java '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -jar target/adaptive-agent-runtime.jar resume '00000000-0000-0000-0000-000000000000'
```

快照保存在用户目录的 `.adaptive-agent-runtime/checkpoints` 下。恢复从最近保存的状态继续，已经写入快照的工具结果会随历史发给模型，并且沿用剩余轮数。已完成的任务直接显示保存的答案，已耗尽预算的任务直接输出「预算耗尽」。

写入或命令所在的工具批次会先保存待确认状态。如果进程在该批次中中断，恢复时会提示先核对工作区，避免自动重放可能已经完成的操作。如需继续使用可选工具，请在恢复命令中显式启用对应参数。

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

源码可以从 [AgentRuntime](src/main/java/study/agent/runtime/AgentRuntime.java) 的执行循环读起，再看 [模型消息适配](src/main/java/study/agent/runtime/SpringAiModelGateway.java) 和 [工作区工具](src/main/java/study/agent/runtime/WorkspaceToolExecutor.java)。

## 后续方向

- 为命令执行增加操作系统级隔离。
- 在执行循环上探索动态规划和子任务委派。
