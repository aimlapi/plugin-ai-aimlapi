package io.kestra.plugin.ai.agent;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import io.kestra.core.context.TestRunContextFactory;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.plugin.ai.domain.ChatConfiguration;
import io.kestra.plugin.ai.provider.AimlApi;
import io.kestra.plugin.ai.tool.AimlApiWebSearch;

import jakarta.inject.Inject;

import static org.assertj.core.api.Assertions.assertThat;

@KestraTest
class AimlApiAgentIntegrationTest {
    private static final String AIMLAPI_API_KEY = System.getenv("AIMLAPI_API_KEY");

    @Inject
    private TestRunContextFactory runContextFactory;

    @Test
    @EnabledIfEnvironmentVariable(named = "AIMLAPI_API_KEY", matches = ".+")
    void agentWithAimlApiProviderAndWebSearch() throws Exception {
        var runContext = runContextFactory.of(Map.of("apiKey", AIMLAPI_API_KEY));
        var agent = AIAgent.builder()
            .provider(
                AimlApi.builder()
                    .type(AimlApi.class.getName())
                    .apiKey(Property.ofExpression("{{ apiKey }}"))
                    .modelName(Property.ofValue("openai/gpt-4.1-mini"))
                    .build()
            )
            .tools(
                List.of(
                    AimlApiWebSearch.builder()
                        .type(AimlApiWebSearch.class.getName())
                        .apiKey(Property.ofExpression("{{ apiKey }}"))
                        .maxResults(Property.ofValue(2))
                        .build()
                )
            )
            .prompt(Property.ofValue("Use the web search tool once to find the official website of the Kestra orchestration platform, then reply with its URL only."))
            .configuration(ChatConfiguration.builder().temperature(Property.ofValue(0.0)).maxToken(Property.ofValue(200)).build())
            .build();

        var output = agent.run(runContext);

        assertThat(output.getToolExecutions()).extracting("requestName").contains("searchWeb");
        assertThat(output.getTextOutput()).containsIgnoringCase("kestra.io");
    }
}
