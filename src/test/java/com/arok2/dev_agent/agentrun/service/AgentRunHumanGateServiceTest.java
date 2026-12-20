package com.arok2.dev_agent.agentrun.service;

import com.arok2.dev_agent.agentrun.domain.AgentRunStatus;
import com.arok2.dev_agent.agentrun.domain.AgentStepStatus;
import com.arok2.dev_agent.agentrun.domain.HumanGate;
import com.arok2.dev_agent.agentrun.dto.AgentRunCreateRequest;
import com.arok2.dev_agent.agentrun.dto.AgentRunHumanRequest;
import com.arok2.dev_agent.agentrun.dto.AgentRunResponse;
import com.arok2.dev_agent.agentrun.dto.AgentStepLogCreateRequest;
import com.arok2.dev_agent.common.exception.AgentRunNotFoundException;
import com.arok2.dev_agent.common.exception.InvalidAgentRunRequestException;
import com.arok2.dev_agent.common.exception.InvalidAgentRunStatusTransitionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * TASK-026: 사람이 멈추는 지점(HumanGate)과 NEEDS_HUMAN 상태.
 */
class AgentRunHumanGateServiceTest {

    private static final List<AgentRunStatus> PIPELINE = List.of(
            AgentRunStatus.PLANNING, AgentRunStatus.DESIGNING, AgentRunStatus.IMPLEMENTING,
            AgentRunStatus.TESTING, AgentRunStatus.REVIEWING, AgentRunStatus.PR_READY);

    private AgentRunService agentRunService;

    @BeforeEach
    void setUp() {
        agentRunService = new AgentRunService(new ToolRegistryService());
    }

    static Stream<Arguments> allowedCombinations() {
        return Stream.of(
                Arguments.of(HumanGate.INTENT_CHECK, AgentRunStatus.PLANNING),
                Arguments.of(HumanGate.SPEC_REVIEW, AgentRunStatus.DESIGNING),
                Arguments.of(HumanGate.HIGH_RISK_REVIEW, AgentRunStatus.REVIEWING),
                Arguments.of(HumanGate.FIX_FAILED, AgentRunStatus.TESTING),
                Arguments.of(HumanGate.FIX_FAILED, AgentRunStatus.REVIEWING)
        );
    }

    /** 허용 조합을 뺀 모든 (gate, 직선 전이 상태) 조합. PR_READY 포함. */
    static Stream<Arguments> disallowedCombinations() {
        Set<String> allowed = Set.of("INTENT_CHECK/PLANNING", "SPEC_REVIEW/DESIGNING",
                "HIGH_RISK_REVIEW/REVIEWING", "FIX_FAILED/TESTING", "FIX_FAILED/REVIEWING");
        List<Arguments> result = new ArrayList<>();
        for (HumanGate gate : HumanGate.values()) {
            for (AgentRunStatus status : PIPELINE) {
                if (!allowed.contains(gate + "/" + status)) {
                    result.add(Arguments.of(gate, status));
                }
            }
        }
        return result.stream();
    }

    @ParameterizedTest
    @MethodSource("allowedCombinations")
    void requestHuman_허용된_지점에서_사람_차례로_멈춤(HumanGate gate, AgentRunStatus at) {
        createRunAt("RUN-001", at);

        AgentRunResponse response = agentRunService.requestHuman("RUN-001", humanRequest(gate, "확인할 내용"));

        assertThat(response.status()).isEqualTo(AgentRunStatus.NEEDS_HUMAN);
        assertThat(response.humanWait()).isNotNull();
        assertThat(response.humanWait().gate()).isEqualTo(gate);
        assertThat(response.humanWait().reason()).isEqualTo("확인할 내용");
        assertThat(response.humanWait().pausedStatus()).isEqualTo(at);
        assertThat(response.humanWait().waitingSince()).isNotNull();
    }

    @ParameterizedTest
    @MethodSource("disallowedCombinations")
    void requestHuman_허용되지_않은_조합은_상태전이_오류_값_불변(HumanGate gate, AgentRunStatus at) {
        createRunAt("RUN-001", at);
        AgentRunResponse before = agentRunService.getAgentRun("RUN-001");

        assertThatThrownBy(() -> agentRunService.requestHuman("RUN-001", humanRequest(gate, "확인")))
                .isInstanceOf(InvalidAgentRunStatusTransitionException.class);

        assertThat(agentRunService.getAgentRun("RUN-001")).isEqualTo(before);
    }

    @Test
    void requestHuman_이미_사람_차례면_상태전이_오류_기존_대기정보_유지() {
        createRunAt("RUN-001", AgentRunStatus.REVIEWING);
        AgentRunResponse waiting = agentRunService.requestHuman("RUN-001",
                humanRequest(HumanGate.HIGH_RISK_REVIEW, "처음 사유"));

        assertThatThrownBy(() -> agentRunService.requestHuman("RUN-001",
                humanRequest(HumanGate.FIX_FAILED, "두 번째 사유")))
                .isInstanceOf(InvalidAgentRunStatusTransitionException.class);

        assertThat(agentRunService.getAgentRun("RUN-001")).isEqualTo(waiting);
    }

    @Test
    void requestHuman_gate가_null이면_입력오류_저장안함() {
        createRunAt("RUN-001", AgentRunStatus.PLANNING);

        assertThatThrownBy(() -> agentRunService.requestHuman("RUN-001", humanRequest(null, "확인")))
                .isInstanceOf(InvalidAgentRunRequestException.class);

        assertThat(agentRunService.getAgentRun("RUN-001").status()).isEqualTo(AgentRunStatus.PLANNING);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void requestHuman_reason이_비어있으면_입력오류_저장안함(String reason) {
        createRunAt("RUN-001", AgentRunStatus.PLANNING);

        assertThatThrownBy(() -> agentRunService.requestHuman("RUN-001",
                humanRequest(HumanGate.INTENT_CHECK, reason)))
                .isInstanceOf(InvalidAgentRunRequestException.class);

        AgentRunResponse stored = agentRunService.getAgentRun("RUN-001");
        assertThat(stored.status()).isEqualTo(AgentRunStatus.PLANNING);
        assertThat(stored.humanWait()).isNull();
    }

    @Test
    void requestHuman_없는_run은_run없음() {
        assertThatThrownBy(() -> agentRunService.requestHuman("RUN-404",
                humanRequest(HumanGate.INTENT_CHECK, "확인")))
                .isInstanceOf(AgentRunNotFoundException.class);
    }

    @Test
    void requestHuman_없는_run이라도_입력오류가_우선() {
        assertThatThrownBy(() -> agentRunService.requestHuman("RUN-404", humanRequest(null, "확인")))
                .isInstanceOf(InvalidAgentRunRequestException.class);
    }

    @ParameterizedTest
    @MethodSource("allowedCombinations")
    void resume_멈췄던_단계로_돌아가고_다음_전이가_성공(HumanGate gate, AgentRunStatus at) {
        createRunAt("RUN-001", at);
        agentRunService.requestHuman("RUN-001", humanRequest(gate, "확인"));

        AgentRunResponse resumed = agentRunService.resume("RUN-001");

        assertThat(resumed.status()).isEqualTo(at);
        assertThat(resumed.humanWait()).isNull();
        AgentRunStatus next = at.next().orElseThrow();
        assertThat(agentRunService.advanceStatus("RUN-001", next).status()).isEqualTo(next);
    }

    @ParameterizedTest
    @EnumSource(value = AgentRunStatus.class, names = "NEEDS_HUMAN", mode = EnumSource.Mode.EXCLUDE)
    void resume_사람_차례가_아니면_상태전이_오류(AgentRunStatus at) {
        createRunAt("RUN-001", at);

        assertThatThrownBy(() -> agentRunService.resume("RUN-001"))
                .isInstanceOf(InvalidAgentRunStatusTransitionException.class)
                .hasMessageContaining("RESUME");

        assertThat(agentRunService.getAgentRun("RUN-001").status()).isEqualTo(at);
    }

    @Test
    void resume_없는_run은_run없음() {
        assertThatThrownBy(() -> agentRunService.resume("RUN-404"))
                .isInstanceOf(AgentRunNotFoundException.class);
    }

    @ParameterizedTest
    @EnumSource(value = AgentRunStatus.class, names = "NEEDS_HUMAN", mode = EnumSource.Mode.EXCLUDE)
    void advanceStatus_로는_NEEDS_HUMAN을_지정할_수_없음(AgentRunStatus at) {
        createRunAt("RUN-001", at);

        assertThatThrownBy(() -> agentRunService.advanceStatus("RUN-001", AgentRunStatus.NEEDS_HUMAN))
                .isInstanceOf(InvalidAgentRunStatusTransitionException.class);

        assertThat(agentRunService.getAgentRun("RUN-001").status()).isEqualTo(at);
    }

    @ParameterizedTest
    @EnumSource(AgentRunStatus.class)
    void advanceStatus_사람_차례인_실행은_어떤_상태로도_전이할_수_없음(AgentRunStatus target) {
        createRunAt("RUN-001", AgentRunStatus.REVIEWING);
        AgentRunResponse waiting = agentRunService.requestHuman("RUN-001",
                humanRequest(HumanGate.HIGH_RISK_REVIEW, "확인"));

        assertThatThrownBy(() -> agentRunService.advanceStatus("RUN-001", target))
                .isInstanceOf(InvalidAgentRunStatusTransitionException.class);

        assertThat(agentRunService.getAgentRun("RUN-001")).isEqualTo(waiting);
    }

    @Test
    void 직선_전이의_다음_상태는_NEEDS_HUMAN이_아님() {
        for (AgentRunStatus status : AgentRunStatus.values()) {
            assertThat(status.next().filter(next -> next == AgentRunStatus.NEEDS_HUMAN)).isEmpty();
        }
        assertThat(AgentRunStatus.PR_READY.next()).isEmpty();
        assertThat(AgentRunStatus.NEEDS_HUMAN.next()).isEmpty();
    }

    @Test
    void addStepLog_사람_차례인_실행에도_추가되고_대기정보_유지() {
        createRunAt("RUN-001", AgentRunStatus.TESTING);
        AgentRunResponse waiting = agentRunService.requestHuman("RUN-001",
                humanRequest(HumanGate.FIX_FAILED, "3회 실패"));

        AgentRunResponse response = agentRunService.addStepLog("RUN-001",
                new AgentStepLogCreateRequest("note", "in", "out", "TaskDocumentTool", AgentStepStatus.SUCCESS, false));

        assertThat(response.status()).isEqualTo(AgentRunStatus.NEEDS_HUMAN);
        assertThat(response.humanWait()).isEqualTo(waiting.humanWait());
        assertThat(response.stepLogs()).hasSize(1);
    }

    @Test
    void getRunsWaitingForHuman_사람_차례인_실행만_오래_기다린_순서() throws InterruptedException {
        createRunAt("RUN-C", AgentRunStatus.REVIEWING);
        createRunAt("RUN-A", AgentRunStatus.PLANNING);
        createRunAt("RUN-B", AgentRunStatus.DESIGNING);
        createRunAt("RUN-IDLE", AgentRunStatus.TESTING);

        agentRunService.requestHuman("RUN-C", humanRequest(HumanGate.HIGH_RISK_REVIEW, "c"));
        Thread.sleep(5);
        agentRunService.requestHuman("RUN-A", humanRequest(HumanGate.INTENT_CHECK, "a"));
        Thread.sleep(5);
        agentRunService.requestHuman("RUN-B", humanRequest(HumanGate.SPEC_REVIEW, "b"));

        List<AgentRunResponse> waiting = agentRunService.getRunsWaitingForHuman();

        assertThat(waiting).extracting(AgentRunResponse::runId).containsExactly("RUN-C", "RUN-A", "RUN-B");
        assertThat(waiting).allMatch(run -> run.status() == AgentRunStatus.NEEDS_HUMAN);
    }

    @Test
    void getRunsWaitingForHuman_처리된_실행은_빠짐() {
        createRunAt("RUN-001", AgentRunStatus.PLANNING);
        agentRunService.requestHuman("RUN-001", humanRequest(HumanGate.INTENT_CHECK, "확인"));
        agentRunService.resume("RUN-001");

        assertThat(agentRunService.getRunsWaitingForHuman()).isEmpty();
    }

    @Test
    void createAgentRun_조회경로와_같은_runId는_입력오류() {
        assertThatThrownBy(() -> agentRunService.createAgentRun(
                new AgentRunCreateRequest("needs-human", "ISSUE-1", "예약")))
                .isInstanceOf(InvalidAgentRunRequestException.class);

        assertThat(agentRunService.getAllAgentRuns()).isEmpty();
    }

    @Test
    void createAgentRun_새_실행은_대기정보가_없음() {
        AgentRunResponse created = agentRunService.createAgentRun(
                new AgentRunCreateRequest("RUN-001", "ISSUE-1", "생성"));

        assertThat(created.humanWait()).isNull();
    }

    @Test
    void HumanGate_허용_상태표() {
        assertThat(pausable(HumanGate.INTENT_CHECK)).containsExactly(AgentRunStatus.PLANNING);
        assertThat(pausable(HumanGate.SPEC_REVIEW)).containsExactly(AgentRunStatus.DESIGNING);
        assertThat(pausable(HumanGate.HIGH_RISK_REVIEW)).containsExactly(AgentRunStatus.REVIEWING);
        assertThat(pausable(HumanGate.FIX_FAILED))
                .containsExactlyInAnyOrder(AgentRunStatus.TESTING, AgentRunStatus.REVIEWING);
    }

    private Set<AgentRunStatus> pausable(HumanGate gate) {
        Set<AgentRunStatus> result = EnumSet.noneOf(AgentRunStatus.class);
        for (AgentRunStatus status : AgentRunStatus.values()) {
            if (gate.canPauseAt(status)) {
                result.add(status);
            }
        }
        return result;
    }

    /** 실행을 만들고 직선 전이로 target 상태까지 진행시킨다. */
    private void createRunAt(String runId, AgentRunStatus target) {
        agentRunService.createAgentRun(new AgentRunCreateRequest(runId, "ISSUE-1", "사람 차례 테스트"));
        AgentRunStatus current = AgentRunStatus.PLANNING;
        while (current != target) {
            current = current.next().orElseThrow();
            agentRunService.advanceStatus(runId, current);
        }
    }

    private AgentRunHumanRequest humanRequest(HumanGate gate, String reason) {
        return new AgentRunHumanRequest(gate, reason);
    }
}
