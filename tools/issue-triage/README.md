# Issue triage

Automation for the issues of this repository. Python 3, standard library only; GitHub is reached through the `gh` CLI
(`GH_TOKEN`). Tests: `cd tools/issue-triage && python -m unittest`.

| File | What it does |
|---|---|
| `triage.py event` | After an issue is opened or edited, or a comment is written (`.github/workflows/issue-triage.yml`): labels from the marker, old-version hint, duplicate hint, needs-info, `needs-zip` taken off when the zip came, and the works and device rules below. |
| `triage.py schedule` | Every 30 minutes (`.github/workflows/issue-triage-zip.yml`, also by hand): the reminder for a missing log zip and its close, and the close of a stale needs-info. |
| `backfill.py` | Older issues without the marker (`.github/workflows/issue-backfill.yml`, by hand, `apply` false by default). `--plan labels` (default): labels only. `--plan close`: the comments, closings and device labels of the rules below. |

Every comment of the helper ends with a hidden tag `<!-- asoft-triage:NAME -->` and is written once.

## What is closed

The helper closes an issue only by these rules, and at most once per issue ever (once one of its closing comments, tags
`closed-no-zip`, `closed-no-room`, `closed-no-info`, exists, it never closes that issue again, also not after a
person reopened it; it also asks the issue's events and leaves an issue alone that a person reopened). It never closes a
pull request, a hand-written issue, a crash, an issue labelled `duplicate?` or `old-version`, or one with a comment by a
person after the helper's last comment.

| Rule | Where | What it does |
|---|---|---|
| Works report | event; backfill labels | `kind=works` (old issues: the body starts with the app's "works" report line). Labels only (`report:works`, system, mode, app), never a comment and never a close: open works reports are the intake queue of the tested-phones list. A title or text that says it works only in part (`Partially Works`, `not working`, `does not work`, `partly`, `stuck on the logo`, `does not work at all`, `never booted`) also gets the label `works:partial`. The list of broken parts the app asks for (`Anything that does not work:`) does not count as partial on its own. |
| Old works report | event; backfill labels | A works report about iOS 26, iOS 16 or watchOS from an app older than 0.2.0 (those ran in QEMU then; 0.2.0 has no QEMU, so the report says nothing about it). Label `works:old` only; iOS 27 reports never get it. An app of 0.1.x writes no marker, so the event workflow also labels a marker-less works report (the labels the backfill would give it), and nothing else without a marker. Such a report is not a row of devices.json: by hand it goes to devices-0.1.json. |
| Not enough room | event; backfill close | A setup whose generated title and cause say `Not enough room`. Label `device:no-room`, one comment (`closed-no-room`: free space, run the setup again; the room each system needs is shown in the app), closed as **not planned**. |
| No pointer authentication | event; backfill labels | The generated title and cause say `This phone's CPU has no pointer authentication`. Label `device:no-pac` only: no comment, no close (data for a later port). |
| GPU | event; backfill labels | A generated title `GPU check: ...`, `Your GPU (...)` or `This phone's GPU (...)`, or the body of the older GPU check. Label `device:gpu` only. |
| Zip never came | schedule | `zip-req`, reminder written, no comment after the reminder for 3 days: comment `closed-no-zip`, closed as not planned. |
| Stale needs-info | schedule | The helper set `needs-info` (label and its comment), the body still has no description, the comment is 14 days old and the last comment is the helper's: comment `closed-no-info`, closed as not planned. Anyone writing after the helper cancels it. |

Old issues (no marker, `backfill.py --plan close`): the one closing (no room) applies only to an issue that is OPEN, has
no comment by anyone but its author, and carries no label outside the helper's own set (`LABELS` and `app:<version>`): a label
by a person means a person looked at it. The stale needs-info rule never applies to them. `works:partial`, `device:no-pac` and
`device:gpu` are labels only and apply to old issues in any state; the label plan (`--plan labels`) adds the same labels.
`--plan close` without `--apply` prints per issue the number, state, title, action (`comment+close not planned`, `label only`) and rule, and the counts.

## What the app must write

The last non-empty line of the body of every issue the app opens (every link, whatever its kind):

    <!-- asoft-report v1 kind=<crash|setup|app|describe|works|port|port-status|rooted> system=<ios27|macos|ios16|watchos|none> mode=<rooted|rootless|none> app=<versionName> sig=<12 lowercase hex or -> [zip-req] -->

`zip-req` only when the person was told to attach a log zip. `app` is letters, digits and `. _ + -` (`0.1.9.3-dev`), or
`unknown`. Unknown keys are ignored; a value outside the lists, a `sig` that is not 12 lowercase hex digits or `-`, or a
missing `kind` makes the marker malformed (the issue is then handled as one without a marker).

Only the last non-empty line of the body counts, and only when it is not quoted (does not start with `>`): a marker
anywhere else, in the person's description above all, is text. The kinds `port` (a port request), `port-status` (the status of
a port the phone has, from the rooted mode's "how did it go" report) and `rooted` (the same report for a phone with no port)
always have `mode=rooted`, `system=none` and `sig=-`; they get the labels `report:port`, `report:port-status` and
`report:rooted`, and never `needs-info` (nor does `works`).

`fixtures/markers.txt` lists marker lines both sides must agree on: `test_triage.py` parses them, and the app's
`ReportMarkerTest` rebuilds each one with `ReportMarker.line`.

The body outside the marker, for the needs-info check (not for `kind=works`, `port`, `port-status`, `rooted`):

- A line `Description` (also accepted: `## Description`, `**Description**`, `**Description:**`), and under it what the
  person wrote. The app writes it as a blockquote (every line `> text`, an empty one `>`; `<!--`, `-->`, tags and the words
  `asoft-report` / `asoft-triage` are made harmless), so nothing in it can be a heading, bold line, table, `<details>` or rule:
  the description is the quoted lines up to the first unquoted non-empty line. The older form, unquoted text up to the next
  heading, bold line, table, `<details>` or rule, is still read. Nothing there (or only an HTML comment, a placeholder like
  `_No response_`, or empty quote lines) counts as empty. A body with no such heading is not judged.
- A heading `Error lines` (also accepted: `Errors`, `Cause`) with the error lines below it (a code fence with something in it).
  If this section has content, the issue is not marked needs-info even when the description is empty.

A log zip counts when the issue body, or a comment by the issue's author, holds a link
`https://github.com/user-attachments/files/<id>/<name>.zip` or `https://github.com/<owner>/<repo>/files/<id>/<name>.zip`.

## Versions

The newest published release whose tag is a plain version (`v0.1.9.3`) is "the newest version". Drafts, pre-releases, data
kits (`hosted27-kit-...`), test builds (`test-976-sysmem`, `v0.1.6-mali1`) and tags of any other form (for example a Windows
launcher with its own tag naming) are not taken. Versions compare as numbers part by part; a suffix such as `-dev` is dropped.

## Labels

`report:crash|setup|app|describe|works|port|port-status|rooted`, `sys:ios27|ios26|ios16|watchos|macos|ios7|duo|visionos`, `mode:rooted|rootless`, `app:<version>`,
`old-version`, `duplicate?`, `needs-info`, `needs-zip`, `works:partial`, `device:no-room`, `device:no-pac`, `device:gpu`; the backfill also uses `port-request`, `rooted-report`, `gpu-check`.
Missing labels are created with the colours of the table in `triage.py`.
