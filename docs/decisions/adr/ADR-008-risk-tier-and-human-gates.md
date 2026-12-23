# ADR-008: PR 위험 등급과 사람이 멈추는 지점

## 1. Status

Accepted

* 날짜: 2026-12-23

Accepted로 바뀌는 시점과 조건은 ADR-006 3.6을 따른다.

---

## 2. Context

- 에이전트가 만드는 PR과 실행이 늘면 병목은 코드 생성이 아니라 사람의 리뷰와 주의력이다. 모든 PR을 같은 깊이로 보면 사람이 감당할 수 있는 양이 곧 파이프라인의 처리량이 된다.
- 지금 Reviewer의 판정은 APPROVED / REJECTED 둘뿐이다. 문서 한 줄 수정과 워크플로 권한 변경이 같은 APPROVED로 나온다.
- `.github/workflows/reviewer.yml`은 APPROVED면 변경 내용과 상관없이 `gh pr merge --squash --auto`를 시도한다. 저장소 설정이 `allow_auto_merge=false`이고 develop에 브랜치 보호와 필수 체크가 없어 실제로는 실패하고 "직접 머지" 댓글로 떨어지지만, 설정이 켜지는 순간 게이트 자체를 바꾸는 PR도 사람 확인 없이 머지될 수 있다.
- 사람이 개입해야 하는 지점이 어디인지 규칙으로 정해져 있지 않다. Self-Healing이 3회를 넘기면 `fix_failed` 라벨과 댓글이 붙을 뿐, 사람 차례인 일을 모아 볼 방법이 없다.
- AgentRun 상태는 PLANNING → DESIGNING → IMPLEMENTING → TESTING → REVIEWING → PR_READY의 직선 전이만 있어 "사람을 기다리는 중"을 표현할 수 없다.
- 현재 Agent 워크플로(Planner, Architect, Implementer, Reviewer, Failure Analyzer, Fix)는 모두 수동으로 비활성화되어 있고, 워크플로는 AgentRun API를 호출하지 않는다.

---

## 3. Decision

### 3.1 원칙

사람은 정해진 네 지점에서만 멈춘다. 의도 확인, 스펙 검수, 위험 높은 변경의 리뷰, 자동 수정 한도 초과다. 그 밖의 진행은 시스템이 넘긴다.

사람이 멈출지를 정하는 판단은 AI에게 맡기지 않는다. 위험 등급의 하한은 변경 경로로 결정적으로 정하고, AI 리뷰어는 등급을 올릴 수만 있다.

### 3.2 위험 등급

PR의 변경 파일 목록으로 등급을 정한다. 이름이 바뀐 파일은 이전 경로와 새 경로를 모두 본다. 파일 하나라도 HIGH 규칙에 해당하면 HIGH, 모든 파일이 LOW 규칙에 해당하면 LOW, 그 밖에는 MEDIUM이다.

| 등급 | 경로 | 이유 |
| ---- | ---- | ---- |
| HIGH | `.github/**` (대소문자 무시) | 워크플로, 실행 스크립트, 권한, 트리거, 라벨 전이 |
| HIGH | 위치와 상관없이 `AGENTS.md`, `CLAUDE.md`, `CLAUDE.local.md`, `.claude/` 아래 파일, 그리고 `docs/decisions/adr/**` (모두 대소문자 무시) | 헌법, 에이전트 프롬프트와 설정, validator, 결정 기록. 게이트 자체. 하위 디렉터리의 지시 파일도 에이전트가 읽는다 |
| HIGH | `build.gradle`, `settings.gradle`, `gradlew`, `gradlew.bat`, `gradle/**`, `Procfile`, `Dockerfile`, `src/main/resources/**`, `services/*/pyproject.toml`, `services/*/uv.lock`, `services/*/Dockerfile` | 빌드, 의존성, 런타임, 배포 구성 |
| HIGH | `src/main/**/*Status.java`, `src/main/**/config/**`, 경로에 `security` 또는 `auth`가 들어간 `src/main/**` | 상태 전이, 설정, 권한 |
| HIGH | `/`로 시작하거나 `..` 조각이 있는 경로 | 정규화할 수 없는 경로 |
| LOW | `docs/**`(ADR 제외), `README.md`, `services/*/README.md`, `src/test/**`, `services/*/tests/**` | 실행물이 바뀌지 않는 문서와 테스트 |
| MEDIUM | 위에 해당하지 않는 모든 경로(`src/main/**`, `services/*/src/**` 등) | 제품 로직 |

판단에 실패하면 HIGH로 본다(fail-closed). 변경 파일 목록을 가져오지 못한 경우, 목록이 비어 있는 경우, 목록의 파일 수가 PR의 변경 파일 수와 다른 경우(GitHub API의 3000개 상한 포함), 분류 단계가 실패한 경우가 해당한다.

다시 리뷰할 때는 이전 리뷰의 위험·결정 라벨을 워크플로의 첫 단계에서 지운다. 지우다가 오류가 나면 리뷰를 건너뛰고, 리뷰 워크플로가 중간에 실패하면 `risk:high`와 `needs-human`을 붙인다. 같은 PR의 리뷰는 한 번에 하나만 실행하고, 새 커밋이 오면 이전 실행을 취소한다. 이전 실행의 `auto-merge-eligible`이 새 커밋에 남거나 새 결과 뒤에 붙는 일이 없어야 한다.

변경 크기(줄 수)는 이번 기준에 넣지 않는다. 경로 기준이 실제로 어떻게 분류되는지 기록이 쌓인 뒤 별도 결정으로 다룬다.

### 3.3 AI 리뷰어의 등급 상향

Reviewer 리포트에 `## Risk Escalation` 섹션을 둔다. 값은 `NONE`, `MEDIUM`, `HIGH` 중 하나이고, `NONE`이 아니면 사유를 적는다.

- 최종 등급은 경로 등급과 상향 값 중 높은 쪽이다.
- Reviewer는 등급을 낮출 수 없다. `LOW` 값은 정의하지 않는다.
- 섹션이 없거나 값이 잘못되면 `NONE`으로 본다. 경로 등급이 하한으로 남으므로 안전 쪽으로 기운다. 형식 위반 자체는 `review-validator.md`가 INVALID로 다룬다.

### 3.4 등급에 따른 다음 단계

| 리뷰 결과 | 최종 등급 | 라벨 | 사람이 할 일 |
| --------- | --------- | ---- | ------------ |
| APPROVED | LOW | `risk:low`, `auto-merge-eligible` | 이번 단계에서는 사람이 머지한다. 내용 검토 없이 결과만 확인해도 되는 대상이라는 표시다 |
| APPROVED | MEDIUM | `risk:medium`, `needs-human` | 의도와 설계가 TASK·DESIGN과 맞는지 확인하고 머지 |
| APPROVED | HIGH | `risk:high`, `needs-human` | diff 전체와 규칙 준수를 확인하고 머지 |
| REJECTED | 모두 | `risk:*` | 기존 Self-Healing 흐름(`review_failed`)을 따른다 |

`reviewer.yml`의 무조건 자동 머지 시도는 없앤다. 에이전트와 워크플로는 이번 결정으로 머지하지 않는다.

실제 자동 머지는 다음이 모두 갖춰진 뒤 별도 ADR로 켠다.

- develop 브랜치 보호와 필수 체크(`./gradlew test`, log-analyzer `pytest`)
- Reviewer가 에이전트 PR에서 실제로 실행되는 트리거(지금은 `GITHUB_TOKEN`으로 만든 PR이 `pull_request` 워크플로를 실행하지 않는다)
- LOW로 분류된 PR의 실제 기록 검토

### 3.5 사람이 멈추는 지점 (human gate)

| 지점 | 코드 | 멈추는 단계 | 사람이 확인할 것 |
| ---- | ---- | ----------- | ---------------- |
| 의도 확인 | `INTENT_CHECK` | PLANNING | TASK가 Issue의 의도와 맞는가 |
| 스펙 검수 | `SPEC_REVIEW` | DESIGNING | DESIGN이 받아들일 만한가 |
| 위험 높은 리뷰 | `HIGH_RISK_REVIEW` | REVIEWING | 3.4에서 `needs-human`이 붙은 변경 |
| 자동 수정 한도 초과 | `FIX_FAILED` | TESTING, REVIEWING | Self-Healing 3회 실패의 원인 |

- AgentRun에 `NEEDS_HUMAN` 상태를 둔다. 위 표의 조합에서만 들어갈 수 있고, 사람이 처리하면 멈췄던 단계로 돌아간다. 그 밖의 조합은 거부한다.
- 사람 차례인 실행만, 오래 기다린 순서로 조회하는 API를 둔다.
- GitHub 쪽 신호는 `needs-human` 라벨이다. 3.4의 경우와 `fix_failed`가 붙는 경우에 함께 붙는다.
- 의도 확인과 스펙 검수는 이번에는 AgentRun 모델과 문서에만 정의한다. Planner → Architect → Implementer의 자동 라벨 연결은 바꾸지 않는다. 이 두 지점에서 워크플로가 실제로 멈추게 하는 일은 트리거 변경이므로 별도 결정으로 다룬다.

### 3.6 반영 위치

구현은 전체 게이트로 진행한다.

- Issue #26 (AgentRun `NEEDS_HUMAN`): `src/` AgentRun 도메인과 API, README, `docs/architecture/architecture.md`
- Issue #27 (위험 등급): `.github/scripts/` 분류 스크립트와 테스트, `reviewer.yml`, `failure-analyzer.yml`, `setup-labels.yml`, `.claude/agents/reviewer.md`, `.claude/validators/review-validator.md`, `src/` Review 도메인, README, `docs/architecture/architecture.md`

TASK 파일의 상태 머신(`AGENTS.md` §12.4)과 GATE 0~4는 바꾸지 않는다.

---

## 4. Alternatives Considered

### LLM 리뷰어가 등급을 직접 정함

* 장점: diff의 의미까지 보고 판단할 수 있다.
* 단점: 같은 변경에 다른 등급이 나올 수 있고, 프롬프트나 diff 내용으로 등급이 낮아질 수 있다. 사람을 부를지 말지를 확률적 판단에 맡기게 된다.

### 경로 규칙만 사용

* 장점: 가장 단순하고 결정적이다.
* 단점: 경로는 평범해도 의미상 위험한 변경(예: 서비스 코드 안의 권한 검사 제거)을 놓친다. 3.3의 상향으로 보완한다.

### 두 단계(LOW / HIGH)

* 장점: 라우팅이 단순하다.
* 단점: 제품 로직 변경과 게이트 변경이 같은 깊이의 검토를 요구하게 된다. 사람이 볼 범위를 나누는 것이 이 결정의 목적이다.

### 이번에 LOW 자동 머지를 실제로 켬

* 장점: 사람의 작업이 바로 줄어든다.
* 단점: 브랜치 보호와 필수 체크가 없어 테스트를 거치지 않은 머지가 가능하다. 에이전트 PR에서 Reviewer가 실행되지 않는 문제도 먼저 풀어야 한다.

### `NEEDS_HUMAN`을 상태 대신 별도 플래그로 둠

* 장점: 직선 전이 로직을 건드리지 않는다.
* 단점: 상태만 보고 누구 차례인지 알 수 없고, 플래그가 켜진 채로 다음 단계로 전이하는 경우를 따로 막아야 한다.

---

## 5. Rationale

사람의 주의력은 늘릴 수 없는 자원이다. 사람이 멈추는 곳을 미리 정해 두면, 그 밖의 모든 진행은 사람을 기다리지 않아도 된다는 뜻이 된다. 반대로 정해 둔 곳에서는 시스템이 반드시 멈춘다.

등급의 하한을 결정적 규칙으로 두고 AI에게는 상향만 허용하면, AI의 오판이 일으킬 수 있는 결과는 "사람이 불필요하게 한 번 더 보는 것"으로 제한된다. 사람을 건너뛰는 방향의 오판은 규칙이 막는다.

자동 머지를 미루는 이유는 판단의 근거(테스트 통과, 리뷰 실행)가 아직 강제되지 않기 때문이다. 근거 없이 자동화를 넓히기보다, 이번에는 대상을 표시해 기록을 쌓는다.

---

## 6. Consequences

### Positive

* 사람이 봐야 할 PR과 실행이 라벨과 API로 드러난다.
* 게이트·워크플로·빌드를 바꾸는 PR은 항상 사람 확인을 거친다.
* 현재의 "APPROVED면 모두 자동 머지 시도"가 없어져, 설정 변경만으로 위험한 머지가 일어날 여지가 사라진다.

### Negative

* 경로 규칙이 잘못되면 위험한 변경이 LOW로 분류될 수 있다. LOW 경로를 문서와 테스트로 좁게 잡아 이 위험을 줄인다.
* 이번 단계에서는 LOW도 사람이 머지하므로 사람의 작업이 바로 줄지는 않는다. 줄어드는 것은 검토의 깊이다.
* AgentRun의 `NEEDS_HUMAN`과 GitHub의 `needs-human` 라벨은 아직 연결되지 않는다. 워크플로가 AgentRun을 기록하게 되기 전까지 두 신호는 따로 관리된다.
* AgentRun은 인메모리 저장이라 서버를 재시작하면 사람 차례 목록이 사라진다.
* 워크플로가 비활성 상태라 라벨 흐름은 실제 실행으로 검증되지 않는다.
* 분류 스크립트와 Reviewer 프롬프트는 PR 쪽 코드로 실행된다. 분류 스크립트를 고친 PR은 자기 등급을 스스로 정할 수 있으므로, 경로 규칙의 HIGH는 기준 브랜치의 스크립트로 분류하기 전까지 보장되지 않는다. 자동 머지를 켜기 전에 기준 브랜치의 스크립트로 분류하도록 바꾼다.
* 새 라벨은 머지 후 `Setup Labels` 워크플로를 실행해야 생긴다. 라벨이 없으면 라벨 부여가 실패하고 실패 처리 단계로 넘어간다. 반려 시의 Self-Healing 트리거는 라벨 부여보다 먼저 실행한다.

---

## 7. Related Decisions

* ADR-003
* ADR-004
* ADR-006

---

## 8. Notes

* Issue: #25
* 구현 Issue: #26, #27

### 승인 기록

* 일시: 2026-12-23 14:41 UTC
* 승인자: arok2 (저장소 소유자)
* 대상 커밋: `188232afdf0cccc825eddd9c05a20ca70e13cab5`
* 승인 위치: PR #28을 작성한 Claude Code 세션의 대화
* 성격: ADR-008의 내용 승인. 머지 승인이 아니며, ADR-006 3.6에 따라 소유자의 머지가 최종 승인이다.
