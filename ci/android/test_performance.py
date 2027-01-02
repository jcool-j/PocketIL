import contextlib
import io
from pathlib import Path
import tempfile
import unittest

import performance


class PerformanceSummaryTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / "timings.tsv"
        rows = ["profile\toperation\tms"]
        rows += ["default\tcold_launch\t2400", "default\tcold_launch\t3200"]
        rows += [f"default\t{name}\t1500" for name in performance.BUDGET_MS]
        rows += [f"compact\t{name}\t900" for name in ("activity_style", "district", "district_markers")]
        self.path.write_text("\n".join(rows) + "\n")

    def test_reports_median_and_flags_large_deltas(self):
        candidate = self.path.with_name("candidate.tsv")
        candidate.write_text(self.path.read_text().replace("suggestions\t1500", "suggestions\t2100"))
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            performance.main(candidate, self.path)
        self.assertIn("default cold_launch median=2400ms", output.getvalue())
        self.assertIn("delta=+600ms investigate", output.getvalue())
        self.assertEqual(1, output.getvalue().count("investigate"))

    def test_short_runs_do_not_claim_p90_and_twenty_samples_use_nearest_rank(self):
        with self.path.open("a") as f:
            for i in reversed(range(1, 20)):
                f.write(f"default\tsuggestions\t{i * 50}\n")
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            performance.main(self.path)
        self.assertEqual(1, output.getvalue().count("p90="))
        self.assertIn("n=20 p90=900ms over-budget", output.getvalue())

    def test_incomplete_or_unknown_rows_cannot_be_published(self):
        self.path.write_text(self.path.read_text().replace("default\tcold_launch\t2400\n", ""))
        with self.assertRaises(ValueError):
            performance.summary(self.path)
        self.path.write_text(self.path.read_text() + "default\tunknown\t3\n")
        with self.assertRaisesRegex(ValueError, "Unexpected"):
            performance.summary(self.path)


if __name__ == "__main__":
    unittest.main()
