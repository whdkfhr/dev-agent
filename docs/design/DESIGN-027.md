# DESIGN-027

## Overview

TASK-027에 대한 설계다. ADR-008 3.2~3.4를 구현한다.

- 위험 등급은 PR의 변경 파일 목록으로 정하는 결정적 규칙이 하한이고, AI 리뷰어의 `## Risk Escalation`은 올리기만 한다.
- 등급 결정과 라벨 결정은 한 곳(분류 스크립트)에만 둔다. 워크플로는 스크립트 결과를 그대로 쓰고, Spring 서버는 결과를 저장만 한다. 규칙이 두 곳에 있으면 서로 어긋나기 때문이다.
- Reviewer 워크플로는 머지하지 않는다. 승인 + LOW에는 `auto-merge-eligible`, 승인 + MEDIUM·HIGH에는 `needs-human`을 붙인다.

에이전트 워크플로는 현재 모두 비활성 상태다. 이 설계는 워크플로 정의를 바꾸지만 활성 상태는 바꾸지 않는다.

---

## Architecture Overview

```
reviewer.yml (pull_request: opened, synchronize — 트리거와 권한은 변경 없음)
  (job) concurrency: reviewer-<PR 번호>, cancel-in-progress — 새 커밋이 이전 실행을 취소해
                                         이전 결과가 새 결과 뒤에 라벨을 붙이지 못한다
  0. Clear previous risk labels [추가]  첫 단계, API key와 상관없이 실행. PR에 실제로 붙은 risk:*,
                                         auto-merge-eligible, needs-human만 제거. API 오류는 단계 실패 →
                                         리뷰를 건너뛰고 8단계가 risk:high, needs-human 부여
  1. Get PR diff                        (기존)
  2. Get changed files  [추가]           gh api pulls/{n}/files --paginate → filename, previous_filename
                                         실패하거나 파일 수가 이벤트의 changed_files와 다르면(3000개 상한 포함)
                                         빈 파일 → 분류에서 HIGH
  3. Resolve TASK / Call Claude          (기존, 프롬프트는 reviewer.md: Risk Escalation 섹션 요구)
  4. Classify risk      [추가]           python3 .github/scripts/classify_risk.py
                                           --files /tmp/changed_files.txt --review /tmp/review_result.txt
                                         → /tmp/risk.json {final, path_tier, escalation, reasons, labels}
                                         스크립트 실패 시 final=HIGH 로 대체 JSON 작성
  5. Post review comment (변경)           리포트 뒤에 "Risk Tier" 블록 추가
  6. Register Review    (변경)           POST /reviews 에 riskLevel, riskReasons 추가 (non-blocking 유지)
  7. Apply labels       (변경, 기존 "Approve or Request Changes" 대체)
       안내 댓글 → REJECTED면 Self-Healing 트리거(review_failed)를 라벨보다 먼저 → risk.json의 labels 부여
       머지 명령 없음
  8. Fail closed [추가]  if: failure() — auto-merge-eligible, risk:low, risk:medium 제거 시도(실패 무시) 후
                         risk:high, needs-human 부여와 안내 댓글

failure-analyzer.yml: 한도 초과 시 fix_failed 를 붙인 뒤 별도 호출로 needs-human 추가
                      (needs-human 라벨이 없어도 fix_failed와 안내 댓글은 유지, 경고만 남김)
setup-labels.yml:     risk:low, risk:medium, risk:high, auto-merge-eligible, needs-human 정의 추가

classify_risk.py (표준 라이브러리만)
  classify_paths(paths) → (path_tier, reasons)
  parse_escalation(review_text) → NONE | MEDIUM | HIGH
  final_tier(path_tier, escalation) → max
  decide_labels(result, final) → [labels]
  main(): 파일 읽기 → 위 함수 → JSON 출력

Spring (Layered, 기존 패턴)
  ReviewController  (변경 없음: 위임)
  ReviewService     riskLevel 문자열 검증·변환, riskReasons 저장
  Review / ReviewCreateRequest / ReviewResponse  riskLevel, riskReasons 추가
  RiskLevel enum    LOW, MEDIUM, HIGH
  GlobalExceptionHandler  InvalidReviewRequestException → 400 INVALID_REVIEW_REQUEST
```

---

## API Design

### POST /reviews (변경)

Request:

```json
{
  "reviewId": "REVIEW-027-31",
  "implId": "IMPL-027",
  "taskId": "TASK-027",
  "status": "APPROVED",
  "comments": ["..."],
  "riskLevel": "HIGH",
  "riskReasons": ["HIGH: .github/workflows/reviewer.yml (워크플로·실행 스크립트)"]
}
```

- `riskLevel`: 선택. `LOW` | `MEDIUM` | `HIGH`. 대소문자를 구분한다.
- `riskReasons`: 선택. 없거나 null이면 빈 목록으로 저장한다.

Response 201:

```json
{
  "reviewId": "REVIEW-027-31",
  "implId": "IMPL-027",
  "taskId": "TASK-027",
  "status": "APPROVED",
  "comments": ["..."],
  "riskLevel": "HIGH",
  "riskReasons": ["HIGH: .github/workflows/reviewer.yml (워크플로·실행 스크립트)"],
  "createdAt": "2026-12-20T10:00:00Z"
}
```

`riskLevel`이 없던 요청의 응답은 `"riskLevel": null`, `"riskReasons": []`이다.

Error:

* 400 `INVALID_REVIEW_REQUEST`: `riskLevel`이 `LOW`, `MEDIUM`, `HIGH`가 아닌 문자열(빈 문자열, 공백, 소문자 포함). 저장하지 않는다.
* 400 `INVALID_REVIEW_REQUEST`: `riskReasons`에 null 원소가 있음. 저장하지 않는다.
* 409 `DUPLICATE_REVIEW`: 기존과 같음
* 500: 기존 일반 오류 처리

입력 검증이 중복 검사보다 먼저다.

### GET /reviews, GET /reviews/{reviewId}, GET /reviews/by-impl/{implId} (응답 변경)

Response 200: 위 응답 구조에 `riskLevel`, `riskReasons`가 추가된다. 오류는 기존과 같다(404 `REVIEW_NOT_FOUND`).

### 분류 스크립트 CLI (워크플로 내부 인터페이스)

```
python3 .github/scripts/classify_risk.py --files <path> [--review <path>] [--result APPROVED|REJECTED]
```

- `--files`: 한 줄에 경로 하나. 빈 줄은 무시. 파일이 없거나 읽을 수 없으면 빈 목록으로 본다.
- `--review`: 리뷰 리포트. 없으면 상향 없음. `--result`가 없으면 리포트에서 `APPROVED`로 시작하는 줄이 있을 때 APPROVED, 아니면 REJECTED(기존 워크플로의 판정 방식과 같음).

출력(stdout, JSON):

```json
{
  "final": "HIGH",
  "path_tier": "MEDIUM",
  "escalation": "HIGH",
  "result": "APPROVED",
  "reasons": ["MEDIUM: src/main/java/.../FooService.java (제품 코드)", "ESCALATION HIGH: 권한 검사 제거"],
  "labels": ["risk:high", "needs-human"]
}
```

종료 코드 0. 인자 오류는 2(argparse 기본).

---

## Data Model

### Entity: Review (인메모리, 변경)

| Field | Type | Description |
| ----- | ---- | ----------- |
| reviewId | String | PK |
| implId | String | 구현 ID |
| taskId | String | TASK ID |
| status | String | APPROVED / REJECTED (기존과 같이 검증하지 않음) |
| comments | List\<String\> | 리포트 줄 |
| riskLevel | RiskLevel | 최종 위험 등급, 선택 (추가) |
| riskReasons | List\<String\> | 등급 이유, 없으면 빈 목록 (추가) |
| createdAt | Instant | 생성 시각 |

Relationships: 없음 (기존과 같이 implId, taskId 문자열로만 참조)

### Enum: RiskLevel (추가)

`LOW`, `MEDIUM`, `HIGH` — 순서가 위험의 크기다.

### Model: ReviewCreateRequest (변경)

| Field | Type | Constraints | Description |
| ----- | ---- | ----------- | ----------- |
| riskLevel | String | 선택, `LOW`/`MEDIUM`/`HIGH` | 문자열로 받아 서비스에서 검증한다 |
| riskReasons | List\<String\> | 선택 | 등급 이유 |

기존 다섯 필드는 그대로다. 기존 다섯 인자 생성자를 유지해 호출자 호환을 지킨다.

### Model: 분류 결과 (스크립트 출력)

| Field | Type | Description |
| ----- | ---- | ----------- |
| final | string | LOW / MEDIUM / HIGH |
| path_tier | string | 경로 규칙 등급 |
| escalation | string | NONE / MEDIUM / HIGH |
| result | string | APPROVED / REJECTED |
| reasons | string[] | 등급 이유 |
| labels | string[] | 붙일 라벨 |

Persistence: 없음 (워크플로 실행 중 `/tmp/risk.json`)

### 경로 규칙 (ADR-008 3.2)

경로는 저장소 루트 기준 상대 경로이며 `/`로 구분한다. 앞의 `./`는 지운다.

| 등급 | 규칙 | 이유 표기 |
| ---- | ---- | --------- |
| HIGH | `/`로 시작하거나 `..` 조각이 있음 | 정규화할 수 없는 경로 |
| HIGH | 소문자로 바꾼 경로가 `.github/`로 시작 | 워크플로·실행 스크립트 |
| HIGH | 소문자로 비교해 파일명이 `agents.md`, `claude.md`, `claude.local.md`(위치 무관), 경로 조각에 `.claude`가 있음(위치 무관), 경로가 `docs/decisions/adr/`로 시작 | 헌법·에이전트·결정 기록 (하위 디렉터리의 지시 파일도 에이전트가 읽음, 대소문자를 구분하지 않는 파일 시스템 대비) |
| HIGH | `build.gradle`, `settings.gradle`, `gradlew`, `gradlew.bat`, `gradle/`로 시작, `Procfile`, `Dockerfile`, `src/main/resources/`로 시작, `services/<name>/pyproject.toml`, `services/<name>/uv.lock`, `services/<name>/Dockerfile` | 빌드·의존성·런타임·배포 |
| HIGH | `src/main/`로 시작하면서 파일명이 `Status.java`로 끝남, 경로 조각에 `config`가 있음, 경로(소문자)에 `security` 또는 `auth`가 들어감 | 상태 전이·설정·권한 |
| LOW | `docs/`로 시작(ADR 제외), `README.md`, `services/<name>/README.md`, `src/test/`로 시작, `services/<name>/tests/`로 시작 | 문서·테스트 |
| MEDIUM | 그 밖의 모든 경로 | 제품 코드 또는 분류되지 않은 경로 |

HIGH 규칙을 LOW 규칙보다 먼저 본다.

### 라벨 결정 (ADR-008 3.4)

| result | final | labels |
| ------ | ----- | ------ |
| APPROVED | LOW | `risk:low`, `auto-merge-eligible` |
| APPROVED | MEDIUM | `risk:medium`, `needs-human` |
| APPROVED | HIGH | `risk:high`, `needs-human` |
| REJECTED | LOW / MEDIUM / HIGH | `risk:<final>` |

---

## Package Structure

```
com.arok2.dev_agent
 ├── review/
 │   ├── domain/   Review (변경), RiskLevel (추가)
 │   ├── dto/      ReviewCreateRequest (변경), ReviewResponse (변경)
 │   └── service/  ReviewService (변경)
 └── common/exception/
     ├── InvalidReviewRequestException (추가)
     └── GlobalExceptionHandler (매핑 1개 추가)

.github/
 ├── scripts/
 │   ├── classify_risk.py        (추가)
 │   └── test_classify_risk.py   (추가, unittest)
 └── workflows/
     ├── reviewer.yml            (변경)
     ├── failure-analyzer.yml    (변경)
     └── setup-labels.yml        (변경)

.claude/
 ├── agents/reviewer.md              (Risk Escalation 섹션 추가)
 └── validators/review-validator.md  (Risk Escalation 필수 항목 추가)
```

---

## Key Design Decisions

* 등급의 하한은 경로 규칙이 정한다: 같은 입력에 같은 결과가 나와야 사람이 규칙을 믿고 검토 깊이를 줄일 수 있다.
* AI 리뷰어는 올리기만 한다: AI 오판의 최악의 결과를 "사람이 한 번 더 보는 것"으로 제한한다.
* 등급과 라벨 결정은 스크립트 한 곳에만 둔다: 서버와 워크플로에 같은 규칙을 두면 어긋난다. 서버는 기록만 한다.
* 서버가 분류하지 않는다: 서버(`SERVER_URL`) 호출은 지금도 실패해도 넘어가는(non-blocking) 단계다. 머지 판단을 서버 가용성에 묶지 않는다.
* 실패는 HIGH로 닫는다: 파일 목록 수집 실패, 빈 목록, 스크립트 실패 모두 사람이 보게 한다.
* 이름 변경은 양쪽 경로를 본다: `.github/x.yml`을 `docs/x.md`로 옮기는 변경이 LOW가 되지 않게 한다.
* 다시 리뷰할 때 이전 라벨을 첫 단계에서 지운다: 뒤 단계가 실패하거나 API key가 없어 건너뛰어도 새 커밋에 이전의 `auto-merge-eligible`이 남지 않는다. 실패하면 `if: failure()` 단계가 `risk:high`, `needs-human`을 붙인다.
* Self-Healing 트리거를 라벨 부여보다 먼저 둔다: 새 라벨이 저장소에 아직 없어도 반려 흐름이 막히지 않는다.
* `riskLevel`은 문자열로 받아 서비스에서 검증한다: enum 필드의 본문 변환 실패는 지금 500으로 처리되므로, 잘못된 값을 400으로 돌려주려면 서비스 검증이 필요하다.
* 분류 스크립트의 테스트는 unittest로 둔다: 새 의존성을 들이지 않고 `python3`만으로 실행된다.

---

## Trade-offs

| Option | Pros | Cons | Selected |
| ------ | ---- | ---- | -------- |
| A. 경로 규칙 하한 + AI 상향만 | 결정적, 사람을 건너뛰는 오판을 막음 | 경로 규칙 유지 비용 | ✅ |
| B. AI가 등급 결정 | 의미까지 판단 | 비결정적, 프롬프트·diff 내용으로 낮아질 수 있음 | |
| C. 경로 규칙만 | 가장 단순 | 의미상 위험한 제품 코드 변경을 놓침 | |

| Option | Pros | Cons | Selected |
| ------ | ---- | ---- | -------- |
| 분류를 Python 스크립트에 | 워크플로가 서버 없이 결정, 표준 라이브러리 테스트 | 서버와 언어가 다름 | ✅ |
| 분류를 Spring 서비스에(API 호출) | Java 테스트로 묶임 | 머지 판단이 서버 가용성에 묶임, 지금 서버 호출은 non-blocking | |
| 분류를 셸(bash) 안에 | 파일 하나 | 테스트하기 어려움 | |

| Option | Pros | Cons | Selected |
| ------ | ---- | ---- | -------- |
| `riskLevel` 문자열 + 서비스 검증 | 잘못된 값이 400 | 변환 코드가 필요 | ✅ |
| `riskLevel` enum 필드 | 코드가 짧음 | 잘못된 값이 기존 일반 오류 처리로 500 | |

---

## Non-Functional Design

* 성능: 분류는 파일 수에 비례하며 PR당 수 밀리초다. 파일 목록은 `--paginate`로 전부 가져온다. 리뷰 diff가 8000자에서 잘리는 기존 동작은 분류에 영향을 주지 않는다.
* 보안: 워크플로의 권한(`contents: read`, `pull-requests: write`, `issues: write`), 트리거, secret을 늘리지 않는다. PR 제목 등 사용자 입력을 셸에 직접 넣는 부분은 새로 만들지 않고, 스크립트 입력은 파일로 넘긴다.
* 확장성: 규칙 추가는 스크립트의 규칙 표 한 줄과 테스트 한 줄이다. 실제 자동 머지는 ADR-008 3.4의 조건이 갖춰진 뒤 라벨을 트리거로 붙일 수 있다.

---

## Implementation Guide

1. `.github/scripts/classify_risk.py`
   - 등급 상수와 순서(LOW < MEDIUM < HIGH), 위 경로 규칙 표를 함수로 구현한다. 경로 정규화(`./` 제거, 앞뒤 공백 제거)를 먼저 한다.
   - `classify_paths`: 빈 목록이면 `("HIGH", ["HIGH: 변경 파일 목록이 비어 있거나 가져오지 못함"])`. 각 파일의 등급과 이유를 모으고 최댓값을 등급으로, 최댓값과 같은 등급의 파일 이유를 reasons로 돌려준다.
   - `parse_escalation`: `## Risk Escalation` 제목 다음의 첫 비어 있지 않은 줄을 읽는다. 첫 단어가 `NONE`/`MEDIUM`/`HIGH`(앞뒤 공백·백틱·굵게 표시·`:`·`-`·`|`·`[]`·`,`·`.` 허용, 대소문자 무시)가 아니면 NONE. 사유는 같은 줄의 나머지와 그 다음 비어 있지 않은 줄들(다음 `##` 전까지)이다.
   - `final_tier`, `decide_labels`, `main`(argparse, JSON 출력).
2. `.github/scripts/test_classify_risk.py`: unittest로 경로 표 각 행, 혼합, 빈 목록, `./` 정규화, 이름 변경(양쪽 경로), 상향 결합(올림·내리지 않음·누락·잘못된 값), 라벨 표 6조합, CLI 실행(임시 파일)을 검증한다. 실행: `python3 -m unittest discover -s .github/scripts -p 'test_*.py'`.
3. `reviewer.yml`
   - Call Claude 앞에 "Get changed files" 단계: `gh api "repos/${{ github.repository }}/pulls/<n>/files" --paginate --jq '.[] | .filename, (.previous_filename // empty)' > /tmp/changed_files.txt || : > /tmp/changed_files.txt`.
   - Call Claude 뒤에 "Classify risk" 단계: 스크립트 실행, 실패 시 `{"final":"HIGH",...,"labels":["risk:high", (APPROVED면) "needs-human"]}`를 쓰는 대체 경로. `RISK_FINAL`을 `GITHUB_ENV`에 기록.
   - 리뷰 댓글에 Risk Tier 블록(final, path_tier, escalation, reasons)을 붙인다.
   - 서버 등록 jq에 `riskLevel`, `riskReasons`를 `/tmp/risk.json`에서 넣는다.
   - "Approve or Request Changes"를 "Apply risk labels and route"로 바꾼다: `risk:low`, `risk:medium`, `risk:high`, `auto-merge-eligible`, `needs-human`을 각각 `gh pr edit --remove-label ... || true`로 지운 뒤 `labels`를 `--add-label`로 붙인다. APPROVED면 등급별 안내 댓글, REJECTED면 기존 댓글과 `review_failed` 트리거를 그대로 둔다. `gh pr merge`는 쓰지 않는다.
4. `failure-analyzer.yml`: 한도 초과 분기에서 `--add-label "fix_failed" --add-label "needs-human"`. 댓글에 사람 차례임을 한 줄 더한다.
5. `setup-labels.yml`: 새 라벨 다섯 개를 정의한다.
6. `.claude/agents/reviewer.md`: STRICT FORMAT에 `## Risk Escalation` 섹션(값과 사유), Rules에 "등급을 올릴 수만 있다, 올릴 때는 사유 필수, 올려야 하는 예시(검증·권한 검사 제거, 상태 전이 변경, 데이터 삭제, 외부 호출 추가)", Failure Conditions에 섹션 누락·잘못된 값·사유 없는 상향을 추가한다.
7. `.claude/validators/review-validator.md`: Required Fields와 FAIL 조건, 보고 형식에 같은 항목을 추가한다.
8. Spring
   - `RiskLevel` enum, `InvalidReviewRequestException`, 핸들러 매핑(400 `INVALID_REVIEW_REQUEST`).
   - `Review`, `ReviewResponse`에 `riskLevel`(RiskLevel), `riskReasons`(List\<String\>) 추가.
   - `ReviewCreateRequest`에 `riskLevel`(String), `riskReasons` 추가, 기존 다섯 인자 생성자 유지.
   - `ReviewService.createReview`: 중복 검사 전에 `riskLevel` 변환(null → null, 정확히 일치하는 이름만 허용, 그 밖에는 예외). `riskReasons` null → 빈 목록, 그 밖에는 불변 복사.
   - 테스트: 서비스(등급 저장, 없음, 잘못된 값들, 검증이 중복보다 먼저), 컨트롤러(등급 포함 201과 조회, 없는 경우 null·빈 목록, 잘못된 값 400).
9. README와 `docs/architecture/architecture.md`: 위험 등급 표, 라벨 흐름(Label State Machine에 새 라벨), 사람이 멈추는 지점 표, 분류 스크립트 테스트 명령, 자동 머지를 아직 켜지 않은 이유와 켜기 위한 조건을 적는다. Reviewer 행의 "auto-merge" 설명을 바로잡는다.
10. 검증: `./gradlew test`, 분류 스크립트 unittest, 워크플로 YAML 파싱(가능하면 actionlint).
