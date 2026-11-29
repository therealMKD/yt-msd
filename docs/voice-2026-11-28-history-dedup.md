# 2026-11-28 — the duplicated half of history (measured)

`git log` was printing every commit before April 3rd 2026 twice. The cause is a fork at `8b58272` ("More colors - I definitely didn't spend 15 minutes getting the right shade of purple", 2026-03-26 21:13): from that commit two parallel chains were built carrying the same work — 54 pairs of commits with the same subject, the same author date, the same committer date, the same tree and the same patch-id. The two chains cross-merged through the usual `Merge branch 'main' of https://github.com/therealMKD/yt-msd` commits and rejoined at `47a929c` ("Resolve merge conflicts, maintaining ZipApp/Shiv enhancements and clean history", 2026-04-04). Everything from `47a929c` up is a single line, which is why the doubling stops at April.

## What was removed, and by which rule

`main`'s first-parent chain is the copy the repository has been walking all along, and `28d588b` is the head of the other copy's first-parent chain. Every pair was classified by that lineage: keep the copy the mainline reaches, drop the copy that lives on the fetched-side chain. Where a mainline merge merged in a copy from the dropped side, that copy is deleted and the merge becomes a plain commit with one parent. 54 commits went; no tree, no message, no author, and no date was touched.

## Measured after the rewrite

| | before | after |
| --- | --- | --- |
| commits on `main` | 442 | 388 |
| merge commits | 42 | 36 |
| tip tree | `c8d2a5d` | `c8d2a5d` |
| `git diff` old tip vs new tip | — | 0 lines |
| root commit | `9a74e97` | `9a74e97` |
| commits whose SHA is unchanged | — | 73 (everything below `47a929c`) |
| `(author date, subject)` pairs appearing twice | 54 | 0 |
| tags pointing at a commit reachable from `main` | 19 | 19 |
| `harness check` | 41 tests, pass | 41 tests, pass |

The rewrite was built by copying each surviving commit object byte for byte and rewriting only its `parent` lines (`build_dir_cython/tmp/dedup_rebase.ps1`), so 387 of the 388 commits hash to their original SHA; the one that must move is `47a929c`, the merge that stopped being a merge, and its 314 descendants.

One pair was left alone on purpose: `Untracked unecessary test files` (2026-11-23 20:03:55) and `Delete .test_harness/refactor directory` (2026-11-23 19:44:55) produce the same tree from different branches with different dates and different messages. That is a real merge of two real branches, not a duplicate, and it is after the cutoff anyway.

## The safety net

- `refs/backup/main-before-dedup` = `e4b3063` (the whole history before the rewrite, reachable and diffable).
- `build/yt-msd-pre-dedup-20261128.bundle` = all 128 refs verified, restorable with `git fetch <bundle>`.
- `build/tags_before_dedup.txt` = every tag with the commit it pointed at. Tags that sat on a dropped copy moved to its surviving twin: `CLI-Version` → `827815c`, `CLI-Version-1.1` → `2e4b9e2`, `GUI-BETA` → `167bda9`, `GUI-BETA2` → `ce5a98c`. The rest moved to the new SHA of the commit they already named.

## What this costs

`origin/main` still holds the old 442-commit history, so publishing this needs `git push --force-with-lease origin main` plus a re-push of all 19 tags, and anyone holding a clone of this repository has to throw it away and re-clone (or `git reset --hard origin/main`) — an old clone cannot merge cleanly onto rewritten history. Commits GitHub has already seen keep their SHAs in GitHub's own objects, so old PR links and old commit permalinks keep working; what changes is the tip of `main`.
