#!/usr/bin/env python3
"""Check Android night changes in a temporary Git index and print a reversible recipe."""
import argparse
from functools import lru_cache
import os
from pathlib import Path
import subprocess
import tempfile

BASE = "56593dd3f1497d1ae5c730fdc7da1d7d015a27b4"
# Each dependency is a prerequisite of the named change.
NEEDS = {
    "A22": {"A10"},
    "A02": {"A01"},
    "A03": {"A02", "G01", "A03a"},
    "A03a": {"A03"},
    "A04": {"A03"},
    "A05": {"A04"},
    "A06": {"A05"},
    "A23": {"A15"},
    "A43": {"A27"},
    # Startup settings share the link handshake, fixture and phone evidence gate.
    "A64": {"A39", "G42"},
    "A66": {"A65"},
    "A67": {"A66"},
    "A68": {"A67"},
    "A69": {"G09"},
    "A76": {"G02"},  # Neighboring active target and stride commands.
    "A121": {"K07"},  # The combined kilometer review owns the split endpoint.
    "A165": {"G48"},  # The same interaction fixture uses the single entry for new marks.
    "A170": {"A01"},  # Emulator row in the new settings navigation.
    "A171": {"A35"},  # The same simulator constructor receives the uptime clock.
    "A188": {"A102", "A143"},
    "A190": {"A58"},
    "A193": {"A58"},
    "A195": {"A57"},
    "A197": {"A104"},
    "A211": {"A78"},
    "A219": {"A71"},
    "A225": {"A30"},
    "A226": {"A08"},
    "A227": {"A147"},
    "A228": {"G51", "G49", "A165"},
    "A233": {"A165"},
    "A230": {"A163"},
    "A242": {"A148"},
    "A244": {"A211"},
    "A77": {"A71"},  # Delivery warning and stride share the same ACK fixture.
    "A114": {"A32"},  # Adjacent lifecycle subscriptions in AppViewModel.
    "A155": {"A154"},  # Count checks guard the same bounded export page.
    "A120": {"A92"},  # Shared scroll helper for settings screenshots.
    "A87": {"A15"},  # Backoff wakes on the failed-snapshot signal.
    "A07": {"A05"},
    "A08": {"A06", "A07", "M12", "A08a"},
    "A08a": {"A08"},
    "A09": {"A08"},
    "A15": {"M08"},
    "G03": {"G01"},
    "G04": {"G03"},
    "G05": {"G01", "G02", "G03", "G04"},
    "G06": {"G02", "M01"},
    "G07": {"G04", "G06", "M01"},
    "G08": {"G01", "G03"},
    "G09": {"G07"},
    "G11": {"G05", "G08"},
    "G12": {"G05", "G07", "G12a"},
    "G12a": {"G12"},
    "G14": {"M06"},
    "G15": {"G14"},
    "G13": {"G12", "G11", "M09"},
    "M02": {"M01"},
    "M02a": {"M02"},
    "M03": {"M01"},
    "M04": {"M03"},
    "M06": {"M03", "G05"},
    "M07": {"M01"},
    "M08": {"M03", "M07", "G07"},
    "M09": {"M04", "G05"},
    "M10": {"M09"},
    "M11": {"M10", "M08"},
    "M12": {"M11", "G15"},
    "M13": {"M12"},
    "M14": {"M13", "G17"},
    "G16": {"G13"},
    "G17": {"G16", "M06"},
    "G18": {"G17"},
    "G19": {"G17"},
    "G20": {"G19"},
    "G21": {"G19"},
    "G22": {"G20", "G21"},
    "G23": {"G16"},
    "G24": {"G21"},
    "G25": {"G20", "G24"},
    "G26": {"G25"},
    "G27": {"G26"},
    "G28": {"G17"},
    "G29": {"G25", "G28", "G29a"},
    "G29a": {"G29"},
    "G30": {"G29"},
    "G31": {"G30"},
    "G32": {"G27"},
    "G33": {"G32"},
    "G34": {"G22", "G32"},
    "G35": {"G31", "G32", "G34"},
    "G36": {"G33", "G35"},
    "L05": {"L04"},
    "G37": {"G13", "G23", "M11"},
    "G38": {"G37", "G36", "K09", "H12", "H08", "A09", "M14"},
    "G39": {"G38", "G18"},
    "G40": {"G39"},
    "G41": {"G40"},
    "G42": {"G41","G18"},
    "M15": {"G40"},
    "A17": {"M15"},
    "M16": {"M15"},
    "M17": {"M15", "G42"},
    "G43": {"M17", "M16"},
    "G44": {"G43"},
    "G45": {"G44"},
    "G46": {"G45"},
    "G47": {"G45"},
    "G48": {"G47"},
    "G49": {"G47"},
    "G50": {"G45"},
    "G51": {"G50"},
    "L04": {"L03", "L02"},
    "L02": {"L01", "G01"},
    "H02": {"H01"},
    "H07": {"H02"},
    "H08": {"H03"},
    "H09": {"H04"},
    "H10": {"H09"},
    "K02": {"K01", "H03"},
    "K03": {"K02"},
    "K05": {"K04", "K03"},
    "K06": {"K05"},
    "K07": {"K06"},
    "K08": {"K07"},
    "K09": {"K07"},
    "H06": {"H02"},
}
ROOT = Path(__file__).resolve().parents[1]


def git(*args, env=None, data=None):
    cmd = ["git", "-C", str(ROOT), *args]
    return subprocess.run(cmd, check=True, input=data, capture_output=True, env=env).stdout


def word(*args, **kwargs):
    return git(*args, **kwargs).decode().strip()


def history(head):
    git("merge-base", "--is-ancestor", BASE, head)
    changes = {}
    # New blocks can declare prerequisites in a commit trailer, e.g. Polimer-Needs: G44 M01
    fmt = "--format=%H %s%x00%(trailers:key=Polimer-Needs,valueonly,separator=%x20)"
    lines = word("log", "--reverse", fmt, BASE + ".." + head).splitlines()
    for line in lines:
        summary, trailers = line.split("\0", 1)
        sha, tag, title = summary.split(" ", 2)
        required = set(trailers.split())
        missing = required - changes.keys()
        if missing:
            raise ValueError(f"{tag} ссылается на отсутствующие или более поздние блоки {sorted(missing)}")
        if required:
            NEEDS.setdefault(tag, set()).update(required)
        if tag in changes or len(git("rev-list", "--parents", "-1", sha).split()) != 2:
            raise ValueError(f"В истории есть слияние или повторный код блока {tag}. Проверьте ветку.")
        changes[tag] = sha, title
    return changes


def expand(tags, adding):
    tags = set(tags)
    while True:
        before = tags.copy()
        for block, needs in NEEDS.items():
            if adding and block in tags:
                tags.update(needs)
            if not adding and needs & tags:
                tags.add(block)
        if before == tags:
            return tags


@lru_cache(maxsize=256)
def commit_patch(sha, all_files):
    # Keys are full commit IDs, never branch names. The cache dies with this run.
    return git("diff", "--no-ext-diff", "--no-textconv", "--binary", "--full-index",
               sha + "^", sha, "--", *([] if all_files else ["android"]))


def simulate(first, commits, undo, all_files=False):
    with tempfile.TemporaryDirectory() as folder:
        env = dict(os.environ, GIT_INDEX_FILE=str(Path(folder) / "index"))
        git("read-tree", first, env=env)
        for tag, sha in commits:
            patch = commit_patch(sha, all_files)
            if not patch:
                continue
            try:
                git("apply", "--cached", "--3way", *(["-R"] if undo else []), env=env, data=patch)
            except subprocess.CalledProcessError as error:
                raise ValueError(f"Конфликт в блоке {tag}. Проверьте зависимости.\n" +
                                 error.stderr.decode(errors="replace")) from error
        return word("write-tree", env=env)


def check_each(head, changes):
    """Exercise all individual add and drop plans without modifying the checkout."""
    tags = set(changes)
    for tag in tags:
        missing = NEEDS.get(tag, set()) - tags
        if missing:
            raise ValueError(f"{tag} требует отсутствующие блоки {sorted(missing)}")
    # Reuse only exact prefixes of the same path. Never infer the reverse
    # result from the forward tree, even when the requested choices coincide.
    @lru_cache(maxsize=1024)
    def chunk(first, steps, undo):
        return simulate(first, steps, undo)

    def replay(first, steps, undo):
        for start in range(0, len(steps), 8):
            first = chunk(first, tuple(steps[start:start + 8]), undo)
        return first

    for tag in changes:
        for adding in (True, False):
            selected = expand({tag}, adding) & tags
            keep = selected if adding else tags - selected
            forward = [(code, sha) for code, (sha, _) in changes.items() if code in keep]
            reverse = [(code, sha) for code, (sha, _) in reversed(list(changes.items())) if code not in keep]
            a = replay(BASE, forward, False)
            b = replay(head, reverse, True)
            if word("rev-parse", a + ":android") != word("rev-parse", b + ":android"):
                raise ValueError(f"Дерево Android для {tag} разное при прямом и обратном применении")
    print("Сверены прямой и обратный пути", len(changes) * 2, "вариантов")


def main():
    parser = argparse.ArgumentParser(description="Проверка отката в отдельном индексе без изменения веток и файлов")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--list", action="store_true", help="показать коды блоков")
    mode.add_argument("--check-each", action="store_true", help="сверить добавление и откат каждого блока")
    mode.add_argument("--all", action="store_true", help="сверить полный откат с исходным деревом")
    mode.add_argument("--drop", nargs="+", help="убрать блоки вместе с зависимыми изменениями")
    mode.add_argument("--only", nargs="+", help="добавить только выбранные блоки и их зависимости")
    parser.add_argument("--patch", action="store_true", help="напечатать только патч для git apply")
    args = parser.parse_args()
    if args.patch and (args.list or args.check_each):
        parser.error("--patch требует --only, --drop или --all")
    head = word("rev-parse", "HEAD")
    changes = history(head)
    if not args.all:
        changes = {tag: value for tag, value in changes.items()
                   if git("diff", "--name-only", value[0] + "^", value[0], "--", "android")}
    if args.check_each:
        check_each(head, changes)
        return
    if args.list:
        for tag, (sha, title) in changes.items():
            print(f"{tag:6} {sha[:9]} {title}")
        return
    selected = set(args.drop or args.only or changes)
    if selected - changes.keys():
        parser.error("Неизвестные коды " + ", ".join(sorted(selected - changes.keys())))
    adding = bool(args.only)
    affected = expand(selected, adding)
    steps = [(tag, sha) for tag, (sha, _) in changes.items() if tag in affected]
    if not adding:
        steps.reverse()
    if not steps:
        parser.error("Нет изменений для проверки")
    first = BASE if adding else head
    tree = simulate(first, steps, not adding, args.all)
    if args.all and tree != word("rev-parse", BASE + "^{tree}"):
        raise ValueError("Исходное дерево не совпало")
    if args.patch:
        import sys
        sys.stdout.buffer.write(git("diff", "--no-ext-diff", "--no-textconv", "--binary", "--full-index", first, tree))
        return
    print("Проверены патчи", " ".join(tag for tag, _ in steps))
    print("Дерево после применения", tree)
    print("Сборку и тесты выбранной комбинации нужно проверять отдельно.")
    print("Команды для отдельной пробной ветки")
    if not args.all:
        print("git worktree add -b review/polimer-choice ../polimer-choice " + first)
        selection = ("--only " if adding else "--drop ") + " ".join(sorted(selected))
        print("python3 tools/night_select.py " + selection + " --patch | git -C ../polimer-choice apply --index -")
        print("git -C ../polimer-choice diff --cached --stat")
    else:
        print("Вместо последовательной отмены можно сразу открыть исходную версию")
        print("git worktree add --detach ../polimer-before " + BASE)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, subprocess.CalledProcessError) as error:
        raise SystemExit(str(error))
