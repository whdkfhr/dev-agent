"""PR 위험 등급 분류 (ADR-008 3.2~3.4, DESIGN-027).

변경 파일 목록으로 경로 등급(하한)을 정하고, 리뷰 리포트의 Risk Escalation으로만 올린다.
등급과 라벨 결정은 이 파일에만 둔다. 표준 라이브러리만 쓴다.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

LOW = "LOW"
MEDIUM = "MEDIUM"
HIGH = "HIGH"
NONE = "NONE"

TIER_ORDER = {LOW: 0, MEDIUM: 1, HIGH: 2}
ESCALATION_VALUES = (NONE, MEDIUM, HIGH)

APPROVED = "APPROVED"
REJECTED = "REJECTED"

LABEL_AUTO_MERGE_ELIGIBLE = "auto-merge-eligible"
LABEL_NEEDS_HUMAN = "needs-human"

# 소문자로 비교한다.
GOVERNANCE_FILES = {"agents.md", "claude.md", "claude.local.md"}
BUILD_FILES = {"build.gradle", "settings.gradle", "gradlew", "gradlew.bat", "Procfile", "Dockerfile"}
SERVICE_BUILD_FILES = {"pyproject.toml", "uv.lock", "Dockerfile"}


def normalize_path(path: str) -> str:
    path = path.strip().replace("\\", "/")
    while path.startswith("./"):
        path = path[2:]
    return path


def _service_parts(path: str) -> list[str] | None:
    """services/<name>/... 이면 <name> 뒤의 조각을 돌려준다."""
    parts = path.split("/")
    if len(parts) >= 3 and parts[0] == "services":
        return parts[2:]
    return None


def classify_path(path: str) -> tuple[str, str]:
    """경로 하나의 (등급, 이유 표기). HIGH 규칙을 LOW 규칙보다 먼저 본다."""
    parts = path.split("/")
    lowered_parts = [part.lower() for part in parts]
    lowered_path = path.lower()
    service_rest = _service_parts(path)

    if path.startswith("/") or ".." in parts:
        return HIGH, "정규화할 수 없는 경로"
    # 게이트·지시 파일은 대소문자를 무시한다(대소문자를 구분하지 않는 파일 시스템에서 같은 경로).
    if lowered_path.startswith(".github/"):
        return HIGH, "워크플로·실행 스크립트"
    # 하위 디렉터리의 CLAUDE.md·CLAUDE.local.md·AGENTS.md·.claude/도 에이전트가 읽으므로 위치와 상관없이 본다.
    if (
        lowered_parts[-1] in GOVERNANCE_FILES
        or ".claude" in lowered_parts[:-1]
        or lowered_path.startswith("docs/decisions/adr/")
    ):
        return HIGH, "헌법·에이전트·결정 기록"
    if (
        path in BUILD_FILES
        or path.startswith("gradle/")
        or path.startswith("src/main/resources/")
        or (service_rest is not None and len(service_rest) == 1 and service_rest[0] in SERVICE_BUILD_FILES)
    ):
        return HIGH, "빌드·의존성·런타임·배포"
    if path.startswith("src/main/"):
        if parts[-1].endswith("Status.java") or "config" in parts[:-1] or "security" in lowered_path or "auth" in lowered_path:
            return HIGH, "상태 전이·설정·권한"

    if (
        path.startswith("docs/")
        or path == "README.md"
        or path.startswith("src/test/")
        or (service_rest is not None and service_rest == ["README.md"])
        or (service_rest is not None and len(service_rest) >= 2 and service_rest[0] == "tests")
    ):
        return LOW, "문서·테스트"

    return MEDIUM, "제품 코드 또는 분류되지 않은 경로"


def classify_paths(paths: list[str]) -> tuple[str, list[str]]:
    """경로 목록의 (등급, 이유). 빈 목록은 HIGH(fail-closed)."""
    normalized = []
    for path in paths:
        path = normalize_path(path)
        if path and path not in normalized:
            normalized.append(path)

    if not normalized:
        return HIGH, ["HIGH: 변경 파일 목록이 비어 있거나 가져오지 못함"]

    classified = [(path, *classify_path(path)) for path in normalized]
    tier = max((t for _, t, _ in classified), key=TIER_ORDER.__getitem__)
    reasons = [f"{t}: {path} ({why})" for path, t, why in classified if t == tier]
    return tier, reasons


_HEADING = re.compile(r"^\s*#{1,6}\s*Risk Escalation\s*$", re.IGNORECASE)
_NEXT_HEADING = re.compile(r"^\s*#{1,6}\s")


def parse_escalation(review_text: str | None) -> tuple[str, str]:
    """리뷰 리포트의 Risk Escalation (값, 사유). 없거나 잘못되면 NONE."""
    if not review_text:
        return NONE, ""
    lines = review_text.splitlines()
    for index, line in enumerate(lines):
        if not _HEADING.match(line):
            continue
        body = []
        for following in lines[index + 1:]:
            if _NEXT_HEADING.match(following):
                break
            if following.strip():
                body.append(following.strip())
        if not body:
            return NONE, ""
        # 첫 줄의 첫 단어가 값이다. "HIGH - 사유"처럼 같은 줄에 사유를 적어도 받아들인다.
        first, _, rest = body[0].strip().partition(" ")
        value = first.strip("`*_:-|[],. ").upper()
        if value not in ESCALATION_VALUES:
            return NONE, ""
        if value == NONE:
            return NONE, ""
        reason_parts = [rest.strip(" :-—`*_,.")] + body[1:]
        return value, " ".join(part for part in reason_parts if part)
    return NONE, ""


def final_tier(path_tier: str, escalation: str) -> str:
    """경로 등급과 상향 값 중 높은 쪽. 상향은 내리지 못한다."""
    if escalation not in (MEDIUM, HIGH):
        return path_tier
    return max(path_tier, escalation, key=TIER_ORDER.__getitem__)


def decide_labels(result: str, tier: str) -> list[str]:
    labels = [f"risk:{tier.lower()}"]
    if result == APPROVED:
        labels.append(LABEL_AUTO_MERGE_ELIGIBLE if tier == LOW else LABEL_NEEDS_HUMAN)
    return labels


def detect_result(review_text: str | None) -> str:
    """기존 워크플로와 같은 판정: APPROVED로 시작하는 줄이 있으면 APPROVED."""
    if review_text and any(line.startswith(APPROVED) for line in review_text.splitlines()):
        return APPROVED
    return REJECTED


def assess(paths: list[str], review_text: str | None, result: str | None = None) -> dict:
    path_tier, reasons = classify_paths(paths)
    escalation, escalation_reason = parse_escalation(review_text)
    final = final_tier(path_tier, escalation)
    if escalation != NONE:
        reasons = reasons + [f"ESCALATION {escalation}: {escalation_reason or '(사유 없음)'}"]
    result = result or detect_result(review_text)
    return {
        "final": final,
        "path_tier": path_tier,
        "escalation": escalation,
        "result": result,
        "reasons": reasons,
        "labels": decide_labels(result, final),
    }


def _read_text(path: str | None) -> str | None:
    if not path:
        return None
    try:
        return Path(path).read_text(encoding="utf-8")
    except OSError:
        return None


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="PR 위험 등급 분류 (ADR-008)")
    parser.add_argument("--files", required=True, help="변경 파일 목록, 한 줄에 하나")
    parser.add_argument("--review", help="리뷰 리포트 파일")
    parser.add_argument("--result", choices=[APPROVED, REJECTED], help="리뷰 결과 (없으면 리포트에서 판정)")
    args = parser.parse_args(argv)

    files_text = _read_text(args.files) or ""
    assessment = assess(files_text.splitlines(), _read_text(args.review), args.result)
    json.dump(assessment, sys.stdout, ensure_ascii=False)
    sys.stdout.write("\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
