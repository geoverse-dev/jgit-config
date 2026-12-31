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
Credentials are operation-scoped, non-serializable closeable objects. Callers
must close them after use; the library clears its temporary transport-provider
copies on success or failure. The host owns secret sourcing, including process
environment injection. Environment loading does not belong in this library.

Activation requires a clean tree and existing recovery commit. Validate old and target trees; the host quiesces writers in beforeActivation; apply target; validate and synchronously reload via afterActivation; verifyActivation must succeed before reporting completion. On failure, restore the previous tree, invoke onRollback and verifyRollback, and surface recovery failures. finished releases host locks. All hooks must complete synchronously; hosts that cannot reload inside an HTTP request must dispatch the whole transaction outside it.

activationState() exposes a best-effort journal in .git/gitconfig-activation.properties. Pending or failed recovery blocks subsequent mutations, including after reopening the repository. This detects interrupted work; it does not provide automatic crash recovery or filesystem/runtime atomicity. Restore and fastForward(revision, normalizationIdentity) can record eligible reload normalization with the explicit actor identity, including after verified compensation. fastForward(revision) retains its existing behavior without automatic normalization commits. Ignored and protected files are never removed by compensation. Host operators must review interrupted states and recover manually before clearing a journal. Hosts must exclude external Git writers and coordinate application writes; synchronization is per instance only. A branch is not an isolated runtime.

## Acceptance
`ConfigurationSnapshot` is immutable and bounded to 20,000 files/64 MiB in total,
with the existing 16 MiB per-blob bound. `snapshot(revision)` revalidates every
tracked path, mode and blob. `candidateSnapshot()` checks the index and complete
eligible working tree, including untracked additions and deletions, without
staging it. Hosts supply `validateSnapshot` for domain references; blockers stop
saving/publication/export, while warnings remain separate. Publication checks
every reachable commit, not just HEAD.

Snapshots support bounded full-file textual comparison, host-selected readable
paths, strict UTF-8/binary exclusion, and ZIP export without .git metadata.
These APIs do not make the unrestricted legacy raw diff/blob APIs safe for UI.
`export` revalidates on each call. A host must authorize the actual download.

`ConfigurationLifecycle.audit` receives timestamp/action/revision/outcome for
executed operations; the host adds the authenticated actor and persists it.
STARTED must be recorded before mutation; SUCCEEDED/FAILED describe the result.
Audit failure is surfaced, never silently ignored. Audit is not atomic with Git,
so an interrupted operation may have only STARTED and requires review.
`ConfigurationFailure` exposes sanitized categories without raw remote errors.

Hosts can attach `RemoteAccessPolicy` to an opened instance to pin exact
destinations and a 1–300 second transport inactivity timeout. Restricted mode
checks configured fetch/push URLs and the actual transport URI, rejects rewrite
and URL-specific HTTP overrides, disables redirects and enables TLS checking.
Fetch imports branch refs into the requested remote namespace without activating
them. `remoteState` reports the last observed branch comparison without network
access. Core also permits explicitly approved file URLs for controlled local
integrations; hosts decide which schemes are exposed to their users.

Verify initial commits, additions/deletions, diffs, branch switching, detached checkout, tags, historical restore preserving ancestry, rejected dirty activation, policy violations, rollback on reload failure, local bare remote round trip and divergent pull rejection. Current tests cover a subset; remaining cases are release gates. No production compatibility claim until tested.
