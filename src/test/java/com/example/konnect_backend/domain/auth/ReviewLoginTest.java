package com.example.konnect_backend.domain.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:review;MODE=MySQL;NON_KEYWORDS=USER,USAGE,COUNT,DATE",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
        "school.api.key=test", "GOOGLE_CLIENT_ID=test", "GOOGLE_CLIENT_SECRET=test",
        "KAKAO_CLIENT_ID=test", "KAKAO_CLIENT_SECRET=test",
        "review.login.id=test-reviewer", "review.login.password=test-only"
})
@AutoConfigureMockMvc
abstract class ReviewLoginFixture {
    @org.springframework.boot.test.mock.mockito.MockBean
    com.google.firebase.messaging.FirebaseMessaging firebaseMessaging;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Value("${review.login.id}") String id;
    @Value("${review.login.password}") String password;

    ResultActions login(String loginId, String suppliedPassword) throws Exception {
        return mvc.perform(post("/api/auth/review-login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("loginId", loginId, "password", suppliedPassword))));
    }
}

class ReviewLoginTest extends ReviewLoginFixture {
    @Test
    void rejectsIncorrectCredentials() throws Exception {
        login(id, "").andExpect(status().isUnauthorized());
        login("", password).andExpect(status().isUnauthorized());
    }

    private JsonNode member() throws Exception {
        byte[] body = login(id, password).andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isMember").value(true))
                .andExpect(jsonPath("$.result.role").value("USER"))
                .andExpect(jsonPath("$.result.serviceRefreshToken").isNotEmpty())
                .andReturn().getResponse().getContentAsByteArray();
        return mapper.readTree(body).required("result");
    }

    @Test
    void issuesUsableTokenForSameMember() throws Exception {
        JsonNode result = member();
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + result.required("serviceAccessToken").asText()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.name").value("Reviewer"));
        assertThat(member().required("userId")).isEqualTo(result.required("userId"));
    }

    @Test
    void createsNewMemberAfterWithdrawal() throws Exception {
        JsonNode before = member();
        mvc.perform(delete("/api/users/me").header("Authorization", "Bearer " + before.required("serviceAccessToken").asText()))
                .andExpect(status().isOk());
        assertThat(member().required("userId")).isNotEqualTo(before.required("userId"));
    }
}

@TestPropertySource(properties = "review.login.password=")
class DisabledReviewLoginTest extends ReviewLoginFixture {
    @Test
    void hidesEndpointWhenPasswordIsMissing() throws Exception {
        login(id, "unused").andExpect(status().isNotFound());
    }
}
