"""O pedido e o comentário da revisão por IA, sem chamar a API."""
import io
import os
import unittest
from contextlib import redirect_stdout
from types import SimpleNamespace
from unittest import mock

import ai_review


class AiReviewTest(unittest.TestCase):
    def test_the_standard_is_the_whole_section_and_nothing_after(self):
        rules = ai_review.standard((ai_review.ROOT / "AGENTS.md").read_text(encoding="utf-8"))
        self.assertTrue(rules.startswith("## Padrão 10/10"))
        self.assertIn("10. **Documentação no mesmo PR.**", rules)
        self.assertNotIn("## Grafo do projeto", rules)
        self.assertEqual("## Padrão 10/10\n1. a", ai_review.standard("# x\n## Padrão 10/10\n1. a\n## Outro\nb"))

    def test_the_request_carries_rules_and_diff_apart_from_the_instructions(self):
        body = ai_review.request("REGRAS", "+linha")
        self.assertEqual(ai_review.SYSTEM, body["system"])
        self.assertEqual("<padrao>\nREGRAS\n</padrao>\n\n<diff>\n+linha\n</diff>", body["messages"][0]["content"])

    def test_the_comment_joins_the_text_and_turns_a_refusal_into_a_notice(self):
        blocks = [SimpleNamespace(type="thinking"), SimpleNamespace(type="text", text="- A.kt:3 nome")]
        self.assertEqual(f"{ai_review.TITLE}\n\n- A.kt:3 nome", ai_review.comment(SimpleNamespace(stop_reason="end_turn", content=blocks)))
        self.assertIn("recusou", ai_review.comment(SimpleNamespace(stop_reason="refusal", content=[])))

    def test_a_cut_or_empty_answer_says_the_review_is_incomplete(self):
        blocks = [SimpleNamespace(type="text", text="- A.kt:3 nome")]
        for reason in ("max_tokens", "model_context_window_exceeded"):
            cut = ai_review.comment(SimpleNamespace(stop_reason=reason, content=blocks))
            self.assertIn("incompleta", cut)
            self.assertIn("- A.kt:3 nome", cut)
        for content in ([], [SimpleNamespace(type="thinking")], [SimpleNamespace(type="text", text=" \n")]):
            self.assertIn("incompleta", ai_review.comment(SimpleNamespace(stop_reason="end_turn", content=content)))

    def test_without_the_secret_nothing_is_called(self):
        with mock.patch.dict(os.environ, {"ANTHROPIC_API_KEY": ""}), redirect_stdout(io.StringIO()) as out:
            ai_review.main()
        self.assertIn("pulada", out.getvalue())


if __name__ == "__main__":
    unittest.main()
