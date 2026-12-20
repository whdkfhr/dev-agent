package com.arok2.dev_agent.review.domain;

/**
 * PR 위험 등급 (ADR-008 3.2). 선언 순서가 위험의 크기다.
 * 등급은 워크플로의 분류 스크립트가 정하고, 서버는 기록만 한다.
 */
public enum RiskLevel {
    LOW,
    MEDIUM,
    HIGH
}
