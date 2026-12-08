package com.example.konnect_backend.domain.ai.infra.llm;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.List;

@Configuration
@ConfigurationProperties(prefix = "llm")
@Getter
@Setter
public class LlmRouteProperties {
    private final Route codex = new Route("codex");
    private final Route openai = new Route("openai");
    private final Route openaiPaid = new Route("openai_paid");
    private final Route openrouter = new Route("openrouter");
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration readTimeout = Duration.ofSeconds(60);

    public List<Route> ordered() {
        return List.of(codex, openai, openaiPaid, openrouter);
    }

    @Bean
    public RestTemplate compatibleRestTemplate(RestTemplateBuilder builder) {
        return builder.requestFactory(SimpleClientHttpRequestFactory.class)
            .setConnectTimeout(connectTimeout).setReadTimeout(readTimeout).build();
    }

    @Getter
    @Setter
    public static class Route {
        private final String name;
        private String baseUrl;
        private String apiKey;
        private String model;

        Route(String name) {
            this.name = name;
        }

        public boolean configured() {
            return org.springframework.util.StringUtils.hasText(baseUrl)
                && org.springframework.util.StringUtils.hasText(apiKey)
                && org.springframework.util.StringUtils.hasText(model);
        }
    }
}
