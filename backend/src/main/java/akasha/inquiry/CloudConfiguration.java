package akasha.inquiry;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.DefaultResponseErrorHandler;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@Profile({"cloud", "kimi"})
class CloudConfiguration {
    @Bean
    @Profile("kimi")
    Investigator kimiInvestigator(@Value("${KIMI_CODE_API_KEY:}") String apiKey, ObjectMapper mapper) {
        var model = apiKey.isBlank() ? null : new KimiCodeChatModel(apiKey, http(Duration.ofSeconds(60)), mapper);
        return new CloudInvestigator(model, mapper);
    }

    @Bean
    @Profile("!kimi")
    Investigator cloudInvestigator(@Value("${akasha.model.api-key}") String apiKey,
                                   @Value("${akasha.model.name}") String name, ObjectMapper mapper) {
        if (apiKey.isBlank() || name.isBlank()) {
            return new CloudInvestigator(null, mapper);
        }
        var model = model(apiKey, name, http(Duration.ofSeconds(25)));
        return new CloudInvestigator(model, mapper);
    }

    private static RestClient.Builder http(Duration timeout) {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(timeout);
        return RestClient.builder().requestFactory(factory);
    }

    static OpenAiChatModel model(String apiKey, String name, RestClient.Builder http) {
        var api = OpenAiApi.builder().baseUrl("https://api.deepseek.com").completionsPath("/chat/completions")
                .apiKey(apiKey).restClientBuilder(http)
                .responseErrorHandler(new DefaultResponseErrorHandler()).build();
        // One Java round must correspond to at most one billed chat request.
        var options = OpenAiChatOptions.builder().model(name).maxTokens(1600).reasoningEffort("none")
                .internalToolExecutionEnabled(false).build();
        return OpenAiChatModel.builder().openAiApi(api).defaultOptions(options)
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build()).build();
    }
}
