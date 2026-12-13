# Submit review

**Drafts (n)** opens a private queue shared by manual comments, AI findings and replies. Select a draft to jump to its line or discussion, edit or discard it, or choose whether to include it. Older anchors can be rechecked here. Editing a previously checked draft or changing the PR head requires a new selection.

The primary **Submit review** button above the changed files opens a compact, nonmodal flyout underneath the button.

- Pending comments appear as short cards with file/line links and inclusion checkboxes. Click a link or excerpt to open the relevant diff; discussion comments open the PR summary. Edit comments in their existing cards, then reopen Submit review. The summary, outcome, and selections are retained across navigation and IDE restarts for the same working copy, account and PR.
- Human comments are included initially. Unaccepted AI drafts are unchecked; checking one explicitly includes it in the review. Unselected comments stay private.
- Add an optional summary and choose **Comment**, **Approve**, or **Request changes**. Request changes requires an explanation. For your own PR, only Comment is available.
- Submit publishes selected inline comments together as one GitHub review. Replies and general discussion comments still publish separately and are labeled accordingly. Individual comment publication remains available in the diff.
- Empty submissions, stale comment locations, changed accounts/PRs, and comments edited after opening the preview are guarded. The flyout displays validation problems inline. Network failures remain retryable through the existing publication receipt/reconciliation mechanism.

Drafts remain local until submission. This change does not synchronize GitHub's pending-review state; a review already pending on GitHub must still be finished or discarded there before publishing from ProStacked.
