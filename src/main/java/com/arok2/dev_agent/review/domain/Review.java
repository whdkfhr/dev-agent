package com.arok2.dev_agent.review.domain;

import java.time.Instant;
import java.util.List;

/**
 * riskLevel은 선택 값이다. 없으면 null이고, riskReasons는 빈 목록이다.
 */
public record Review(
        String reviewId,
        String implId,
        String taskId,
        String status,
        List<String> comments,
        RiskLevel riskLevel,
        List<String> riskReasons,
        Instant createdAt
) {}
