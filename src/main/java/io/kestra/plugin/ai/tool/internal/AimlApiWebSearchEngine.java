package io.kestra.plugin.ai.tool.internal;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.langchain4j.web.search.WebSearchEngine;
import dev.langchain4j.web.search.WebSearchInformationResult;
import dev.langchain4j.web.search.WebSearchOrganicResult;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchResults;

/**
 * {@link WebSearchEngine} backed by the {@code web_search} tool of the AI/ML API Toolbox
 * ({@code POST https://tools.aimlapi.com/v1/tools/run}).
 * <p>
 * The API key is only ever sent to {@code https://tools.aimlapi.com}: the endpoint is fixed and redirects are not followed.
 */
public final class AimlApiWebSearchEngine implements WebSearchEngine {
    public static final String TRUSTED_HOST = "tools.aimlapi.com";
    static final URI RUN_ENDPOINT = URI.create("https://" + TRUSTED_HOST + "/v1/tools/run");
    static final String TOOL_NAME = "web_search";
    public static final int MAX_RESULTS_LIMIT = 20;
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final URI endpoint;
    private final String apiKey;
    private final int defaultMaxResults;
    private final List<String> includeDomains;
    private final Duration timeout;
    private final HttpClient httpClient;

    AimlApiWebSearchEngine(URI endpoint, String apiKey, int defaultMaxResults, List<String> includeDomains, Duration timeout) {
        this.endpoint = endpoint;
        this.apiKey = apiKey;
        this.defaultMaxResults = defaultMaxResults;
        this.includeDomains = includeDomains == null || includeDomains.isEmpty() ? null : List.copyOf(includeDomains);
        this.timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
        // never follow redirects: the Authorization header must not reach another host
        this.httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(this.timeout)
            .build();
    }

    public static AimlApiWebSearchEngine create(String rApiKey, Integer rMaxResults, List<String> rIncludeDomains, Duration rTimeout) {
        if (rApiKey == null || rApiKey.isBlank()) {
            throw new IllegalArgumentException("`apiKey` is required: set it to your AI/ML API key, stored as a Kestra secret");
        }
        return create(RUN_ENDPOINT, rApiKey, rMaxResults, rIncludeDomains, rTimeout);
    }

    static AimlApiWebSearchEngine create(URI endpoint, String rApiKey, Integer rMaxResults, List<String> rIncludeDomains, Duration rTimeout) {
        if (!isTrustedEndpoint(endpoint)) {
            throw new IllegalArgumentException("The AI/ML API key can only be sent to https://" + TRUSTED_HOST + ", got " + endpoint);
        }
        return new AimlApiWebSearchEngine(endpoint, rApiKey, checkMaxResults(rMaxResults), rIncludeDomains, rTimeout);
    }

    public static int checkMaxResults(Integer rMaxResults) {
        if (rMaxResults == null || rMaxResults < 1 || rMaxResults > MAX_RESULTS_LIMIT) {
            throw new IllegalArgumentException("`maxResults` must be between 1 and " + MAX_RESULTS_LIMIT + ", got " + rMaxResults);
        }
        return rMaxResults;
    }

    static boolean isTrustedEndpoint(URI uri) {
        return uri != null
            && "https".equalsIgnoreCase(uri.getScheme())
            && TRUSTED_HOST.equalsIgnoreCase(uri.getHost())
            && (uri.getPort() == -1 || uri.getPort() == 443)
            && uri.getUserInfo() == null;
    }

    @Override
    public WebSearchResults search(WebSearchRequest webSearchRequest) {
        int maxResults = webSearchRequest.maxResults() != null
            ? Math.min(Math.max(webSearchRequest.maxResults(), 1), MAX_RESULTS_LIMIT)
            : defaultMaxResults;

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("query", webSearchRequest.searchTerms());
        input.put("max_results", maxResults);
        if (includeDomains != null) {
            input.put("include_domains", includeDomains);
        }

        JsonNode body = post(Map.of("tool", TOOL_NAME, "input", input));
        if (body.path("is_error").asBoolean(false) || !"completed".equals(body.path("status").asText("completed"))) {
            throw new IllegalStateException(
                "AI/ML API web search did not complete: status=" + body.path("status").asText()
                    + errorMessage(body).map(m -> ", " + m).orElse("")
            );
        }

        List<WebSearchOrganicResult> results = new ArrayList<>();
        for (JsonNode result : body.path("output").path("results")) {
            String url = result.path("url").asText(null);
            if (url == null || url.isBlank()) {
                continue;
            }
            String snippet = result.path("snippet").asText(null);
            results.add(WebSearchOrganicResult.from(result.path("title").asText(url), URI.create(url), snippet, null));
        }
        return WebSearchResults.from(WebSearchInformationResult.from((long) results.size()), results);
    }

    private JsonNode post(Object payload) {
        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(payload)))
                .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                throw new IllegalStateException("AI/ML API web search returned an unexpected redirect (HTTP " + status + "); redirects are not followed");
            }
            JsonNode body = response.body() == null || response.body().isBlank() ? MAPPER.createObjectNode() : MAPPER.readTree(response.body());
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("AI/ML API web search failed with HTTP " + status + errorMessage(body).map(m -> ": " + m).orElse(""));
            }
            return body;
        } catch (IOException e) {
            throw new IllegalStateException("AI/ML API web search request failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("AI/ML API web search request was interrupted", e);
        }
    }

    private static java.util.Optional<String> errorMessage(JsonNode body) {
        JsonNode error = body.path("error");
        if (error.isObject() && error.hasNonNull("message")) {
            return Optional.of(error.get("message").asText());
        }
        if (body.hasNonNull("message")) {
            return Optional.of(body.get("message").asText());
        }
        return Optional.empty();
    }
}
