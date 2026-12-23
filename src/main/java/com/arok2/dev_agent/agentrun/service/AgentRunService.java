package com.arok2.dev_agent.agentrun.service;

import com.arok2.dev_agent.agentrun.domain.AgentRun;
import com.arok2.dev_agent.agentrun.domain.AgentRunStatus;
import com.arok2.dev_agent.agentrun.domain.AgentStepLog;
import com.arok2.dev_agent.agentrun.domain.HumanWait;
import com.arok2.dev_agent.agentrun.dto.AgentRunHumanRequest;
import com.arok2.dev_agent.agentrun.dto.AgentRunCreateRequest;
import com.arok2.dev_agent.agentrun.dto.AgentRunResponse;
import com.arok2.dev_agent.agentrun.dto.AgentStepLogCreateRequest;
import com.arok2.dev_agent.agentrun.dto.AgentStepLogResponse;
import com.arok2.dev_agent.agentrun.dto.HumanWaitResponse;
import com.arok2.dev_agent.common.exception.AgentRunAlreadyExistsException;
import com.arok2.dev_agent.common.exception.AgentRunNotFoundException;
import com.arok2.dev_agent.common.exception.InvalidAgentRunRequestException;
import com.arok2.dev_agent.common.exception.InvalidAgentRunStatusTransitionException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AgentRunService {

    /** 사람 차례 조회 경로(GET /agent-runs/needs-human)와 겹치므로 runId로 쓸 수 없다. */
    static final String RESERVED_RUN_ID = "needs-human";
    private static final String RESUME = "RESUME";

    private final Map<String, AgentRun> agentRunStore = new ConcurrentHashMap<>();
    private final ToolRegistryService toolRegistryService;

    public AgentRunService(ToolRegistryService toolRegistryService) {
        this.toolRegistryService = toolRegistryService;
    }

    public AgentRunResponse createAgentRun(AgentRunCreateRequest request) {
        requireNotBlank(request.runId(), "runId");
        requireNotBlank(request.issueId(), "issueId");
        if (RESERVED_RUN_ID.equals(request.runId())) {
            throw new InvalidAgentRunRequestException("runId '" + RESERVED_RUN_ID + "' is reserved");
        }

        Instant now = Instant.now();
        AgentRun agentRun = new AgentRun(
                request.runId(),
                request.issueId(),
                request.issueTitle(),
                AgentRunStatus.PLANNING,
                null,
                List.of(),
                now,
                now
        );

        AgentRun existing = agentRunStore.putIfAbsent(agentRun.runId(), agentRun);
        if (existing != null) {
            throw new AgentRunAlreadyExistsException(request.runId());
        }

        return toResponse(agentRun);
    }

    public List<AgentRunResponse> getAllAgentRuns() {
        return agentRunStore.values().stream()
                .map(this::toResponse)
                .toList();
    }

    public AgentRunResponse getAgentRun(String runId) {
        return toResponse(findAgentRun(runId));
    }

    public AgentRunResponse advanceStatus(String runId, AgentRunStatus nextStatus) {
        AgentRun agentRun = findAgentRun(runId);
        if (nextStatus == null) {
            throw new InvalidAgentRunStatusTransitionException(agentRun.status().name(), "null");
        }

        // 전이 검사는 갱신 시점의 현재 값으로 한다. 예외가 나면 맵은 기존 값을 유지한다.
        AgentRun updated = agentRunStore.computeIfPresent(runId, (key, current) -> {
            if (!current.status().canTransitionTo(nextStatus)) {
                throw new InvalidAgentRunStatusTransitionException(current.status().name(), nextStatus.name());
            }
            return new AgentRun(
                    current.runId(),
                    current.issueId(),
                    current.issueTitle(),
                    nextStatus,
                    current.humanWait(),
                    current.stepLogs(),
                    current.createdAt(),
                    Instant.now()
            );
        });
        if (updated == null) {
            throw new AgentRunNotFoundException(runId);
        }

        return toResponse(updated);
    }

    public AgentRunResponse addStepLog(String runId, AgentStepLogCreateRequest request) {
        requireNotBlank(request.stepName(), "stepName");
        requireNotBlank(request.toolName(), "toolName");
        if (request.status() == null) {
            throw new InvalidAgentRunRequestException("status must not be null");
        }
        findAgentRun(runId);
        toolRegistryService.getTool(request.toolName());

        AgentStepLog stepLog = new AgentStepLog(
                request.stepName(),
                request.input(),
                request.output(),
                request.toolName(),
                request.status(),
                request.retry(),
                Instant.now()
        );

        // 갱신 함수 안에서는 현재 값에 로그 1건을 더한 새 값만 만든다.
        AgentRun updated = agentRunStore.computeIfPresent(runId, (key, current) -> {
            List<AgentStepLog> stepLogs = new ArrayList<>(current.stepLogs());
            stepLogs.add(stepLog);
            return new AgentRun(
                    current.runId(),
                    current.issueId(),
                    current.issueTitle(),
                    current.status(),
                    current.humanWait(),
                    List.copyOf(stepLogs),
                    current.createdAt(),
                    Instant.now()
            );
        });
        if (updated == null) {
            throw new AgentRunNotFoundException(runId);
        }

        return toResponse(updated);
    }

    /**
     * 정해진 지점(HumanGate)에서만 실행을 사람 차례로 멈춘다 (ADR-008 3.5).
     */
    public AgentRunResponse requestHuman(String runId, AgentRunHumanRequest request) {
        if (request.gate() == null) {
            throw new InvalidAgentRunRequestException("gate must not be null");
        }
        requireNotBlank(request.reason(), "reason");
        findAgentRun(runId);

        // gate 검사는 갱신 시점의 현재 상태로 한다. 예외가 나면 맵은 기존 값을 유지한다.
        AgentRun updated = agentRunStore.computeIfPresent(runId, (key, current) -> {
            if (!request.gate().canPauseAt(current.status())) {
                throw new InvalidAgentRunStatusTransitionException(
                        current.status().name(), AgentRunStatus.NEEDS_HUMAN.name() + " (" + request.gate() + ")");
            }
            Instant now = Instant.now();
            return new AgentRun(
                    current.runId(),
                    current.issueId(),
                    current.issueTitle(),
                    AgentRunStatus.NEEDS_HUMAN,
                    new HumanWait(request.gate(), request.reason(), current.status(), now),
                    current.stepLogs(),
                    current.createdAt(),
                    now
            );
        });
        if (updated == null) {
            throw new AgentRunNotFoundException(runId);
        }

        return toResponse(updated);
    }

    /**
     * 사람이 처리한 뒤 실행을 멈췄던 단계로 돌린다. 다음 단계로의 진행은 advanceStatus가 맡는다.
     */
    public AgentRunResponse resume(String runId) {
        findAgentRun(runId);

        AgentRun updated = agentRunStore.computeIfPresent(runId, (key, current) -> {
            if (current.status() != AgentRunStatus.NEEDS_HUMAN) {
                throw new InvalidAgentRunStatusTransitionException(current.status().name(), RESUME);
            }
            return new AgentRun(
                    current.runId(),
                    current.issueId(),
                    current.issueTitle(),
                    current.humanWait().pausedStatus(),
                    null,
                    current.stepLogs(),
                    current.createdAt(),
                    Instant.now()
            );
        });
        if (updated == null) {
            throw new AgentRunNotFoundException(runId);
        }

        return toResponse(updated);
    }

    /**
     * 사람 차례인 실행만, 오래 기다린 순서로 돌려준다.
     */
    public List<AgentRunResponse> getRunsWaitingForHuman() {
        return agentRunStore.values().stream()
                .filter(agentRun -> agentRun.status() == AgentRunStatus.NEEDS_HUMAN)
                .sorted(Comparator
                        .comparing((AgentRun agentRun) -> agentRun.humanWait().waitingSince())
                        .thenComparing(AgentRun::runId))
                .map(this::toResponse)
                .toList();
    }

    private void requireNotBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new InvalidAgentRunRequestException(fieldName + " must not be blank");
        }
    }

    private AgentRun findAgentRun(String runId) {
        AgentRun agentRun = agentRunStore.get(runId);
        if (agentRun == null) {
            throw new AgentRunNotFoundException(runId);
        }
        return agentRun;
    }

    private AgentRunResponse toResponse(AgentRun agentRun) {
        return new AgentRunResponse(
                agentRun.runId(),
                agentRun.issueId(),
                agentRun.issueTitle(),
                agentRun.status(),
                toHumanWaitResponse(agentRun.humanWait()),
                agentRun.stepLogs().stream()
                        .map(this::toStepLogResponse)
                        .toList(),
                agentRun.createdAt(),
                agentRun.updatedAt()
        );
    }

    private HumanWaitResponse toHumanWaitResponse(HumanWait humanWait) {
        if (humanWait == null) {
            return null;
        }
        return new HumanWaitResponse(
                humanWait.gate(),
                humanWait.reason(),
                humanWait.pausedStatus(),
                humanWait.waitingSince()
        );
    }

    private AgentStepLogResponse toStepLogResponse(AgentStepLog stepLog) {
        return new AgentStepLogResponse(
                stepLog.stepName(),
                stepLog.input(),
                stepLog.output(),
                stepLog.toolName(),
                stepLog.status(),
                stepLog.retry(),
                stepLog.createdAt()
        );
    }
}
