#!/usr/bin/env python3
"""Labels, and a few closings, for the issues that have no asoft-report marker (older app versions and hand-written ones).

  python3 -I tools/issue-triage/backfill.py --repo OWNER/REPO [--plan labels] [--dry-run]    (default: a table, nothing changes)
  python3 -I tools/issue-triage/backfill.py --repo OWNER/REPO --plan labels --apply
  python3 -I tools/issue-triage/backfill.py --repo OWNER/REPO --plan close [--dry-run]       (the table of what it would do)
  python3 -I tools/issue-triage/backfill.py --repo OWNER/REPO --plan close --apply

The two plans are applied independently. Plan labels (the default) is labels only: it never comments on, closes or
reopens an issue. Plan close lists, and with --apply does, what the event workflow does for new issues: a setup that
stopped for lack of storage room gets one comment and is closed as not planned, and works:partial and the device limits
(no pointer authentication, GPU) only get a label. A works report is never commented on or closed. The closing applies only to an OPEN issue with no comment by
anyone but its author and no label that the helper did not make (a person's label means a person looked at it), that was
never reopened. Neither plan touches an issue that has a marker (the workflow does those). The rules are conservative:
generated text of the app is recognised by its fixed lines; an issue written by hand gets at most a system label, and
only when its title names one system.
"""
import argparse
import collections
import json
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import triage  # noqa: E402

SYSTEM_PATTERNS = (
    ("sys:ios27", re.compile(r"\bios\s?27\b", re.I)),
    ("sys:ios26", re.compile(r"\bios\s?26\b", re.I)),
    ("sys:ios16", re.compile(r"\bios\s?16\b", re.I)),
    ("sys:watchos", re.compile(r"\bwatch\s?os\b", re.I)),
    ("sys:macos", re.compile(r"\bmac\s?os\b", re.I)),
    ("sys:ios7", re.compile(r"\bios\s?7\b", re.I)),
    ("sys:duo", re.compile(r"\biphone\s?duo\b", re.I)),
    ("sys:visionos", re.compile(r"\bvision\s?os\b", re.I)),
)

# fixed first lines of the app's generated bodies
GEN_TEMPLATE_RE = re.compile(r"^\s*\*\*What were you doing(?:, and what went wrong| when it happened)\?\*\*")
WORKS_RE = re.compile(r"^This comes from the app's \"works\" report")
ROOTED_REPORT_RE = re.compile(r"^This comes from the app's \"how did it go\" report")
PORT_REQUEST_RE = re.compile(r"^.*\(\w+\), .*Android \d+ \(SDK \d+\)\. Floors: ", re.M)
GPU_CHECK_RE = re.compile(r"^\s*ASoftware iOS GPU check", re.I)
WHAT_HAPPENED_RE = re.compile(r"\*\*What happened:\*\*[ \t]*(.*)")
CRASH_RE = re.compile(r"crashed after|kernel panicked|panicked|was ended by signal|ended with (?:signal|exit code)|QEMU ended", re.I)
APP_VERSION_RE = re.compile(r"(?:^App: |\| App \| )(\d+(?:\.\d+)*(?:-[\w.]+)?) \(\d+\)", re.M)
GUEST_RE = re.compile(r"(?:^Guest: |\| Guest \| |\| Build \| )(.+)", re.M)
MODE_RE = re.compile(r"^Mode: (.+)$", re.M)


def systems_in(text):
    return [name for name, rx in SYSTEM_PATTERNS if rx.search(text or "")]


def classify(title, body):
    """[(label, rule name)] for one issue without a marker. Empty when nothing is certain."""
    title = title or ""
    body = body or ""
    out = []
    first = body.lstrip()[:200]
    generated = bool(GEN_TEMPLATE_RE.match(body))

    def put(label, rule):
        if label not in [l for l, _ in out]:
            out.append((label, rule))

    def app_label(rule):
        m = APP_VERSION_RE.search(body)
        if m:
            put("app:" + m.group(1), rule)

    titled_port = re.match(r"^Rooted mode port (request|update)\b", title) and "asoft-port-1:" in body
    if PORT_REQUEST_RE.search(body.split("\n", 1)[0]) or titled_port:
        put("port-request", "port-request-body")
        put("mode:rooted", "port-request-body")
        return out
    if ROOTED_REPORT_RE.match(first):
        put("rooted-report", "rooted-report-body")
        put("mode:rooted", "rooted-report-body")
        app_label("rooted-report-body")
        return out
    if WORKS_RE.match(first):
        put("report:works", "works-body")
        g = GUEST_RE.search(body)
        for s in systems_in(g.group(1).split("(")[0] if g else title)[:1]:
            put(s, "works-guest-line")
        m = MODE_RE.search(body)
        if m:
            low = m.group(1).lower()
            if low.startswith("rooted"):
                put("mode:rooted", "works-mode-line")
            elif low.startswith("without root") or low.startswith("rootless"):
                put("mode:rootless", "works-mode-line")
        app_label("works-body")
        v = APP_VERSION_RE.search(body)
        if any(triage.works_old(l[len("sys:"):], v.group(1) if v else "") for l, _ in out if l.startswith("sys:")):
            put("works:old", "works-old-qemu-system")
        return out
    if GPU_CHECK_RE.match(first) or (generated and re.match(r"^GPU check:", title)):
        put("gpu-check", "gpu-check")
        app_label("gpu-check")
        return out

    if generated:
        wh = WHAT_HAPPENED_RE.search(body)
        happened = wh.group(1) if wh else ""
        m_closed = re.match(r"^The app was closed by Android while (?:the )?(.+?)( setup)? was running", title)
        kind = None
        if m_closed:
            kind = ("report:setup", "closed-by-android-setup") if m_closed.group(2) or "setup" in m_closed.group(1) \
                else ("report:crash", "closed-by-android-guest")
        elif re.match(r"^Setup record\b", title):
            kind = ("report:app", "setup-record")
        elif re.match(r"^(?:(?:iOS|watchOS|macOS)\b[^:]{0,40}\bsetup:|Setup:|Setup stopped|Import setup|Import stopped)", title, re.I):
            kind = ("report:setup", "setup-title")
        elif CRASH_RE.search(happened):
            kind = ("report:crash", "crash-what-happened")
        elif re.match(r"The app crashed|The app stopped responding", title):
            kind = ("report:crash", "app-crash-title")
        elif re.match(r"(?:The )?app's log|App log|[^\n]{1,40}, from Logs\s*$", happened, re.I):
            kind = ("report:app", "app-log-what-happened")
        if kind:
            put(*kind)
        # system: the title first, then the "What happened" line, then the guest line of the table
        sysl = systems_in(title) or systems_in(happened)
        if not sysl:
            g = GUEST_RE.search(body)
            sysl = systems_in(g.group(1).split(",")[0] if g else "")
        if kind:
            for s in sysl[:2]:
                put(s, "system-title-or-guest")
        if kind and re.match(r"^Rooted mode\b", title):
            put("mode:rooted", "title-rooted")
        m = MODE_RE.search(body)
        if kind and m:
            low = m.group(1).lower()
            if low.startswith("rooted"):
                put("mode:rooted", "mode-line")
            elif low.startswith("without root"):
                put("mode:rootless", "mode-line")
        if kind:
            app_label(kind[1])
            return out

    # written by hand: a system label from the title, and only when the title names exactly one
    sysl = systems_in(title)
    if len(sysl) == 1:
        put(sysl[0], "title-names-one-system")
    return out


def device_and_partial(title, body):
    """[(label, rule)] for the labels of the closing rules, for one issue without a marker: works:partial for a works report
    that says it works only in part, device:no-room / device:no-pac / device:gpu for the app's generated refusals."""
    body = body or ""
    first = body.lstrip()[:200]
    if WORKS_RE.match(first):
        return [("works:partial", "works-partial")] if triage.works_partial(title, body) else []
    if not (GEN_TEMPLATE_RE.match(body) or GPU_CHECK_RE.match(first)):
        return []
    kind = triage.refusal_kind(title, body)
    if kind is None and GPU_CHECK_RE.match(first):
        kind = "gpu"
    return [("device:" + kind, "device-" + kind)] if kind else []


def drop_present(candidates, present):
    """Removes what the issue has already: the same label, and a second value of a single-valued group."""
    groups = ("report:", "mode:", "app:")
    out = []
    for label, rule in candidates:
        if label in present:
            continue
        if any(label.startswith(g) and any(p.startswith(g) for p in present) for g in groups):
            continue
        out.append((label, rule))
    return out


def plan_issue(issue):
    """[(label, rule)] to add to one issue (REST- or `gh issue list`-shaped dict); [] for one with a marker."""
    if triage.parse_marker(issue.get("body")):
        return []
    title, body = issue.get("title"), issue.get("body")
    return drop_present(classify(title, body) + device_and_partial(title, body), triage.label_names(issue))


# the actions of plan close
CLOSE_NOT_PLANNED = "comment+close not planned"
LABEL_ONLY = "label only"


def login_of(person):
    return ((person or {}).get("login") or "").lower()


def only_author_commented(comments, author):
    """True when every comment is by the issue's author (gh shape "author", REST shape "user")."""
    who = login_of(author)
    return all(who and login_of(c.get("author") or c.get("user")) == who for c in comments)


def close_eligible(issue):
    """True for an old issue the helper may comment on and close: open, no marker, no comment by anyone but the author, no
    label that a person made, and no label saying duplicate or old version. The state is "OPEN" (gh) or "open" (REST)."""
    if (issue.get("state") or "").lower() != "open" or triage.parse_marker(issue.get("body")):
        return False
    if not only_author_commented(issue.get("comments") or [], issue.get("author") or issue.get("user")):
        return False
    names = triage.label_names(issue)
    return all(triage.is_helper_label(n) for n in names) and not ({"duplicate?", "old-version"} & names)


def plan_close(issue):
    """(action, rule, [labels to add], comment tag or None, close reason or None) for one issue without a marker, or None.

    The label-only rules (works:partial, device:no-pac, device:gpu) apply to every such issue; the closings only when
    close_eligible(issue) and, for the caller, when nobody reopened it."""
    if triage.parse_marker(issue.get("body")):
        return None
    title, body = issue.get("title"), issue.get("body")
    have = triage.label_names(issue)
    first = (body or "").lstrip()[:200]
    extra = device_and_partial(title, body)
    labels = [l for l, _ in extra if l not in have]
    rule = extra[0][1] if extra else None
    if WORKS_RE.match(first):
        if extra:
            return (LABEL_ONLY, rule, labels, None, None) if labels else None
        return None  # a works report is only labelled (by plan labels), never commented on or closed
    if extra and extra[0][0] == "device:no-room":
        if close_eligible(issue):
            return (CLOSE_NOT_PLANNED, rule, labels, "closed-no-room", "not_planned")
        return (LABEL_ONLY, rule, labels, None, None) if labels else None
    if extra:
        return (LABEL_ONLY, rule, labels, None, None) if labels else None
    return None


def fetch_issues(repo, with_comments=False):
    fields = "number,title,body,labels,state" + (",author,comments" if with_comments else "")
    r = subprocess.run(
        ["gh", "issue", "list", "-R", repo, "--state", "all", "--limit", "5000", "--json", fields],
        capture_output=True, text=True, encoding="utf-8", check=True)
    return json.loads(r.stdout)


def report(rows, out):
    out.write("%-6s %-6s %-44s %-34s %s\n" % ("number", "state", "title", "labels it would add", "rule"))
    counts = collections.Counter()
    for issue, adds in rows:
        if not adds:
            continue
        for l, _ in adds:
            counts[l] += 1
        out.write("%-6s %-6s %-44s %-34s %s\n" % (
            "#%d" % issue["number"], issue["state"].lower(), (issue["title"] or "")[:42].replace("\n", " "),
            ", ".join(l for l, _ in adds), ",".join(sorted({r for _, r in adds}))))
    out.write("\nissues scanned: %d, with at least one label to add: %d, without: %d\n" % (
        len(rows), sum(1 for _, a in rows if a), sum(1 for _, a in rows if not a)))
    out.write("labels to add, by label:\n")
    for l, n in sorted(counts.items()):
        out.write("  %-22s %d\n" % (l, n))


def report_close(rows, out):
    out.write("%-6s %-6s %-44s %-26s %s\n" % ("number", "state", "title", "action", "rule"))
    by_action, by_rule = collections.Counter(), collections.Counter()
    for issue, p in rows:
        if p is None:
            continue
        by_action[p[0]] += 1
        by_rule[(p[0], p[1])] += 1
        out.write("%-6s %-6s %-44s %-26s %s\n" % (
            "#%d" % issue["number"], issue["state"].lower(), (issue["title"] or "")[:42].replace("\n", " "), p[0], p[1]))
    out.write("\nissues scanned: %d, with an action: %d\n" % (len(rows), sum(1 for _, p in rows if p)))
    out.write("by action:\n")
    for a, n in sorted(by_action.items()):
        out.write("  %-26s %d\n" % (a, n))
    out.write("by action and rule:\n")
    for (a, r), n in sorted(by_rule.items()):
        out.write("  %-26s %-16s %d\n" % (a, r, n))


def apply_close(gh, rows):
    existing = gh.existing_labels()
    for issue, p in rows:
        if p is None:
            continue
        n = issue["number"]
        _, _, labels, tag, reason = p
        if tag:
            if gh.reopened(n):
                print("skipped #%d: a person reopened it" % n)
                continue
            if not only_author_commented(gh.comments(n), issue.get("author")):
                print("skipped #%d: someone commented since the list was read" % n)
                continue
        gh.ensure_labels(labels, existing)
        gh.add_labels(n, labels)
        if tag:
            gh.comment(n, triage.with_tag(tag))
            gh.close(n, reason)
        print("done #%d: %s" % (n, p[0]))


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--repo", required=True)
    ap.add_argument("--plan", choices=("labels", "close"), default="labels",
                    help="labels: add labels only (default); close: the comments, closings and device labels")
    mode = ap.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true", help="print the table (default)")
    mode.add_argument("--apply", action="store_true", help="do what the plan lists")
    args = ap.parse_args(argv)
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if args.plan == "close":
        rows = [(i, plan_close(i)) for i in fetch_issues(args.repo, with_comments=True)]
        gh = triage.Gh(args.repo)
        # a person who reopened an issue once keeps it open: read-only check of the candidates' events
        for k, (issue, p) in enumerate(rows):
            if p and p[3] and gh.reopened(issue["number"]):
                rows[k] = (issue, None)
        report_close(rows, sys.stdout)
        if args.apply:
            apply_close(gh, rows)
        return 0
    rows = [(i, plan_issue(i)) for i in fetch_issues(args.repo)]
    report(rows, sys.stdout)
    if args.apply:
        gh = triage.Gh(args.repo)
        existing = gh.existing_labels()
        for issue, adds in rows:
            if adds:
                names = [l for l, _ in adds]
                gh.ensure_labels(names, existing)
                gh.add_labels(issue["number"], names)
                print("labelled #%d" % issue["number"])
    return 0


if __name__ == "__main__":
    sys.exit(main())
