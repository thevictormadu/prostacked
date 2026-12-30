# Acceptance checks

## Demo UI (no remote writes)

1. Close any previous sandbox, then run `./scripts/preview.sh`; confirm sample PR #142 opens Summary & Activity in the main editor, while changed files appear in the ProStacked panel. No diff should open until you select a file.
2. Open Stacks → Stack #12. Select the middle layer and choose Review PR for #142. Confirm checkout stays on main. Go Back to stack and verify the middle layer is selected. Repeat with #141 and #143. Choose Check out branch… explicitly and verify the checkout changes.
3. Open Pull Requests → #141. Confirm its summary opens. Click Back to Pull Requests and open #142. Confirm the filters and search survive back navigation.
4. Select src/AuthService.cs in the changed-file tree. Confirm a separate Diff for Pull Request #142 tab opens at full editor width, with no inner file-list column. Hover a commentable line and click its blue gutter +. Confirm an inline composer opens without a modal. Cancel it. Select two consecutive right-side lines, including by dragging upward: the + must sit on the bottom line and its tooltip must name the range. Click it, use Suggest a change, and confirm both complete lines and their indentation appear inside the suggestion fence. Save draft and verify a private card appears inline.
5. Edit that card inline, cancel to restore the saved text, then edit and Save. Navigate to another file and back; the saved comment must remain. Refresh while editing and confirm the input survives when the file revision is unchanged. Delete must ask inline before removing the draft. Publish must ask inline and explain that demo mode leaves it unpublished. Also check right-click Add comment, deleted-side comments (Suggest a change disabled), and rejection of ranges spanning diff hunks or both sides of a unified diff.
6. Use Reply on an inline thread and confirm the reply composer is inline. Use Analyze / fix feedback; inspect the sample assessment and generate a private reply. In Drafts, preview Markdown, edit the reply and change its inclusion. Confirm that opening Submit review restores those choices.
7. Switch the native diff between side-by-side and unified views. Check comment locations.
8. Resize the window and exercise keyboard list navigation and Enter to open/check out.
9. In the diff toolbar, navigate Previous/Next file and use the `1/N files` picker; confirm the sidebar selection follows, first/last arrows disable at the boundaries, and typing in the picker finds paths. The native previous/next difference arrows should still navigate changes within a file. Refresh the PR and confirm the selected file remains selected. Both sides must stay read-only and show published revisions even after editing the local file. Select a line and use the Edit source… action: it must open the local file at the corresponding line in the normal editor, including renamed files and unified diffs. Removed or missing local files must not offer source navigation. Verify C# syntax highlighting with no backend document-registration errors. Switch checkout and confirm diff navigation and Refresh PR still work. Edit source must ask before checkout.
10. Mark a demo file viewed, navigate to another file and back, refresh, and reopen the same PR; its checkbox must remain checked. Unmark it and repeat. In a disposable real PR, confirm both marking and unmarking match GitHub after refresh/reopening. A failed save must retain the previous confirmed state, and unavailable viewed metadata must disable the checkbox instead of reporting every file unviewed.

### Review workflow regressions

- From another branch, cancel the checkout prompt for Review with AI. Verify no provider runs and the review remains open. Accept the prompt in demo mode and check that the private Drafts queue opens with each generated finding unchecked.
- Create two drafts in one file. Jump to each and verify its side, range and card in unified and two-sided diffs. Edit one finding, discard another, and verify the Submit review preview lists only the remaining items with source and delivery labels.
- Enter a summary, choose an allowed outcome, check an AI draft and uncheck a manual draft. Close and restart the IDE. Reopen the same account, repository and PR and verify all four choices. Change the draft body or head and verify the previous inclusion requires a new choice.
- Filter the inbox, enable Group by stack, and confirm hidden siblings and local-only layers stay out of results. Open the linked stack to see every layer, then return to the filtered PRs.
- Open the local demo/rebase-recovery stack. Confirm its paused-rebase actions identify the stack. Abort the simulation and verify the recovery banner clears.
- Open Sync stack… or a scoped Rebase. Inspect checkout, affected layers, remote and command. Cancel and verify branch and remote state are unchanged. Refresh workspace must never run either operation.

### PR browser redesign

- Confirm the native title bar contains Pull Requests and Stacks tabs, plus one Refresh icon that reloads pull requests and stacks. There is no project dropdown or separate top-level Refresh/Cancel button row.
- Confirm the PR tab orders search, dropdown filters, New Pull Request, and the list. In a narrow panel filters should wrap rather than disappear.
- Check the two-line PR rows, right-aligned badges and comment counts, selected-row contrast, and title truncation. Repeat in light and dark themes.
- Select State → All to see open, draft, merged, and closed demo badges. Select Author → Me plus Label → backend; only #142 should remain. Clear Filters in the funnel menu removes the active filters; use Open to return to open PRs.
- Select Review → Ready to merge; only #141 should remain. Sort by Most commented with State → All; #140 should be first.
- Search by title, author, branch, and PR number. Confirm an empty result explains that no PRs match the filters.
- Confirm the six default dropdown links fit one row at a 480px content width. At narrower widths they should wrap only as needed. Check individual clear icons and the native popup checkmarks, hover selection, keyboard navigation, and Quick Filters shortcuts.
- Open a PR and verify toolbar icons have tooltips and invoke the correct actions. Select multiple files in sequence and confirm the newest selection wins even if content is still loading. Go back to the PR list without changing checkout. Open another PR and verify the old summary/diff becomes inactive. Reopen the original PR to reactivate it.
- Confirm Summary & Activity shows description, dated commits, reviews and comments, and that its Checks tab still exposes details and logs.
- In light and dark themes, confirm ordinary changed-file rows have no gray blocks and only the selected row gets selection highlighting. Enable a file-scope color under Appearance & Behavior → File Colors, with Use in project view checked, and confirm matching local paths get that background; disable it and confirm the background disappears. Deleted or unavailable local paths must still appear without a scope background.
- Check that OPEN, DRAFT, MERGED, and CLOSED badges retain their list styling in the changed-files header and summary. Hover the sidebar PR number for “View in browser”, then click it and verify the correct PR URL opens.
- Hover every PR toolbar icon and verify the tooltip contains an explanation as well as its title. Drafts should explain that comments are private. Analyze feedback evaluates current published conversations, including resolved ones; Review with AI reviews the PR diff.
- In demo mode, #142 has failing checks/requested changes and Merge must be disabled with a reason in its tooltip. #141 has passing checks and Merge should be enabled. Draft, closed, merged, offline, and unknown-readiness PRs must stay disabled. In a disposable real repository, verify missing required reviews and blocked protections disable Merge after refresh.
- Click the three-dot icon: a native flyout should appear immediately, without a selection dialog. Mark PR ready for review appears in the sidebar for open draft PRs. More contains Request review, Merge and View on GitHub. Close appears for open PRs. Selecting an item closes the flyout; actions such as closing a PR still ask for confirmation.
- Open each of State, Author, Label, Assignee, Review, Sort, and Quick Filters. Confirm the search field is visible before typing. Type a partial option name, check that the options narrow, clear the search to restore them, then use arrow keys and Enter to choose an option. Selecting an option must close the popup immediately.
- In a disposable real repository, compare displayed comment counts with GitHub. The header Refresh action must reload both PR and stack lists. Right-click a different PR from the selected one and verify every menu action targets the clicked PR; repeat using Shift+F10 on the selected PR. Right-clicking blank list space must not act on the previous selection.

Run the demo checks separately from the automated filter and review-state tests.

## Disposable real GitHub repository (manual)

Use a repository where you are authorized to post test comments and perform test merges.

1. Create two dependent feature branches and PRs. Verify the PR list, filters, review/check status, and failed-job logs.
2. Double-click a PR while a different branch is checked out. Confirm the published diff opens and branch, HEAD and dirty files stay untouched.
3. Make an unrelated uncommitted edit and attempt checkout. Confirm the plugin asks you to commit/shelve and leaves the edit intact.
4. Switch branches externally. Confirm the published review remains usable.
5. Add single-line, multiline, deleted-line, general, reply, and suggestion drafts. Restart Rider and confirm drafts persist.
6. Publish a single inline card and verify only that comment appears on GitHub with the correct line range. Cancel another card's publication and confirm nothing is posted. Select drafts and submit a Comment review from the preview. Verify their GitHub anchors and that unselected drafts remain private.
7. Start a pending review in GitHub's browser UI. Verify ProStacked refuses to submit it accidentally.
8. Change the PR head. Verify stale inline drafts require re-anchoring before publication.
9. Interrupt a publication response, then retry. Verify accepted comments are reconciled by their durable markers.
10. Request review, resolve/reopen a thread, close/reopen a disposable PR, and exercise merge/queue behavior under repository protection rules.
11. Select branches to create a stack, inspect the layer order, publish PRs, and test separate rebase/push/sync actions.
12. Create a rebase conflict. Resolve in Rider and Continue; repeat and Abort. Confirm recovery and branch ownership across worktrees.
13. Install/authenticate Copilot CLI. Review a PR and analyze existing feedback. Verify all output remains private.
14. Open Fix in an authorized disposable checkout. Confirm it opens the IDE terminal. Inspect any resulting changes in the IDE before committing.
15. Confirm tests are not represented as passed unless you actually ran them. Commit/push separately, then publish the chosen reply.

No development automation executes these remote write scenarios on your behalf.

- Start Review with AI: accept the checkout prompt only after checking the target. The named button reports the running state and resets on success, failure or cancellation. Demo mode simulates a short review.
- AI-generated inline comments add a static purple dot before the changed-file counts. Its tooltip gives the AI comment count. Removing the final AI draft clears it unless a published AI comment remains. Switching PRs must not carry markers across files.

- Attach a task brief to one PR with the header paperclip. Verify that another PR has no attachment, and that replacing/removing the attachment never deletes the file. Review a PR with more files than the batch limit and check that all files appear in coverage.
