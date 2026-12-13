# Publishing ProStacked

The installable archive is `build/distributions/prostacked-0.1.0.zip`. Upload this ZIP intact; do not upload the repository or a single JAR.

## Before submitting

- The package includes the existing stacked-layers mark as 40×40 light/dark Marketplace SVGs in `META-INF`. The earlier alternative artwork could not be located; replace these assets before upload if a different mark is preferred.
- Vendor contact: `thevictormadu@gmail.com`. Set the same contact in the Marketplace vendor profile. The descriptor includes this email and the repository URL.
- License: MIT, included as `LICENSE` in the repository and `META-INF/LICENSE` in the plugin JAR. Select MIT in the Marketplace form and provide the repository source link.
- Review data handling disclosures: GitHub operations use the user's authenticated GitHub CLI. Optional AI features pass review instructions and project context to the selected Copilot or Codex CLI and its configured provider. Supply an appropriate privacy policy where required.
- Minimum supported build: `263.8311.190` (2026.3.1). The SDK and Java/Kotlin targets match this baseline. The upper build limit is omitted per JetBrains’ configuration guidance; verify later IDE releases as they become available.
- Capture screenshots using the demo repository, showing the PR list, inline review, and stacks. Avoid private project code and credentials.

## Build and validate

Use JDK 25 and a local compatible IDE:

```sh
./gradlew test buildPlugin verifyPluginProjectConfiguration verifyPlugin -PlocalPlatform="/Applications/Rider.app/Contents"
```

Inspect `build/reports/tests/test` and `build/reports/pluginVerifier`. Resolve failures before uploading. Review API compatibility warnings instead of assuming a successful ZIP build proves release readiness.

For local installation, use **Settings → Plugins → gear menu → Install Plugin from Disk**, select the ZIP, and restart the IDE.

## Marketplace submission

1. Sign in to [JetBrains Marketplace](https://plugins.jetbrains.com/).
2. Open your account menu and choose **Upload plugin**.
3. Create/select a vendor profile and accept the developer agreement yourself.
4. Upload the ZIP. Provide the license/EULA, source link if open source, relevant tags, support links, and screenshots.
5. Review the detected compatibility and submit for JetBrains approval. Use a custom release channel if this is a beta.
6. After approval, users can install ProStacked through their IDE's Marketplace tab. Increment the plugin version for subsequent updates.

References: [Uploading a new plugin](https://plugins.jetbrains.com/docs/marketplace/uploading-a-new-plugin.html), [approval criteria](https://plugins.jetbrains.com/docs/marketplace/jetbrains-marketplace-approval-guidelines.html), [logo requirements](https://plugins.jetbrains.com/docs/intellij/plugin-icon-file.html).

## Release candidate validation — December 12, 2026

- 244 automated tests passed on JDK 25 with Kotlin 2.4.
- `verifyPluginProjectConfiguration` passed without baseline or compatibility declaration warnings.
- Plugin Verifier: compatible with Rider 2026.3.1 (263.8311.205) and IntelliJ IDEA 2026.3.1 (263.8311.190).
- Both reports flag 3 scheduled-for-removal, 13 deprecated, and 59 experimental API usages.
- ZIP contents checked for both Marketplace logos, both neutral tool-window icons, license, and vendor email.
- Publish the source, license, and documentation updates to the linked repository before listing them on Marketplace.
