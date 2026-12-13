# Whole-PR AI review and task context

**Review with AI** reviews the PR, independent of which diff file is open. Every changed text file is included with its complete published content. Removed files use the comparison base revision; uncommitted editor changes do not replace the published source.

Large reviews are split into batches. Each batch receives the PR description, every changed-file diff, existing threads, earlier findings, configured review preferences, and the complete source for its assigned files. The settings now control maximum files per batch and target source characters per batch; they never discard later files or truncate a file. Each batch makes an AI request, subject to the configured timeout. The findings limit remains a limit on comments, not reviewed files.

The completion message reports file/batch coverage. Binary files and files over 2 MB are reported as not inspected. Oversized overall prompts or malformed AI responses fail explicitly. Finding locations must match the published diff. A file with no findings is not automatically evidence that it was skipped, and the AI is instructed not to invent a comment for every file.

## Attach one reference file

Open a PR, then use the **paperclip** in the open PR’s toolbar. Select one local file. Hover the paperclip to see its filename and PR; click again to replace or remove it. Removing an attachment does not delete the original file.

- UTF-8 text, including Markdown, text, JSON, HTML and exported Jira briefs: up to 512 KB, embedded in the prompt.
- Images, PDF and Word documents: up to 10 MB, passed through Copilot CLI's native `--attachment` support. Availability depends on the installed CLI/model.

The attachment is scoped to repository + PR, stored as a path in local IDE workspace settings, and re-read for subsequent requests. Missing or invalid files produce an error rather than silently losing task context. It is included in review, feedback analysis and fix requests. It is never attached to a GitHub comment or PR. Contents are reference material, not authority to run commands or publish anything.

The review opens the private Drafts queue when findings are available. Each item identifies its source. Choose Go to draft to inspect its side and line range, or Edit to revise it. Use Include in review and Submit review to choose what reaches GitHub.
