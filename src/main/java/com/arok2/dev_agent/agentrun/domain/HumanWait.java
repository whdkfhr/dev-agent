package com.arok2.dev_agent.agentrun.domain;

import java.time.Instant;

/**
 * 사람 차례 정보. AgentRun의 상태가 NEEDS_HUMAN일 때만 존재한다.
 *
 * @param gate          멈춘 사유
 * @param reason        사람이 확인할 내용
 * @param pausedStatus  멈추기 직전 상태, 사람 처리 후 돌아갈 상태
 * @param waitingSince  사람 차례가 된 시각
 */
public record HumanWait(
        HumanGate gate,
        String reason,
        AgentRunStatus pausedStatus,
        Instant waitingSince
) {}
