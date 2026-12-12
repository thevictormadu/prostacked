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

Editing an AI draft preserves its origin. Publishing does not add public AI attribution to the GitHub body; the small AI label on published comments is derived locally from the existing draft record, author, and durable publication marker. Imported comments without this evidence are not guessed to be AI-generated. Another computer without the local draft history may not show that label.

Publication remains explicit. All generated comments remain private until the user publishes. This UI consolidation does not add GitHub comment edit/delete endpoints or infer permissions; only supported actions are exposed.

## Local acceptance

- Generate a Copilot review, open its inline drafts, and verify the amber outline and AI-generated label alongside Pending. Compare with a manual draft at the same file.
- Edit and save an AI comment, navigate away/back, and restart the IDE: provenance must remain.
- Compare manual drafts, AI drafts, and imported published comments in light and dark themes; surface spacing and suggestion previews must match.
- Expand a resolved thread, inspect its comments, and collapse it again without changing its resolved state on GitHub.
- In an authorized disposable PR, publish one AI draft. On refresh, confirm the published card retains the locally known AI label with a normal border; other drafts remain private.
