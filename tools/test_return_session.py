"""Regression cases for reconciling the HEAD, index, and working copy independently."""
import importlib.util
from pathlib import Path
import unittest
import sys
import tempfile
from unittest.mock import Mock, patch


source = Path(__file__).resolve().parents[1]/"skills/move-session-to-laptop/scripts/return_session.py"
spec = importlib.util.spec_from_file_location("return_session", source)
transfer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(transfer)
sys.path.insert(0, str(source.parent))
import receive_phone


class ReturnMergeTest(unittest.TestCase):
    def test_independent_files_preserve_staging(self):
        base = ({"a": "v1"}, {"a": "v2"}, {"a": "v3", "notes": "private draft"})
        local = (base[0], base[1], base[2] | {"notes": "laptop draft"})
        phone = (base[0], {"a": "staged on phone"}, base[2] | {"a": "working on phone"})
        merged, conflicts = transfer.reconcile(base, local, phone)
        self.assertEqual([], conflicts)
        self.assertEqual([base[0], phone[1], {"a": "working on phone", "notes": "laptop draft"}], merged)

    def test_included_commit_can_advance_but_an_extra_local_edit_conflicts(self):
        base = [{"a": "departure"}]*3
        phone = [{"a": "later phone commit"}]*3
        local = [{"a": "shared commit"}]*3
        self.assertEqual((phone, []), transfer.reconcile(base, local, phone, "phone"))
        local[2] = {"a": "unstaged laptop edit"}
        self.assertEqual(["a"], transfer.reconcile(base, local, phone, "phone")[1])

    def test_identical_edits_converge_and_delete_versus_edit_conflicts(self):
        base = [{"a": "departure"}]*3
        changed = [{"a": "new"}]*3
        self.assertEqual((changed, []), transfer.reconcile(base, changed, changed))
        self.assertEqual(["a"], transfer.reconcile(base, [{}]*3, changed)[1])

    def test_distinct_paths_must_still_fit_on_windows(self):
        empty = [{}]*3
        self.assertEqual(["README", "readme"], transfer.reconcile(empty, [{"README": "a"}]*3, [{"readme": "b"}]*3)[1])
        self.assertEqual(["src", "src/app"], transfer.reconcile(empty, [{"src": "a"}]*3, [{"src/app": "b"}]*3)[1])

    def test_phone_approves_the_displayed_plan_before_laptop_apply(self):
        request = "10000000-0000-4000-8000-000000000001"
        plan_hash = "ab" * 32
        plan = dict(route="original", destination="work", branch="main", conflicts=[],
                    removed_from_original=["old.txt"], plan=plan_hash)
        result = dict(session="restored", cwd="work", receipt="final receipt")
        with tempfile.TemporaryDirectory() as folder:
            repo = Path(folder)
            phone = Mock()
            phone.receive.return_value = repo / "fixture.zip"
            phone.call.side_effect = ["", "APPROVED"]
            def verify_review(path):
                if path == result["receipt"]:
                    return
                body = path.read_text(encoding="utf-8")
                self.assertIn("old.txt", body)
                self.assertTrue(body.endswith("PLAN " + plan_hash + "\nEND " + request + "\n"))
            phone.send.side_effect = verify_review
            with patch.object(receive_phone.restore, "archive_info", return_value=dict(request=request, base="")), \
                 patch.object(receive_phone.restore, "value", return_value=folder), \
                 patch.object(receive_phone, "restore_command", side_effect=[plan, result]) as command, \
                 patch.object(receive_phone.time, "sleep") as waiting:
                waiting.side_effect = lambda _: self.assertEqual(1, command.call_count)
                receive_phone.process(phone, request, repo, repo)
            self.assertEqual(2, command.call_count)
            self.assertEqual(("--apply", plan_hash), command.call_args.args[-2:])
            self.assertEqual(request + ".approve." + plan_hash, phone.call.call_args.args[-1])
            phone.send.assert_called_with(result["receipt"])


if __name__ == "__main__":
    unittest.main()
