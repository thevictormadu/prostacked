# ProStacked user guide

[Back to README](../README.md)

## Set up

1. Install the plugin ZIP through **Settings → Plugins → gear menu → Install Plugin from Disk**, then restart if prompted. See the README for compatibility and build instructions.
2. Open a local clone of a GitHub.com repository in your IDE. ProStacked uses the project Git root; for multiple roots it currently selects the first.
3. Install Git and GitHub CLI and run `gh auth login` in your terminal. Use an account with access to the repository.
4. For stacks, install the extension with `gh extension install github/gh-stack`.
5. For AI features, install and authenticate **Copilot CLI** or **Codex CLI**. Neither is required for ordinary PR browsing and manual reviews.
6. Open **View → Tool Windows → ProStacked**. Use the gear beside Refresh to open **Settings → Tools → ProStacked**. Under **Tools & connection**, choose the AI provider and set executable paths if discovery fails. Use **Check connection**.

## Your first review

1. Search for a PR in **Pull Requests**, then double-click it. ProStacked checks out its branch and opens Summary & Activity. Commit or stash local changes first if checkout is blocked.
2. Select a changed file in the sidebar to open its published diff.
3. Hover a commentable line and click **+**. Select multiple lines first for a range comment. **Suggest a change** inserts the selected code in an editable suggestion block.
4. Choose **Add comment** to save a private pending comment. You can edit or delete it before publication.
5. Choose **Submit review**, select the comments to include, optionally add a summary, and choose Comment, Approve, or Request changes. Review the selection before submitting to GitHub.

An individual comment can also be published from its card. A local draft is not visible to collaborators until you publish it.

## Navigation and review controls


- **Tool-window header:** ProStacked, Pull Requests, and Stacks use native IDE tabs. The single Refresh icon reloads pull requests, stacks, and the active review. The project repository is selected automatically.
- **PR browser:** search, then State / Author / Label / Assignee / Review / Sort dropdown filters, then New Pull Request. Every filter popup opens with a visible search field; start typing to narrow its options, use arrow keys to navigate, and Enter to select. Filters combine. Selected values use compact labels with individual clear icons. The funnel opens native Quick Filters (Open, Your pull requests, Assigned to you, Review requests) and Clear Filters; clearing filters keeps your search text and sort order. Author, label, and assignee choices come from loaded PRs; selecting All, Closed, or Merged also loads closed PRs.
- **PR rows:** title, state badge, and comment count on the first line; number, creation date, and author below. Missing comment counts display an em dash rather than an assumed zero. Long titles truncate while the badge and count remain visible.
- **New Pull Request:** opens a creation view in the tool window. Search and select base/head branches on one compact line. Use the commits link to preview a single commit (with its message, author, and date) or All commits, then double-click files for a read-only comparison. Commit selection filters the preview; creation still uses the full base/head branch comparison. The sparkle beside Description generates editable text using the selected AI provider. Searchable checkbox flyouts support multiple reviewers (users/teams), assignees, and labels. Create pushes the selected local head branch without switching your checkout, then creates a ready or draft PR in the current repository. Drafts cannot request reviewers. Metadata failures report the created PR and missing updates rather than asking you to create it again.
- **Pull Requests tab:** single-click selects; double-click checks out the PR branch, replaces the list with a changed-file tree, and opens Summary & Activity in the main editor. Right-click offers Checkout and Review, View Pull Request in Browser, and Copy Pull Request URL. Shift+F10 opens the same menu for the selected PR.
- **Inside a PR:** the back-arrow icon returns to the PR list with search and filters preserved; it does not change the checkout. The icon toolbar above the file tree contains AI review, feedback analysis, review requests, merge, drafts, publication, and more actions. Tooltips identify every icon. Click the PR number beside the title to view it in your browser. Status badges keep the same colors in the list, changed-files header, and summary. The tree honors the IDE's enabled project-view file-scope background colors for locally available paths; a background color is not automatically an indication that Git ignores a folder.
- **Editor tabs:** Summary & Activity contains the description, commit/review/event history, conversations, and checks. Selecting a changed file opens a separate **Diff for Pull Request #…** tab. Selecting another file updates that diff tab. View Summary & Activity returns to the summary. Tabs for inactive checkouts cannot create comments.
- **Diff toolbar:** Previous/Next file arrows and the `1/N files` picker navigate the changed files in the same order as the sidebar tree. Type in the picker to find a path. Refresh reloads the active PR's files, comments, and checks while keeping the selected file when available. The header Refresh still reloads PRs and stacks together.
- **Read-only PR changes:** The diff always compares the published PR revisions. Use the native pencil / Edit Source action to open the checked-out file at the corresponding line in the normal editor; deleted or unavailable files cannot be opened. Inspect uncommitted edits in the IDE's Commit tool window. Comments and suggestions stay anchored to the published PR.
- **Base branch:** Click the smaller base-branch link beneath the PR title for **Open pull request for this branch** and **Copy branch name**. Opening a matching PR checks out its branch and opens its review; there is no standalone branch-checkout action. PR navigation is disabled when no matching PR exists. Matching is repository-specific and prefers an open PR over older closed reviews.
- **Mark file viewed:** the checkbox loads your saved GitHub viewed state and retains it when navigating between files. Changes are reflected after GitHub confirms them. If viewed status cannot be loaded, the control reports that it is unavailable; refresh to retry. Demo mode remembers viewed files for the current demo session without contacting GitHub.
- **Stacks tab:** double-click a stack to view its ordered layers. Double-click a layer **only checks out its branch**. Open its PR from Pull Requests when you want diff/comments.
- A review becomes inactive when the checkout changes. Comments always target the published PR commit.
- **Inline comments:** hover a commentable line in the published diff and click the blue gutter **+**. Select several lines to place the **+** on the final line and anchor the comment to the whole range. The editor opens directly below the code. **Suggest a change** inserts a suggestion block containing the selected right-side code, including indentation. Right-click also offers these actions.
- **Pending comments:** Add comment / Save keeps the comment private on this computer. Saved cards appear inline with **Edit**, **Delete**, and **Publish**. Publish asks for confirmation in a compact popup and sends only that comment; the rest remain private. Demo mode never publishes. Published conversations have inline Reply and Analyze / fix feedback actions.
- **Published review comments:** Edit your inline comments and replies in place, even after submitting a review. Save changes writes directly to GitHub; Delete requires confirmation. Failures preserve your text, and the submitted approval/request-changes decision stays unchanged.
- **Summary comments:** **Add comment** beneath the activity opens the same inline composer for a general PR discussion comment, without code suggestions. Saved drafts remain in the summary for editing or publication. Delete and Publish ask for confirmation before changing GitHub.
- **Operation feedback:** Workspace tasks show native IDE background progress and a spinner in ProStacked; use ProStacked's Cancel action to stop CLI work. Comment publication shows a disabled **Publishing…** action with a spinner, followed by an IDE notification once GitHub confirms success. PR/stack changes and AI work also report completion; failures and cancellations are distinguished. Routine reads finish in place without success balloons. Diff loading, base-branch lookup, and connection checks show local loading indicators.
- Saving a comment keeps it private. **Submit review** lets you select drafts, add a summary, and choose Comment, Approve, or Request changes. GitHub does not allow approving or requesting changes on your own PR. General discussion comments are published separately from the review.
- **Action help:** toolbar tooltips explain each action. Review with AI reviews the PR changes and saves suggested comments using the selected Copilot or Codex CLI. The purple sparkle rotates during review; file rows show published comments as a chat icon and count, followed by an amber dot for unpublished comments (purple outline when any draft is AI-generated), then the added/removed line counts; Analyze feedback evaluates published review conversations with whole-PR context, shows inline assessments, and saves private AI reply drafts. Each thread offers Analyze, Fix, Reply, and Resolve links; see [feedback analysis](analyze-feedback.md). Review unpublished comments opens your locally saved drafts for editing and marking ready. The three-dot button opens a native flyout with applicable PR actions.
- **Merge readiness:** Merge stays disabled until GitHub reports the PR ready, with no outstanding reviews, failing/pending checks, or blocked protections. Its tooltip explains the blocker. Unknown readiness and offline state keep Merge disabled; refresh to check again. Readiness is checked again before executing a merge, including each affected stack layer.


## Selecting commits

In an open PR, **Changes from N commits** opens a searchable commit picker, newest first by the displayed authored date. **All commits** remains at the top. Selecting one commit updates the file tree and opens historical files in a read-only diff against that commit's first parent. Return to **All commits** to use the full PR review and comment controls. A changed PR head resets the selection.

The same picker is available while creating a PR. It changes the preview only; the created PR still contains the full head/base comparison.

## Using AI

Choose **Copilot** or **Codex** in **Settings → Tools → ProStacked → Tools & connection**. Each provider retains its own executable, model, and limits. Blank model fields use the CLI default. Authenticate through the provider's CLI; ProStacked does not ask you to paste access tokens into its settings.

- **Review with AI** reviews the PR changes and creates private draft comments. Inspect them before submitting a review.
- **Analyze feedback** evaluates published review conversations and drafts replies. It does not publish replies or modify code.
- **Fix** opens an interactive session with the selected AI CLI in the IDE terminal. Follow progress and permission prompts there. Inspect local changes and run tests before committing; opening a session does not mean the fix succeeded.
- The attachment icon adds one local context file, such as task notes or a design brief, to AI requests.
- **Review focus** and coding preferences guide architecture, correctness, tests, formatting, dependencies, and maintainability. They are prompt guidance, not enforced CI gates. Project/home instruction files are separate opt-in settings.

Purple identifies AI actions and generated content. Draft indicators use amber, with a purple outline when a file contains AI-generated drafts. AI requests send relevant code and enabled context to the selected provider; its account and data policies apply.

See [review settings](review-settings.md), [AI review context](ai-review-context.md), and [feedback analysis](analyze-feedback.md).

## Working with stacks

1. In **Stacks**, use search to find a stack or choose **Create stack**. Select a base branch, then add existing local branches or new names in bottom-to-top order.
2. Double-click a stack to view its layers. Double-clicking a layer checks out its branch only. Use Pull Requests for its review.
3. **Add layer** adds a branch above the top layer. Existing layers must have compatible ancestry. The first layer of a new stack can fork from an older trunk; use rebase to bring it up to date.
4. **Push Stack** pushes active layers and creates missing PRs. Select **Ready for review** per layer, or use All ready / All drafts. The dialog previews commands. New PR titles/descriptions are generated by the stack CLI; edit the PR afterward if needed.
5. **Sync** starts immediately: it fetches, reconciles/rebases, pushes, and synchronizes PR state. It is not just a read-only refresh.
6. The **Rebase** menu offers whole stack, upstack, downstack, and layers-only operations. Selecting an option starts it immediately; upstack/downstack use the selected layer.
7. **Unstack** always removes local tracking. You can also remove GitHub grouping, close open PRs with an optional comment, and delete remote/local branches. Closing and deletion are off by default. The dialog shows the planned commands and when checkout to the base is needed. Local deletion can remove unmerged branches.

If rebase conflicts occur, ProStacked shows a paused-rebase warning with **Continue rebase** and **Abort rebase**. Resolve and stage the conflicts through your IDE's Git tools, then continue. ProStacked does not currently open the IDE conflict resolver automatically. Failed/cancelled operations can leave completed steps in place; inspect the feedback and refresh before retrying.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| GitHub connection fails | Run `gh auth status` in the repository; check repository access and the configured GitHub CLI path. |
| AI action fails | Check the selected provider, authentication, executable, and model. Open the error notification's details or AI Settings. |
| Merge is disabled | Read the tooltip, resolve GitHub's blockers, then refresh. Unknown readiness is not treated as mergeable. |
| Draft cannot be submitted | Open it to inspect its anchor. A changed PR head may require relocation or discarding a stale draft. |
| Checkout/stack operation is blocked | Inspect uncommitted changes, branch ancestry, and any paused rebase. |
| Preview still shows old UI | Rebuild the sandbox plugin and restart the sandbox IDE if dynamic reload cannot unload it. |

Pull requests and stacks refresh every 60 seconds while their tool window is visible. Refresh pauses during foreground operations, demo mode, and offline use. Use Refresh to reload the active review's diff and conversations.

Private state is stored under the IDE system directory in `prostacked/`, outside the repository. Previously cached review content can be available offline; uncached content requires a connection.
