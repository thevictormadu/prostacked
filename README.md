# ProStacked

GitHub pull requests, stacked branches, and AI-assisted code review inside IntelliJ-based IDEs.

ProStacked brings PR browsing, published diffs, review conversations, private drafts, and native GitHub stacks into one tool window. AI features support **GitHub Copilot CLI** and **OpenAI Codex CLI**, selected in the plugin settings.

**[User guide](docs/user-guide.md)** · [Review settings](docs/review-settings.md) · [AI review context](docs/ai-review-context.md) · [Acceptance checklist](docs/acceptance.md) · [Marketplace publishing](docs/marketplace-release.md)

## What you can do

- Search and filter PRs, optionally group them by stack, and review published files and conversations while keeping your current checkout.
- Browse all PR changes or select an individual commit using the searchable commit picker.
- Write inline and multiline comments and code suggestions. Save private drafts, publish individually, or submit a review with Comment, Approve, or Request changes.
- Edit/delete your published review comments, reply to conversations, and resolve threads.
- Review PR changes with Copilot, Codex, Claude Code or Gemini CLI, analyze published feedback, and open interactive AI fix sessions in the IDE terminal.
- [Repair a stack](docs/user-guide.md#repair-a-stack) when PRs are stacked on GitHub but their branches started independently. Preview the replay, repair locally, then choose whether to publish.
- Create stacks from selected local branches, add layers, push with per-PR draft/ready choices, sync, rebase, and unstack with optional cleanup.

AI-generated comments remain private drafts until you publish them. AI is optional for ordinary PR and stack workflows.

## IDE compatibility

ProStacked targets the **IntelliJ Platform**, including IntelliJ IDEA and Rider; it is not designed as a Rider-only plugin. An IDE must provide the required Platform/VCS, Git (`Git4Idea`), and Terminal plugins and compatible APIs.

ProStacked supports **2025.1 (build 251) and newer**, including IntelliJ IDEA, Rider, PyCharm, WebStorm, GoLand and other IDEs that bundle Git and Terminal. The plugin compiles against IntelliJ IDEA Community 2025.1, so newer-only APIs fail at build time, and CI runs the JetBrains Plugin Verifier against 2025.1, 2025.2, 2025.3, Rider 2025.1, and the 2026.3.1 IntelliJ IDEA and Rider releases.

Compilation targets Java 21 and Kotlin API level 2.1, matching what 2025.1 bundles. The descriptor follows JetBrains’ recommendation to omit an upper build limit; later versions remain subject to compatibility verification rather than a blanket testing claim. See [Marketplace publishing](docs/marketplace-release.md).


## Install and connect

Install a built ZIP through **Settings → Plugins → gear menu → Install Plugin from Disk**. Restart if prompted, open your local GitHub repository, then open **View → Tool Windows → ProStacked**.

Requirements:

- Git and authenticated GitHub CLI (`gh auth login`). GitHub.com is supported.
- For stacks: `gh extension install github/gh-stack`.
- For AI: an installed, authenticated Copilot CLI or Codex CLI.

Use the tool window ⋮ menu, or **Git → ProStacked → ProStacked Settings…**, to open **Settings → Tools → ProStacked**. Select the AI provider under **Tools & connection**, configure executable paths when necessary (the browse button opens the IDE file chooser, and invalid paths are flagged inline), and run **Check Connection**. Provider model/limit settings are separate. All settings on this page, including review preferences, apply across projects.

Every main command is a regular IDE action: use **Git → ProStacked**, **Find Action** (Ctrl+Shift+A / ⇧⌘A) and type "ProStacked", or assign shortcuts under **Settings → Keymap**.

Follow [Your first review](docs/user-guide.md#your-first-review) for a walkthrough.

## Preview and develop

Building requires **JDK 21 or newer** in `JAVA_HOME`; Gradle provisions the JDK 21 toolchain if needed. On macOS, any 2025.1+ IDE provides one at `/Applications/<IDE>.app/Contents/jbr/Contents/Home`. Run against your chosen local IDE installation:

```sh
./gradlew runIde -Pdemo=true -PlocalPlatform="/path/to/IDE"
```

On macOS, use the application's `Contents` directory, for example `/Applications/IntelliJ IDEA.app/Contents` or `/Applications/Rider.app/Contents`. These are local build targets, not a verified compatibility list.

This launches a separate sandbox with sample data; demo mode does not call AI, mutate real branches, or publish to GitHub. Complete IDE onboarding/licensing if prompted. The convenience script `./scripts/preview.sh` currently defaults to Rider on macOS and accepts `RIDER_HOME`; that script default does not define the plugin's product scope.

Sample data applies only to the bundled `demo-project`; other repositories opened in the same sandbox use real GitHub data. You can also omit `-Pdemo=true` and open your repository directly. ProStacked uses the project's first Git root when multiple roots exist.

```sh
./gradlew test buildPlugin verifyPluginProjectConfiguration -PlocalPlatform="/path/to/IDE"
./gradlew verifyPlugin -PlocalPlatform="/path/to/IDE"
./gradlew prepareSandbox_runIde -PlocalPlatform="/path/to/IDE"
```

GitHub Actions runs `./gradlew verifyPlugin -PverifyBaseline=true` against Rider and IntelliJ IDEA at the version pinned in `build.gradle.kts`. The `plugin-and-test-results` artifact includes the compatibility reports when available.

The installable archive is under `build/distributions/`. `buildPlugin` creates that archive; `prepareSandbox_runIde` updates the development sandbox's plugin copy. Restart the sandbox if dynamic reload cannot unload the old plugin. Test reports are under `build/reports/tests/test/`; compatibility reports are under `build/reports/pluginVerifier/`.

Automated tests use temporary repositories and simulated GitHub/AI responses. Live integration checks are separate, explicitly invoked tasks using real credentials. See [the live demo](docs/live-demo.md) and [acceptance checklist](docs/acceptance.md).

## Current boundaries

- GitHub Enterprise Server, other Git forges, Remote Development, and cross-fork stacks are outside the current scope.
- Historical single-commit previews are read-only. Return to All commits for the normal review/comment workflow.
- Stack creation does not silently rebase incompatible layers. Rebase conflicts require resolution and staging before continuing; the IDE conflict resolver does not open automatically.
- AI fix sessions change the local working tree through the selected CLI. Inspect and test the result yourself before committing. Provider-specific permissions apply; there is no plugin-managed undo session for interactive fixes.
- Review preferences guide AI prompts; they do not enforce measured quality gates or override GitHub protections.
- Cached review content and private drafts can be available offline. Uncached files and remote actions require a connection.

Private state lives under the IDE system directory in `prostacked/`; the development sandbox lives under `.intellijPlatform/sandbox/`. ProStacked has no hosted backend or telemetry. GitHub and the selected AI provider retain their own authentication and data policies.

## Documentation

Start with the **[user guide](docs/user-guide.md)** for setup, reviews, AI, stack operations, and troubleshooting. More detailed notes live in [`docs/`](docs/). Keep the guide updated alongside UI changes so documentation and plugin releases stay aligned.

## License and support

[MIT License](LICENSE). Report issues on [GitHub](https://github.com/thevictormadu/prostacked/issues) or email [thevictormadu@gmail.com](mailto:thevictormadu@gmail.com).
