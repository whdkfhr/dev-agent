package com.arok2.dev_agent.review.service;

import com.arok2.dev_agent.common.exception.InvalidReviewRequestException;
import com.arok2.dev_agent.common.exception.ReviewAlreadyExistsException;
import com.arok2.dev_agent.review.domain.RiskLevel;
import com.arok2.dev_agent.review.dto.ReviewCreateRequest;
import com.arok2.dev_agent.review.dto.ReviewResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * TASK-027: 리뷰 기록의 위험 등급과 이유.
 */
class ReviewRiskLevelServiceTest {

    private ReviewService reviewService;

    @BeforeEach
    void setUp() {
        reviewService = new ReviewService();
    }

    @ParameterizedTest
    @EnumSource(RiskLevel.class)
    void createReview_위험등급과_이유를_저장하고_조회(RiskLevel level) {
        ReviewResponse created = reviewService.createReview(request("REVIEW-1", level.name(),
                List.of(level + ": .github/workflows/reviewer.yml (워크플로·실행 스크립트)")));

        assertThat(created.riskLevel()).isEqualTo(level);
        assertThat(created.riskReasons()).containsExactly(level + ": .github/workflows/reviewer.yml (워크플로·실행 스크립트)");
        assertThat(reviewService.getReview("REVIEW-1").riskLevel()).isEqualTo(level);
        assertThat(reviewService.getReviewByImplId("IMPL-1").riskReasons()).hasSize(1);
    }

    @Test
    void createReview_등급이_없으면_null과_빈_이유로_저장() {
        ReviewResponse created = reviewService.createReview(new ReviewCreateRequest(
                "REVIEW-1", "IMPL-1", "TASK-1", "APPROVED", List.of("ok")));

        assertThat(created.riskLevel()).isNull();
        assertThat(created.riskReasons()).isEmpty();
    }

    @Test
    void createReview_등급만_있고_이유가_없으면_빈_이유() {
        ReviewResponse created = reviewService.createReview(request("REVIEW-1", "LOW", null));

        assertThat(created.riskLevel()).isEqualTo(RiskLevel.LOW);
        assertThat(created.riskReasons()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "low", "Medium", "CRITICAL", "NONE", " HIGH"})
    void createReview_정의되지_않은_등급은_입력오류_저장안함(String riskLevel) {
        assertThatThrownBy(() -> reviewService.createReview(request("REVIEW-1", riskLevel, List.of())))
                .isInstanceOf(InvalidReviewRequestException.class);

        assertThat(reviewService.getAllReviews()).isEmpty();
    }

    @Test
    void createReview_이유에_null이_있으면_입력오류_저장안함() {
        assertThatThrownBy(() -> reviewService.createReview(request("REVIEW-1", "HIGH", Arrays.asList("a", null))))
                .isInstanceOf(InvalidReviewRequestException.class);

        assertThat(reviewService.getAllReviews()).isEmpty();
    }

    @Test
    void createReview_입력오류가_중복보다_먼저_기존값_유지() {
        reviewService.createReview(request("REVIEW-1", "LOW", List.of("first")));

        assertThatThrownBy(() -> reviewService.createReview(request("REVIEW-1", "BOGUS", List.of())))
                .isInstanceOf(InvalidReviewRequestException.class);
        assertThatThrownBy(() -> reviewService.createReview(request("REVIEW-1", "HIGH", List.of())))
                .isInstanceOf(ReviewAlreadyExistsException.class);

        assertThat(reviewService.getReview("REVIEW-1").riskLevel()).isEqualTo(RiskLevel.LOW);
    }

    @Test
    void createReview_이유_목록은_요청과_분리된_복사본() {
        List<String> reasons = new java.util.ArrayList<>(List.of("a"));
        reviewService.createReview(request("REVIEW-1", "MEDIUM", reasons));
        reasons.add("b");

        assertThat(reviewService.getReview("REVIEW-1").riskReasons()).containsExactly("a");
    }

    private ReviewCreateRequest request(String reviewId, String riskLevel, List<String> reasons) {
        return new ReviewCreateRequest(reviewId, "IMPL-1", "TASK-1", "APPROVED", List.of("ok"), riskLevel, reasons);
    }
}
