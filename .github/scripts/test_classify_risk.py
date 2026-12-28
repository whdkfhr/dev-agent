"""classify_risk.py 단위 테스트 (TASK-027).

실행: python3 -m unittest discover -s .github/scripts -p 'test_*.py'
"""

import io
import json
import os
import sys
import tempfile
import unittest
from contextlib import redirect_stdout

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import classify_risk as cr  # noqa: E402


class ClassifyPathTest(unittest.TestCase):
    """ADR-008 3.2 표의 각 행."""

    def assertTier(self, path, tier):
        self.assertEqual(cr.classify_path(cr.normalize_path(path))[0], tier, path)

    def test_github_경로는_HIGH(self):
        for path in [".github/workflows/reviewer.yml", ".github/scripts/run_planner.py",
                     ".github/ISSUE_TEMPLATE/feature-request.yml"]:
            self.assertTier(path, cr.HIGH)

    def test_헌법_에이전트_ADR은_HIGH(self):
        for path in ["AGENTS.md", "CLAUDE.md", ".claude/agents/reviewer.md",
                     ".claude/validators/review-validator.md", "docs/decisions/adr/ADR-008-x.md"]:
            self.assertTier(path, cr.HIGH)

    def test_빌드_배포_구성은_HIGH(self):
        for path in ["build.gradle", "settings.gradle", "gradlew", "gradlew.bat",
                     "gradle/wrapper/gradle-wrapper.properties", "Procfile", "Dockerfile",
                     "src/main/resources/application.properties",
                     "services/log-analyzer/pyproject.toml", "services/log-analyzer/uv.lock",
                     "services/log-analyzer/Dockerfile"]:
            self.assertTier(path, cr.HIGH)

    def test_상태전이_설정_권한_코드는_HIGH(self):
        for path in ["src/main/java/com/arok2/dev_agent/agentrun/domain/AgentRunStatus.java",
                     "src/main/java/com/arok2/dev_agent/config/WebConfig.java",
                     "src/main/java/com/arok2/dev_agent/security/TokenFilter.java",
                     "src/main/java/com/arok2/dev_agent/webhook/AuthService.java"]:
            self.assertTier(path, cr.HIGH)

    def test_문서와_테스트는_LOW(self):
        for path in ["docs/tasks/TASK-027.md", "docs/architecture/architecture.md", "README.md",
                     "services/log-analyzer/README.md",
                     "src/test/java/com/arok2/dev_agent/review/ReviewServiceTest.java",
                     "services/log-analyzer/tests/test_api.py"]:
            self.assertTier(path, cr.LOW)

    def test_제품코드와_분류되지_않은_경로는_MEDIUM(self):
        for path in ["src/main/java/com/arok2/dev_agent/review/service/ReviewService.java",
                     "services/log-analyzer/src/log_analyzer/errors.py",
                     "HELP.md", ".gitignore", "tmp/notes.txt"]:
            self.assertTier(path, cr.MEDIUM)

    def test_서비스_하위_경로의_빌드파일명은_빌드파일이_아님(self):
        self.assertTier("services/log-analyzer/src/pyproject.toml", cr.MEDIUM)

    def test_하위_디렉터리의_거버넌스_파일도_HIGH(self):
        for path in ["docs/CLAUDE.md", "docs/AGENTS.md", "src/test/CLAUDE.md",
                     "services/x/tests/CLAUDE.md", "docs/.claude/settings.json",
                     "services/x/.claude/agents/a.md"]:
            self.assertTier(path, cr.HIGH)

    def test_거버넌스_파일과_github는_대소문자를_무시(self):
        for path in ["docs/claude.md", "docs/agents.md", "docs/.Claude/x", "docs/CLAUDE.local.md",
                     "src/test/Claude.Local.md", ".GitHub/workflows/x.yml", ".Claude/agents/a.md"]:
            self.assertTier(path, cr.HIGH)

    def test_ADR_경로는_대소문자를_무시(self):
        for path in ["docs/decisions/ADR/x.md", "docs/Decisions/adr/x.md", "DOCS/decisions/adr/x.md"]:
            self.assertTier(path, cr.HIGH)

    def test_정규화할_수_없는_경로는_HIGH(self):
        self.assertTier("src/test/resources/../../../.github/x.yml", cr.HIGH)
        self.assertTier("/etc/passwd", cr.HIGH)

    def test_앞의_점_슬래시는_지우고_분류(self):
        self.assertTier("./.github/workflows/fix.yml", cr.HIGH)
        self.assertTier("./README.md", cr.LOW)


class ClassifyPathsTest(unittest.TestCase):

    def test_문서와_테스트만이면_LOW(self):
        tier, reasons = cr.classify_paths(["README.md", "docs/x.md", "src/test/java/A.java"])
        self.assertEqual(tier, cr.LOW)
        self.assertEqual(len(reasons), 3)

    def test_제품코드가_섞이면_MEDIUM(self):
        tier, reasons = cr.classify_paths(["README.md", "src/main/java/com/x/FooService.java"])
        self.assertEqual(tier, cr.MEDIUM)
        self.assertEqual(reasons, ["MEDIUM: src/main/java/com/x/FooService.java (제품 코드 또는 분류되지 않은 경로)"])

    def test_HIGH_경로가_하나라도_섞이면_HIGH(self):
        tier, reasons = cr.classify_paths(["README.md", "src/main/java/A.java", ".github/workflows/fix.yml"])
        self.assertEqual(tier, cr.HIGH)
        self.assertTrue(all(r.startswith("HIGH:") for r in reasons))

    def test_빈_목록은_HIGH(self):
        for paths in ([], [""], ["   ", "\n"]):
            tier, reasons = cr.classify_paths(paths)
            self.assertEqual(tier, cr.HIGH)
            self.assertIn("비어 있거나", reasons[0])

    def test_이름_변경은_양쪽_경로를_봄(self):
        # 워크플로가 filename과 previous_filename을 모두 넘긴다
        tier, _ = cr.classify_paths(["docs/old-workflow.md", ".github/workflows/old.yml"])
        self.assertEqual(tier, cr.HIGH)

    def test_중복_경로는_한번만(self):
        _, reasons = cr.classify_paths(["README.md", "./README.md"])
        self.assertEqual(len(reasons), 1)


class EscalationTest(unittest.TestCase):

    def report(self, body):
        return f"## Review Result\nAPPROVED\n\n## Risk Escalation\n{body}\n\n## Summary\n요약\n"

    def test_값과_사유를_읽음(self):
        self.assertEqual(cr.parse_escalation(self.report("HIGH\n권한 검사 제거")), (cr.HIGH, "권한 검사 제거"))
        self.assertEqual(cr.parse_escalation(self.report("MEDIUM\n상태 의미 변경")), (cr.MEDIUM, "상태 의미 변경"))

    def test_같은_줄의_사유와_강조_표기를_허용(self):
        self.assertEqual(cr.parse_escalation(self.report("**HIGH** - 데이터 삭제")), (cr.HIGH, "데이터 삭제"))
        self.assertEqual(cr.parse_escalation(self.report("`medium`: 외부 호출 추가")), (cr.MEDIUM, "외부 호출 추가"))
        self.assertEqual(cr.parse_escalation(self.report("**HIGH**, 권한 제거")), (cr.HIGH, "권한 제거"))
        self.assertEqual(cr.parse_escalation(self.report("HIGH. 권한 제거")), (cr.HIGH, "권한 제거"))

    def test_NONE_누락_잘못된_값은_NONE(self):
        self.assertEqual(cr.parse_escalation(self.report("NONE")), (cr.NONE, ""))
        self.assertEqual(cr.parse_escalation("## Review Result\nAPPROVED\n"), (cr.NONE, ""))
        self.assertEqual(cr.parse_escalation(self.report("LOW\n문서뿐")), (cr.NONE, ""))
        self.assertEqual(cr.parse_escalation(self.report("CRITICAL")), (cr.NONE, ""))
        self.assertEqual(cr.parse_escalation(self.report("")), (cr.NONE, ""))
        self.assertEqual(cr.parse_escalation(None), (cr.NONE, ""))

    def test_상향은_올리기만_함(self):
        self.assertEqual(cr.final_tier(cr.LOW, cr.HIGH), cr.HIGH)
        self.assertEqual(cr.final_tier(cr.LOW, cr.MEDIUM), cr.MEDIUM)
        self.assertEqual(cr.final_tier(cr.MEDIUM, cr.HIGH), cr.HIGH)
        self.assertEqual(cr.final_tier(cr.HIGH, cr.MEDIUM), cr.HIGH)
        self.assertEqual(cr.final_tier(cr.HIGH, cr.NONE), cr.HIGH)
        self.assertEqual(cr.final_tier(cr.MEDIUM, "LOW"), cr.MEDIUM)


class LabelTest(unittest.TestCase):
    """ADR-008 3.4 표의 여섯 조합."""

    def test_라벨_표(self):
        expected = {
            (cr.APPROVED, cr.LOW): ["risk:low", "auto-merge-eligible"],
            (cr.APPROVED, cr.MEDIUM): ["risk:medium", "needs-human"],
            (cr.APPROVED, cr.HIGH): ["risk:high", "needs-human"],
            (cr.REJECTED, cr.LOW): ["risk:low"],
            (cr.REJECTED, cr.MEDIUM): ["risk:medium"],
            (cr.REJECTED, cr.HIGH): ["risk:high"],
        }
        for (result, tier), labels in expected.items():
            self.assertEqual(cr.decide_labels(result, tier), labels, (result, tier))

    def test_결과_판정은_기존_워크플로와_같음(self):
        self.assertEqual(cr.detect_result("## Review Result\nAPPROVED\n"), cr.APPROVED)
        self.assertEqual(cr.detect_result("## Review Result\nREJECTED\n"), cr.REJECTED)
        self.assertEqual(cr.detect_result(None), cr.REJECTED)


class AssessAndCliTest(unittest.TestCase):

    def test_LOW_경로라도_AI_상향이면_사람_차례(self):
        review = "## Review Result\nAPPROVED\n\n## Risk Escalation\nHIGH\n테스트에서 검증 제거\n"
        result = cr.assess(["src/test/java/A.java"], review)
        self.assertEqual(result["path_tier"], cr.LOW)
        self.assertEqual(result["final"], cr.HIGH)
        self.assertEqual(result["labels"], ["risk:high", "needs-human"])
        self.assertIn("ESCALATION HIGH: 테스트에서 검증 제거", result["reasons"])

    def test_CLI_JSON_출력(self):
        with tempfile.TemporaryDirectory() as tmp:
            files = os.path.join(tmp, "files.txt")
            review = os.path.join(tmp, "review.txt")
            with open(files, "w", encoding="utf-8") as f:
                f.write("README.md\ndocs/x.md\n")
            with open(review, "w", encoding="utf-8") as f:
                f.write("## Review Result\nAPPROVED\n\n## Risk Escalation\nNONE\n")
            out = io.StringIO()
            with redirect_stdout(out):
                code = cr.main(["--files", files, "--review", review])
        self.assertEqual(code, 0)
        data = json.loads(out.getvalue())
        self.assertEqual(data["final"], cr.LOW)
        self.assertEqual(data["result"], cr.APPROVED)
        self.assertEqual(data["labels"], ["risk:low", "auto-merge-eligible"])

    def test_CLI_파일목록을_읽지_못하면_HIGH(self):
        out = io.StringIO()
        with redirect_stdout(out):
            cr.main(["--files", "/nonexistent/files.txt", "--result", "APPROVED"])
        data = json.loads(out.getvalue())
        self.assertEqual(data["final"], cr.HIGH)
        self.assertEqual(data["labels"], ["risk:high", "needs-human"])


if __name__ == "__main__":
    unittest.main()
