"""Published state bytes per section from client logs: tools/perf/section-bytes.py <log>... (a fresence.log export,
a feedback log from unsynced/sentry, desktop app.log; one device per file). Reads publish_section_hour lines and prints
per device and section the hours seen, sends, sent and changed bytes a day, and the verdict of
the delivery-hardening design (D4) on regrouping by change rate."""
import argparse
import re
from collections import defaultdict
from pathlib import Path

FIELD = re.compile(r'(\w+)=("(?:[^"\\]|\\.)*"|\S+)')
REGROUP_RATIO = 3
REGROUP_DAILY_BYTES = 1 << 20
HOURS_A_DAY = 24


def rows(path):
    for line in Path(path).read_text(errors="replace").splitlines():
        if " publish_section_hour " not in line:
            continue
        fields = {k: v.strip('"') for k, v in FIELD.findall(line)}
        yield fields["section_id"], fields["hour"], int(fields["count"]), int(fields["bytes"]), int(fields["changed_bytes"])


def report(path):
    by_section = defaultdict(lambda: [set(), 0, 0, 0])
    for section, hour, sends, sent, changed in rows(path):
        s = by_section[section]
        s[0].add(hour)
        s[1] += sends
        s[2] += sent
        s[3] += changed
    print(f"## {path}\n")
    if not by_section:
        print("no publish_section_hour lines\n")
        return 0
    print("| section | hours | sends | sent/day | changed/day | sent/changed |")
    print("|---|---|---|---|---|---|")
    sent_day_total = changed_day_total = 0
    for section, (hours, sends, sent, changed) in sorted(by_section.items(), key=lambda kv: -kv[1][2]):
        scale = HOURS_A_DAY / len(hours)
        sent_day, changed_day = sent * scale, changed * scale
        sent_day_total += sent_day
        changed_day_total += changed_day
        ratio = sent / changed if changed else float("inf")
        print(f"| {section} | {len(hours)} | {sends} | {sent_day / 1024:.0f} KiB | {changed_day / 1024:.0f} KiB | {ratio:.1f} |")
    excess = sent_day_total - changed_day_total
    regroup = changed_day_total and sent_day_total > REGROUP_RATIO * changed_day_total and excess > REGROUP_DAILY_BYTES
    print(f"\nall sections: {sent_day_total / 1024:.0f} KiB sent a day, {changed_day_total / 1024:.0f} KiB changed;"
          f" regroup by change rate: {'warranted' if regroup else 'not warranted'}\n")
    return sent_day_total


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("logs", nargs="+")
    args = parser.parse_args()
    peak = max(report(p) for p in args.logs)
    print(f"honest maximum per device: {peak / 1024:.0f} KiB a day, the base for byte budgets (several times it)")


if __name__ == "__main__":
    main()
