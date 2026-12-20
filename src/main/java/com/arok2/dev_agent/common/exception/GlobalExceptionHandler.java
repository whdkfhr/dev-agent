package com.arok2.dev_agent.common.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ErrorResponse> handleMissingHeader(MissingRequestHeaderException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse("MISSING_HEADER", e.getMessage()));
    }

    @ExceptionHandler(TaskNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleTaskNotFound(TaskNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("TASK_NOT_FOUND", e.getMessage()));
    }

    @ExceptionHandler(TaskAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handleTaskAlreadyExists(TaskAlreadyExistsException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse("DUPLICATE_TASK", e.getMessage()));
    }

    @ExceptionHandler(DesignNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleDesignNotFound(DesignNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("DESIGN_NOT_FOUND", e.getMessage()));
    }

    @ExceptionHandler(DesignAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handleDesignAlreadyExists(DesignAlreadyExistsException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse("DUPLICATE_DESIGN", e.getMessage()));
    }

    @ExceptionHandler(ImplementationNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleImplementationNotFound(ImplementationNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("IMPLEMENTATION_NOT_FOUND", e.getMessage()));
    }

    @ExceptionHandler(ImplementationAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handleImplementationAlreadyExists(ImplementationAlreadyExistsException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse("DUPLICATE_IMPLEMENTATION", e.getMessage()));
    }

    @ExceptionHandler(ReviewNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleReviewNotFound(ReviewNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("REVIEW_NOT_FOUND", e.getMessage()));
    }

    @ExceptionHandler(ReviewAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handleReviewAlreadyExists(ReviewAlreadyExistsException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse("DUPLICATE_REVIEW", e.getMessage()));
    }

    @ExceptionHandler(InvalidReviewRequestException.class)
    public ResponseEntity<ErrorResponse> handleInvalidReviewRequest(InvalidReviewRequestException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse("INVALID_REVIEW_REQUEST", e.getMessage()));
    }

    @ExceptionHandler(PullRequestNotFoundException.class)
    public ResponseEntity<ErrorResponse> handlePullRequestNotFound(PullRequestNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("PULL_REQUEST_NOT_FOUND", e.getMessage()));
    }

    @ExceptionHandler(PullRequestAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handlePullRequestAlreadyExists(PullRequestAlreadyExistsException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse("DUPLICATE_PULL_REQUEST", e.getMessage()));
    }

    @ExceptionHandler(AgentRunNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleAgentRunNotFound(AgentRunNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("AGENT_RUN_NOT_FOUND", e.getMessage()));
    }

    @ExceptionHandler(AgentRunAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handleAgentRunAlreadyExists(AgentRunAlreadyExistsException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse("DUPLICATE_AGENT_RUN", e.getMessage()));
    }

    @ExceptionHandler(InvalidAgentRunStatusTransitionException.class)
    public ResponseEntity<ErrorResponse> handleInvalidAgentRunStatusTransition(InvalidAgentRunStatusTransitionException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse("INVALID_AGENT_RUN_STATUS_TRANSITION", e.getMessage()));
    }

    @ExceptionHandler(InvalidAgentRunRequestException.class)
    public ResponseEntity<ErrorResponse> handleInvalidAgentRunRequest(InvalidAgentRunRequestException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse("INVALID_AGENT_RUN_REQUEST", e.getMessage()));
    }

    @ExceptionHandler(ToolNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleToolNotFound(ToolNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("TOOL_NOT_FOUND", e.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGeneral(Exception e) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ErrorResponse("INTERNAL_ERROR", "An unexpected error occurred"));
    }
}
