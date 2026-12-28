# System Architecture

## Overview
AI Agent 기반 개발자 작업 자동화 시스템의 전체 아키텍처 문서

## Tech Stack
| Layer       | Technology                     |
|-------------|-------------------------------|
| Language    | Java 17                        |
| Framework   | Spring Boot 3.x                |
| Build Tool  | Gradle                         |
| AI          | Claude Code (Anthropic)        |
| VCS         | Git / GitHub                   |
| Database    | PostgreSQL (Phase 3, 예정)     |
| Cache       | Redis (Phase 3, 예정)          |
| Messaging   | GitHub Webhook (Phase 4, 예정) |
| Language (로그 분석 서비스) | Python 3.12, FastAPI, uv (ADR-007) |

## Architecture Style
**Layered Architecture** (향후 Hexagonal 전환 고려)

```
┌─────────────────────────────────────┐
│           Presentation Layer        │  REST API (Controller)
├─────────────────────────────────────┤
│           Application Layer         │  UseCase / Service
├─────────────────────────────────────┤
│             Domain Layer            │  Entity, Domain Logic
├─────────────────────────────────────┤
│         Infrastructure Layer        │  Repository, External API
└─────────────────────────────────────┘
```

## Package Structure
```
dev-agent/
└── src/main/java/com/devagent/
    ├── agent/          # 에이전트 정의 및 실행
    │   ├── planner/
    │   ├── architect/
    │   ├── implementer/
    │   └── reviewer/
    ├── agentrun/       # Issue 단위 실행 상태, step log, tool registry
    ├── workflow/       # 워크플로우 엔진
    ├── task/           # 작업 관리
    ├── github/         # GitHub 연동 (Phase 4)
    └── common/         # 공통 유틸, 예외, 응답 형식
```

## Agent Interaction Flow
```
User Request
     │
     ▼
┌─────────┐    Task Doc    ┌───────────┐
│ Planner │ ─────────────► │ Architect │
└─────────┘                └───────────┘
                                │ Design Guide
                                ▼
                         ┌─────────────┐
                         │ Implementer │
                         └─────────────┘
                                │ Code
                                ▼
                          ┌──────────┐
                          │ Reviewer │
                          └──────────┘
                                │ Approve / Feedback
                                ▼
                           Git Commit / PR
```

## GitHub Actions Execution Architecture

GitHub Actions가 에이전트의 실행 환경입니다.

```
GitHub Issue (opened)
        │
        ▼
┌───────────────────┐
│  planner.yml      │  on: issues.opened
│  run_planner.py   │  → Anthropic API 호출
└───────────────────┘
        │ docs/tasks/TASK-{id}.md 생성
        │ label: "design" 추가
        ▼
┌───────────────────┐
│  architect.yml    │  on: issues.labeled (design)
│  run_architect.py │  → Anthropic API 호출
└───────────────────┘
        │ docs/design/DESIGN-{id}.md 생성
        │ label: "implement" 추가
        ▼
┌────────────────────┐
│  implementer.yml   │  on: issues.labeled (implement)
│  run_implementer.py│  → Anthropic API 호출
└────────────────────┘
        │ src/ 코드 생성
        │ PR 생성
        ▼
┌───────────────────┐
│  reviewer.yml     │  on: pull_request.opened
│  run_reviewer.py  │  → Anthropic API 호출
└───────────────────┘
        │ PR 리뷰 코멘트 작성
        ▼
   APPROVED / REJECTED
```

## Label State Machine

GitHub Label이 파이프라인 상태를 나타냅니다.

| Label       | 의미                | 다음 트리거         |
|-------------|---------------------|---------------------|
| `plan`      | Planner 실행 요청   | planner.yml         |
| `design`    | Architect 실행 요청 | architect.yml       |
| `implement` | Implementer 실행    | implementer.yml     |
| `review`    | PR 리뷰 대기        | reviewer.yml (자동) |
| `done`      | 완료                | -                   |

위험 등급과 사람 차례 라벨 (ADR-008, TASK-027). Reviewer 워크플로가 붙이며, 다시 리뷰할 때 먼저 지운다.

| Label                 | 의미                                         | 다음 단계          |
|-----------------------|----------------------------------------------|--------------------|
| `risk:low`            | 문서·테스트만 변경                           | -                  |
| `risk:medium`         | 제품 코드 변경                               | -                  |
| `risk:high`           | 게이트·워크플로·빌드·상태 전이·권한 변경, 또는 분류 실패 | -       |
| `auto-merge-eligible` | APPROVED + LOW                               | 사람이 결과만 확인하고 머지 (자동 머지는 아직 켜지 않음) |
| `needs-human`         | APPROVED + MEDIUM·HIGH, 또는 `fix_failed`    | 사람이 확인·개입   |

GitHub = 상태 저장소, Label = 상태, MD 파일 = 계약, PR = 실행 결과

## Risk Tier

리뷰마다 위험 등급(LOW / MEDIUM / HIGH)을 정한다. 등급과 라벨 결정은 `.github/scripts/classify_risk.py` 한 곳에만 있다.

```
PR 변경 파일 목록 (rename은 이전·새 경로 모두)
      ↓
경로 규칙 → path tier (하한, 결정적)          실패·빈 목록 → HIGH
      ↓
Reviewer 리포트의 Risk Escalation (NONE / MEDIUM / HIGH, 올리기만 가능)
      ↓
final = max(path tier, escalation)
      ↓
라벨: risk:<final> + (APPROVED면 LOW → auto-merge-eligible, 그 밖 → needs-human)
      ↓
POST /reviews 에 riskLevel, riskReasons 기록 (non-blocking)
```

- 워크플로는 머지하지 않는다. 자동 머지를 켜는 조건은 ADR-008 3.4에 있다.
- 경로 규칙의 표는 ADR-008 3.2와 DESIGN-027에 있다.

## AgentRun Execution Tracking

AgentRun은 하나의 GitHub Issue 처리 실행을 나타내는 애플리케이션 도메인입니다.
GitHub Label 기반 외부 상태와 별개로, API 호출자가 기록한 Agent pipeline 진행 상태와 step log를 서버에 보관합니다.

- 상태 전이와 step log는 API 호출자가 직접 기록합니다. 서버가 Agent나 tool을 실행하면서 자동으로 남기는 기록이 아닙니다.
- 현재 GitHub Actions 워크플로는 AgentRun API를 호출하지 않습니다.
- AgentRun 데이터는 인메모리(`ConcurrentHashMap`)에 저장되며 서버를 재시작하면 사라집니다.

```
PLANNING → DESIGNING → IMPLEMENTING → TESTING → REVIEWING → PR_READY
```

직선 전이와 별개로, 사람 차례를 뜻하는 `NEEDS_HUMAN` 상태가 있습니다(ADR-008, TASK-026).

- 정해진 gate와 단계의 조합에서만 들어갑니다: `INTENT_CHECK`–PLANNING, `SPEC_REVIEW`–DESIGNING, `HIGH_RISK_REVIEW`–REVIEWING, `FIX_FAILED`–TESTING 또는 REVIEWING.
- 들어갈 때 gate, 사람이 확인할 내용, 멈춘 단계, 시작 시각을 `humanWait`에 기록합니다.
- 사람이 처리하면(`resume`) 멈췄던 단계로 돌아가고, `humanWait`는 비워집니다. `advance`로는 `NEEDS_HUMAN`에 들어가거나 나올 수 없습니다.
- `GET /agent-runs/needs-human`은 사람 차례인 실행만 오래 기다린 순서로 돌려줍니다.
- 워크플로가 AgentRun API를 호출하지 않으므로, GitHub 쪽 사람 차례 신호(`needs-human` 라벨)와는 아직 연결되어 있지 않습니다.

호출자는 step마다 다음 정보를 기록합니다. 기록 시각(createdAt)은 서버가 넣습니다.

| Field    | 의미 |
|----------|------|
| stepName | step 이름 |
| input    | Agent 또는 tool 입력 |
| output   | Agent 또는 tool 출력 |
| toolName | 사용한 tool 이름 |
| status   | SUCCESS 또는 FAILED |
| retry    | 재시도 여부 |

## Tool Registry

Tool Registry는 Agent가 사용할 tool의 이름, 설명, 입력·출력 설명을 제공하는 정의 목록입니다(`GET /tools`).
서버는 등록된 tool을 실행하지 않습니다. 아래 표는 각 tool에 정의된 역할이며, step log를 추가할 때 `toolName`이 목록에 있는지만 확인합니다.

| Tool | Defined role |
|------|----------------|
| RepositoryContextTool | README, build.gradle, 패키지 구조 조회 |
| TaskDocumentTool | TASK 문서 생성 및 검증 |
| DesignDocumentTool | DESIGN 문서 생성 및 검증 |
| CodePatchTool | 생성된 파일 블록 파싱 및 패치 계획 생성 |
| TestRunnerTool | `./gradlew test` 실행 결과 수집 |
| ReviewTool | diff와 테스트 결과 기반 리뷰 생성 |
| PullRequestTool | PR 제목/본문 생성 |

현재 구현은 커스텀 Tool Registry를 사용하며, 실제 tool 실행과 LLM 연동은 구현되어 있지 않습니다.
향후 Spring AI를 적용하면 Tool Registry의 각 항목을 ToolCallback으로 노출하고,
ChatClient와 ToolCallingAdvisor를 통해 LLM tool calling loop에 연결할 계획입니다.

## GitHub Actions File Structure

```
.github/
├── workflows/
│   ├── planner.yml       # Issue opened → TASK 생성
│   ├── architect.yml     # label:design → DESIGN 생성
│   ├── implementer.yml   # label:implement → 코드 생성 + PR
│   └── reviewer.yml      # PR opened → 리뷰 코멘트
├── scripts/
│   ├── run_planner.py    # Planner AI 호출 스크립트
│   ├── run_architect.py  # Architect AI 호출 스크립트
│   ├── run_implementer.py# Implementer AI 호출 스크립트
│   └── run_reviewer.py   # Reviewer AI 호출 스크립트
└── ISSUE_TEMPLATE/
    └── feature-request.yml  # 구조화된 이슈 입력 포맷
```

## Log Analysis Service (Python)

테스트 실행 로그를 입력받아 원인 후보, 로그에 실제 존재하는 근거, 다음 확인 사항을 반환하는 독립 서비스입니다. 결정과 근거는 ADR-007에 있습니다.

| 항목 | 내용 |
|------|------|
| 위치 | `services/log-analyzer/` |
| 실행 단위 | Spring 애플리케이션과 독립 실행, 코드·빌드 공유 없음 |
| 입력 | 사람이 수동으로 넣는 테스트 실행 로그 |
| 출력 | 원인 후보, 근거, 다음 확인 사항 |
| 상태 | stateless (영속 저장 없음) |
| 범위 밖 | Spring 연동, 배포, 이 서비스를 실행하는 워크플로 |

Failure Analyzer와의 경계

| 항목 | Failure Analyzer | 로그 분석 서비스 |
|------|------------------|------------------|
| 입력 | Reviewer 리포트, TASK, DESIGN, PR diff | 사람이 넣은 테스트 실행 로그 |
| 출력 | `FIX-ANALYSIS-{ID}-retry{N}.md` | API 응답 |
| 실행 | GitHub Actions 워크플로 | 독립 HTTP 서비스 |

두 기능은 서로 호출하지 않습니다.

단계

1. 가짜 분석기로 API와 정상·입력 오류·분석기 오류·타임아웃 테스트 완성
2. 실제 AI 모델 연결, 외부 호출의 오류·타임아웃과 응답 결과를 별도 테스트로 확인

자동화 테스트는 외부 서비스, 실제 AI, secret 없이 실행합니다. 서비스 내부 구조는 각 단계의 DESIGN에서 정합니다.

## Required GitHub Secrets

| Secret              | 용도                     |
|---------------------|--------------------------|
| `ANTHROPIC_API_KEY` | Anthropic API 호출       |
| `GITHUB_TOKEN`      | Issue 라벨, PR 생성 (자동 제공) |

## Key Design Decisions
- 에이전트는 GitHub Actions Job으로 실행 (stateless)
- 상태는 GitHub Issue Label과 MD 파일로 관리 (GitHub = Database)
- AI 호출은 Python 스크립트로 분리 (YML과 로직 분리)
- 산출물은 반드시 Git commit으로 영속화
- `[skip ci]` 태그로 자동 커밋의 무한 루프 방지

## Non-Functional Requirements
| 항목     | 목표                              |
|----------|-----------------------------------|
| 응답성   | 에이전트 실행 상태 GitHub Actions 로그로 추적 |
| 확장성   | 새 에이전트 = 새 YML + 새 스크립트 추가 |
| 추적성   | 모든 AI 호출 토큰 사용량 로깅     |
| 보안     | ANTHROPIC_API_KEY GitHub Secret 관리 |
