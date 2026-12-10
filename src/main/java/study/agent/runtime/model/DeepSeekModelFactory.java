package study.agent.runtime.model;

import study.agent.runtime.ModelGateway;
import study.agent.runtime.ModelRequest;
import study.agent.runtime.ModelResponse;

import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public final class DeepSeekModelFactory {

    private DeepSeekModelFactory() {}

    public static ModelGateway lazy() {
        return new ModelGateway() {
            private ModelGateway delegate;

            @Override
            public ModelResponse generate(ModelRequest request) {
                return resolve().generate(request);
            }

            private synchronized ModelGateway resolve() {
                if (delegate == null) {
                    try {
                        delegate = create();
                    } catch (IOException e) {
                        throw new UncheckedIOException(e.getMessage(), e);
                    }
                }
                return delegate;
            }
        };
    }

    private static ModelGateway create() throws IOException {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        Properties config = yaml.getObject();
        if (config == null) {
            throw new IllegalStateException("无法加载 application.yaml");
        }

        String modelName = config.getProperty("agent.model.name", "").strip();
        String baseUrl = config.getProperty("agent.model.base-url", "").strip();
        if (modelName.isBlank() || baseUrl.isBlank()) {
            throw new IllegalStateException("请在 application.yaml 中填写 agent.model.name 和 agent.model.base-url");
        }

        DeepSeekApi api = DeepSeekApi.builder().baseUrl(baseUrl).apiKey(readApiKey()).build();
        DeepSeekChatOptions baseOptions = DeepSeekChatOptions.builder()
                .model(modelName)
                .disableThinking()
                .build();
        var model = DeepSeekChatModel.builder()
                .deepSeekApi(api)
                .options(baseOptions)
                .build();
        return new SpringAiModelGateway(model, baseOptions);
    }

    private static String readApiKey() throws IOException {
        Path configPath = Path.of("model.local.ini");
        if (!Files.isRegularFile(configPath)) {
            configPath = Path.of("..", "model.local.ini");
        }
        if (!Files.isRegularFile(configPath)) {
            throw new IOException("请从仓库根目录或 java-runtime 启动，并在仓库根目录保留 model.local.ini");
        }

        Properties local = new Properties();
        try (var reader = Files.newBufferedReader(configPath)) {
            local.load(reader);
        }
        String apiKey = local.getProperty("api_key", "").strip();
        if (apiKey.isBlank()) {
            throw new IllegalStateException("请在 model.local.ini 中填写 api_key");
        }
        return apiKey;
    }
}
