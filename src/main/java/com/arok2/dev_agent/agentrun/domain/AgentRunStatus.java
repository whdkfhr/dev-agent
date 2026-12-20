package com.arok2.dev_agent.agentrun.domain;

import java.util.List;
import java.util.Optional;

public enum AgentRunStatus {
    PLANNING,
    DESIGNING,
    IMPLEMENTING,
    TESTING,
    REVIEWING,
    PR_READY,
    /** 사람 차례. 직선 전이에 속하지 않으며 HumanGate가 허용한 지점에서만 들어온다 (ADR-008). */
    NEEDS_HUMAN;

    /** 직선 전이 순서. 선언 순서(ordinal)에 의존하지 않도록 명시적으로 둔다. */
    private static final List<AgentRunStatus> PIPELINE =
            List.of(PLANNING, DESIGNING, IMPLEMENTING, TESTING, REVIEWING, PR_READY);

    public boolean canTransitionTo(AgentRunStatus nextStatus) {
        return next().filter(next -> next == nextStatus).isPresent();
    }

    public Optional<AgentRunStatus> next() {
        int index = PIPELINE.indexOf(this);
        if (index < 0 || index + 1 >= PIPELINE.size()) {
            return Optional.empty();
        }
        return Optional.of(PIPELINE.get(index + 1));
    }
}
