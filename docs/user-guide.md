# ProStacked user guide

[Back to README](../README.md)

## Set up

1. Install the plugin ZIP through **Settings → Plugins → gear menu → Install Plugin from Disk**, then restart if prompted. See the README for compatibility and build instructions.
2. Open a local clone of a GitHub.com repository in your IDE. ProStacked uses the project Git root; for multiple roots it currently selects the first.
3. Install Git and GitHub CLI and run `gh auth login` in your terminal. Use an account with access to the repository.
4. For stack authoring, install the extension with `gh extension install github/gh-stack`.
5. For AI features, install and authenticate **Copilot CLI** or **Codex CLI**. Neither is required for ordinary PR browsing and manual reviews.
6. Open **View → Tool Windows → ProStacked**. Use the gear beside Refresh to open **Settings → Tools → ProStacked**. Use **Check connection** to check manual review requirements. Configure optional stack and AI tools when you use them.

## Your first review

1. Search for a PR in **Pull Requests**, then double-click it. Enter opens its published Summary & Activity, or the last file you reviewed. You can keep working on another branch, including with uncommitted edits.
2. Select a changed file in the sidebar to open its published diff.
3. Hover a commentable line and click **+**. Select multiple lines first for a range comment. **Suggest a change** inserts the selected code in an editable suggestion block.
4. Choose **Save draft** to keep a private comment. You can edit or delete it before publication.
5. Choose **Submit review**, select the comments to include, optionally add a summary, and choose Comment, Approve, or Request changes. Review the selection before submitting to GitHub.

An individual comment can also be published from its card. A local draft is not visible to collaborators until you publish it.

## Navigation and review controls


- **Tool-window header:** The ProStacked tool window has two tabs, Pull Requests and Stacks. The single Refresh icon reloads pull requests, stacks, and the active review. The project repository is selected automatically.
- **PR browser:** search, then State / Author / Label / Assignee / Review / Sort dropdown filters, then New Pull Request. Every filter popup opens with a visible search field; start typing to narrow its options, use arrow keys to navigate, and Enter to select. Filters combine. Selected values use compact labels with individual clear icons. The funnel opens native Quick Filters (Open, Your pull requests, Assigned to you, Review requests) and Clear Filters; clearing filters keeps your search text and sort order. Author, label, and assignee choices come from loaded PRs; selecting All, Closed, or Merged also loads closed PRs.
- **PR rows:** title, state badge, and comment count on the first line; number, creation date, and author below. Missing comment counts display an em dash rather than an assumed zero. Long titles truncate while the badge and count remain visible.
- **New Pull Request:** opens a creation view in the tool window. Search and select base/head branches on one compact line. Use the commits link to preview a single commit (with its message, author, and date) or All commits, then double-click files for a read-only comparison. Commit selection filters the preview; creation still uses the full base/head branch comparison. The sparkle beside Description generates editable text using the selected AI provider. Searchable checkbox flyouts support multiple reviewers (users/teams), assignees, and labels. Create pushes the selected local head branch without switching your checkout, then creates a ready or draft PR in the current repository. Drafts cannot request reviewers. Metadata failures report the created PR and missing updates rather than asking you to create it again.
- **Pull Requests** opens with a flat list. Select **Group by stack** to see matching PRs in dependency order. Each header shows how many published layers match the current filters. Select a member and choose **Open stack** to see all layers. Enter or double-click a PR to review it. Shift+F10 opens its context menu.
- **Inside a PR**, choose **Pull Requests** or **Back to stack** to return to where you started. The inbox remembers your query, filters, grouping and selection. Choose **Drafts** to triage private comments and **Submit review** to preview exactly what will be sent. The More menu contains Checkout PR branch, Request review, Merge, Open on GitHub and Close.
- **Summary & Activity** contains the description, published conversations and history. Checks has job details. Selecting a changed file opens one reusable diff editor per PR. Selecting another PR’s open editor resumes its review.
- **Diff toolbar:** Previous/Next file arrows and the `1/N files` picker navigate the changed files in the same order as the sidebar tree. Type in the picker to find a path. Refresh reloads the active PR's files, comments, and checks while keeping the selected file when available. The header Refresh still reloads PRs and stacks together.
- **Edit source…** opens the corresponding local line using the IDE’s diff mapping. When the checkout differs, ProStacked asks before switching to the published revision. Deleted files have no local destination. The diff itself always uses the published base and head.
- **Base branch** opens a menu to copy the name or review its matching PR. Opening the review keeps your working tree intact.
- **Mark file viewed:** the checkbox loads your saved GitHub viewed state and retains it when navigating between files. Changes are reflected after GitHub confirms them. If viewed status cannot be loaded, the control reports that it is unavailable; refresh to retry. Demo mode remembers viewed files for the current demo session without contacting GitHub.
- **Stacks** includes local branches awaiting PRs. Enter on a published layer opens its PR. **Checkout branch…** switches the working tree. Enter on a local-only layer checks out that branch.
- A branch switch preserves your published diff, file selection and private drafts.
- **Inline comments:** hover a commentable line in the published diff and click the blue gutter **+**. Select several lines to place the **+** on the final line and anchor the comment to the whole range. The editor opens directly below the code. **Suggest a change** inserts a suggestion block containing the selected right-side code, including indentation. Right-click also offers these actions.
- **Pending comments:** Save draft / Save keeps the comment private on this computer. Saved cards appear inline with **Edit**, **Delete**, and **Publish**. Publish asks for confirmation in a compact popup and sends only that comment; the rest remain private. Demo mode never publishes. Published conversations have inline Reply and Analyze / fix feedback actions.
- **Published review comments:** Edit your inline comments and replies in place, even after submitting a review. Save changes writes directly to GitHub; Delete requires confirmation. Failures preserve your text, and the submitted approval/request-changes decision stays unchanged.
- **Summary comments:** **Add comment** beneath the activity opens the same inline composer for a general PR discussion comment, without code suggestions. Saved drafts remain in the summary for editing or publication. Deleting a private draft removes its local copy. Publishing it asks for confirmation before sending it to GitHub.
- **Operation feedback:** Workspace tasks show native IDE background progress and a spinner in ProStacked; use ProStacked's Cancel action to stop CLI work. Comment publication shows a disabled **Publishing…** action with a spinner, followed by an IDE notification once GitHub confirms success. PR/stack changes and AI work also report completion; failures and cancellations are distinguished. Routine reads finish in place without success balloons. Diff loading, base-branch lookup, and connection checks show local loading indicators.
- Saving a comment keeps it private. **Submit review** lets you select drafts, add a summary, and choose Comment, Approve, or Request changes. GitHub does not allow approving or requesting changes on your own PR. General discussion comments are published separately from the review.
- **Review with AI** beside the changed files generates private comments and opens Drafts. New AI items start unchecked. **Analyze feedback** in Summary & Activity evaluates eligible published conversations and saves private reply drafts. Each current thread also offers its own analysis. Both actions and Fix with AI check the local checkout before using it.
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
2. Open a stack and select a layer. Choose **Review PR #…** for the published diff, or **Checkout branch…** to work locally. Back to stack restores your place.
3. **Add layer** adds a branch above the top layer. Existing layers must have compatible ancestry. The first layer of a new stack can fork from an older trunk; use rebase to bring it up to date.
4. **Push Stack** pushes active layers and creates missing PRs. Select **Ready for review** per layer, or use All ready / All drafts. The dialog previews commands. New PR titles/descriptions are generated by the stack CLI; edit the PR afterward if needed.
5. **Sync stack…** previews the affected branches, checkout, remote and command. Confirm to fetch, rebase, push and update PR state. **Refresh workspace** and **Refresh PR** read GitHub data.
6. The **Rebase** menu previews whole-stack, upstack, downstack and layers-only operations. Check the listed branches and confirm. Upstack and downstack start from the selected layer.
7. **Unstack** always removes local tracking. You can also remove GitHub grouping, close open PRs with an optional comment, and delete remote/local branches. Closing and deletion are off by default. The dialog shows the planned commands and when checkout to the base is needed. Local deletion can remove unmerged branches.

If a rebase pauses, open **Resolve conflicts…**, resolve and stage changes in the IDE, then choose **Continue rebase** or **Abort rebase** for the affected stack. Inspect the operation details and refreshed branches after a failure. A failed operation can have completed individual steps.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| GitHub connection fails | Run `gh auth status` in the repository; check repository access and the configured GitHub CLI path. |
| AI action fails | Check the selected provider, authentication, executable, and model. Open the error notification's details or AI Settings. |
| Merge is disabled | Read the tooltip, resolve GitHub's blockers, then refresh. Unknown readiness is not treated as mergeable. |
| Draft cannot be submitted | Open it to inspect its anchor. A changed PR head may require relocation or discarding a stale draft. |
| Checkout/stack operation is blocked | Inspect uncommitted changes, branch ancestry, and any paused rebase. |
| Preview still shows old UI | Rebuild the sandbox plugin and restart the sandbox IDE if dynamic reload cannot unload it. |

ProStacked refreshes when you reopen the tool window and every 60 seconds while it stays visible. An open PR updates its changed files, diff, checks, comments, and reviews. An open stack updates its layers and checks. After a push, ProStacked keeps your selected file if it still exists and marks drafts anchored to an older commit for rechecking. Automatic refresh pauses during foreground operations, demo mode, and offline use. Use Refresh to check for updates immediately.

Private state is stored under the IDE system directory in `prostacked/`, outside the repository. Previously cached review content can be available offline; uncached content requires a connection.
