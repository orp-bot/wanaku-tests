"""Require every Patronus installer scenario to execute successfully."""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

EXPECTED_SCENARIOS = 4


def main():
    reports = list(Path(sys.argv[1]).glob("TEST-*.PatronusInstallerITCase.xml"))
    if len(reports) != 1:
        print(f"::error::Patronus installer: expected one report, found {len(reports)}")
        return 1

    cases = ET.parse(reports[0]).findall("testcase")
    if len(cases) != EXPECTED_SCENARIOS:
        print(f"::error::Patronus installer: expected {EXPECTED_SCENARIOS} scenarios, found {len(cases)}")
        return 1
    not_passed = [
        case.get("name")
        for case in cases
        if any(case.find(outcome) is not None for outcome in ("skipped", "failure", "error"))
    ]
    if not_passed:
        print(f"::error::Patronus installer scenarios did not pass: {', '.join(not_passed)}")
        return 1
    print("Patronus installer scenarios passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
