package com.arok2.dev_agent.review.dto;

import java.util.List;

/**
 * riskLevel은 잘못된 값을 400으로 돌려주기 위해 문자열로 받아 서비스에서 검증한다.
 */
public record ReviewCreateRequest(
        String reviewId,
        String implId,
        String taskId,
        String status,
        List<String> comments,
        String riskLevel,
        List<String> riskReasons
) {

    /** 위험 등급이 없는 기존 호출자용. */
    public ReviewCreateRequest(String reviewId, String implId, String taskId, String status, List<String> comments) {
        this(reviewId, implId, taskId, status, comments, null, null);
    }
}
