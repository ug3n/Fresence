import json
import os
import pathlib
import sys

PLANS = pathlib.Path(__file__).resolve().parents[2] / "unsynced/board/claude/plans"


def load(file):
    try:
        return json.loads(file.read_text())
    except (OSError, ValueError):
        return None


def plan(args):
    session_id = os.environ.get("CLAUDE_CODE_SESSION_ID")
    if not session_id:
        sys.exit("tools/hooks/plan runs from a Claude Code session: CLAUDE_CODE_SESSION_ID is not set")
    file = PLANS / f"{session_id}.json"
    current = load(file)
    if args and args != ["done"] and not args[0].isdigit():
        current = {"steps": args, "current": 1}
    elif args and current:
        current["current"] = len(current["steps"]) + 1 if args == ["done"] else int(args[0])
    elif args:
        sys.exit("no plan yet: tools/hooks/plan \"step\" \"step\" ...")
    if current is None:
        return print("no plan")
    PLANS.mkdir(parents=True, exist_ok=True)
    file.write_text(json.dumps(current, ensure_ascii=False))
    for i, step in enumerate(current["steps"], 1):
        print(f"{'x' if i < current['current'] else '>' if i == current['current'] else ' '} {i}. {step}")


if __name__ == "__main__":
    plan(sys.argv[1:])
