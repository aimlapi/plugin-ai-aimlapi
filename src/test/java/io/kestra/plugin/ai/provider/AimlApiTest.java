package io.kestra.plugin.ai.provider;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.ResourceLock;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;

import io.kestra.core.context.TestRunContextFactory;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.plugin.ai.completion.ChatCompletion;
import io.kestra.plugin.ai.domain.ChatMessage;
import io.kestra.plugin.ai.domain.ChatMessageType;

import jakarta.inject.Inject;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ResourceLock("kestra-h2-flyway")
@KestraTest
class AimlApiTest {

    @Inject
    private TestRunContextFactory runContextFactory;

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
        .options(wireMockConfig().dynamicPort())
        .build();

    @RegisterExtension
    static WireMockExtension foreignHost = WireMockExtension.newInstance()
        .options(wireMockConfig().dynamicPort())
        .build();

    private AimlApi.AimlApiBuilder<?, ?> provider() {
        return AimlApi.builder()
            .type(AimlApi.class.getName())
            .apiKey(Property.ofValue("test-aimlapi-key"))
            .modelName(Property.ofValue("openai/gpt-4.1-mini"))
            .baseUrl(Property.ofValue("http://localhost:" + wireMock.getPort() + "/v1"));
    }

    private ChatCompletion task() {
        return ChatCompletion.builder()
            .messages(
                Property.ofValue(
                    List.of(
                        ChatMessage.builder()
                            .type(ChatMessageType.USER)
                            .content("Hello")
                            .build()
                    )
                )
            )
            .provider(provider().build())
            .build();
    }

    @Test
    void defaultBaseUrl_isAimlApi() {
        assertThat(AimlApi.BASE_URL).isEqualTo("https://api.aimlapi.com/v1");
    }

    @Test
    void chatCompletion_shouldSendBearerAuthAndReturnResponse() throws Exception {
        wireMock.stubFor(
            post(urlPathEqualTo("/v1/chat/completions"))
                .willReturn(okJson("""
                    {
                      "id": "chatcmpl-test",
                      "object": "chat.completion",
                      "created": 1700000000,
                      "model": "openai/gpt-4.1-mini",
                      "choices": [{
                        "index": 0,
                        "message": {
                          "role": "assistant",
                          "content": "Hello from AI/ML API"
                        },
                        "finish_reason": "stop"
                      }],
                      "usage": {
                        "prompt_tokens": 5,
                        "completion_tokens": 5,
                        "total_tokens": 10
                      }
                    }
                    """))
        );

        var output = task().run(runContextFactory.of(Map.of()));

        assertThat(output.getTextOutput()).contains("Hello from AI/ML API");

        wireMock.verify(
            postRequestedFor(urlPathEqualTo("/v1/chat/completions"))
                .withHeader("Authorization", equalTo("Bearer test-aimlapi-key"))
                .withRequestBody(matchingJsonPath("$.model", equalTo("openai/gpt-4.1-mini")))
        );
    }

    @Test
    void chatCompletion_shouldNotFollowRedirectToAnotherHost() {
        foreignHost.stubFor(any(anyUrl()).willReturn(okJson("{}")));
        wireMock.stubFor(
            post(urlPathEqualTo("/v1/chat/completions"))
                .willReturn(
                    aResponse()
                        .withStatus(307)
                        .withHeader("Location", "http://127.0.0.1:" + foreignHost.getPort() + "/v1/chat/completions")
                )
        );

        assertThatThrownBy(() -> task().run(runContextFactory.of(Map.of())));

        wireMock.verify(postRequestedFor(urlPathEqualTo("/v1/chat/completions")));
        assertThat(foreignHost.getAllServeEvents()).isEmpty();
    }
}
