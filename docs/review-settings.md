# Review settings

Open **Settings → Tools → ProStacked**, or choose **ProStacked Settings…** from the tool window ⋮ menu.

- **Tools & connection** stores machine-local GitHub CLI, Copilot CLI and Git executable paths. Blank paths use discovery. Paths may contain spaces; enter the executable itself without quotes or arguments. Tokens remain with the CLI credential stores. Check Connection checks installation, the GitHub account and `gh-stack`; it does not spend a Copilot request.
- **Review focus** stores project-specific scope, focus categories, architecture and dependency-boundary notes.
- **Conventions & limits** stores formatting, naming, comments, dependency and annotation preferences, plus optional function/file size, parameters, nesting, complexity and line-width guidance. Zero disables a limit. The initial values are ProStacked preferences, not CodeScene thresholds.

Preferences are included in review, feedback analysis and fix prompts. Apply affects subsequent operations; running operations retain their starting configuration. AI findings remain private drafts until explicitly published. These preferences do not change GitHub protections or act as measured CI gates.

The model picker loads choices from your installed CLI. Select **CLI default** to let the provider choose. You can also type a model ID if the CLI cannot list models. Settings save a separate default for each provider. Timeout and maximum findings bound AI requests. Review batch limits split work across requests while preserving complete text files and covering every changed file. Binary/oversized files are identified as not inspected. See [whole-PR review and attachments](ai-review-context.md).

## Research basis

[CodeScene's code-health documentation](https://docs.enterprise.codescene.io/latest/guides/technical/code-health.html) informed the maintainability categories: cohesion, concentrated responsibilities, duplication, function size, nesting, complex conditions, primitive obsession and test smells. ProStacked asks for evidence and impact rather than inventing a Code Health score. Hotspot and organizational analysis require history and additional data that this integration does not measure.

[CodeScene's PR integration profiles](https://docs.enterprise.codescene.io/latest/guides/pr-integration/integrate-into-ci-cd.html) distinguish a minimum safety net, broader quality preservation and explicit improvement goals. ProStacked starts with new/worsened issues, supports broader changed-file review, and accepts targeted goals in custom guidance. It does not implement CodeScene's proprietary measurements or claim to pass their quality gates.

[Copilot's programmatic reference](https://docs.github.com/en/copilot/reference/copilot-cli-reference/cli-programmatic-reference) documents model selection, piped prompts, JSONL output and tool restrictions. ProStacked retains read-only tools, disables interactive questions and automatic updates for each invocation, and never enables unrestricted tool access. Interactive Fix actions instead open the selected CLI in the IDE terminal. Inspect its local edits and permission prompts there; these sessions are not applied or undone by the plugin.
