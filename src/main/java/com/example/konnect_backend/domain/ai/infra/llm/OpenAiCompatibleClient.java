package com.example.konnect_backend.domain.ai.infra.llm;

import com.example.konnect_backend.domain.ai.domain.vo.TokenUsage;
import com.example.konnect_backend.domain.ai.dto.internal.GeminiCallResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class OpenAiCompatibleClient {
    private final RestTemplate compatibleRestTemplate;
    private final ObjectMapper mapper;

    public GeminiCallResult call(LlmRouteProperties.Route route, String model, String prompt,
                                 String imageUrl, double temperature, int maxTokens) {
        Object content = imageUrl == null ? prompt : List.of(Map.of("type", "text", "text", prompt),
            Map.of("type", "image_url", "image_url", Map.of("url", imageUrl)));
        Map<String, Object> body = Map.of("model", model, "messages", List.of(Map.of("role", "user", "content", content)),
            "temperature", temperature, "max_tokens", maxTokens);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(route.getApiKey());
        headers.setContentType(MediaType.APPLICATION_JSON);
        String raw = "";
        try {
            String url = route.getBaseUrl().replaceFirst("/+$", "") + "/chat/completions";
            try {
                raw = compatibleRestTemplate.postForObject(url, new HttpEntity<>(body, headers), String.class);
            } catch (RestClientResponseException e) {
                if (!RouteFailure.unsupportedParameter(e)) throw e;
                // 추론 모델은 temperature · max_tokens 를 거절한다: 그 값만 바꿔 같은 경로로 한 번 더.
                Map<String, Object> plain = Map.of("model", model, "messages", body.get("messages"),
                    "max_completion_tokens", maxTokens);
                raw = compatibleRestTemplate.postForObject(url, new HttpEntity<>(plain, headers), String.class);
            }
            JsonNode root = raw == null ? null : mapper.readTree(raw);
            if (root == null) throw new RouteFailure("empty", true);
            JsonNode choice = root.path("choices").path(0);
            String finish = choice.path("finish_reason").asText("");
            JsonNode message = choice.path("message");
            if (RouteFailure.policy(finish) || RouteFailure.policy(root.path("error").toString())
                || message.path("refusal").isTextual()) {
                throw new RouteFailure("policy", false);
            }
            JsonNode output = message.path("content");
            if (!output.isTextual() || output.textValue().isBlank()) {
                throw new RouteFailure("empty", !RouteFailure.policy(raw));
            }
            JsonNode usage = root.path("usage");
            return new GeminiCallResult(output.textValue(), new TokenUsage(usage.path("prompt_tokens").asInt(),
                usage.path("completion_tokens").asInt()), maxTokens, root.path("model").asText(model), finish);
        } catch (RestClientResponseException e) {
            throw RouteFailure.http(e);
        } catch (JsonProcessingException e) {
            throw new RouteFailure("parse", !RouteFailure.policy(raw));
        } catch (RestClientException | IllegalArgumentException e) {
            throw RouteFailure.connection();
        }
    }
}
