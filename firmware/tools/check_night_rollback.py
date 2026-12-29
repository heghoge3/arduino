#!/usr/bin/env python3
"""Check inverse patches with a temporary Git index. Never run revert or switch."""
from functools import lru_cache
import itertools
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]
BASE = "8609163cc6598b06d1c9690d8672634775c1653b"
# Chronological order. F05a only disambiguates a native test symbol.
COMMITS = {
    "F01": "8ae90a628878e7c2e83d9eed31f5e287d903243e",
    "F02": "84e86e39cdc6293e63b71dc95ce24ca15b8b21b3",
    "F03": "66f34633cea4ff6f20a215500ef9e41291414fbb",
    "F04": "89fd15f4803a6d9b094119dbbe0de6787ef0c614",
    "F05": "e1349bde0ca99d30dc712c054e67a7673d2d3912",
    "F06": "6de52e381a2cae6c389394d3d58a6ceb364f2468",
    "F05a": "9ad59663be15911377465e71605e3161c1dd2a60",
    "F07": "faa0cc4e206c0ae0d9348d9730f1e051e0ffa231",
    "F08": "02cff8443bc40849f8e40c9a691ad29f1a4f7de7",
    "F11": "611b8b0ebbd3511e7dd86fc0c4595a8e4e9fb3d4",
    "F12": "8ba655aa0908b25198ff07fcc353efb2378a1e29",
    "F13": "46e77dfc2b7bb166bf9fc92280455d8f20600735",
    "F11a": "794186a9768f25614c28b8a3f7d8aa50138d989a",
    "F13a": "8381fee3e60fc788ced14fff8db6a93e43af8576",
    "F16": "987dd6e47a1df5eebd88218cb8c4abb23e2520bb",
    "F17": "a5ed1a7f567f94dde5758a91189bcee2c70f35a9",
    "F18": "72cb3d3c6945f6f5a87529e87ba5ad5728da4498",
    "F21": "73365bb0610965d41da1b404bccf68eef0a3e0fa",
    "F24": "5cde33a491ecdc135b309af0836a38f4b1c0396b",
    "F25": "dfc769e33569f5c67a4a93711f44da380bddd555",
    "F26": "bb10199350c22f669b516b6db179a1b43c1fbf63",
    "F27": "b38e1f156af90c788100aad8a3b15f4dc8320afa",
    "F28": "eaf4dcca46541db746cf486d93fa0584daa4e4cf",
    "F29": "a9dba7a148815734e08795138969e60102f7534f",
    "F30": "4818d0bc225b67bd080ec8b74fefc1fafdf25da5",
    "F31": "b1e368defcc3890424f690ff9b2b9cc95f7ec919",
    "F33": "f226afb6bd8cdbaeab5f9eb9540c3f13ac3e40bd",
    "F34": "37a16cf7807e50c2ae2fef32d8bc07ae2f3228ae",
    "F35": "a90b6d8b7229315c43a83e1dd54d901962984df3",
    "F36": "28d8961b0061df40f05004b7708fad06f36bf923",
    "F37": "19c3c1450a76a5d7c952d522a3ef6411d8c1f15a",
    "F38": "1b164baecaf4198d6707feec86fedf951c1296f2",
    "F42": "4157b99e87f03a3d5734f6296fce687f740ac8f4",
}
REQUIRES = {
    "F02": {"F01"},
    "F05": {"F01", "F02", "F04"},
    "F06": {"F01"},
    "F05a": {"F05"},
    "F08": {"F05"},
    "F11": {"F08"},
    "F12": {"F05"},
    "F13": {"F11", "F12"},
    "F11a": {"F11"},
    "F13a": {"F13"},
    "F16": {"F11"},
    "F17": {"F16"},
    "F18": {"F17", "F13"},
    "F21": {"F18", "F12"},
    "F46": {"F36"},  # visitPoints also uses the pending-append reader from F36.
    "F29": {"F06"},
    "F35": {"F01", "F34"},
    "F36": {"F01", "F34"},
    "F68": {"F28"},  # Wake classification is shared with the corrected awake timer.
    "F71": {"F70"},  # Both the SD stub and log attachment rely on short-write handling.
    "F93": {"F89"},  # Adjacent retained packet declarations in storage.h.
    "F109": {"F64", "F37"},  # Clock setter fixture and interval limits.
    "F113": {"F110"},  # Grouped settings test runner.
    "F114": {"F46", "F60"},  # Recovery and GPS both exercise recording.
    "F119": {"F60", "F65"},  # Charge accumulator in GPS and sleep fixtures.
    "F120": {"F60"},  # Runtime estimates in the GPS status packet tests.
    "F123": {"F07", "F90", "F106"},  # START command, shared point writer and GPS test sequence.
    "F144": {"F03"},  # Adjacent command numbers in proto.h.
    "F134": {"F83"},  # Both revise the INFO payload table.
    "F141": {"F82"},  # Compass recovery extends the independent BME rescan.
    "F153": {"F55"},  # Satellite count now follows the GPS power transition.
    # Recording, return-menu and LCD-failure checks share pairing input and the host fixture.
    "F170": {"F132"},
    "F172": {"F132"},
    "F174": {"F132"},
    "F175": {"F126"},  # The first visible frame uses the same display/button harness.
    "F194": {"F25", "F130", "F164", "F184"},  # LCD rows, retained state, recovery and display context.
    "F184": {"F91", "F110"},  # updateSun shared a boundary with GPS altitude and calibration.
    "F180": {"F132"},  # Both target and pairing handlers update the active page.
    "F165": {"F145"},  # Shared radio window test for an alert during pairing.
    "F161": {"F28", "F89"},  # Awake timer and the neighbouring final flush before deep sleep.
    "F157": {"F123"},  # Both extract and test the GPS commands.
}
def git(*args, env=None, data=None):
    return subprocess.check_output(["git", *args], cwd=ROOT, env=env, input=data)


def register_new_blocks():
    # Keep the original table, including its associated LCD reference images.
    # Discover later firmware patches at HEAD, excluding changes to this tool itself.
    previous = "56c9288e46de5f82d05bd19bc5ad6f284e0d5e3c"
    git("merge-base", "--is-ancestor", previous, "HEAD")
    fmt = "--format=%H %s%x00%(trailers:key=Polimer-Needs,valueonly,separator=%x20)"
    lines = git("log", "--reverse", fmt, previous + "..HEAD", "--", "firmware",
                ":(exclude)firmware/tools/check_night_rollback.py").decode().splitlines()
    for line in lines:
        summary, trailers = line.split("\0", 1)
        sha, tag, _ = summary.split(" ", 2)
        required = set(trailers.split())
        if not (tag.startswith("F") and tag[1:].isdigit()) or tag in COMMITS:
            raise SystemExit(f"Ожидался уникальный код блока прошивки для {sha}")
        if len(git("rev-list", "--parents", "-1", sha).split()) != 2 or not required <= COMMITS.keys():
            raise SystemExit(f"Проверьте зависимости и линейную историю блока {tag}")
        COMMITS[tag] = sha
        if required:
            REQUIRES.setdefault(tag, set()).update(required)


register_new_blocks()
# F177 supplies the PlatformIO header for F171. Keep the two in one option,
# like the original a-suffixed native-test followups.
FEATURES = tuple(k for k in COMMITS if not k.endswith("a") and k != "F177")


def plan(requested):
    remove = set(requested)
    for name in COMMITS:
        if remove.intersection(REQUIRES.get(name, ())):
            remove.add(name)
    return tuple(name for name in reversed(COMMITS) if name in remove)


@lru_cache(maxsize=None)
def inverse_source(name):
    sha = COMMITS[name]
    git("merge-base", "--is-ancestor", sha, "HEAD")
    return git("show", "--format=", "--binary", "--no-ext-diff", sha)


def check(names):
    with tempfile.TemporaryDirectory(prefix="polimer-rollback-") as temp:
        env = dict(os.environ, GIT_INDEX_FILE=str(Path(temp) / "index"))
        git("read-tree", "HEAD", env=env)
        for name in names:
            git("apply", "-R", "--cached", "--3way", "--quiet", "-",
                env=env, data=inverse_source(name))
        if len(names) == len(COMMITS):
            # Keep the written report and this checker when reverting all code.
            git("diff", "--cached", "--exit-code", BASE, "--", "firmware",
                ":(exclude)firmware/tools/check_night_rollback.py", env=env)


def combinations(choices):
    """Stream distinct non-empty unions without materializing a power set."""
    def visit(available, required):
        largest = frozenset().union(*available)
        if not required <= largest:
            return  # a required change cannot be selected without a forbidden one
        if required == largest:
            if required:
                yield required
            return
        key = max(largest - required, key=order.get)
        yield from visit(available, required | {key})
        yield from visit(tuple(c for c in available if key not in c), required)

    order = {name: i for i, name in enumerate(COMMITS)}
    yield from visit(tuple(choices), frozenset())


def distinct_checks(actions, touched):
    initial = {plan(FEATURES), *(plan([name]) for name in FEATURES)}
    yield from sorted(initial)
    previous = []
    # Start with the largest path. Different projected unions on that path
    # produce different closed plans. For smaller paths check whether one
    # of the earlier paths can generate exactly the same plan.
    for changed in sorted(touched, key=lambda group: (-len(group), sorted(group))):
        choices = {action & changed for action in actions} - {frozenset()}
        for seq in combinations(choices):
            group = plan(seq)
            if group in initial:
                continue
            allowed = frozenset(group)
            # If any subset can generate this group, then the union of ALL
            # admissible edits does too (monotonicity and idempotence).
            if any(plan(frozenset().union(*(c for c in prior if c <= allowed))) == group
                   for prior in previous):
                continue
            yield group
        previous.append(choices)


def count_plans(actions):
    """Count nonempty, dependency-closed selections without building their power set."""
    # Each action is the complete closure of removing one selectable feature.
    # Associated, non-selectable patches are already determined by this choice.
    names = frozenset(actions)
    removed = {key: names & values for key, values in actions.items()}
    kept = {key: frozenset(other for other in names if key in removed[other]) for key in names}

    @lru_cache(maxsize=None)
    def count(remaining):
        if not remaining:
            return 1
        # Branch on the feature that settles the most other choices. Because
        # both relations are transitive, the remaining set is a sufficient key.
        key = max(remaining, key=lambda item: len(remaining & (removed[item] | kept[item])))
        if len(remaining & (removed[key] | kept[key])) == 1:
            return 1 << len(remaining)
        return count(remaining - removed[key]) + count(remaining - kept[key])

    return count(names) - 1


def representatives():
    # A patch can conflict only with changes to the same file. For each file
    # run one full, dependency-closed plan for every distinct sequence of edits
    # to that file. Independent choices on other paths do not change its index
    # entries. Include tests, tools and docs, and always check the whole undo.
    paths = {}
    for name, sha in COMMITS.items():
        for path in git("diff", "--no-renames", "--name-only", "-z", sha+"^", sha).split(b"\0"):
            if path:
                paths.setdefault(path, set()).add(name)
    actions = [frozenset(plan([name])) for name in FEATURES]
    touched = {frozenset(names) for names in paths.values()}
    return count_plans(dict(zip(FEATURES, actions))), distinct_checks(actions, touched)


def check_many(checks):
    """Reuse temporary indexes for shared first steps. Never cache across runs."""
    # An index after removing (X, Y) is the same starting point for every
    # continuation of (X, Y). Keep it only until its last child is visited.
    # An internal node is itself a successful check of the shorter sequence.
    root = {}
    for names in checks:
        node = root
        for name in names:
            node = node.setdefault(name, {})
    with tempfile.TemporaryDirectory(prefix="polimer-rollback-") as temp:
        # A three-way application writes new blobs. Keep them out of the
        # shared repository and release them at the end of each batch.
        objects = Path(temp) / "objects"
        objects.mkdir()
        alternate = git("rev-parse", "--path-format=absolute", "--git-path", "objects").decode().strip()
        env_base = dict(os.environ, GIT_OBJECT_DIRECTORY=str(objects),
                        GIT_ALTERNATE_OBJECT_DIRECTORIES=alternate)
        start = Path(temp) / "index"
        git("read-tree", "HEAD", env=dict(env_base, GIT_INDEX_FILE=str(start)))

        def visit(children, parent, prefix):
            for i, (name, more) in enumerate(children.items()):
                index = parent
                if i + 1 < len(children):
                    index = Path(temp) / f"level-{len(prefix)}"
                    shutil.copyfile(parent, index)
                env = dict(env_base, GIT_INDEX_FILE=str(index))
                names = prefix + (name,)
                try:
                    git("apply", "-R", "--cached", "--3way", "--quiet", "-",
                        env=env, data=inverse_source(name))
                except subprocess.CalledProcessError:
                    print("Конфликт при проверке", " ".join(names), file=sys.stderr)
                    raise
                if len(names) == len(COMMITS):
                    git("diff", "--cached", "--exit-code", BASE, "--", "firmware",
                        ":(exclude)firmware/tools/check_night_rollback.py", env=env)
                visit(more, index, names)

        visit(root, start, ())


def check_batches(checks):
    count = 0
    iterator = iter(checks)
    while True:
        batch = list(itertools.islice(iterator, 256))
        if not batch:
            return count
        check_many(batch)
        count += len(batch)
        if count % 4096 == 0:
            print(f"Проверено наборов: {count}", file=sys.stderr, flush=True)


def main(args):
    if args == ["--check-all"]:
        count, checks = representatives()
        tested = check_batches(checks)
        print(json.dumps({"inverse_patch_plans": count, "tested_representatives": tested,
                          "firmware_back_to_base": True}))
        return
    if args == ["--check-pairs"]:
        checks = {plan(FEATURES)}
        for n in (1, 2):
            checks.update(plan(keys) for keys in itertools.combinations(FEATURES, n))
        tested = check_batches(sorted(checks))
        print(json.dumps({"tested_distinct_plans": tested, "selection": "singles_pairs_and_full",
                          "firmware_back_to_base": True}))
        return
    if not args or any(key not in FEATURES for key in args):
        sys.exit("Укажите блоки через пробел (" + ", ".join(FEATURES) + ") или --check-pairs / --check-all")
    names = plan(args)
    check(names)
    print("Проверены обратные патчи", " ".join(names))
    print("Файлы и текущая ветка не менялись. Команды для чистого рабочего дерева")
    print("git switch -c rollback/" + "-".join(args).lower())
    print("git revert --no-commit", *(COMMITS[name][:12] for name in names))
    print('git commit -m "Откат ' + " ".join(names) + ' [skip ci]"')
    print("cd firmware && pio test -e native && pio run -e s3")


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except subprocess.CalledProcessError:
        sys.exit("Не удалось проверить патчи на HEAD. Сверьте историю ветки и сообщения Git.")
