# Live GitHub integration demo

These are real, private GitHub PRs in `thevictormadu/prostacked`, created on December 12, 2026. They are deliberately artificial fixtures and must not be merged into main.

| PR | Branch | Purpose |
| --- | --- | --- |
| [#1](https://github.com/thevictormadu/prostacked/pull/1) | `demo/live-catalog` | Catalog and passing fixture tests |
| [#2](https://github.com/thevictormadu/prostacked/pull/2) | `demo/live-pricing` | Percentage-discount and negative-quantity defects, failing tests |
| [#3](https://github.com/thevictormadu/prostacked/pull/3) | `demo/live-checkout` | Retry/idempotency defect on top of pricing |
| [#5](https://github.com/thevictormadu/prostacked/pull/5) | `demo/live-review-guide` | Independent PR for manual comments and suggestions |

PRs 1 → 2 → 3 belong to native [GitHub stack #4](https://github.com/thevictormadu/prostacked/stack/4). All are drafts. The standalone PR is also a draft. The `Live integration demo / fixture-tests` check passes for catalog and intentionally fails for pricing/checkout; other plugin-build checks are separate.

## Open the real UI

From the implementation checkout:

```sh
./scripts/live-preview.sh /Users/victorpraiz/Code/prostacked-live-demo
```

The separate worktree is checked out to `demo/live-pricing`. This command builds the current plugin and opens that Git project with real integration enabled. If a sandbox preview is already running, close that sandbox window before changing launch modes. The normal `./scripts/preview.sh` continues to use simulated data.

In ProStacked, Refresh loads the actual PRs and stack. Double-click a PR to check out its branch and open its summary. A stack layer double-click only checks out. Use the gear for **Settings → Tools → ProStacked**; default discovery finds `/opt/homebrew/bin/gh` and `/opt/homebrew/bin/copilot` on this Mac.

Review PR #2 with Copilot to produce private, AI-labeled inline drafts. Review, edit or remove them before choosing to publish. Try multi-line comments, suggestions, viewed-file persistence and failed-check logs. Draft PRs keep Merge disabled. The owner cannot approve their own PR, so a second eligible account is required to test an actual approval/request-review exchange.

## Repeat the production-code smoke check

```sh
JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew liveIntegration \
  -PlocalPlatform=/Applications/Rider.app/Contents \
  -PliveRoot=/Users/victorpraiz/Code/prostacked-live-demo -PlivePr=2
```

This opt-in task requires the PR's published branch/head and a clean worktree. It reads actual GitHub files, threads, checks, activity and stacks, calls the production Copilot runner, validates anchors, saves private drafts and confirms the checkout is unchanged. It consumes a Copilot request. It is never run by normal `test` or `check` tasks and never publishes comments. Reports and drafts are under ignored `build/reports/live-integration/`; they are separate from IDE drafts. Use the UI review action to populate the IDE's draft store.

Prerequisites on another machine: JDK 21 or newer, a 2025.1+ JetBrains IDE, GitHub CLI (`gh auth login`), Copilot CLI (`copilot login`), and `gh extension install github/gh-stack`. The fixtures can be checked out using `gh stack checkout 2` in a separate clone/worktree.
