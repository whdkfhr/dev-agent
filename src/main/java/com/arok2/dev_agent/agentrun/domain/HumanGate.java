package com.arok2.dev_agent.agentrun.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * 사람이 멈추는 지점 (ADR-008 3.5). 각 지점은 정해진 상태에서만 멈출 수 있다.
 */
public enum HumanGate {
    /** 의도 확인: TASK가 Issue의 의도와 맞는가 */
    INTENT_CHECK(EnumSet.of(AgentRunStatus.PLANNING)),
    /** 스펙 검수: DESIGN이 받아들일 만한가 */
    SPEC_REVIEW(EnumSet.of(AgentRunStatus.DESIGNING)),
    /** 위험 높은 리뷰: 위험 등급 때문에 사람 승인이 필요한 변경 */
    HIGH_RISK_REVIEW(EnumSet.of(AgentRunStatus.REVIEWING)),
    /** 자동 수정 한도 초과: Self-Healing 재시도가 모두 실패 */
    FIX_FAILED(EnumSet.of(AgentRunStatus.TESTING, AgentRunStatus.REVIEWING));

    private final Set<AgentRunStatus> pausableStatuses;

    HumanGate(Set<AgentRunStatus> pausableStatuses) {
        this.pausableStatuses = pausableStatuses;
    }

    public boolean canPauseAt(AgentRunStatus status) {
        return pausableStatuses.contains(status);
    }
}
