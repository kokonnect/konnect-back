package com.example.konnect_backend.domain.ai.infra;

import com.example.konnect_backend.domain.ai.config.GeminiConfig;
import com.example.konnect_backend.domain.ai.exception.DocumentAnalysisException;
import com.example.konnect_backend.domain.ai.infra.llm.*;
import com.example.konnect_backend.global.code.status.ErrorStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class LlmRouteTest {
    private final RestTemplate http = new RestTemplate();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(http).build();
    private final LlmRouteProperties routes = new LlmRouteProperties();
    private final GeminiRateLimitService quota = mock(GeminiRateLimitService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final GeminiService service = new GeminiService(new GeminiConfig(), quota, mock(RestTemplate.class),
        mapper, mock(DiscordWebhookService.class), mock(LlmHealthTracker.class), routes,
        new OpenAiCompatibleClient(http, mapper));
    private static final String RESPONSE = """
        {"model":"actual","choices":[{"message":{"content":"ok"},"finish_reason":"stop"}],
        "usage":{"prompt_tokens":3,"completion_tokens":2}}
        """;

    LlmRouteTest() {
        for (var route : routes.ordered()) {
            route.setBaseUrl("https://mock.test/" + route.getName());
            route.setApiKey("mock");
            route.setModel("default");
        }
    }

    private ResponseActions expect(String route) {
        return server.expect(requestTo("https://mock.test/" + route + "/chat/completions"))
            .andExpect(method(HttpMethod.POST)).andExpect(header("Authorization", "Bearer mock"));
    }

    private void success(String route) {
        expect(route).andRespond(withSuccess(RESPONSE, MediaType.APPLICATION_JSON));
    }

    private void generate() {
        service.generateSimpleContent("test", 0.5, 20);
    }

    @AfterEach
    void verifyRoutes() {
        server.verify();
        verifyNoInteractions(quota);
    }

    @Test
    void firstSuccessStopsChain() {
        expect("codex").andExpect(jsonPath("$.messages[0].content").value("test"))
            .andExpect(jsonPath("$.temperature").value(0.5)).andExpect(jsonPath("$.max_tokens").value(20))
            .andRespond(withSuccess(RESPONSE, MediaType.APPLICATION_JSON));
        var result = service.generateContent("test", 0.5, 20, true);
        assertThat(result.model()).isEqualTo("actual");
        assertThat(result.tokenUsage().inputTokens()).isEqualTo(3);
        assertThat(result.tokenUsage().outputTokens()).isEqualTo(2);
        assertThat(result.finishReason()).isEqualTo("stop");
    }

    @Test
    void limitedRouteSkippedOnNextRequest() {
        expect("codex").andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "60"));
        success("openai");
        success("openai");
        generate();
        generate();
    }

    @Test
    void disabledProxySkipped() {
        routes.getCodex().setBaseUrl("");
        success("openai");
        generate();
    }

    @Test
    void badRequestStopsChain() {
        expect("codex").andRespond(withBadRequest());
        assertUnavailable();
    }

    @Test
    void policyStopsChainEvenForRetryableStatus() {
        expect("codex").andRespond(withStatus(HttpStatus.FORBIDDEN).body("content_policy"));
        assertUnavailable();
    }

    @Test
    void imageUsesDataUrl() {
        expect("codex").andExpect(jsonPath("$.messages[0].content[0].text").value("read"))
            .andExpect(jsonPath("$.messages[0].content[1].type").value("image_url"))
            .andExpect(jsonPath("$.messages[0].content[1].image_url.url").value("data:image/png;base64,YQ=="))
            .andRespond(withSuccess(RESPONSE, MediaType.APPLICATION_JSON));
        service.generateContentWithImage("read", "YQ==", "image/png", 0, 100);
    }

    @Test
    void exhaustedRoutesReportUnavailable() {
        for (var route : routes.ordered()) {
            expect(route.getName()).andRespond(withServerError());
        }
        assertUnavailable();
    }

    private void assertUnavailable() {
        assertThatExceptionOfType(DocumentAnalysisException.class).isThrownBy(this::generate)
            .satisfies(e -> assertThat(e.getCode()).isEqualTo(ErrorStatus.AI_SERVICE_UNAVAILABLE));
    }
}
