package io.kestra.plugin.ai.retriever;

import java.time.Duration;
import java.util.List;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import io.kestra.core.exceptions.IllegalVariableEvaluationException;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.ai.domain.ContentRetrieverProvider;
import io.kestra.plugin.ai.tool.internal.AimlApiWebSearchEngine;

import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.content.retriever.WebSearchContentRetriever;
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
@JsonDeserialize
@Schema(
    title = "Retrieve web results with the AI/ML API Toolbox",
    description = """
        Uses the `web_search` tool of the [AI/ML API Toolbox](https://docs.aimlapi.com) to fetch live web context (URL, title and snippet) for RAG. Requires an AI/ML API key, the same key used by the `AimlApi` provider; `maxResults` caps returned results and defaults to 3. Each search is billed per result to the AI/ML API account. Requests only go to `https://tools.aimlapi.com`."""
)
@Plugin(
    examples = {
        @Example(
            full = true,
            title = "RAG chat with an AI/ML API web search content retriever (answers grounded in live search results)",
            code = """
                id: rag
                namespace: company.ai

                tasks:
                  - id: chat_with_rag_and_websearch_content_retriever
                    type: io.kestra.plugin.ai.rag.ChatCompletion
                    chatProvider:
                      type: io.kestra.plugin.ai.provider.AimlApi
                      modelName: openai/gpt-4.1-mini
                      apiKey: "{{ secret('AIMLAPI_API_KEY') }}"
                    contentRetrievers:
                      - type: io.kestra.plugin.ai.retriever.AimlApiWebSearch
                        apiKey: "{{ secret('AIMLAPI_API_KEY') }}"
                    prompt: What is the latest release of Kestra?
                """
        )
    }
)
public class AimlApiWebSearch extends ContentRetrieverProvider {
    @Schema(
        title = "API Key",
        description = "AI/ML API key used to authenticate search requests, obtainable from [the AI/ML API dashboard](https://aimlapi.com/app/keys). Store it as a Kestra secret rather than inline. No default: this property is required.",
        example = "{{ secret('AIMLAPI_API_KEY') }}"
    )
    @NotNull
    @PluginProperty(secret = true, group = "main")
    private Property<String> apiKey;

    @Schema(
        title = "Maximum results",
        description = "Number of search results retrieved for each query, between 1 and 20. Defaults to `3`.",
        example = "5"
    )
    @NotNull
    @Builder.Default
    @PluginProperty(group = "main")
    private Property<@Min(1) @Max(20) Integer> maxResults = Property.ofValue(3);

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
    public ContentRetriever contentRetriever(RunContext runContext) throws IllegalVariableEvaluationException {
        var rMaxResults = AimlApiWebSearchEngine.checkMaxResults(runContext.render(this.maxResults).as(Integer.class).orElse(3));
        var searchEngine = AimlApiWebSearchEngine.create(
            runContext.render(this.apiKey).as(String.class).orElse(null),
            rMaxResults,
            runContext.render(this.includeDomains).asList(String.class),
            runContext.render(this.timeout).as(Duration.class).orElse(null)
        );
        return WebSearchContentRetriever.builder()
            .webSearchEngine(searchEngine)
            .maxResults(rMaxResults)
            .build();
    }
}
