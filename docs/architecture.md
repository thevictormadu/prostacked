# Architecture

`core/` contains pure Kotlin models, argument-safe subprocess execution, Git checkout/clone locking, REST/GraphQL adapters, native stack commands, durable draft storage, publication reconciliation, workspace caching, and Copilot edit validation.

`ui/` owns the project service, two-tab tool window, separate summary/diff/stack FileEditors, sidebar changed-file tree, native DiffRequestPanel, comment inlays, composers, publication preview, and stack wizard. It does not extend internal implementation classes from JetBrains' GitHub plugin.

## Invariants

- Editor identities include repository root, repository slug, account, PR number, and view type. An inactive tab cannot use the active PR’s drafts or actions. Diff loads are cancellable and have generation checks so delayed results cannot replace a newer file selection.
- The sidebar switches between a persistent filtered PR list and PR details. Back navigation preserves checkout and editor tabs. PR activation opens the summary, while file selection opens the diff.
- Published PRs open from either main tab. A stack layer can open its PR or explicitly check out its branch. Review progress belongs to the working copy, repository, account and PR.
- PR writes revalidate the authenticated account and published revision. Local source and AI actions require the matching branch and commit. Clone mutations use a common-directory file lock.
- A line anchor includes published commit, file, side, and a contiguous line range within one diff hunk. Local working-tree lines cannot become GitHub anchors.
- Drafts are keyed by account/repository/PR and written with locking and atomic replacement. Editing a ready draft removes readiness. A changed published head requires explicit re-anchoring.
- Publication first reconciles unique hidden comment markers. Accepted items retain receipts when later items fail. GitHub does not offer a transaction spanning review replies, issue comments, and reviews.
- Copilot never receives GitHub write tools or shell execution. Proposed file edits are validated as a batch against exact current contents. Recovery receipts are saved before edits. Undo verifies the checkout and current file contents.
- Demo mode uses synthetic data and separate draft storage. GitHub/checkout mutations are disabled.

## Validation

Run unit/integration tests, package the plugin, and run JetBrains Plugin Verifier against the target IDE. The minimum target is 2025.1 (build 251); CI also verifies 2025.2, 2025.3 and 2026.3.1. Verifier may report inherited experimental/deprecated ToolWindowFactory default methods; compatibility results and exact reports are retained in build/reports/pluginVerifier.

PR activity uses the paginated [GitHub timeline endpoint](https://docs.github.com/en/rest/issues/timeline). Timeline schema differences for commits, reviews, discussion comments, and issue events are normalized in `PullRequestTimeline`. Older cache files remain readable with no timeline; failed history retrieval is surfaced in the summary.
