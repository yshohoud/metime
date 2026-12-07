#!/usr/bin/env python3
"""Lists the tests that failed and then passed on a retry, from an Xcode result bundle.

CI runs iOS tests with one retry (-retry-tests-on-failure -test-iterations 2), so a flaky test
doesn't fail the check. This makes every retry visible instead of hidden: each one is written to
the job summary and raised as a warning, to be recorded in CLEANUP.md and fixed. A test that fails
both times still fails the check.

Usage: report-retried-tests.py <bundle.xcresult> <label>
"""

import json
import os
import subprocess
import sys


def retried(node, path=()):
    """Yields (name, first failure message) for every test, or test argument, that failed and then
    passed on a retry. Repetitions sit under the test case, or under each argument of a
    parameterized Swift Testing test, whose own result then still says Failed (review)."""
    kind, name = node.get("nodeType"), node.get("name", "")
    here = path + ((name,) if kind in ("Test Suite", "Test Case", "Arguments") else ())
    repetitions = [c for c in node.get("children", []) if c.get("nodeType") == "Repetition"]
    failed = [r for r in repetitions if r.get("result") == "Failed"]
    if failed and repetitions[-1].get("result") == "Passed":
        yield "/".join(here), next(failure_messages(failed[0]), "")
    for child in node.get("children", []):
        if child.get("nodeType") != "Repetition":
            yield from retried(child, here)


def one_line(text):
    """Text on one line, so it can't break the summary's list or start a workflow command."""
    return " ".join(text.split())


def escaped(text):
    """Text safe inside a workflow command's data."""
    return text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


def failure_messages(node):
    """The failure messages anywhere under node."""
    for child in node.get("children", []):
        if child.get("nodeType") == "Failure Message":
            yield child.get("name", "")
        yield from failure_messages(child)


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    bundle, label = sys.argv[1], sys.argv[2]
    if not os.path.exists(bundle):
        print(f"No result bundle for {label}: the tests didn't run.")
        return
    try:
        raw = subprocess.run(
            ["xcrun", "xcresulttool", "get", "test-results", "tests", "--path", bundle],
            check=True, capture_output=True, text=True,
        ).stdout
        roots = json.loads(raw).get("testNodes", [])
    except (subprocess.CalledProcessError, json.JSONDecodeError) as error:
        # A bundle cut short by a timeout: say so without failing the job's later steps.
        print(f"::notice title=Retry report ({escaped(label)})::Couldn't read the result bundle ({type(error).__name__})")
        return
    found = [(one_line(name), one_line(message)) for root in roots for name, message in retried(root)]

    lines = [f"### {label}: tests that passed only on a retry", ""]
    if found:
        lines += [f"- `{name}`: {message[:300]}" for name, message in found]
        lines += ["", "Record each one in CLEANUP.md and fix it: a retry hides a flaky test, not a fixed one."]
        for name, _ in found:
            print(f"::warning title=Flaky iOS test ({escaped(label)})::{escaped(name)} failed, then passed on a retry")
    else:
        lines.append("None.")
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as out:
            out.write("\n".join(lines) + "\n")
    print("\n".join(lines))


if __name__ == "__main__":
    main()
