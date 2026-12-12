# Shared review comment cards

All inline comments use the same card surface, border spacing, typography, header structure, and Markdown/suggestion renderer. Author/source and publication status are independent.

The composer places Suggest a change on the left and the blue Add comment / Save action on the right. A top-right × (or Escape) cancels editing. Secondary buttons are transparent with a single outline; button shadows and opaque rectangular surrounds are disabled.

| State | Appearance | Actions |
| --- | --- | --- |
| Manual draft | Raised theme-aware surface, neutral Pending badge | Edit, Delete, Publish |
| AI draft | Same surface, muted amber outline, AI-generated label, neutral Pending badge | Edit, Delete, Publish |
| Editing an AI draft | Same amber outline and provenance label, inline composer | Save, Suggest a change, Cancel |
| Publishing / failed | Same source styling, explicit Publishing… / Publish failed text | Disabled during publication; retry after failure |
| Published | Same surface, normal border, author and timestamp | Reply and Analyze / fix feedback on the conversation |
| Published with known AI origin | Normal border, small AI-generated label | Same as other published comments |
| Resolved conversation | Compact shared card with Resolved status | Expand; collapse again after reading |

Amber is an origin cue, not a claim that a comment is wrong. An explicit text label makes the distinction available without relying on color. Code suggestions retain their red/green comparison colors.

Editing an AI draft preserves its origin. Publishing does not add public AI attribution to the GitHub body; the small AI label on our published comments is derived locally from the existing draft record, author, and durable publication marker. Another computer without the local draft history may not show that label. Imported Copilot comments can also establish AI origin through GitHub's `is_copilot_code_review` field; a bot username alone is not used as evidence.

GitHub-supplied Copilot severity is shown as a read-only High (red), Medium (amber), or Low (blue) badge. It comes from `copilot_code_review_severity` and is displayed only when GitHub also identifies the comment as Copilot code review. Missing, null, unknown, or unavailable severity produces no badge. Human comments and local AI drafts have no severity selector or generated severity. REST comment metadata is joined to GraphQL threads by comment ID and cached with the review. Optional metadata failures do not hide conversations.

API reference: [GitHub review comment schema](https://github.com/github/rest-api-description/blob/main/descriptions/api.github.com/api.github.com.json), `pull-request-review-comment`.

Publication remains explicit. All generated comments remain private until the user publishes. This UI consolidation does not add GitHub comment edit/delete endpoints or infer permissions; only supported actions are exposed.

## Local acceptance

- Generate a Copilot review, open its inline drafts, and verify the amber outline and AI-generated label alongside Pending. Compare with a manual draft at the same file.
- Edit and save an AI comment, navigate away/back, and restart the IDE: provenance must remain.
- Compare manual drafts, AI drafts, and imported published comments in light and dark themes; surface spacing and suggestion previews must match.
- Expand a resolved thread, inspect its comments, and collapse it again without changing its resolved state on GitHub.
- In an authorized disposable PR, publish one AI draft. On refresh, confirm the published card retains the locally known AI label with a normal border; other drafts remain private.
