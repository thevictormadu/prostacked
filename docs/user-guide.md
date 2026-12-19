# ProStacked user guide

[Back to README](../README.md)

## Set up

1. Install the plugin ZIP through **Settings → Plugins → gear menu → Install Plugin from Disk**, then restart if prompted. See the README for compatibility and build instructions.
2. Open a local clone of a GitHub.com repository in your IDE. ProStacked uses the project Git root; for multiple roots it currently selects the first.
3. Install Git and GitHub CLI and run `gh auth login` in your terminal. Use an account with access to the repository. If something is missing, the empty inbox says what and offers a fix: an install link, **Sign in with gh auth login…** (opens a Terminal tab and refreshes after you sign in), or help adding a GitHub remote, plus **Retry**.
4. For stack authoring, install the extension with `gh extension install github/gh-stack`.
5. For AI features, install and authenticate **Copilot CLI**, **Codex CLI** or **Claude Code**. None is required for ordinary PR browsing and manual reviews.
6. Open **View → Tool Windows → ProStacked**. Choose **ProStacked Settings…** from the tool window ⋮ menu to open **Settings → Tools → ProStacked**. The main page holds the GitHub CLI and Git paths; choose **Test Connection** to see which required and optional tools are ready. Child pages in the Settings tree hold **AI Provider**, **AI Review** and **Code Conventions**.

## Your first review

1. Search for a PR in **ProStacked**, then click it. Enter opens its published Summary & Activity, or the last file you reviewed. You can keep working on another branch, including with uncommitted edits.
2. Select a changed file in the sidebar to open its published diff.
3. Hover a commentable line and click **+**. Select multiple lines first for a range comment. **Suggest a change** inserts the selected code in an editable suggestion block.
4. Choose **Save draft** to keep a private comment. You can edit or delete it before publication.
5. Choose **Submit review**, select the comments to include, optionally add a summary, and choose Comment, Approve, or Request changes. Review the selection before submitting to GitHub.

An individual comment can also be published from its card. A local draft is not visible to collaborators until you publish it.

## Navigation and review controls


- **ProStacked** is the permanent inbox. Click a PR or stack title to open a closable tab. Clicking the same item again selects its existing tab. Returning to the inbox preserves your search and filters. Each review keeps its own file selection, drafts, and AI progress. Open tabs are remembered per account, repository and working copy. Restored tabs load when selected.
- **Show: All** groups PRs by stack by default (**Group: Stack**). Click the arrow or count to collapse or expand a stack. Click its title to open the full stack. The grouping control remembers your choice. **Pull requests** shows a flat list. **Stacks** shows one entry per stack, including local stacks without PRs. In this view, use the status and scope filters to narrow the list.
- **PR rows** show a badge only for Draft, Merged, Closed or Unstable PRs, plus the comment count (hidden when zero) and when the PR was created. Hover the date for the exact time. Green means GitHub reports the PR ready to merge. A red exclamation mark flags issues such as conflicts, failing checks, and requested changes. An amber clock indicates pending checks or approvals. Hover for details. A soft green **Unstable** badge means the PR can merge despite failing optional checks. It appears in both the Ready and failing checks filters.
- **+** offers **New Pull Request…** and **New Stack…**. Refresh reloads the active view. The same commands, plus Show Review Drafts, Submit Review…, Cancel ProStacked Operation and Settings, are in **Git → ProStacked** and in **Find Action**, and can be given shortcuts under **Settings → Keymap**. Empty lists offer a link to create a pull request or stack.
- The status strip at the bottom shows the running operation. Cancel it there, from the IDE progress indicator, or with **Cancel ProStacked Operation**. Loading job logs and diffs no longer waits for a running operation. Use Enter to open a selected item, Alt+Enter for its stack and Shift+F10 for the PR menu.
- **New Pull Request** opens a **New PR** tab for the current branch. Switching tabs keeps the form intact. Reopening the same head branch returns to its existing form. Closing an edited form asks for confirmation. Unsubmitted forms stay in memory for this session. After creation, the tab switches to **PR #…** and opens the review. If creation fails, you can retry with your edits intact. Search and select base/head branches on one compact line. Branch lists show the most recently created, switched to or committed branches first, with a relative date; the current branch tops the head list and the default branch tops the base list. Use the commits link to preview a single commit (with its message, author, and date) or All commits, then double-click files for a read-only comparison. Commit selection filters the preview; creation still uses the full base/head branch comparison. The sparkle beside Description generates editable text using the selected AI provider. Searchable checkbox flyouts support multiple reviewers (users/teams), assignees, and labels. Create pushes the selected local head branch without switching your checkout, then creates a ready or draft PR in the current repository. Drafts cannot request reviewers. Metadata failures report the created PR and missing updates rather than asking you to create it again.
- **Inside a PR**, the header shows the title, `#number` (opens GitHub), branches as head → base, then checks and reviewer status. The Comments and Drafts tabs show their counts. Choose **Drafts** to triage private comments: each row shows the file and line (hover for the full path), the header shows how many are included in the review with **Select all / Select none**, and right-click offers Open, Edit, Include/Exclude and Delete. Choose **Submit review** to preview exactly what will be sent. The More menu contains Checkout PR branch, Request review, Merge, Open on GitHub and Close.
- **Summary & Activity** contains the description, published conversations and history as a compact timeline with relative dates; hover a date for the exact time. **Checks** lists each check with its status, run and job. Long output stays collapsed until you choose **Show details**; **View log** and **Open in browser** appear only when available. Selecting a changed file opens one reusable diff editor per PR. Selecting another PR’s open editor resumes its review.
- **Diff toolbar:** Previous/Next file arrows and the `1/N files` picker navigate the changed files in the same order as the sidebar tree. Type in the picker to find a path. Refresh reloads the active PR's files, comments, and checks while keeping the selected file when available. The header Refresh still reloads PRs and stacks together.
- **Edit source…** opens the corresponding local line using the IDE’s diff mapping. When the checkout differs, ProStacked asks before switching to the published revision. Deleted files have no local destination. The diff itself always uses the published base and head.
- **Resolve conflicts…** appears beside the conflict warning below the checks. Open the PR worktree or check out the published branch, then choose **Merge** to preserve commits or **Rebase** to replay them on the latest base. Resolve and stage the files in the IDE. Choose **Continue** for each remaining conflict or **Abort** to discard the in-progress resolution. After completion you can push and refresh the PR or keep the commits local. Rebases use an explicit force-with-lease. Forks require a matching push remote.
- For a stacked PR, **Resolve conflicts…** opens the stack rebase workflow. Use **Continue rebase** or **Abort rebase** there, then **Push stack** when ready.
- **Base branch** opens a menu to copy the name or review its matching PR. Opening the review keeps your working tree intact. **Change base** lists GitHub branches by latest commit, with the default branch first.
- **Mark viewed** in the diff toolbar shows your GitHub viewed status for the current file. Changes appear immediately and revert if GitHub rejects the update. Refresh the PR if the checkbox stays disabled. Demo mode remembers viewed files for the current session.
- **Stacks** includes local branches awaiting PRs. Enter on a published layer opens its PR. **Checkout branch…** switches the working tree. Enter on a local-only layer checks out that branch.
- **Review shortcuts:** Next/Previous Changed File (Ctrl+Alt+Shift+] / [) and Next/Previous Review Comment (Ctrl+Alt+Shift+. / ,) work from the diff, Summary or tool window. Comment navigation visits unresolved threads and your private drafts in file order. They are also in **Git → ProStacked**; change them under **Settings → Keymap**.
- A branch switch preserves your published diff, file selection and private drafts.
- **Inline comments:** hover a commentable line in the published diff and click the blue gutter **+**. Select several lines to place the **+** on the final line and anchor the comment to the whole range. On the base (left) side, only deleted lines take new comments; comment on unchanged lines from the changed side. The editor opens directly below the code, titled with the target lines. **Suggest a change** inserts a suggestion block containing the selected right-side code, including indentation, and appears only where a suggestion can apply. Press ⌘↩ / Ctrl+Enter to save or Esc to cancel. Right-click also offers these actions.
- **Pending comments:** Save draft / Save keeps the comment private on this computer. Saved cards appear inline with **Edit**, **Delete**, and **Publish**. Publish asks for confirmation in a compact popup and sends only that comment; the rest remain private. Demo mode never publishes. Published conversations show **Analyze**, **Fix**, **Reply** and **Resolve** as links under the first comment; **Fix** is hidden once the PR is merged or closed. GitHub emoji shortcodes such as `:white_check_mark:` render as emoji.
- **Published review comments:** Edit your inline comments and replies in place, even after submitting a review. Save changes writes directly to GitHub; Delete requires confirmation. Failures preserve your text, and the submitted approval/request-changes decision stays unchanged.
- **Summary comments:** **Add comment** beneath the activity opens the same inline composer for a general PR discussion comment, without code suggestions. Saved drafts remain in the summary for editing or publication. Deleting a private draft removes its local copy. Publishing it asks for confirmation before sending it to GitHub.
- **Operation feedback:** Workspace tasks show native IDE background progress and a spinner in ProStacked; use ProStacked's Cancel action to stop CLI work. Comment publication shows a disabled **Publishing…** action with a spinner, followed by an IDE notification once GitHub confirms success. PR/stack changes and AI work also report completion; failures and cancellations are distinguished. Routine reads finish in place without success balloons. Diff loading, base-branch lookup, and connection checks show local loading indicators.
- Saving a comment keeps it private. **Submit review** lets you select drafts, add a summary, and choose Comment, Approve, or Request changes. GitHub does not allow approving or requesting changes on your own PR. General discussion comments are published separately from the review.
- **Review with AI** beside the changed files generates private comments and opens Drafts. New AI items start unchecked. **Analyze feedback** in Summary & Activity evaluates eligible published conversations and saves private reply drafts. Each current thread also offers its own analysis. Both actions and Fix with AI check the local checkout before using it.
- **Merge readiness:** Merge stays disabled until GitHub reports the PR ready, with no outstanding reviews, failing or pending required checks, or blocked protections. The menu item names the most common blocker, for example **Merge pull request… (approval required)**, and its tooltip gives the full reason. When GitHub needs an approving review, the PR header also shows **Approval required before merging**. Unknown readiness and offline state keep Merge disabled; refresh to check again. Readiness is checked again before executing a merge, including each affected stack layer.
- **Local cleanup after merging** is optional. Select **Delete local branch after merge** for a PR or **Delete local branches for merged PRs** for a stack. Review the listed branches and any proposed switch to the base branch. ProStacked checks each PR immediately after the merge command succeeds. It keeps queued PRs, branches in other worktrees, and branches with changes since the preview. It only switches away from a checked-out branch if the working tree is clean and the local base is available. Cleanup leaves remote branches and stack history alone.


## Selecting commits

In an open PR, **Changes from N commits** opens a searchable commit picker, newest first by the displayed authored date. **All commits** remains at the top. Selecting a commit updates the file tree and the existing PR diff tab. **Changes in** shows the selected commit. Use ↓ for an older commit and ↑ for a newer one. The diff compares the first parent with the selected commit and keeps the current file when available.

Historical diffs are read-only. Choose **All commits** to comment, suggest changes or mark files viewed. A change to the PR head or base resets the comparison to **All commits**.

The same picker is available while creating a PR. It changes the preview only; the created PR still contains the full head/base comparison.

## Using AI

Choose **Copilot**, **Codex** or **Claude Code** in **Settings → Tools → ProStacked → AI Provider**. Each provider retains its own executable, model, and request limits. Select a discovered model, enter a model ID, or leave **CLI default** selected. Claude Code offers the `opus`, `sonnet` and `haiku` aliases, which always use the latest model in each family. Sign in to Claude Code with `claude auth login`. ProStacked runs it without your CLAUDE.md files, plugins, hooks or MCP servers, so turn on the guidance-file options under **AI Review** to include CLAUDE.md. Reviews may only read files and run read-only git commands; fix sessions accept file edits automatically and ask in the terminal before running other commands. Authenticate through the provider's CLI; ProStacked does not ask you to paste access tokens into its settings.

- **Review with AI** reviews the PR changes and creates private draft comments. Inspect them before submitting a review.
- **Analyze feedback** evaluates published review conversations and drafts replies. It does not publish replies or modify code.
- **Fix** opens an interactive session with the selected AI CLI in the IDE terminal. Follow progress and permission prompts there. When the AI reports completion, its session ends and the same tab returns to a shell. Inspect local changes and run tests before committing.
- Expand **Context and options (optional)** to add instructions and files, enable strict mode, or change the provider and model for this review. Analyze and Fix share the same options for a single run, with strict mode available only for reviews.
- **AI Review** (what to report, focus areas, guidance files, architecture) and **Code Conventions** (style and advisory limits) under **Settings → Tools → ProStacked** guide AI reviews and fixes. They are prompt guidance, not enforced CI gates. Project and home-folder instruction files are separate opt-in settings.

Purple identifies AI actions and generated content. Draft indicators use amber, with a purple outline when a file contains AI-generated drafts. AI requests send relevant code and enabled context to the selected provider; its account and data policies apply.

See [review settings](review-settings.md), [AI review context](ai-review-context.md), and [feedback analysis](analyze-feedback.md).

## Working with stacks

Stack operations open or reuse the project's **ProStacked · Stacks** tab in the Terminal tool window. Each operation clears the previous output. Its result stays visible until you start another stack operation or close the tab. To stop an active operation, use ProStacked's **Cancel** action.

1. In the inbox, filter by **Stacks** to find a stack or choose **+ → New stack…**. Select a base branch, then add existing branches or new names in bottom-to-top order. Branches are listed most recent first, with your current branch on top when it isn't already in a stack. Remote-only branches are marked **remote**; after you confirm, ProStacked creates local branches tracking them. Only stack remote branches you may rewrite, because restacking and syncing can force-push them. Switching tabs preserves your selection and layer order. Choose **New stack…** again to resume the same form. Closing an edited form asks for confirmation. Unsubmitted forms stay in memory for this session. After creation, the tab shows the local stack and takes its name from the top branch. Once GitHub reports the published stack, the tab shows its stack number.
2. Open a stack and right-click a layer (or press Shift+F10 on the selected layer). Choose **Review PR #…** for the published diff, or **Checkout branch…** to work locally. Click the stack tab to return to the selected layer.
   - From outside the stack, use **Check out a layer…** to choose a branch. For published stacks, the picker uses GitHub CLI to set up local tracking.
   - If you already have a layer checked out and see **This stack isn't tracked locally**, choose **Check out stack…**. Commit or shelve local changes first. GitHub CLI may switch branches. ProStacked verifies the stack before enabling Push, Sync and Rebase. No operation is retried automatically.
   - Adjacent merged PRs appear in a collapsed row such as **4 merged layers**. Click the row or select it and press Enter to expand or collapse it. This only changes the stack view.
3. **Add layer** adds a branch above the top layer. Both **New Stack** and **Add layer** check existing branches for compatible ancestry. Review the proposed replay before choosing **Restack and create** or **Restack and add**. This saves backups and rewrites local branches before the CLI runs. If the CLI fails, the restacked branches remain available for a retry.
4. **Push Stack** pushes active layers and creates missing PRs. Select **Ready for review** per layer, or use All ready / All drafts. The dialog previews commands. New PR titles/descriptions are generated by the stack CLI; edit the PR afterward if needed.
5. **Sync stack…** previews the affected branches, checkout, remote and command. Confirm to fetch, rebase, push and update PR state. **Refresh workspace** and **Refresh PR** read GitHub data.
   - **Delete local branches for merged PRs** is off by default. Review the branch names below the checkbox before selecting it. Sync passes `--prune` to GitHub CLI for the whole stack. Remote branches and stack history remain available.
   - If a merged branch is checked out in a working tree or local tips differ from their PRs, sync without pruning first. ProStacked checks the cleanup list again before starting a sync with pruning.
6. The **Rebase** menu previews whole-stack, upstack, downstack and layers-only operations. Check the listed branches and confirm. Upstack and downstack start from the selected layer.
7. **Unstack** always removes local tracking. You can also remove GitHub grouping, close open PRs with an optional comment, and delete remote/local branches. Closing and deletion are off by default. The dialog shows the planned commands and when checkout to the base is needed. Local deletion can remove unmerged branches.

Each layer shows its PR title, then `#number · branch`, its counts and a **Current** marker on the checked-out layer. The status mark matches the inbox: a green tick means the layer meets GitHub’s merge requirements, a red exclamation mark means something blocks it (conflicts, failing required checks, requested changes) and an amber clock means checks or approvals are pending. A mergeable layer with failing optional checks keeps the tick and shows an **Unstable** badge; you can merge through it. If a lower layer blocks merging, a mergeable layer shows the amber clock until the blocker clears. Badges appear only for Draft, Merged, Closed, Unstable, Local and Conflicts. Hover over any mark for the reason. The header summarises how many open layers are ready, for example `1 of 2 ready · on main`. The **Ready for review** checkbox in Push stack only controls draft status.

### Fold layers

Select a layer and open **More stack actions**, or right-click the layer. **Fold into layer below…** combines the selected layer with its immediate parent. **Fold all layers above into selected…** keeps the selected branch and includes every higher layer in order. Neither action folds into the stack base. You can fold layers with pending reviews or failing checks.

Review the destination PR, affected branches and commit counts, then choose **Fold locally**. ProStacked keeps the source branches and their PRs, saves the original tips under `refs/prostacked/modify/`, and leaves GitHub unchanged. Choose **Push stack…** to review publication separately. Check any leftover PRs before closing them. Merge through is unavailable until the modified stack is published.

### Repair a stack

Opening or refreshing a stack checks local ancestry. An amber **Stack history is inconsistent** banner identifies missing recorded bases and layers that forked independently from the trunk. Choose **Review and repair** to preview the proposed changes. You can still review PRs and check out branches. The panel disables stack changes until a refresh confirms the history is consistent. If a parent simply gained new commits, use **Rebase whole stack** instead.

Changing a PR’s target branch leaves the underlying Git history intact. If the PRs are ordered correctly on GitHub but each branch started on `main`, open **Stacks → More actions → Repair stack…**. Start on any clean local branch with the stack tracked by gh-stack and the active branches available locally and on the configured remote.

The preview fetches the trunk and active layers. Check the layer order and proposed action before continuing.

- **Repair metadata** corrects recorded parent commits when the branch histories already match.
- **Restore from remote** uses a correctly stacked remote when local commits are accounted for. Inspect unmatched local work before retrying.
- **Repair locally** replays the changes from each independent branch onto the preceding layer when the local and published tips match. The first active layer starts on the fetched trunk. Merged layers are left intact. ProStacked prepares the result in a temporary worktree. A conflict stops the operation before any original branch moves.

ProStacked saves the original tips under the displayed backup prefix. Run `git for-each-ref refs/prostacked/restore/` to find them. If branches were rewritten, **Push repaired stack** offers a separate atomic push with explicit leases. Coordinate with collaborators before replacing published history. Declining keeps the repair local. The push updates branch tips only. It leaves PR targets unchanged.

For ambiguous ranges, merge commits needing replay, or branches open in another worktree, inspect the affected layers before retrying.

If a rebase pauses, open **Resolve conflicts…**, resolve and stage changes in the IDE, then choose **Continue rebase** or **Abort rebase** for the affected stack. Inspect the operation details and refreshed branches after a failure. A failed operation can have completed individual steps.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| GitHub connection fails | Run `gh auth status` in the repository; check repository access and the configured GitHub CLI path. |
| AI action fails | Check the selected provider, authentication, executable, and model. Open the error notification's details or AI Settings. |
| Merge is disabled | Read the reason beside the menu item or its tooltip, resolve GitHub's blockers, then refresh. Unknown readiness is not treated as mergeable. |
| Draft cannot be submitted | Open it to inspect its anchor. A changed PR head may require relocation or discarding a stale draft. |
| Checkout/stack operation is blocked | Inspect uncommitted changes, branch ancestry, and any paused rebase. |
| Preview still shows old UI | Rebuild the sandbox plugin and restart the sandbox IDE if dynamic reload cannot unload it. |

Click **Refresh** in the tool window header to refresh immediately. Use the arrow beside it to select **30 seconds**, **1 minute** (default), **2 minutes**, **5 minutes**, **10 minutes**, or **Off**. ProStacked remembers the interval for this project and applies it to all tabs. With automatic refresh enabled, the visible tab also refreshes when reopened. **Off** leaves manual refresh available.

The visible Checks editor continues to refresh when you switch the tool window to the inbox. Clicking **Refresh** in the inbox also updates visible Checks editors, even with auto-refresh off. Hover over the inbox clock to see whether checks, required approvals, or both are pending.

An open PR updates its changed files, diff, checks, comments, and reviews. An open stack updates its layers and checks. After a push, ProStacked keeps your selected file if it still exists and marks drafts anchored to an older commit for rechecking. When your checked-out branch has an open PR, the status bar shows **PR #number** with its merge status; hover for details or click to open the review. Hide it from the status bar’s right-click menu. When a refresh finds that someone requested your review, your PR was approved or got a changes request, or checks started failing on your PR, ProStacked shows a notification with an **Open** link. Turn these off or change their style under **Settings → Appearance & Behavior → Notifications → ProStacked Activity**. If another tab updates the list while the inbox is refreshing, both results are merged, so check and review changes appear on the next refresh instead of being dropped. Automatic refresh pauses during foreground operations, demo mode, and offline use. Unchanged GitHub data is revalidated with conditional requests, which do not count against your rate limit. If fewer than a tenth of your hourly GitHub requests remain, ProStacked shows a warning and pauses automatic refresh until the limit resets; manual refresh still works.

PR authors, reviewers, published comment authors, the Author filter, the reviewer and assignee pickers, and Drafts rows have small circular avatars. Teams show a team icon, AI drafts show the AI icon, and New PR shows up to three selected reviewers or assignees as an overlapping stack. ProStacked loads them from GitHub’s avatar service and caches them for seven days under the IDE system directory in `prostacked/avatars/`. A cached picture or an initial appears if the image is unavailable.

Private state is stored under the IDE system directory in `prostacked/`, outside the repository. Previously cached review content can be available offline; uncached content requires a connection.
