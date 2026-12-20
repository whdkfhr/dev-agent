package com.arok2.dev_agent.agentrun.dto;

import com.arok2.dev_agent.agentrun.domain.AgentRunStatus;
import com.arok2.dev_agent.agentrun.domain.HumanGate;

import java.time.Instant;

public record HumanWaitResponse(
        HumanGate gate,
        String reason,
        AgentRunStatus pausedStatus,
        Instant waitingSince
) {}
