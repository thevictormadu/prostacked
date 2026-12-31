# Publishing a ProStacked update

## 0.4.0 — Unreleased

AI reviews now check the comments already on the PR. Release 0.3.3 first.

## 0.3.3 — Unreleased

The display name is now **ProStacked - GitHub PRs, Stacks & AI Review**. The plugin ID and tool window name stay unchanged. Add upcoming features and fixes to the change notes in `plugin.xml` as they land. Version 0.3.2 is tagged and submitted; 0.3.3 is the next release and its notes sit at the top of the change notes.

## GitHub Actions

The [JetBrains Marketplace release workflow](https://github.com/thevictormadu/prostacked/actions/workflows/release.yml) runs the same tests, build and two-IDE verification as CI. It checks that the commit belongs to main and that the ZIP name, packaged version and plugin ID match the release. The Marketplace artifact contains the verified plugin ZIP and its SHA-256 digest.

### One-time setup

Create a permanent token from [Marketplace My Tokens](https://plugins.jetbrains.com/author/me/tokens) using an account that can update ProStacked. In [GitHub Environments](https://github.com/thevictormadu/prostacked/settings/environments), open `jetbrains-marketplace` and add `JETBRAINS_MARKETPLACE_TOKEN` under **Environment secrets**. Keep the environment restricted to tags matching `v*`. Only the submission step receives the token.

### Dry run

Choose **Run workflow** on main and enter the candidate tag, for example `v0.3.0`. This builds the selected commit without creating a tag or submitting anything. No token is needed. Check the reports and download the Marketplace artifact for local testing.

### Submit a release

After finalising the version and notes on main, use the commit SHA from a successful dry run. **Pushing the version tag triggers a real Stable submission.** Only push a tag when ready for review.

```sh
git fetch origin main
git tag -a v0.3.0 "${VERIFIED_SHA:?Set VERIFIED_SHA to the dry run commit}" -m "ProStacked 0.3.0"
git push origin refs/tags/v0.3.0
```

Replace the example version and SHA for each release. The tag run rebuilds and verifies that commit, then uploads its checked ZIP to plugin 37299. Check Marketplace for review status. If submission times out, check whether the version is already listed before retrying. If the token was missing, add it and rerun the failed job after confirming no upload occurred.

## Manual upload when ready

1. Sign in to [ProStacked on JetBrains Marketplace](https://plugins.jetbrains.com/plugin/37299-prostacked) with a maintainer account.
2. Click **Upload Update** and select `build/distributions/prostacked-<version>.zip` intact.
3. Keep the **Stable** channel and leave the hidden option unchecked for public release after approval.
4. Verify the version, release notes, compatibility range and Marketplace verifier results. Submit for review.

The ZIP contains the release notes from `src/main/resources/META-INF/plugin.xml`, both gradient Marketplace logos, and the license. The IDE tool window keeps its monochrome icons.

## Build and check an update

- Set the new version in `build.gradle.kts` and update the model discovery client version in `ReviewModels.kt`. Keep the plugin ID `dev.prostacked`.
- Replace the change notes in `plugin.xml`. Check that the user guide, support links, vendor contact and AI data disclosures are current.
- With JDK 21 or newer, run the following from the repository root.

```sh
./gradlew test buildPlugin verifyPluginProjectConfiguration
./gradlew verifyPlugin -PverifyBaseline=true
```

Inspect `build/reports/tests/test` and `build/reports/pluginVerifier`. The baseline covers IntelliJ IDEA 2025.1–2025.3, Rider 2025.1, and IntelliJ IDEA and Rider 2026.3.1. The minimum supported build is 251 (2025.1). Check newer releases separately as they become available.

For a manual smoke test, use **Settings → Plugins → gear menu → Install Plugin from Disk**, select the new ZIP and restart the IDE. Check the plugin logo, PR and stack tabs, diff navigation, file picker and refresh interval menu.

See [JetBrains plugin updates](https://plugins.jetbrains.com/docs/marketplace/plugin-updates.html) and [approval criteria](https://plugins.jetbrains.com/docs/marketplace/approval-guidelines.html).
