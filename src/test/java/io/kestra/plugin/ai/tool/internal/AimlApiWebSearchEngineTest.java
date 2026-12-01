package io.kestra.plugin.ai.tool.internal;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;

import dev.langchain4j.web.search.WebSearchRequest;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AimlApiWebSearchEngineTest {

    @RegisterExtension
    static WireMockExtension wireMock = WireMockExtension.newInstance()
        .options(wireMockConfig().dynamicPort())
        .build();

    @RegisterExtension
    static WireMockExtension foreignHost = WireMockExtension.newInstance()
        .options(wireMockConfig().dynamicPort())
        .build();

    private AimlApiWebSearchEngine engine(List<String> includeDomains) {
        return new AimlApiWebSearchEngine(
            URI.create("http://localhost:" + wireMock.getPort() + "/v1/tools/run"),
            "test-aimlapi-key",
            3,
            includeDomains,
            Duration.ofSeconds(5)
        );
    }

    @Test
    void defaultEndpoint_isToolsAimlApi() {
        assertThat(AimlApiWebSearchEngine.RUN_ENDPOINT).isEqualTo(URI.create("https://tools.aimlapi.com/v1/tools/run"));
        assertThat(AimlApiWebSearchEngine.isTrustedEndpoint(AimlApiWebSearchEngine.RUN_ENDPOINT)).isTrue();
    }

    @Test
    void create_shouldRefuseToSendTheKeyToAnyOtherHost() {
        for (String uri : List.of(
            "http://tools.aimlapi.com/v1/tools/run",
            "https://tools.aimlapi.com.evil.example/v1/tools/run",
            "https://evil.example/v1/tools/run",
            "https://api.aimlapi.com/v1/tools/run",
            "https://user@tools.aimlapi.com/v1/tools/run",
            "https://tools.aimlapi.com:8443/v1/tools/run"
        )) {
            assertThatThrownBy(() -> AimlApiWebSearchEngine.create(URI.create(uri), "test-aimlapi-key", 3, null, null))
                .as(uri)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tools.aimlapi.com");
        }
    }

    @Test
    void create_shouldRequireApiKeyAndValidMaxResults() {
        assertThatThrownBy(() -> AimlApiWebSearchEngine.create(null, 3, null, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("apiKey");
        assertThatThrownBy(() -> AimlApiWebSearchEngine.create("k", 21, null, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("maxResults");
    }

    @Test
    void search_shouldCallWebSearchToolWithBearerAuthAndMapResults() {
        wireMock.stubFor(
            post(urlPathEqualTo("/v1/tools/run"))
                .willReturn(okJson("""
                    {
                      "id": "run-1",
                      "tool": "web/search",
                      "status": "completed",
                      "is_error": false,
                      "output": {
                        "results": [
                          {"url": "https://kestra.io/", "title": "Kestra", "snippet": "Declarative orchestration"},
                          {"url": "https://kestra.io/docs", "title": "Docs", "snippet": "Kestra documentation"}
                        ]
                      }
                    }
                    """))
        );

        var results = engine(List.of("kestra.io")).search("kestra orchestration");

        assertThat(results.results()).hasSize(2);
        assertThat(results.results().getFirst().url()).isEqualTo(URI.create("https://kestra.io/"));
        assertThat(results.results().getFirst().title()).isEqualTo("Kestra");
        assertThat(results.results().getFirst().snippet()).isEqualTo("Declarative orchestration");

        wireMock.verify(
            postRequestedFor(urlPathEqualTo("/v1/tools/run"))
                .withHeader("Authorization", equalTo("Bearer test-aimlapi-key"))
                .withRequestBody(matchingJsonPath("$.tool", equalTo("web_search")))
                .withRequestBody(matchingJsonPath("$.input.query", equalTo("kestra orchestration")))
                .withRequestBody(matchingJsonPath("$.input.max_results", equalTo("3")))
                .withRequestBody(matchingJsonPath("$.input.include_domains[0]", equalTo("kestra.io")))
        );
    }

    @Test
    void search_shouldUseRequestedMaxResults() {
        wireMock.stubFor(post(urlPathEqualTo("/v1/tools/run")).willReturn(okJson("{\"status\":\"completed\",\"output\":{\"results\":[]}}")));

        engine(null).search(WebSearchRequest.builder().searchTerms("q").maxResults(7).build());

        wireMock.verify(
            postRequestedFor(urlPathEqualTo("/v1/tools/run"))
                .withRequestBody(matchingJsonPath("$.input.max_results", equalTo("7")))
                .withRequestBody(notContaining("include_domains"))
        );
    }

    @Test
    void search_shouldNotFollowRedirectToAnotherHost() {
        foreignHost.stubFor(any(anyUrl()).willReturn(okJson("{\"status\":\"completed\",\"output\":{\"results\":[]}}")));
        wireMock.stubFor(
            post(urlPathEqualTo("/v1/tools/run"))
                .willReturn(
                    aResponse()
                        .withStatus(307)
                        .withHeader("Location", "http://127.0.0.1:" + foreignHost.getPort() + "/v1/tools/run")
                )
        );

        assertThatThrownBy(() -> engine(null).search("kestra"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("redirect");

        assertThat(foreignHost.getAllServeEvents()).isEmpty();
    }

    @Test
    void search_shouldSurfaceApiErrors() {
        wireMock.stubFor(
            post(urlPathEqualTo("/v1/tools/run"))
                .willReturn(
                    aResponse()
                        .withStatus(401)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"message\":\"Invalid API key\"}}")
                )
        );

        assertThatThrownBy(() -> engine(null).search("kestra"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("HTTP 401")
            .hasMessageContaining("Invalid API key")
            .hasMessageNotContaining("test-aimlapi-key");
    }

    @Test
    void search_shouldFailWhenRunIsAnError() {
        wireMock.stubFor(
            post(urlPathEqualTo("/v1/tools/run"))
                .willReturn(okJson("{\"status\":\"failed\",\"is_error\":true,\"error\":{\"message\":\"upstream failed\"}}"))
        );

        assertThatThrownBy(() -> engine(null).search("kestra"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("upstream failed");
    }
}
