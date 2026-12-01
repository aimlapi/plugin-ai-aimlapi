package io.kestra.plugin.ai.tool;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import io.kestra.core.exceptions.IllegalVariableEvaluationException;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.ai.domain.ToolProvider;
import io.kestra.plugin.ai.tool.internal.AimlApiWebSearchEngine;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.web.search.WebSearchEngine;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchTool;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

@Getter
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@Plugin(
    examples = {
        @Example(
            title = "Agent searching the web using the AI/ML API Toolbox",
            full = true,
            code = {
                """
                    id: research_agent
                    namespace: company.ai

                    inputs:
                      - id: prompt
                        type: STRING
                        defaults: What is the latest Kestra release and what new features does it include? (name 10 new features)

                    tasks:
                      - id: agent
                        type: io.kestra.plugin.ai.agent.AIAgent
                        prompt: "{{ inputs.prompt }}"
                        provider:
                          type: io.kestra.plugin.ai.provider.AimlApi
                          modelName: openai/gpt-4.1-mini
                          apiKey: "{{ secret('AIMLAPI_API_KEY') }}"
                        tools:
                          - type: io.kestra.plugin.ai.tool.AimlApiWebSearch
                            apiKey: "{{ secret('AIMLAPI_API_KEY') }}"
                            maxResults: 5
                    """
            }
        )
    }
)
@JsonDeserialize
@Schema(
    title = "Search the web with the AI/ML API Toolbox",
    description = """
        Uses the `web_search` tool of the [AI/ML API Toolbox](https://docs.aimlapi.com) to fetch live web results (URL, title and snippet) for the agent. Requires an AI/ML API key, the same key used by the `AimlApi` provider; each search is billed per result to the AI/ML API account. Requests only go to `https://tools.aimlapi.com`."""
)
public class AimlApiWebSearch extends ToolProvider {
    @Schema(
        title = "AI/ML API Key",
        description = "AI/ML API key authorizing web-search calls, obtainable from [the AI/ML API dashboard](https://aimlapi.com/app/keys). Store it as a Kestra secret rather than inline. No default: this property is required.",
        example = "{{ secret('AIMLAPI_API_KEY') }}"
    )
    @NotNull
    @PluginProperty(secret = true, group = "main")
    private Property<String> apiKey;

    @Schema(
        title = "Maximum results",
        description = "Number of results returned for each search the agent runs, between 1 and 20. Defaults to `5`.",
        example = "3"
    )
    @NotNull
    @Builder.Default
    @PluginProperty(group = "main")
    private Property<@Min(1) @Max(20) Integer> maxResults = Property.ofValue(5);

    @Schema(
        title = "Included domains",
        description = "Only return pages from these domains, for example `kestra.io`. No default: results are not restricted by domain.",
        example = "[\"kestra.io\"]"
    )
    @PluginProperty(group = "processing")
    private Property<List<String>> includeDomains;

    @Schema(
        title = "Request timeout",
        description = "Maximum time to wait for each search request. Defaults to 30 seconds.",
        example = "PT30S"
    )
    @PluginProperty(group = "execution")
    private Property<Duration> timeout;

    @Override
    public Map<ToolSpecification, ToolExecutor> tool(RunContext runContext, Map<String, Object> additionalVariables) throws IllegalVariableEvaluationException {
        var rMaxResults = AimlApiWebSearchEngine.checkMaxResults(runContext.render(this.maxResults).as(Integer.class, additionalVariables).orElse(5));
        var searchEngine = AimlApiWebSearchEngine.create(
            runContext.render(this.apiKey).as(String.class, additionalVariables).orElse(null),
            rMaxResults,
            runContext.render(this.includeDomains).asList(String.class, additionalVariables),
            runContext.render(this.timeout).as(Duration.class, additionalVariables).orElse(null)
        );

        // WebSearchTool sends no result count, so always apply the configured maxResults
        WebSearchEngine cappedSearchEngine = request -> searchEngine.search(
            WebSearchRequest.builder().searchTerms(request.searchTerms()).maxResults(rMaxResults).build()
        );

        return extract(new WebSearchTool(cappedSearchEngine));
    }
}
