# ProStacked

GitHub pull requests, stacked branches, and AI-assisted code review inside IntelliJ-based IDEs.

ProStacked brings PR browsing, published diffs, review conversations, private drafts, and native GitHub stacks into one tool window. AI features support **GitHub Copilot CLI** and **OpenAI Codex CLI**, selected in the plugin settings.

**[User guide](docs/user-guide.md)** · [Review settings](docs/review-settings.md) · [AI review context](docs/ai-review-context.md) · [Acceptance checklist](docs/acceptance.md) · [Marketplace publishing](docs/marketplace-release.md)

## What you can do

- Search and filter PRs, optionally group them by stack, and review published files and conversations while keeping your current checkout.
- Browse all PR changes or select an individual commit using the searchable commit picker.
- Write inline and multiline comments and code suggestions. Save private drafts, publish individually, or submit a review with Comment, Approve, or Request changes.
- Edit/delete your published review comments, reply to conversations, and resolve threads.
- Review PR changes with Copilot or Codex, analyze published feedback, and open interactive AI fix sessions in the IDE terminal.
- [Repair a stack](docs/user-guide.md#repair-a-stack) when PRs are stacked on GitHub but their branches started independently. Preview the replay, repair locally, then choose whether to publish.
- Create stacks from selected local branches, add layers, push with per-PR draft/ready choices, sync, rebase, and unstack with optional cleanup.

AI-generated comments remain private drafts until you publish them. AI is optional for ordinary PR and stack workflows.

## IDE compatibility

ProStacked targets the **IntelliJ Platform**, including IntelliJ IDEA and Rider; it is not designed as a Rider-only plugin. An IDE must provide the required Platform/VCS, Git (`Git4Idea`), and Terminal plugins and compatible APIs.

The current descriptor declares a minimum platform build of **263.8311.190** (2026.3.1). The December 12, 2026 release checks passed all 244 tests and the Plugin Verifier reported binary compatibility with **IntelliJ IDEA 2026.3.1 (263.8311.190)** and **Rider 2026.3.1 (263.8311.205)**. The verifier reported deprecated, scheduled-for-removal, and experimental API usages; these need maintenance as the platform evolves.

The default SDK is Rider 2026.3.1, with Java 25 and Kotlin 2.4 compilation targets. Earlier IDE releases are not supported by this package. The descriptor follows JetBrains’ current recommendation to omit an upper build limit; later versions remain subject to compatibility verification rather than a blanket testing claim. See [Marketplace publishing](docs/marketplace-release.md).


## Install and connect

Install a built ZIP through **Settings → Plugins → gear menu → Install Plugin from Disk**. Restart if prompted, open your local GitHub repository, then open **View → Tool Windows → ProStacked**.

Requirements:

- Git and authenticated GitHub CLI (`gh auth login`). GitHub.com is supported.
- For stacks: `gh extension install github/gh-stack`.
- For AI: an installed, authenticated Copilot CLI or Codex CLI.

Use the gear beside Refresh to open **Settings → Tools → ProStacked**. Select the AI provider under **Tools & connection**, configure executable paths when necessary, and run **Check connection**. Provider model/limit settings are separate. All settings on this page, including review preferences, apply across projects.

Follow [Your first review](docs/user-guide.md#your-first-review) for a walkthrough.

## Preview and develop

Building requires **JDK 25**. Set `JAVA_HOME` to that JDK. On macOS, the verified Rider installation provides one at `/Applications/Rider.app/Contents/jbr/Contents/Home`. Run against your chosen local IDE installation:

```sh
./gradlew runIde -Pdemo=true -PlocalPlatform="/path/to/IDE"
```

On macOS, use the application's `Contents` directory, for example `/Applications/IntelliJ IDEA.app/Contents` or `/Applications/Rider.app/Contents`. These are local build targets, not a verified compatibility list.

This launches a separate sandbox with sample data; demo mode does not call AI, mutate real branches, or publish to GitHub. Complete IDE onboarding/licensing if prompted. The convenience script `./scripts/preview.sh` currently defaults to Rider on macOS and accepts `RIDER_HOME`; that script default does not define the plugin's product scope.

For a real repository, omit `-Pdemo=true` and open the repository in the sandbox. ProStacked uses the project's first Git root when multiple roots exist.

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
