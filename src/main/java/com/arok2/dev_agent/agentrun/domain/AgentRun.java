package com.arok2.dev_agent.agentrun.domain;

import java.time.Instant;
import java.util.List;

/**
 * Issue 하나의 처리 실행. humanWait는 status가 NEEDS_HUMAN일 때만 값이 있다.
 */
public record AgentRun(
        String runId,
        String issueId,
        String issueTitle,
        AgentRunStatus status,
        HumanWait humanWait,
        List<AgentStepLog> stepLogs,
        Instant createdAt,
        Instant updatedAt
) {}
