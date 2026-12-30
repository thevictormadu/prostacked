# Whole-PR AI review and task context

**Review with AI** reviews the PR, independent of which diff file is open. Every changed text file is included with its complete published content. Removed files use the comparison base revision; uncommitted editor changes do not replace the published source.

Large reviews are split into batches. Each batch receives the PR description, every changed-file diff, existing threads, earlier findings, configured review preferences, and the complete source for its assigned files. The settings now control maximum files per batch and target source characters per batch; they never discard later files or truncate a file. Each batch makes an AI request, subject to the configured timeout. The findings limit remains a limit on comments, not reviewed files.

The completion message reports file/batch coverage. Binary files and files over 2 MB are reported as not inspected. Oversized overall prompts or malformed AI responses fail explicitly. Finding locations must match the published diff. A file with no findings is not automatically evidence that it was skipped, and the AI is instructed not to invent a comment for every file.

## Review options

Expand **Context and options (optional)** in **Review with AI**. Type instructions or paste a ticket link. If the provider cannot access the ticket, paste its requirements or attach an export. **Strict mode** becomes available with text or an attachment. It asks the reviewer to flag changes outside the stated scope while allowing necessary supporting work.

Click **+** and select **Project Files and Folders** to browse inside the same popup. The back arrow at the project root returns to the attachment options. Search by filename or relative path in the current folder and its subfolders. Click a folder to open it, use the back arrow to go up, or choose **Attach folder** to add its files. Click a file to attach it. **Upload from Local Machine** opens your operating system’s native file chooser for files anywhere on your computer.

A folder expands into individual files. Hidden entries and symbolic links within the folder are skipped. Check the filenames before starting and use **×** to remove any reference. You can attach up to 20 files.

- UTF-8 text files can be up to 512 KB each.
- PNG, JPEG, WebP, GIF, PDF and DOCX files can be up to 10 MB each. Reading documents and images depends on the CLI and model.

Collapsing the options keeps your selections. ProStacked saves instructions, strict mode and file paths locally per repository and PR. Subsequent reviews of the PR reuse these references. **Analyze with AI** and **Fix with AI** show the original feedback and start with their own empty context. Their instructions, files, provider and model choices apply only to that run. Removing a reference leaves the original file on disk.

## Follow-up reviews

When a PR has new commits since you last ran **Review with AI** on it, the dialog offers **Follow up on the last AI review**, on by default. Clear it to review the whole PR from scratch. ProStacked remembers reviews from version 0.4.0 onwards, on this computer.

A follow-up first checks each earlier finding against the published code:

| Result | Published comment | Private draft |
|---|---|---|
| **Addressed** | The conversation shows the assessment and the code that proves it, next to **Resolve** | Marked **Looks addressed** in Drafts |
| **Partly addressed** or **Not addressed** | The assessment says what is missing, with a private reply draft | Moved to the current lines when the AI can locate them |
| **Can't tell** | The assessment explains why | Left for you to recheck |

An **Addressed** result must cite code that exists in the PR; otherwise it becomes **Can't tell**. ProStacked can't confirm that the code really solves the problem, so check it before resolving. Resolved conversations aren't checked again.

It then reviews only the files whose changes in the PR are different, plus any the last review didn't inspect. It compares the PR's own changes, so work that a rebase brings in from the base branch doesn't count. If the last reviewed commit is no longer available, it reviews the whole PR. The AI also sees your earlier findings and other reviewers' comments so it doesn't repeat them. Findings you deleted stay out unless the code they were about has changed.

Your draft text is never rewritten, and nothing is published or resolved for you.

## Provider setup

Use the provider and model controls to override your defaults for this review. If a CLI is missing, follow its installation link, sign in and choose **Check again**. For a custom executable path, use **Open AI settings**. ProStacked asks you to choose before switching providers.

The review opens the private Drafts queue when findings are available. Each item identifies its source. Choose Go to draft to inspect its side and line range, or Edit to revise it. Use Include in review and Submit review to choose what reaches GitHub.
