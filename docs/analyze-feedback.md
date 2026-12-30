# Analyze published feedback

**Analyze feedback** examines all loaded, published review conversations on the PR, including resolved conversations that are still current. Bulk analysis skips outdated threads. Each conversation is evaluated as a whole so the reviewer’s original comment and later replies stay in context. Local human/AI drafts and GitHub pending-review comments are not inputs.

Each published inline conversation has four link actions:

- **Analyze** (purple light bulb): evaluate applicability, show the assessment and evidence inline, and save a normal editable AI reply draft. Outcomes are Recommended fix, Already addressed, Probably not applicable, or Needs context.
- **Fix** (purple hammer): open an interactive AI CLI tab in the IDE terminal with the published conversation, file and line range, PR metadata and changed-file list, review preferences, and attachment. The CLI reads the actual checkout and related code and edits files locally. Follow progress and answer permission prompts in the terminal, then inspect and test changes in the IDE’s Changes view. Existing staged and unstaged work is preserved by instruction; inspect the resulting diff. The command denies staging, commits, pushes, branch switching, destructive Git commands, and GitHub CLI use. There is no plugin-managed undo session; use the IDE’s normal change review and discard controls.
- **Reply**: open a human-authored inline draft.
- **Resolve / Reopen**: update the GitHub thread only when GitHub grants the relevant permission. Draft replies are not published by this action.

Analysis includes every changed-file diff and full available changed text source, distinguishing the published revision from current files on disk. A repository file index lets the provider read related callers, definitions and tests beyond the PR. Review preferences and any instructions and files selected in the analysis dialog are included. Binary, unavailable, excluded and over-2-MB sources are identified as missing context; oversized combined context fails explicitly rather than silently truncating. This is relevant-code exploration, not a guarantee that every repository file was inspected.

## Stacked pull requests

When the PR is part of a stack, **Also check other layers in this stack** is on by default for Analyze and Fix. ProStacked gives the AI each layer's order, commit and changed files, starting with layers that touch the commented file. Layers are read at fixed commits without switching branches, using your local commits for unpushed layers. Missing commits are fetched without updating your remote-tracking branches. Gemini can't run Git commands here, so it receives only the other layers' changes to the commented file.

| Result | What to do |
|---|---|
| **Fixed in a layer below** | Rebase this layer to pick up the fix. |
| **Fixed in a layer above** | This PR still has the problem if it merges first. Leave it if the layers merge together, or fix it here too. |
| **Better fixed in another layer** | Fix it where the problem was introduced, then rebase the layers above. |

ProStacked confirms that the layer, file and line the AI cites exist; otherwise the result becomes **Needs context**. It can't confirm that the code really resolves the comment, so check it. Layers that couldn't be read are listed under **Layers not checked**.

**Fix** checks the other layers before editing. If the change is already there, the AI is told to stop without editing and name the layer. To fix it in this layer anyway, clear the checkbox and run Fix again.

Replies stay local until individually published or selected in Submit review. Re-analyzing preserves existing unpublished AI replies, including user edits, instead of creating duplicates. The PR shows progress while analysis runs. Partial failures and cancellation are surfaced. **Dismiss** on an assessment opens a compact confirmation popup; confirming removes the assessment while retaining the reviewer’s comment, drafted reply, and local code changes. Analyze can recreate an assessment later. Outdated threads without a current diff location remain accessible through the summary and the file’s published conversations.

`AiFeedbackProvider` separates feedback actions from their implementation. Copilot is currently the provider; a future Codex adapter can implement the same analysis/fix contract. This change does not add a working Codex provider or provider selector.

Read-only live check (real GitHub credentials and an AI request; existing published comments required):

```sh
./gradlew liveFeedbackIntegration -PlocalPlatform=/Applications/Rider.app/Contents \
  -PliveRoot=/path/to/checked-out/pr -PlivePr=123
```

The report goes to `build/reports/live-feedback/feedback-report.json`; the check does not edit code, publish comments, or resolve threads.
