#!/usr/bin/env python3
"""Enforce the module dependency rules in docs/03-code-structure.md section 1.

Gradle already makes some of the rules impossible to break: a JVM module cannot
see Android classes at all. This check covers the rest -- which *project* a
module may depend on -- by reading the `projects.*` and `project(":...")`
references in each module's build.gradle.kts.

Limitation, stated on purpose: dependencies added by a convention plugin in
build-logic/ are not visible here. Those are the allowed ones by construction;
this check exists to catch a forbidden dependency added by hand to a module.

Exit code 0 = no violations, 1 = violations found.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

# module path -> set of module paths it may depend on. "*" means anything.
ALLOWED: dict[str, set[str] | str] = {
    ":core:model": set(),
    ":core:classifier": {":core:model"},
    ":core:domain": {":core:model", ":core:classifier"},
    ":core:testing": {":core:model", ":core:domain", ":core:classifier"},
    # Implements LabelRepository (a core:domain interface) over Room + SQLCipher,
    # so it sees the interface the same way :core:datastore sees its own. The row
    # docs/03 §1 carried before step 2.1 said `model` only, which was a guess made
    # before there was a port to implement.
    ":core:database": {":core:model", ":core:domain"},
    ":core:telephony": {":core:model", ":core:domain"},
    ":core:data": {":core:model", ":core:domain", ":core:database", ":core:telephony"},
    ":core:notifications": {":core:model", ":core:domain"},
    ":core:designsystem": {":core:model"},
    # Implements SettingsRepository over Jetpack DataStore, so it sees the
    # interface the same way :core:telephony and :core:notifications see theirs.
    ":core:datastore": {":core:model", ":core:domain"},
    ":feature:inbox": {":core:model", ":core:domain", ":core:designsystem"},
    ":feature:conversation": {":core:model", ":core:domain", ":core:designsystem"},
    ":feature:compose": {":core:model", ":core:domain", ":core:designsystem"},
    ":feature:search": {":core:model", ":core:domain", ":core:designsystem"},
    ":feature:onboarding": {":core:model", ":core:domain", ":core:designsystem"},
    ":feature:settings": {":core:model", ":core:domain", ":core:designsystem"},
    ":app": "*",
    # Measures the app from outside its process, so it depends on the app and
    # on nothing else: a benchmark that reached into :core or :feature would be
    # measuring a library in isolation, which is a microbenchmark's job.
    ":benchmark": {":app"},
}

# `:core:testing` holds the fakes and fixtures (docs/03 section 1), so every
# module's *test* code may use it. Naming it on a production configuration is
# still a violation, which is why this check reads the configuration too.
TEST_ONLY = ":core:testing"

DEPENDENCY_LINE = re.compile(r"^\s*(?P<configuration>[A-Za-z][A-Za-z0-9]*)\s*\(")

TYPESAFE = re.compile(r"\bprojects\.((?:[A-Za-z][A-Za-z0-9]*)(?:\.[A-Za-z][A-Za-z0-9]*)+)")
EXPLICIT = re.compile(r"""project\(\s*["'](:[^"']+)["']\s*\)""")


def camel_to_path(accessor: str) -> str:
    """`core.model` -> `:core:model`; `feature.inbox` -> `:feature:inbox`."""
    parts = [re.sub(r"(?<!^)(?=[A-Z])", "-", p).lower() for p in accessor.split(".")]
    return ":" + ":".join(parts)


def references(text: str) -> list[tuple[str, bool]]:
    """Every project a build file names, paired with "this is test-only code".

    Read a line at a time because that is where the configuration is: a
    `testImplementation(projects.core.testing)` and an
    `implementation(projects.core.testing)` are the same reference to the regexes
    and very different to the architecture.
    """
    found: list[tuple[str, bool]] = []
    for line in text.splitlines():
        deps = {camel_to_path(m) for m in TYPESAFE.findall(line)} | set(EXPLICIT.findall(line))
        if not deps:
            continue
        match = DEPENDENCY_LINE.match(line)
        configuration = match.group("configuration") if match else ""
        test_only = configuration.startswith(("test", "androidTest", "integrationTest", "accuracyTest"))
        found += [(dep, test_only) for dep in sorted(deps)]
    return found


def main() -> int:
    repo = Path(__file__).resolve().parent.parent
    violations: list[str] = []
    checked = 0

    for module, allowed in ALLOWED.items():
        build_file = repo / Path(*module.strip(":").split(":")) / "build.gradle.kts"
        if not build_file.exists():
            violations.append(f"{module}: expected {build_file.relative_to(repo)} to exist")
            continue
        checked += 1
        text = build_file.read_text(encoding="utf-8")

        if allowed == "*":
            continue
        for dep, test_only in references(text):
            if dep == TEST_ONLY and test_only:
                continue  # fakes, in test code: what the module is for
            if dep in allowed:
                continue
            reason = (
                f"{TEST_ONLY} holds test fakes, so only a test configuration may name it"
                if dep == TEST_ONLY
                else f"allowed: {', '.join(sorted(allowed)) or 'nothing'}"
            )
            violations.append(
                f"{module} must not depend on {dep} ({reason}) "
                f"-- see docs/03-code-structure.md section 1"
            )

    declared = set(ALLOWED)
    on_disk = {
        ":" + ":".join(p.parent.relative_to(repo).parts)
        for p in repo.glob("*/*/build.gradle.kts")
        if p.parent.relative_to(repo).parts[0] in {"core", "feature"}
    }
    for extra in sorted(on_disk - declared):
        violations.append(f"{extra} has no rule in {Path(__file__).name}; add one")

    if violations:
        print(f"Module boundary violations ({len(violations)}):", file=sys.stderr)
        for v in violations:
            print(f"  - {v}", file=sys.stderr)
        return 1

    print(f"Module boundaries OK ({checked} modules checked).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
