# DESIGN-026

## Overview

TASK-026에 대한 설계다. AgentRun에 사람 차례 상태 `NEEDS_HUMAN`을 더하고, 사람이 멈출 수 있는 지점을 ADR-008 3.5의 네 지점(human gate)으로 한정한다.

문제는 두 가지다.

1. 상태가 직선 전이뿐이라 "사람을 기다리는 중"을 표현할 수 없다. 지금 `AgentRunStatus`는 enum 선언 순서(ordinal)로 다음 상태를 정하므로, 상태를 하나 더하면 `PR_READY`의 다음이 새 상태가 되는 식으로 전이가 깨진다.
2. 사람 차례인 실행을 모아 보는 방법이 없다.

DESIGN-007의 API와 DESIGN-021의 동시성·입력 검증 규칙은 그대로 따른다. 이 문서는 달라지는 부분만 정한다.

---

## Architecture Overview

```
AgentRunController
  POST /agent-runs/{runId}/needs-human ─┐
  POST /agent-runs/{runId}/resume ──────┤   (요청을 서비스에 위임만 한다)
  GET  /agent-runs/needs-human ─────────┘
     |
     v
AgentRunService
     |
     |  사람 차례로 멈춤 (requestHuman)
     |    1. 입력 검증 (gate, reason) --------------- 실패: InvalidAgentRunRequestException (400)
     |    2. run 존재 사전 확인 ---------------------- 없음: AgentRunNotFoundException (404)
     |    3. 원자적 "있을 때만 갱신" (computeIfPresent)
     |         갱신 안에서 현재 상태 기준 gate 검사 --- 실패: InvalidAgentRunStatusTransitionException (400)
     |         status = NEEDS_HUMAN, humanWait = (gate, reason, pausedStatus=현재 상태, waitingSince=now)
     |
     |  사람 처리 후 복귀 (resume)
     |    1. run 존재 사전 확인 ---------------------- 없음: 404
     |    2. 원자적 갱신: 현재가 NEEDS_HUMAN인지 검사 -- 아니면: 400 (상태 전이 오류)
     |         status = humanWait.pausedStatus, humanWait = null
     |
     |  사람 차례 조회 (getRunsWaitingForHuman)
     |    status == NEEDS_HUMAN 만, waitingSince 오름차순, 같으면 runId 오름차순
     |
     |  기존 advanceStatus: AgentRunStatus.canTransitionTo가 NEEDS_HUMAN을 막는다 (서비스 코드 변경 없음)
     |  기존 addStepLog: humanWait를 그대로 옮겨 담는다
     |  기존 createAgentRun: 예약된 runId("needs-human") 거부 추가
     v
ConcurrentHashMap<String, AgentRun>   (인메모리, 변경 없음)

Domain
  AgentRunStatus   NEEDS_HUMAN 추가, 직선 전이 목록을 명시적으로 둔다
  HumanGate        gate별 멈출 수 있는 상태 집합
  HumanWait        멈춘 사유·단계·확인할 내용·시각 (값 객체)
  AgentRun         humanWait 필드 추가
```

`GlobalExceptionHandler`는 바꾸지 않는다. 새 오류는 기존 예외 두 개(`InvalidAgentRunRequestException`, `InvalidAgentRunStatusTransitionException`)로 표현한다.

---

## API Design

### POST /agent-runs/{runId}/needs-human

실행을 사람 차례로 멈춘다.

Request:

```json
{
  "gate": "HIGH_RISK_REVIEW",
  "reason": "workflow 권한이 바뀌어 위험 등급 HIGH. diff 전체와 규칙 준수 확인 필요"
}
```

- `gate`: `INTENT_CHECK` | `SPEC_REVIEW` | `HIGH_RISK_REVIEW` | `FIX_FAILED`, 필수
- `reason`: 사람이 확인할 내용, 필수, 공백 불가

Response 200:

```json
{
  "runId": "RUN-001",
  "issueId": "26",
  "issueTitle": "...",
  "status": "NEEDS_HUMAN",
  "humanWait": {
    "gate": "HIGH_RISK_REVIEW",
    "reason": "workflow 권한이 바뀌어 위험 등급 HIGH. diff 전체와 규칙 준수 확인 필요",
    "pausedStatus": "REVIEWING",
    "waitingSince": "2026-12-20T10:00:00Z"
  },
  "stepLogs": [],
  "createdAt": "...",
  "updatedAt": "..."
}
```

Error:

* 400 `INVALID_AGENT_RUN_REQUEST`: `gate`가 없거나 null, `reason`이 없거나 null·빈 문자열·공백뿐
* 400 `INVALID_AGENT_RUN_STATUS_TRANSITION`: 현재 상태에서 그 gate로 멈출 수 없음(이미 `NEEDS_HUMAN`, `PR_READY`, 허용되지 않은 조합)
* 404 `AGENT_RUN_NOT_FOUND`: run 없음
* 400 (본문 변환 실패): `gate`에 정의되지 않은 값. DESIGN-021과 같이 앱 전체의 본문 변환 실패 처리를 따르며 이번에 응답 코드를 정하지 않는다. 저장되지 않는다.

오류 우선순위: 입력 오류 → run 없음 → 상태 전이 오류. TASK-021의 step 추가와 같은 순서다.

### POST /agent-runs/{runId}/resume

사람이 처리한 뒤 멈췄던 단계로 돌린다. 요청 본문은 없다.

Response 200: 위와 같은 구조, `status`는 `humanWait.pausedStatus`였던 값, `humanWait`는 `null`

Error:

* 400 `INVALID_AGENT_RUN_STATUS_TRANSITION`: 현재 상태가 `NEEDS_HUMAN`이 아님 (메시지: `<현재 상태> -> RESUME`)
* 404 `AGENT_RUN_NOT_FOUND`: run 없음

### GET /agent-runs/needs-human

사람 차례인 실행만 돌려준다.

Response 200:

```json
[
  { "runId": "RUN-002", "status": "NEEDS_HUMAN", "humanWait": { "gate": "FIX_FAILED", "...": "..." }, "...": "..." },
  { "runId": "RUN-001", "status": "NEEDS_HUMAN", "humanWait": { "gate": "SPEC_REVIEW", "...": "..." }, "...": "..." }
]
```

정렬: `humanWait.waitingSince` 오름차순(오래 기다린 순), 같으면 `runId` 오름차순. 없으면 빈 배열.

Error: 없음 (500은 기존 일반 오류 처리)

### 기존 엔드포인트의 변경

* `POST /agent-runs`: `runId`가 `needs-human`이면 400 `INVALID_AGENT_RUN_REQUEST`. 그 runId는 `GET /agent-runs/{runId}`로 읽을 수 없기 때문이다.
* `POST /agent-runs/{runId}/advance`: `nextStatus`가 `NEEDS_HUMAN`이거나 현재 상태가 `NEEDS_HUMAN`이면 400 `INVALID_AGENT_RUN_STATUS_TRANSITION`. 기존 전이 검사로 처리되며 별도 분기는 없다.
* 모든 AgentRun 응답에 `humanWait` 필드가 추가된다. 사람 차례가 아니면 `null`. 필드 추가만 있으므로 기존 호출자와 호환된다.

---

## Data Model

### Entity: AgentRun (인메모리, 변경)

| Field | Type | Description |
| ----- | ---- | ----------- |
| runId | String | PK |
| issueId | String | Issue 식별자 |
| issueTitle | String | Issue 제목(선택) |
| status | AgentRunStatus | 현재 상태 |
| humanWait | HumanWait | 사람 차례 정보. `status == NEEDS_HUMAN`일 때만 값이 있고 그 밖에는 null (추가) |
| stepLogs | List\<AgentStepLog\> | step log |
| createdAt | Instant | 생성 시각 |
| updatedAt | Instant | 마지막 변경 시각 |

불변식: `status == NEEDS_HUMAN` ⇔ `humanWait != null`.

Relationships: AgentRun 1 — 0..1 HumanWait (값 객체, 포함 관계). AgentRun 1 — N AgentStepLog (기존).

### Model: HumanWait (값 객체, 추가)

| Field | Type | Constraints | Description |
| ----- | ---- | ----------- | ----------- |
| gate | HumanGate | 필수 | 멈춘 사유 |
| reason | String | 필수, 공백 불가 | 사람이 확인할 내용 |
| pausedStatus | AgentRunStatus | 필수, NEEDS_HUMAN 아님 | 멈추기 직전 상태, 복귀 대상 |
| waitingSince | Instant | 필수, 서버가 기록 | 사람 차례가 된 시각 |

Persistence: AgentRun에 포함되어 인메모리 저장

### Enum: AgentRunStatus (변경)

`PLANNING, DESIGNING, IMPLEMENTING, TESTING, REVIEWING, PR_READY, NEEDS_HUMAN`

- 직선 전이 순서는 `PLANNING → … → PR_READY`의 명시적 목록으로 정한다. ordinal에 의존하지 않는다.
- `NEEDS_HUMAN`은 직선 전이에 속하지 않는다. `next()`는 비어 있고, 어떤 상태의 `next()`도 `NEEDS_HUMAN`이 아니다.

### Enum: HumanGate (추가)

| 값 | 멈출 수 있는 상태 |
| -- | ----------------- |
| INTENT_CHECK | PLANNING |
| SPEC_REVIEW | DESIGNING |
| HIGH_RISK_REVIEW | REVIEWING |
| FIX_FAILED | TESTING, REVIEWING |

### Model: AgentRunHumanRequest (요청, 추가)

| Field | Type | Constraints | Description |
| ----- | ---- | ----------- | ----------- |
| gate | HumanGate | 필수 | 멈춤 사유 |
| reason | String | 필수, 공백 불가 | 사람이 확인할 내용 |

### Model: HumanWaitResponse (응답, 추가)

HumanWait와 같은 필드. `AgentRunResponse.humanWait`에 담긴다.

---

## Package Structure

```
com.arok2.dev_agent
 └── agentrun/
     ├── controller/
     │   └── AgentRunController          (엔드포인트 2개 POST, 1개 GET 추가)
     ├── service/
     │   └── AgentRunService             (requestHuman, resume, getRunsWaitingForHuman 추가, 생성 검증 1건 추가)
     ├── domain/
     │   ├── AgentRun                    (humanWait 추가)
     │   ├── AgentRunStatus              (NEEDS_HUMAN, 명시적 전이 목록)
     │   ├── HumanGate                   (추가)
     │   └── HumanWait                   (추가)
     └── dto/
         ├── AgentRunHumanRequest        (추가)
         ├── HumanWaitResponse           (추가)
         └── AgentRunResponse            (humanWait 추가)
```

---

## Key Design Decisions

* `NEEDS_HUMAN`을 상태로 둔다: 상태만 보고 누구 차례인지 알 수 있고, 기존 전이 검사가 사람 차례인 실행의 진행을 별도 분기 없이 막는다.
* 멈춘 단계를 기록하고 복귀 시 그 단계로 돌아간다: 사람의 처리는 "그 단계의 결과를 인정한다"는 뜻이고, 다음 단계로의 진행은 기존 전이 API가 맡는다. 단일 책임을 지키고 복귀 규칙을 하나로 만든다.
* gate와 상태의 조합을 도메인(HumanGate)에서 검사한다: ADR-008의 "사람은 정해진 곳에서만 멈춘다"를 서비스 분기가 아니라 도메인 규칙으로 둔다. 컨트롤러와 서비스는 규칙을 몰라도 된다.
* `reason`을 필수로 한다: 사람 차례 목록을 열었을 때 무엇을 봐야 하는지가 바로 보여야 사람의 주의력을 아낀다.
* 조회는 전용 경로로 둔다: 사람 차례 목록이 이 기능의 핵심 화면이므로 이름이 드러나는 경로가 낫다. 경로와 겹치는 runId는 생성 시 거부한다.
* 새 예외와 오류 코드를 만들지 않는다: 의미가 같은 기존 코드(입력 오류, 상태 전이 오류)를 쓴다. 기존 전이 오류가 400이므로 같은 400을 쓴다.
* 복귀 요청에는 본문을 두지 않는다: 처리 결과와 이력 저장은 TASK 범위 밖이다.

---

## Trade-offs

| Option | Pros | Cons | Selected |
| ------ | ---- | ---- | -------- |
| A. `NEEDS_HUMAN` 상태 + 멈춘 단계 기록 | 상태로 차례가 드러남, 기존 전이 검사가 진행을 막음 | 상태 enum과 전이 규칙을 손봐야 함 | ✅ |
| B. 상태는 그대로, `waitingForHuman` 플래그 추가 | 직선 전이 로직 불변 | 플래그가 켜진 채 전이하는 경우를 따로 막아야 함, 상태만으로 차례를 알 수 없음 | |
| C. gate별 상태(`WAITING_INTENT_CHECK` 등) 추가 | 상태 이름만으로 사유가 보임 | 상태 수가 늘고 gate가 늘 때마다 전이표가 바뀜 | |

선택 이유: A가 ADR-008의 "사람 차례를 정식 상태로 표현한다"와 맞고, 사유는 값(gate)으로 분리해 상태 수를 늘리지 않는다.

| Option | Pros | Cons | Selected |
| ------ | ---- | ---- | -------- |
| 복귀 시 멈춘 단계로 돌아감 | 규칙이 하나, 진행은 기존 전이 API | 복귀 후 전이 호출이 한 번 더 필요 | ✅ |
| 복귀 시 다음 단계로 바로 진행 | 호출 한 번 | 테스트·리뷰 단계에서 사람 처리 후 바로 PR_READY가 되는 등 gate마다 의미가 달라짐 | |

| Option | Pros | Cons | Selected |
| ------ | ---- | ---- | -------- |
| `GET /agent-runs/needs-human` | 목적이 이름에 드러남 | runId `needs-human`과 겹쳐 생성 시 거부 필요 | ✅ |
| `GET /agent-runs?status=NEEDS_HUMAN` | 경로 충돌 없음 | 일반 필터가 되어 다른 상태의 정렬 규칙도 정해야 함 | |

---

## Non-Functional Design

* 성능: 조회는 전체 맵을 훑고 정렬한다. 인메모리 실행 수가 작아 충분하다. 저장소 영속화 단계에서 인덱스를 고려한다.
* 동시성: 멈춤과 복귀는 `computeIfPresent` 안에서 현재 값을 기준으로 검사하고 새 값을 만든다(DESIGN-021과 같은 방식). 같은 실행에 대한 멈춤 요청이 겹쳐도 하나만 성공하고, 복귀와 step 추가가 겹쳐도 서로의 결과를 잃지 않는다. 갱신 함수 안에서 던진 예외는 맵 값을 바꾸지 않는다.
* 보안: 인증은 기존과 같이 없다(범위 밖). `reason`은 그대로 저장·반환하며 해석하지 않는다.
* 확장성: gate 추가는 HumanGate에 값 하나를 더하는 일로 끝난다.

---

## Implementation Guide

1. `AgentRunStatus`에 `NEEDS_HUMAN`을 마지막에 추가하고, 직선 전이 목록(`PLANNING`~`PR_READY`)을 명시적으로 둔다. `next()`는 목록 안의 다음 값, `NEEDS_HUMAN`과 `PR_READY`는 빈 값. `canTransitionTo`는 `next()`와 같을 때만 true.
2. `HumanGate` enum을 만들고 gate별 허용 상태 집합과 `canPauseAt(AgentRunStatus)`를 둔다.
3. `HumanWait` record(gate, reason, pausedStatus, waitingSince)를 domain에 만든다.
4. `AgentRun` record에 `humanWait`를 추가하고, `new AgentRun(...)`을 쓰는 서비스의 기존 갱신 코드(전이, step 추가)가 `humanWait`를 그대로 옮기게 한다.
5. dto에 `AgentRunHumanRequest`, `HumanWaitResponse`를 만들고 `AgentRunResponse`에 `humanWait`를 추가한다. `toResponse`에서 null이면 null로 변환한다.
6. `AgentRunService`
   - `createAgentRun`: 기존 공백 검증 뒤에 `runId`가 `needs-human`이면 `InvalidAgentRunRequestException`.
   - `requestHuman(runId, request)`: gate null, reason 공백 검증 → `findAgentRun` → `computeIfPresent` 안에서 `gate.canPauseAt(current.status())`가 false면(현재가 NEEDS_HUMAN, PR_READY 포함) `InvalidAgentRunStatusTransitionException(current, "NEEDS_HUMAN")`; 통과하면 status `NEEDS_HUMAN`, humanWait 기록. null 결과면 `AgentRunNotFoundException`.
   - `resume(runId)`: `findAgentRun` → `computeIfPresent` 안에서 현재가 NEEDS_HUMAN이 아니면 `InvalidAgentRunStatusTransitionException(current, "RESUME")`; 맞으면 status를 pausedStatus로, humanWait null.
   - `getRunsWaitingForHuman()`: status가 NEEDS_HUMAN인 값만, waitingSince → runId 순 정렬.
7. `AgentRunController`에 세 엔드포인트를 추가한다. `GET /needs-human`은 `/{runId}`보다 구체적인 경로라 Spring이 먼저 매칭한다. 컨트롤러에는 위임 외 로직을 두지 않는다.
8. 테스트
   - `AgentRunServiceTest`: 네 허용 조합(파라미터화), 비허용 조합과 값 불변, 이미 대기 중·PR_READY, 입력 오류(gate null, reason null·빈·공백)와 우선순위, 복귀 후 다음 전이 성공, 대기 아닌 복귀 거부, advance로 NEEDS_HUMAN 지정·대기 중 advance 거부, 대기 중 step 추가 허용과 humanWait 유지, 조회 필터와 정렬, 예약 runId 거부.
   - `AgentRunServiceConcurrencyTest`: 같은 run 멈춤 동시 요청 → 정확히 1건 성공; 복귀와 step 추가 동시 → 둘 다 반영.
   - `AgentRunControllerTest`: 세 엔드포인트의 200·400·404 응답 코드, 오류 코드, `humanWait` JSON 구조, 기존 응답에 `humanWait: null`.
9. README의 AgentRun API 표와 설명, `docs/architecture/architecture.md`의 AgentRun 상태 설명에 `NEEDS_HUMAN`, gate 표, 새 엔드포인트를 반영한다.
