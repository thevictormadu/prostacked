# Analyze published feedback

**Analyze feedback** examines all loaded, published review conversations on the PR, including resolved/outdated conversations. Each conversation is evaluated as a whole so the reviewer’s original comment and later replies stay in context. Local human/AI drafts and GitHub pending-review comments are not inputs.

Each published inline conversation has four link actions:

- **Analyze** (purple AI sparkle): evaluate applicability, show the assessment and evidence inline, and save a normal editable AI reply draft. Outcomes are Recommended fix, Already addressed, Probably not applicable, or Needs context.
- **Fix** (purple AI sparkle): explicitly apply an AI-proposed local fix using the existing clean-checkout/owned-edits checks and recovery receipt. Nothing is committed, pushed, published, or resolved. The card reports local changes; tests are not claimed to have run.
- **Reply**: open a human-authored inline draft.
- **Resolve / Reopen**: update the GitHub thread only when GitHub grants the relevant permission. Draft replies are not published by this action.

Analysis includes every changed-file diff and full available changed text source, distinguishing the published revision from current files on disk. A repository file index lets the provider read related callers, definitions and tests beyond the PR. Review preferences and the optional PR attachment are included. Binary, unavailable, excluded and over-2-MB sources are identified as missing context; oversized combined context fails explicitly rather than silently truncating. This is relevant-code exploration, not a guarantee that every repository file was inspected.

Replies stay local until individually published or selected in Submit review. Re-analyzing preserves existing unpublished AI replies, including user edits, instead of creating duplicates. Assessment progress, partial failures and cancellation are surfaced. Outdated threads without a current diff location remain accessible through the summary/thread view and unpublished-comments controls.

`AiFeedbackProvider` separates feedback actions from their implementation. Copilot is currently the provider; a future Codex adapter can implement the same analysis/fix contract. This change does not add a working Codex provider or provider selector.

Read-only live check (real GitHub credentials and an AI request; existing published comments required):

```sh
./gradlew liveFeedbackIntegration -PlocalPlatform=/Applications/Rider.app/Contents \
  -PliveRoot=/path/to/checked-out/pr -PlivePr=123
```

The report goes to `build/reports/live-feedback/feedback-report.json`; the check does not edit code, publish comments, or resolve threads.
