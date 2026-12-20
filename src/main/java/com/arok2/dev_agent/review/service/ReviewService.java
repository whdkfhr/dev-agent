package com.arok2.dev_agent.review.service;

import com.arok2.dev_agent.common.exception.InvalidReviewRequestException;
import com.arok2.dev_agent.common.exception.ReviewAlreadyExistsException;
import com.arok2.dev_agent.common.exception.ReviewNotFoundException;
import com.arok2.dev_agent.review.domain.Review;
import com.arok2.dev_agent.review.domain.RiskLevel;
import com.arok2.dev_agent.review.dto.ReviewCreateRequest;
import com.arok2.dev_agent.review.dto.ReviewResponse;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ReviewService {

    private final Map<String, Review> reviewById = new ConcurrentHashMap<>();
    private final Map<String, Review> reviewByImplId = new ConcurrentHashMap<>();

    public ReviewResponse createReview(ReviewCreateRequest request) {
        // 입력 검증이 중복 검사보다 먼저다.
        RiskLevel riskLevel = parseRiskLevel(request.riskLevel());
        List<String> riskReasons = parseRiskReasons(request.riskReasons());
        if (reviewById.containsKey(request.reviewId())) {
            throw new ReviewAlreadyExistsException(request.reviewId());
        }
        Review review = new Review(
                request.reviewId(),
                request.implId(),
                request.taskId(),
                request.status(),
                request.comments(),
                riskLevel,
                riskReasons,
                Instant.now()
        );
        reviewById.put(review.reviewId(), review);
        reviewByImplId.put(review.implId(), review);
        return toResponse(review);
    }

    public List<ReviewResponse> getAllReviews() {
        return reviewById.values().stream()
                .map(this::toResponse)
                .toList();
    }

    public ReviewResponse getReview(String reviewId) {
        Review review = reviewById.get(reviewId);
        if (review == null) {
            throw new ReviewNotFoundException("Review not found: " + reviewId);
        }
        return toResponse(review);
    }

    public ReviewResponse getReviewByImplId(String implId) {
        Review review = reviewByImplId.get(implId);
        if (review == null) {
            throw new ReviewNotFoundException("Review not found for implementation: " + implId);
        }
        return toResponse(review);
    }

    /** null은 등급 없음. 그 밖에는 LOW, MEDIUM, HIGH와 정확히 같아야 한다. */
    private RiskLevel parseRiskLevel(String value) {
        if (value == null) {
            return null;
        }
        return Arrays.stream(RiskLevel.values())
                .filter(level -> level.name().equals(value))
                .findFirst()
                .orElseThrow(() -> new InvalidReviewRequestException(
                        "riskLevel must be one of LOW, MEDIUM, HIGH: '" + value + "'"));
    }

    private List<String> parseRiskReasons(List<String> reasons) {
        if (reasons == null) {
            return List.of();
        }
        if (reasons.stream().anyMatch(Objects::isNull)) {
            throw new InvalidReviewRequestException("riskReasons must not contain null");
        }
        return List.copyOf(reasons);
    }

    private ReviewResponse toResponse(Review review) {
        return new ReviewResponse(
                review.reviewId(),
                review.implId(),
                review.taskId(),
                review.status(),
                review.comments(),
                review.riskLevel(),
                review.riskReasons(),
                review.createdAt()
        );
    }
}
