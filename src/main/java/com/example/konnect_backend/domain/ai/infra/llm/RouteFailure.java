package com.example.konnect_backend.domain.ai.infra.llm;

import java.util.Locale;
import org.springframework.web.client.RestClientResponseException;

public final class RouteFailure extends RuntimeException {
    private final boolean retryable;
    private final long cooldownSeconds;

    public RouteFailure(String reason, boolean retryable) {
        this(reason, retryable, 0);
    }

    /** 연결 실패(맥이 꺼져 중계에 닿지 않는 경우 등): 잠깐 건너뛰어 요청마다 연결 시간 초과를 기다리지 않는다. */
    public static RouteFailure connection() {
        return new RouteFailure("connection", true, 60);
    }

    private RouteFailure(String reason, boolean retryable, long cooldownSeconds) {
        super(reason);
        this.retryable = retryable;
        this.cooldownSeconds = cooldownSeconds;
    }

    public boolean retryable() {
        return retryable;
    }

    public long cooldownSeconds() {
        return cooldownSeconds;
    }

    public static boolean policy(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.contains("content_policy") || lower.contains("moderation")
            || lower.contains("content_filter") || lower.contains("safety");
    }

    public static RouteFailure http(RestClientResponseException error) {
        int code = error.getStatusCode().value();
        boolean retryable = switch (code) {
            case 401, 402, 403, 404, 408, 429 -> true;
            default -> error.getStatusCode().is5xxServerError();
        };
        long seconds = 0;
        if (code == 401 || code == 402 || code == 403) {
            seconds = 600; // 키가 죽었거나 막힘: 10분 동안 건너뛴다.
        } else if (error.getStatusCode().is5xxServerError()) {
            seconds = 60;
        }
        if (code == 429) {
            String header = error.getResponseHeaders() == null ? null
                : error.getResponseHeaders().getFirst("Retry-After");
            try {
                seconds = Long.parseLong(header);
                if (seconds < 0) seconds = 300;
            } catch (NumberFormatException ignored) {
                seconds = 300;
            }
        }
        return new RouteFailure(Integer.toString(code), retryable && !policy(error.getResponseBodyAsString()), seconds);
    }

    /** 모델이 temperature · max_tokens 를 받지 않는다는 400 인지. */
    public static boolean unsupportedParameter(RestClientResponseException error) {
        if (error.getStatusCode().value() != 400) return false;
        String body = error.getResponseBodyAsString().toLowerCase(Locale.ROOT);
        return body.contains("unsupported") && (body.contains("temperature") || body.contains("max_tokens"));
    }
}
