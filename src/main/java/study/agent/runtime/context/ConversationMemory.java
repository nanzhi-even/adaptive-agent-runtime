package study.agent.runtime.context;

import study.agent.runtime.AgentMessage;
import study.agent.runtime.AgentState;
import study.agent.runtime.ModelRequest;

import org.springframework.ai.util.JsonHelper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class ConversationMemory {
    static final int DEFAULT_MAX_INPUT_BYTES = 256 * 1024;
    private static final int EMPTY_REQUEST_BYTES = jsonBytes(new ModelRequest(List.of(), List.of(), ""));

    private final List<AgentState> completedTurns;
    private final int maxInputBytes;

    ConversationMemory(List<AgentState> archivedTurns, int maxInputBytes) {
        if (maxInputBytes < 1) {
            throw new IllegalArgumentException("上下文输入上限必须大于零");
        }
        this.completedTurns = archivedTurns.stream()
                .filter(turn -> turn.status() == AgentState.Status.COMPLETED && !turn.history().isEmpty())
                .toList();
        this.maxInputBytes = maxInputBytes;
    }

    List<AgentMessage> selectMessages(ModelRequest request) {
        long remaining = (long) maxInputBytes - jsonBytes(request);
        if (remaining < 0) {
            throw new IllegalStateException("本轮模型请求超过输入上限 " + maxInputBytes + " 字节");
        }

        int firstIncluded = completedTurns.size();
        boolean hasMessages = !request.messages().isEmpty();
        while (firstIncluded > 0) {
            var turn = completedTurns.get(firstIncluded - 1);
            // 用相同的 ModelRequest 结构计算轮次消息的 JSON 大小，并计入合并时的逗号。
            int turnBytes = jsonBytes(new ModelRequest(turn.history(), List.of(), "")) - EMPTY_REQUEST_BYTES;
            if (hasMessages) {
                turnBytes++;
            }
            if (turnBytes > remaining) {
                break;
            }
            remaining -= turnBytes;
            firstIncluded--;
            hasMessages = true;
        }

        var messages = new ArrayList<AgentMessage>();
        for (var turn : completedTurns.subList(firstIncluded, completedTurns.size())) {
            messages.addAll(turn.history());
        }
        messages.addAll(request.messages());
        return List.copyOf(messages);
    }

    private static int jsonBytes(ModelRequest request) {
        return new JsonHelper().toJson(request).getBytes(StandardCharsets.UTF_8).length;
    }
}
