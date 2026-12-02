import importlib.util
import json
import tempfile
import unittest
from pathlib import Path


SCRIPT_PATH = Path(__file__).with_name("antigravity-usage-statusline.py")
SPEC = importlib.util.spec_from_file_location("antigravity_usage_statusline", SCRIPT_PATH)
STATUSLINE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(STATUSLINE)


class AntigravityStatuslineTest(unittest.TestCase):
    def test_normalizes_remaining_quota_and_ignores_disabled_buckets(self):
        payload = {
            "email": "private@example.com",
            "quota": {
                "gemini-weekly": {
                    "remaining_fraction": 0.9378,
                    "reset_time": "2026-12-07T07:50:32Z",
                },
                "disabled-model": {"remaining_fraction": 0.2, "disabled": True},
                "broken": "ignored",
            },
        }

        quota = STATUSLINE.normalize_quota(payload)

        self.assertEqual(
            {"gemini-weekly": {"remaining_fraction": 0.9378, "reset_time": "2026-12-07T07:50:32Z"}},
            quota,
        )
        self.assertEqual("Antigravity gemini-weekly 94%", STATUSLINE.status_text(quota))

    def test_saves_only_normalized_quota(self):
        payload = {
            "email": "private@example.com",
            "quota": {"gemini-weekly": {"remaining_fraction": 0.5, "reset_time": "2026-12-07T07:50:32Z"}},
        }
        with tempfile.TemporaryDirectory() as home:
            message = STATUSLINE.save_usage(payload, home)
            saved = json.loads((Path(home) / ".cache/system-monitor/antigravity-usage.json").read_text())

        self.assertEqual("Antigravity gemini-weekly 50%", message)
        self.assertEqual(payload["quota"], saved["quota"])
        self.assertIsInstance(saved["updated_at"], int)

    def test_accepts_remaining_amount_when_percentage_is_unavailable(self):
        quota = STATUSLINE.normalize_quota({"quota": {"model": {"remaining_amount": 12}}})

        self.assertEqual({"model": {"remaining_amount": 12.0}}, quota)
        self.assertEqual("Antigravity model 12", STATUSLINE.status_text(quota))


if __name__ == "__main__":
    unittest.main()
