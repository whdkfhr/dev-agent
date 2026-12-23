package com.arok2.dev_agent.agentrun.dto;

import com.arok2.dev_agent.agentrun.domain.HumanGate;

public record AgentRunHumanRequest(
        HumanGate gate,
        String reason
) {}
