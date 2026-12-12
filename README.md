# ProStacked

A native Rider plugin for GitHub pull requests, native GitHub stacks, private review drafts, and Copilot-assisted feedback.

## Preview the live UI without installing

On this Mac:

```sh
./scripts/preview.sh
```

Or run Gradle directly:

```sh
JAVA_HOME="$(/usr/libexec/java_home -v 21)" ./gradlew runIde -Pdemo=true -PlocalPlatform=/Applications/Rider.app/Contents
```

This builds the plugin and launches a **separate sandboxed Rider** with the sample project and sample PR data. It does not install anything into your normal Rider profile. macOS may name the JVM process **Main**. First launch may show Rider onboarding/licensing screens; complete those yourself if prompted.

The build requires an installed JDK 21. On macOS, the preview script finds it automatically when `JAVA_HOME` is unset. The build pins its Java toolchain separately from the bundled runtime used to run Rider. Additional Gradle options can be passed to the script, for example `./scripts/preview.sh --stacktrace`.

After rebuilding the plugin, close the existing sandbox window before running the preview command again. Otherwise Rider can reuse the existing process and continue displaying the previous plugin UI.

Open **View → Tool Windows → ProStacked** if the tool window is hidden. Demo mode opens a sample PR summary automatically and shows its changed files in the tool window. Select a file to open its full-width diff in a separate tab. You can explore the activity history, diffs, inline conversations, draft composition, Markdown preview, sample AI assessments, and the stack overview. Demo mode never changes real branches, calls Copilot, or publishes to GitHub. Drafts created in demo mode are stored separately from real drafts.

## Navigation

- **Tool-window header:** ProStacked, Pull Requests, and Stacks use native Rider tabs. The single Refresh icon reloads pull requests, stacks, and the active review. The project repository is selected automatically.
- **PR browser:** search, then State / Author / Label / Assignee / Review / Sort dropdown filters, then New Pull Request. Every filter popup opens with a visible search field; start typing to narrow its options, use arrow keys to navigate, and Enter to select. Filters combine. Selected values use compact labels with individual clear icons. The funnel opens native Quick Filters (Open, Your pull requests, Assigned to you, Review requests) and Clear Filters; clearing filters keeps your search text and sort order. Author, label, and assignee choices come from loaded PRs; selecting All, Closed, or Merged also loads closed PRs.
- **PR rows:** title, state badge, and comment count on the first line; number, creation date, and author below. Missing comment counts display an em dash rather than an assumed zero. Long titles truncate while the badge and count remain visible.
- **Pull Requests tab:** single-click selects; double-click checks out the PR branch, replaces the list with a changed-file tree, and opens Summary & Activity in the main editor. Right-click offers Checkout and Review, View Pull Request in Browser, and Copy Pull Request URL. Shift+F10 opens the same menu for the selected PR.
- **Inside a PR:** the back-arrow icon returns to the PR list with search and filters preserved; it does not change the checkout. The icon toolbar above the file tree contains AI review, feedback analysis, review requests, merge, drafts, publication, and more actions. Tooltips identify every icon. Click the PR number beside the title to view it in your browser. Status badges keep the same colors in the list, changed-files header, and summary. The tree honors Rider's enabled project-view file-scope background colors for locally available paths; a background color is not automatically an indication that Git ignores a folder.
- **Editor tabs:** Summary & Activity contains the description, commit/review/event history, conversations, and checks. Selecting a changed file opens a separate **Diff for Pull Request #…** tab. Selecting another file updates that diff tab. View Summary & Activity returns to the summary. Tabs for inactive checkouts cannot create comments.
- **Diff toolbar:** Previous/Next file arrows and the `1/N files` picker navigate the changed files in the same order as the sidebar tree. Type in the picker to find a path. Refresh reloads the active PR's files, comments, and checks while keeping the selected file when available. The header Refresh still reloads PRs and stacks together.
- **Read-only PR changes:** The diff always compares the published PR revisions. Use the native pencil / Edit Source action to open the checked-out file at the corresponding line in the normal editor; deleted or unavailable files cannot be opened. Inspect uncommitted edits in Rider's Commit tool window. Comments and suggestions stay anchored to the published PR.
- **Mark file viewed:** the checkbox loads your saved GitHub viewed state and retains it when navigating between files. Changes are reflected after GitHub confirms them. If viewed status cannot be loaded, the control reports that it is unavailable; refresh to retry. Demo mode remembers viewed files for the current demo session without contacting GitHub.
- **Stacks tab:** double-click a stack to view its ordered layers. Double-click a layer **only checks out its branch**. Open its PR from Pull Requests when you want diff/comments.
- A review becomes inactive when the checkout changes. Comments always target the published PR commit.
- **Inline comments:** hover a commentable line in the published diff and click the blue gutter **+**. Select several lines to place the **+** on the final line and anchor the comment to the whole range. The editor opens directly below the code. **Suggest a change** inserts a suggestion block containing the selected right-side code, including indentation. Right-click also offers these actions.
- **Pending comments:** Add comment / Save keeps the comment private on this computer. Saved cards appear inline with **Edit**, **Delete**, and **Publish**. Publish asks for confirmation in a compact popup and sends only that comment; the rest remain private. Demo mode never publishes. Published conversations have inline Reply and Analyze / fix feedback actions.
- **Published review comments:** Edit your inline comments and replies in place, even after submitting a review. Save changes writes directly to GitHub; Delete requires confirmation. Failures preserve your text, and the submitted approval/request-changes decision stays unchanged.
- Comments autosave privately. **Mark ready** does not contact GitHub. **Publish ready** shows the exact publication preview first.
- **Action help:** toolbar tooltips explain each action. Review with AI reviews the PR changes and saves suggested comments (currently using Copilot CLI). The purple sparkle rotates during review; file rows show published comments as a chat icon and count, followed by an amber dot for unpublished comments (purple outline when any draft is AI-generated), then the added/removed line counts; Analyze feedback evaluates published review conversations with whole-PR context, shows inline assessments, and saves private AI reply drafts. Each thread offers Analyze, Fix, Reply, and Resolve links; see [feedback analysis](docs/analyze-feedback.md). Review unpublished comments opens your locally saved drafts for editing and marking ready. The three-dot button opens a native flyout with applicable PR actions.
- **Merge readiness:** Merge stays disabled until GitHub reports the PR ready, with no outstanding reviews, failing/pending checks, or blocked protections. Its tooltip explains the blocker. Unknown readiness and offline state keep Merge disabled; refresh to check again. Readiness is checked again before executing a merge, including each affected stack layer.

## Run against a real repository

Requirements: Rider 2026.1.4+, an installed JDK 21, Git, and authenticated GitHub CLI. GitHub.com repositories are supported. Optional stack operations require the native `github/gh-stack` CLI extension; AI actions require an installed and authenticated GitHub Copilot CLI.

```sh
gh auth login
gh extension install github/gh-stack
./gradlew runIde -PlocalPlatform=/Applications/Rider.app/Contents
```

Open your repository in that sandboxed IDE, then open ProStacked. It uses the project's Git root automatically (the first root when the project contains multiple repositories). For a different installation, pass `-PlocalPlatform=/path/to/Rider` (on macOS the `Contents` directory), or set `RIDER_HOME` when using the preview script.

The plugin uses `gh api` for GitHub REST/GraphQL and `gh stack` for native stack operations. Fix opens an interactive AI CLI session in the IDE terminal with the review feedback and repository context. Follow its progress and permission prompts there, then inspect local edits in Rider’s Changes view. The launch denies staging, commits, pushes, destructive Git operations, branch switching, and GitHub CLI use. The prompt asks the agent to preserve existing local work. Changes are not managed by a plugin undo session; review, test, and commit them using the IDE.

## Build and test

```sh
./gradlew test buildPlugin verifyPluginProjectConfiguration -PlocalPlatform=/Applications/Rider.app/Contents
./gradlew verifyPlugin -PlocalPlatform=/Applications/Rider.app/Contents
```

The installable ZIP is `build/distributions/prostacked-0.1.0.zip`. Optional installation: Rider Settings → Plugins → gear menu → Install Plugin from Disk. This is unnecessary for the sandbox preview.

Tests cover private draft persistence and transitions, account isolation, stale anchors, multiline ranges, publication reconciliation after lost responses, partial failure, pending reviews from another client, checkout protection, stack order, subprocess argument safety, and validated/undoable Copilot edits. See `build/reports/tests/test/index.html` and `build/reports/pluginVerifier/` for results.

## Current boundaries

This is the first local implementation, not a published Marketplace release. Automated tests use disposable Git repositories and fake GitHub/Copilot responses; no real review comments or merges were sent during development. Validate remote mutations in a disposable GitHub repository using [the acceptance checklist](docs/acceptance.md) before using them on important work.

- The native diff works in side-by-side and unified modes. Historical contents carry the project and original file path for Rider's language highlighting and source navigation, and use the IDE's editor colour scheme.
- Stack creation adopts existing **local branches with compatible ancestry**. It rejects ambiguous ordering instead of silently rebasing unrelated histories. Remote stacks can be checked out through their layers.
- PRs created by stack publication have editable titles, descriptions, and draft status. Existing PR descriptions are preserved. Advanced stack restructuring is not included.
- Direct user review requests are included in the Review requested filter; team-based requests remain visible in All/Open.
- GitHub checks and available Actions logs are viewable. External CI providers open their own details page.
- Private drafts and previously opened review content remain available from the local cache when reconnecting offline. Uncached files require a connection.
- Activity history uses GitHub timeline events. If history cannot be loaded, the summary explicitly shows the error and falls back to discussion comments; offline reviews created by older versions may not contain timeline data.
- Remote Development, GitHub Enterprise Server, other Git forges, and cross-fork stacks are outside this release. Ordinary fork PR checkout uses GitHub CLI.
- Fix sessions are interactive. Check the terminal for which tests actually ran; opening the terminal is not a claim that a fix or validation has completed.

Private state is stored under the IDE system directory in `prostacked/`, outside your repository. The sandbox lives under `.intellijPlatform/sandbox/`. No telemetry or hosted ProStacked backend is used. GitHub and Copilot retain their own authentication and account policies.

- **Automatic list refresh:** Pull requests and stacks refresh every 60 seconds while either ProStacked tab is visible. Refresh pauses during foreground operations, offline use, and demo mode, and stops when the panel is hidden. Filters, list selection, the open review, and comment drafts are preserved. Use Refresh in the review to reload its diff and conversations.
