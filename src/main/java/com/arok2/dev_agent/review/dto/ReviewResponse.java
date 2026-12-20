package com.arok2.dev_agent.review.dto;

import com.arok2.dev_agent.review.domain.RiskLevel;

import java.time.Instant;
import java.util.List;

public record ReviewResponse(
        String reviewId,
        String implId,
        String taskId,
        String status,
        List<String> comments,
        RiskLevel riskLevel,
        List<String> riskReasons,
        Instant createdAt
) {}
