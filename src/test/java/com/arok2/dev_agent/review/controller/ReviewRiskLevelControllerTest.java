package com.arok2.dev_agent.review.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TASK-027: POST /reviews 의 riskLevel, riskReasons.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ReviewRiskLevelControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void createReview_위험등급_포함_201과_조회() throws Exception {
        String id = unique();
        mockMvc.perform(post("/reviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reviewId": "REVIEW-%1$s",
                                  "implId": "IMPL-%1$s",
                                  "taskId": "TASK-027",
                                  "status": "APPROVED",
                                  "comments": ["ok"],
                                  "riskLevel": "HIGH",
                                  "riskReasons": ["HIGH: .github/workflows/reviewer.yml (워크플로·실행 스크립트)"]
                                }
                                """.formatted(id)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.riskLevel").value("HIGH"))
                .andExpect(jsonPath("$.riskReasons[0]").value("HIGH: .github/workflows/reviewer.yml (워크플로·실행 스크립트)"));

        mockMvc.perform(get("/reviews/REVIEW-" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riskLevel").value("HIGH"));
        mockMvc.perform(get("/reviews/by-impl/IMPL-" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riskReasons.length()").value(1));
    }

    @Test
    void createReview_등급_없으면_null과_빈_배열() throws Exception {
        String id = unique();
        mockMvc.perform(post("/reviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reviewId": "REVIEW-%1$s", "implId": "IMPL-%1$s", "taskId": "TASK-027",
                                 "status": "REJECTED", "comments": []}
                                """.formatted(id)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.riskLevel").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"riskLevel\":null")))
                .andExpect(jsonPath("$.riskReasons").isArray())
                .andExpect(jsonPath("$.riskReasons.length()").value(0));
    }

    @Test
    void createReview_정의되지_않은_등급은_400_저장안함() throws Exception {
        String id = unique();
        mockMvc.perform(post("/reviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reviewId": "REVIEW-%1$s", "implId": "IMPL-%1$s", "taskId": "TASK-027",
                                 "status": "APPROVED", "comments": [], "riskLevel": "low"}
                                """.formatted(id)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REVIEW_REQUEST"));

        mockMvc.perform(get("/reviews/REVIEW-" + id))
                .andExpect(status().isNotFound());
    }

    @Test
    void createReview_이유에_null_원소가_있으면_400_저장안함() throws Exception {
        String id = unique();
        mockMvc.perform(post("/reviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reviewId": "REVIEW-%1$s", "implId": "IMPL-%1$s", "taskId": "TASK-027",
                                 "status": "APPROVED", "comments": [], "riskLevel": "HIGH", "riskReasons": ["a", null]}
                                """.formatted(id)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REVIEW_REQUEST"));

        mockMvc.perform(get("/reviews/REVIEW-" + id))
                .andExpect(status().isNotFound());
    }

    @Test
    void createReview_입력오류가_중복보다_먼저() throws Exception {
        String id = unique();
        String valid = """
                {"reviewId": "REVIEW-%1$s", "implId": "IMPL-%1$s", "taskId": "TASK-027",
                 "status": "APPROVED", "comments": [], "riskLevel": "LOW"}
                """.formatted(id);
        mockMvc.perform(post("/reviews").contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/reviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(valid.replace("\"LOW\"", "\"BOGUS\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REVIEW_REQUEST"));
    }

    private String unique() {
        return UUID.randomUUID().toString();
    }
}
