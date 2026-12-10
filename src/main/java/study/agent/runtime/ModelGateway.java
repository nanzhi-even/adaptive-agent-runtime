package study.agent.runtime;

@FunctionalInterface
public interface ModelGateway {
    ModelResponse generate(ModelRequest request);
}
