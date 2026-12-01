# Specification — 0.1.0 kickoff

## Scope
A single Maven library with public domain records and a JGit-backed service. One repository per service instance; multiple independent repositories can be opened separately. No Wicket, GeoServer, Spring or REST dependencies. Java 17 baseline is a provisional choice. API is not yet stable.

## Operations
- Initialize, open, clone (validate selected tree before materializing).
- Repository status, staged/unstaged changes, tracked file browsing and bounded blob reads, commit history, per-revision changed paths and diff against its parent, arbitrary revision diff and working diff (untracked files listed in status, not in patch).
- Commit all eligible changes with explicit identity; safely discard eligible pending changes; branch and lightweight tag creation/listing; activate branch or detached revision; restore a historical tree as a new commit on current branch. A restore commit is created after `ConfigurationLifecycle.afterActivation`, so validated filesystem changes produced by the host activation/reload are included in the restored version and the working tree finishes clean.
- Managed ignore rules plus user rules; mandatory path and content validation independent of ignore semantics.
- Fetch, fast-forward-only pull and non-forced push with explicit remote and optional credentials. No merge conflict UI, force push, arbitrary reset, or automatic background sync.

## Lifecycle
Activation requires a clean tree and existing recovery commit. Validate old and target trees; host quiesces writers in beforeActivation; apply target; validate and reload via hooks; on failure attempt restoration and host rollback; finished releases host locks. Failure to release or recover is surfaced. No atomicity across filesystem and runtime; no crash recovery journal yet. Host must exclude external Git writers and coordinate all application writes; synchronization is per instance only. A branch is not an isolated runtime.

## Acceptance
Verify initial commits, additions/deletions, diffs, branch switching, detached checkout, tags, historical restore preserving ancestry, rejected dirty activation, policy violations, rollback on reload failure, local bare remote round trip and divergent pull rejection. Current tests cover a subset; remaining cases are release gates. No production compatibility claim until tested.
