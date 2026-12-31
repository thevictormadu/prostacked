# Whole-PR AI review and task context

**Review with AI** reviews the PR, independent of which diff file is open. Every changed text file is included with its complete published content. Removed files use the comparison base revision; uncommitted editor changes do not replace the published source.

Large reviews are split into batches. Each batch receives the PR description, every changed-file diff, existing threads, earlier findings, configured review preferences, and the complete source for its assigned files. The settings now control maximum files per batch and target source characters per batch; they never discard later files or truncate a file. Each batch makes an AI request, subject to the configured timeout. The findings limit remains a limit on comments, not reviewed files.

The completion message reports file/batch coverage. Binary files and files over 2 MB are reported as not inspected. Oversized overall prompts or malformed AI responses fail explicitly. Finding locations must match the published diff. A file with no findings is not automatically evidence that it was skipped, and the AI is instructed not to invent a comment for every file.

## Review options

Expand **Context and options (optional)** in **Review with AI**. Type instructions or paste a ticket link. The tabs above the text decide where it applies: **This PR**, **This stack** (every PR in it, including layers you add later) or **Every PR in this repo**. Every tab marked with a dot is included, up to 20,000 characters in total. If the provider cannot access the ticket, paste its requirements or attach an export. **Strict mode** becomes available with text or an attachment. It asks the reviewer to flag changes outside the stated scope while allowing necessary supporting work.

Click **+** and select **Project Files and Folders** to browse inside the same popup. The back arrow at the project root returns to the attachment options. Search by filename or relative path in the current folder and its subfolders. Click a folder to open it, use the back arrow to go up, or choose **Attach folder** to add its files. Click a file to attach it. **Upload from Local Machine** opens your operating system’s native file chooser for files anywhere on your computer.

A folder expands into individual files. Hidden entries and symbolic links within the folder are skipped. Check the filenames before starting and use **×** to remove any reference. You can attach up to 20 files.

- UTF-8 text files can be up to 512 KB each.
- PNG, JPEG, WebP, GIF, PDF and DOCX files can be up to 10 MB each. Reading documents and images depends on the CLI and model.

Collapsing the options keeps your selections. ProStacked saves instructions, strict mode and file paths on this computer when you start the review, and reuses them for the next one. Text under **Every PR in this repo** is shared by all your clones and worktrees, and **Analyze with AI** and **Fix with AI** follow it too. Those two start with an empty **This run** tab; its text, files, provider and model choices apply only to that run. Strict mode uses the PR and stack text and attachments, not the repository's conventions. Removing a reference leaves the original file on disk.

## Instruction files

AI reviews, analysis, fixes and PR descriptions follow the repository's own instruction files. This is on by default; turn it off under **Settings → Tools → ProStacked → AI Review → Guidance Files**.

| File | Applies to |
|---|---|
| `AGENTS.md`, `AGENTS.override.md`, `CLAUDE.md`, `GEMINI.md` | Their folder and everything in it |
| `.github/copilot-instructions.md`, `.claude/CLAUDE.md`, `.cursorrules` | The whole repository |
| `.github/instructions/**/*.instructions.md` | Files matching `applyTo` |
| `.cursor/rules/**/*.mdc` | Files matching `globs`, or everything with `alwaysApply: true`. Rules with neither are skipped |
| `.claude/rules/**/*.md` | Files matching `paths` |

- ProStacked reads these files from the PR's base branch, or the base of its whole stack, as last fetched. A PR can't change the rules it is reviewed by, so new or edited instructions apply once they're merged. Root files that Git doesn't track are read from disk. Gemini CLI also loads `GEMINI.md` from the checkout by itself.
- The AI dialogs show which files will be used. Clear a file under the options to leave it out; ProStacked remembers that for the repository.
- Up to 32 KB is included per request. Longer files are shortened, and the review coverage names them.
- `@file` imports inside `CLAUDE.md` aren't followed.

Conventions your whole team shares belong in one of these files, where other tools can use them too.

## Comments already on the PR

Every **Review with AI** reads the PR's current comments from GitHub first, whoever wrote them, and then reviews all changed files.

| Already on the PR | What the review does |
|---|---|
| **Unresolved conversation** | Checks it against the published code: **Addressed**, **Partly addressed**, **Not addressed**, **No change needed** or **Can't tell** |
| **Resolved conversation** | Treats it as settled. If the code shows that the problem is still there, reports it as **Marked resolved, but still there** |
| **General comments, review summaries and your unpublished drafts** | Uses them only to avoid repeating a point |

The review summary lists the results, with a link to each conversation, where the assessment appears next to **Resolve**. An **Addressed** or **still there** result must cite code that exists in the PR. ProStacked can't confirm that the code really solves the problem, so check it before resolving.

If something is still missing, ProStacked can draft a private reply, but only in conversations you started on someone else's PR. It does this when the comment is partly addressed, or when someone has answered but the problem is still there.

Nothing is published or resolved for you. A draft you delete without publishing leaves no trace, so a later review can suggest it again.

## Provider setup

Use the provider and model controls to override your defaults for this review. If a CLI is missing, follow its installation link, sign in and choose **Check again**. For a custom executable path, use **Open AI settings**. ProStacked asks you to choose before switching providers.

The review opens the private Drafts queue when findings are available. Each item identifies its source. Choose Go to draft to inspect its side and line range, or Edit to revise it. Use Include in review and Submit review to choose what reaches GitHub.
