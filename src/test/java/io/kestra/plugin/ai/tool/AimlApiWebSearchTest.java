package io.kestra.plugin.ai.tool;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.kestra.core.context.TestRunContextFactory;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;

import jakarta.inject.Inject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@KestraTest
class AimlApiWebSearchTest {

    @Inject
    private TestRunContextFactory runContextFactory;

    @Test
    void tool_shouldExposeWebSearchTool() throws Exception {
        var tool = AimlApiWebSearch.builder()
            .type(AimlApiWebSearch.class.getName())
            .apiKey(Property.ofValue("test-aimlapi-key"))
            .build();

        var tools = tool.tool(runContextFactory.of(Map.of()), Map.of());

        assertThat(tools).hasSize(1);
        assertThat(tools.keySet().iterator().next().name()).isEqualTo("searchWeb");
    }

    @Test
    void tool_shouldRejectMaxResultsAboveToolboxLimit() {
        var tool = AimlApiWebSearch.builder()
            .type(AimlApiWebSearch.class.getName())
            .apiKey(Property.ofValue("test-aimlapi-key"))
            .maxResults(Property.ofValue(21))
            .build();

        assertThatThrownBy(() -> tool.tool(runContextFactory.of(Map.of()), Map.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("maxResults");
    }
}
