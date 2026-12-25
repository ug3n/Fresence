---
name: merge
description: Collect agent branches from worktrees and fast-forward master in a tree shared by parallel sessions with uncommitted edits. Use when agents finished a portion and their commits go to master - "merge", "collect the branches", "land it on master", or before a fast-forward that touches files other sessions edit.
---

# Merge into the shared tree

Parallel sessions share the main tree and keep uncommitted edits in it. `git stash` is shared by all sessions and worktrees: don't use it, park your own work as a WIP commit. Don't push unless the user asks to; what gets pushed is the branch `green` (the newest commit that passed the landing queue's checks), not master.

An independent lane runs focused checks, commits its own paths, runs `tools/test/verify --submit <own paths>` once and returns the branch, commit and request id immediately. Keep its worktree until the verdict. The coordinator handles failures reported on its next tool call or prompt. Use this skill to collect several branches into one batch. The landing queue (`tools/merge/train.py`) is the only way onto master.

1. Make an integration branch from master in its own worktree: `git worktree add -b <name> unsynced/wt/<name> master`, `git cherry-pick` the agents' commits into it in order, skip stubs and temporary commits. An agent continuing on top starts with `git -C <its worktree> switch -C <its branch> <name>`.
2. Before merging check the base is master: `git merge-base --is-ancestor master <name>`. Master may have been rewritten (re-signed commits), then `git rebase --onto master <old base> <name>`.
3. Land the batch right after step 2, with the commits in the integration worktree and a clean tree. The queue picks the checks itself: the delta of the checks whose input keys moved against the last verdict, so there is no scope to choose and no tier by path; a build file makes the delta every check, an unchanged input makes it empty. Run `tools/test/verify --train` in the background: it blocks for the queue window (none for a lone branch on an idle queue, 5 minutes when others join, the running cycle's time when one runs), then the delta. It needs a clean worktree, no merge commits and a working signing key (`ssh-add`). The branch need not be rebased: a stack of branches that descends from master is taken as it is, the others are cherry-picked onto the master of that moment. Never run `--full`, `--all`, `--nightly` or `--master` by hand to land. The last line is the verdict, its exit status says what next:
   - 0 "landed in <sha>": master is already fast-forwarded; a set whose failures are all in the red master record lands too. Remove the worktree and the branch (`git branch -D`, master holds copies of its commits). "already on master" is also 0: nothing to land.
   - 1 red: a red set is final at the tip, there is no flake pass. The leader reran the failing tasks at master and then at each member's commit, once; members before the culprit landed (their verdict says 0). The culprit's verdict names the failing tasks and "fails alone" or "fails together with <branches>": fix it in the branch and enqueue again. Members after the culprit were queued again by the leader and just keep waiting. "needs a human": the head was on two red trains or the failing tasks are unreadable, look at the log the verdict names, nothing is re-queued. A known red class is not rerun until an input of it moves.
   - 2 refused at the start: a dirty worktree, merge commits in the branch (rebase them away) or "signing needs the agent: ssh-add" (add the key, enqueue again).
   - 4: master itself is red with failures its red record does not hold yet; the queue records them, nothing of the batch lands until master is fixed or the record holds them.
   - 5 green but not landed: foreign edits of the main checkout overlap the batch and do not merge three-way into its version of the file (a clean merge is carried over), another git process held the index lock through every retry, or the main checkout is not on master. The verdict names the leader's branch: only that session does step 4 with `git merge --ff-only train-<n>` (the branch the verdict names); the other members check `git merge-base --is-ancestor <sha> master` and go on. A master that moved during the set is not handed back: the leader re-picks onto it, runs the delta at the new tip and lands.
   - 6 conflict with master: rebase on master, fix, `--train` again.
   - 7 the queue broke (a failed cherry-pick that is no conflict, an unexpected status of the set, the entry gone from the queue): read the message, it carries git's or the raw status; enqueue again once the cause is gone.
   - 124: the set hit its time limit; read the log the verdict names, do not merge, enqueue again.
   - A head of only `dev/` paths that no gradle check reads (python, shell, hooks) takes the tools lane: no window, no gradle set, `shellcheck -S error` of its shell files and the tests its paths reach (the whole `dev/` suite when a file reaches none); a red is exit 1 naming the test and final for that submit, a head that mixes in any other path takes the normal way. A line "is not on master" at the start of a run means master moved: rebase and start again. If gradle fails with `OutOfMemoryError` in `compileKotlin*`, it is load from neighbouring sessions: retry with `--max-workers=2`.
   - A lane looks at the images its change moves with `tools/build/gradle :desktopApp:recordRoborazziJvm --tests '<class>'` (the lines go to `unsynced/app/snapshots.local.manifest`) and commits no manifest: `tools/hooks/pre-commit` refuses it, and a manifest line or golden PNG in a cherry-picked commit is dropped from the batch. The queue settles goldens after the landing (a second render, one signed `test(snapshot): goldens of <G>..<H>` commit); a change that needs the whole suite waits for the night run; a snapshot assertion that fails goes to the red master record like any check.
   - A red master blocks no landing; its record names the range and the likeliest commits, and the session whose commit is the first suspect looks first. After 2 hours the queue reverts the one commit the bisect names or quarantines the class into `nightly-tests.txt` with an issue.
3a. Review a batch that touches `client/` (Kotlin or tests) before the fast-forward, in parallel with step 3: one reviewer subagent with `model: sonnet`, given `git diff master...<name>` and `client/README.md` "Rules", asked for what lint cannot see and for nothing else. Checklist:
   - state has one owner: no field copied between a composable and its ViewModel, no flag beside a sealed phase that the phase should carry;
   - holders are `UiViewModel`s; a screen takes the ViewModel, its content takes state and events;
   - a phase is a sealed type with a pure `on(event)` and an edge-table test; every new edge is in the table;
   - a wait is a signal (`awaitDrawn`, `awaitUntil`, `awaitSteadyFrames`), not a `delay` or a frame count;
   - no new suppression, baseline entry or ratchet ceiling raise; a ceiling goes down when the code it counted is gone;
   - a test pins the symptom or the rule, sits at the lowest layer that reproduces it, fails without the change, and asserts something; a fix has the test named after the symptom or a `No-Test:` trailer.
   A finding blocks the fast-forward until it is fixed or answered in the commit body. A batch of only docs, `dev/` or `.claude/` paths skips the review.
4. Overlap with foreign edits: `git diff --name-only master <name>` against `git status --short` of the main tree. Ask the owners through `ListAgents` and `SendMessage` (commit or "not mine"). If waiting is not possible, save and restore:
   ```
   git diff HEAD -- <files> > unsynced/patches/<name>-foreign.patch
   git diff --cached -- <files> > unsynced/patches/<name>-foreign-staged.patch
   git checkout HEAD -- <files>
   git merge --ff-only <name>
   git apply --3way unsynced/patches/<name>-foreign.patch
   git restore --staged <files>
   git apply --cached unsynced/patches/<name>-foreign-staged.patch
   ```
   `git diff HEAD` and `checkout HEAD` take the staged part too; without `HEAD` it stays in the index and breaks the fast-forward. The last command puts the foreign edits back into the index; if it doesn't apply, they stay unstaged, tell the owners. A `--3way` conflict in lists (render cases, tests) is usually solved by keeping both sides. zsh does not split a string into words: pass files as arguments or an array `O=(${(f)"$(<list>)"})`. Afterwards check that every added patch line is in the file and tell the owners where the patch is.
5. A file with foreign edits is committed with only your part: build the `HEAD` version plus your change in a temporary file, `git update-index --cacheinfo 100644,$(git hash-object -w <file>),<path>`, make the same change in the working file, `git commit` (details in CLAUDE.md, "Git").
6. Remove the agents' worktrees and the integration branch if their `git status` is empty: `git worktree remove`, `git branch -D`.
