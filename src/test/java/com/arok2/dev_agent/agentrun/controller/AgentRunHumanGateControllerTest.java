package com.arok2.dev_agent.agentrun.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TASK-026: 사람 차례 API의 상태 코드, 오류 코드, 응답 구조.
 * 컨텍스트를 다른 테스트와 공유하므로 목록 검증은 이 테스트가 만든 runId로 한정한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AgentRunHumanGateControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void needsHuman_200_대기정보_포함() throws Exception {
        String runId = createAgentRun();

        mockMvc.perform(post("/agent-runs/{runId}/needs-human", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(humanBody("INTENT_CHECK", "TASK가 Issue 의도와 맞는지 확인")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runId").value(runId))
                .andExpect(jsonPath("$.status").value("NEEDS_HUMAN"))
                .andExpect(jsonPath("$.humanWait.gate").value("INTENT_CHECK"))
                .andExpect(jsonPath("$.humanWait.reason").value("TASK가 Issue 의도와 맞는지 확인"))
                .andExpect(jsonPath("$.humanWait.pausedStatus").value("PLANNING"))
                .andExpect(jsonPath("$.humanWait.waitingSince").isNotEmpty());
    }

    @Test
    void needsHuman_허용되지_않은_조합은_400_상태전이_오류() throws Exception {
        String runId = createAgentRun();

        mockMvc.perform(post("/agent-runs/{runId}/needs-human", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(humanBody("HIGH_RISK_REVIEW", "리뷰 단계가 아님")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AGENT_RUN_STATUS_TRANSITION"));

        mockMvc.perform(get("/agent-runs/{runId}", runId))
                .andExpect(jsonPath("$.status").value("PLANNING"))
                .andExpect(jsonPath("$.humanWait").doesNotExist());
    }

    @Test
    void needsHuman_gate_누락은_400_입력오류() throws Exception {
        String runId = createAgentRun();

        mockMvc.perform(post("/agent-runs/{runId}/needs-human", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"확인\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AGENT_RUN_REQUEST"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"gate\": \"INTENT_CHECK\"}",
            "{\"gate\": \"INTENT_CHECK\", \"reason\": null}",
            "{\"gate\": \"INTENT_CHECK\", \"reason\": \"\"}",
            "{\"gate\": \"INTENT_CHECK\", \"reason\": \"   \"}"})
    void needsHuman_reason_누락이나_공백은_400_입력오류(String body) throws Exception {
        String runId = createAgentRun();

        mockMvc.perform(post("/agent-runs/{runId}/needs-human", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AGENT_RUN_REQUEST"));

        mockMvc.perform(get("/agent-runs/{runId}", runId))
                .andExpect(jsonPath("$.status").value("PLANNING"));
    }

    @Test
    void needsHuman_없는_run은_404() throws Exception {
        mockMvc.perform(post("/agent-runs/{runId}/needs-human", uniqueRunId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(humanBody("INTENT_CHECK", "확인")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("AGENT_RUN_NOT_FOUND"));
    }

    @Test
    void resume_200_멈췄던_단계로_복귀_후_다음_전이_성공() throws Exception {
        String runId = createAgentRun();
        requestHuman(runId, "INTENT_CHECK");

        mockMvc.perform(post("/agent-runs/{runId}/resume", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PLANNING"))
                .andExpect(jsonPath("$.humanWait").doesNotExist());

        advance(runId, "DESIGNING")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DESIGNING"));
    }

    @Test
    void resume_사람_차례가_아니면_400() throws Exception {
        String runId = createAgentRun();

        mockMvc.perform(post("/agent-runs/{runId}/resume", runId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AGENT_RUN_STATUS_TRANSITION"));
    }

    @Test
    void resume_없는_run은_404() throws Exception {
        mockMvc.perform(post("/agent-runs/{runId}/resume", uniqueRunId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("AGENT_RUN_NOT_FOUND"));
    }

    @Test
    void advance_로_NEEDS_HUMAN_지정이나_대기중_전이는_400() throws Exception {
        String runId = createAgentRun();
        advance(runId, "NEEDS_HUMAN")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AGENT_RUN_STATUS_TRANSITION"));

        requestHuman(runId, "INTENT_CHECK");
        advance(runId, "DESIGNING")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AGENT_RUN_STATUS_TRANSITION"));
    }

    @Test
    void getNeedsHuman_사람_차례인_실행만_오래_기다린_순서() throws Exception {
        String first = createAgentRun();
        String idle = createAgentRun();
        String second = createAgentRun();
        requestHuman(first, "INTENT_CHECK");
        Thread.sleep(5);
        requestHuman(second, "INTENT_CHECK");

        String json = mockMvc.perform(get("/agent-runs/needs-human"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        List<String> ids = new ArrayList<>();
        for (JsonNode run : objectMapper.readTree(json)) {
            assertThat(run.get("status").asText()).isEqualTo("NEEDS_HUMAN");
            assertThat(run.get("humanWait").isObject()).isTrue();
            String id = run.get("runId").asText();
            if (id.equals(first) || id.equals(second) || id.equals(idle)) {
                ids.add(id);
            }
        }
        assertThat(ids).containsExactly(first, second);
    }

    @Test
    void 기존_응답에도_humanWait_필드가_null로_포함() throws Exception {
        String runId = createAgentRun();

        String json = mockMvc.perform(get("/agent-runs/{runId}", runId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode node = objectMapper.readTree(json);
        assertThat(node.has("humanWait")).isTrue();
        assertThat(node.get("humanWait").isNull()).isTrue();
    }

    @Test
    void createAgentRun_예약된_runId는_400() throws Exception {
        mockMvc.perform(post("/agent-runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\": \"needs-human\", \"issueId\": \"ISSUE-1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AGENT_RUN_REQUEST"));
    }

    private String createAgentRun() throws Exception {
        String runId = uniqueRunId();
        mockMvc.perform(post("/agent-runs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\": \"%s\", \"issueId\": \"ISSUE-26\"}".formatted(runId)))
                .andExpect(status().isCreated());
        return runId;
    }

    private void requestHuman(String runId, String gate) throws Exception {
        mockMvc.perform(post("/agent-runs/{runId}/needs-human", runId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(humanBody(gate, "확인")))
                .andExpect(status().isOk());
    }

    private org.springframework.test.web.servlet.ResultActions advance(String runId, String next) throws Exception {
        return mockMvc.perform(post("/agent-runs/{runId}/advance", runId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nextStatus\": \"%s\"}".formatted(next)));
    }

    private String humanBody(String gate, String reason) throws Exception {
        return objectMapper.writeValueAsString(java.util.Map.of("gate", gate, "reason", reason));
    }

    private String uniqueRunId() {
        return "RUN-" + UUID.randomUUID();
    }
}
