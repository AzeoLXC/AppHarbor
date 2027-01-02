# AppHarbor

AppHarbor is a native Android app inventory and package utility built with Kotlin and Jetpack Compose Material 3 Expressive. It provides a searchable view of installed packages, detailed package inspection, APK import and export tools, saved package lists, and optional root-powered package actions.

Current version: **27.1.1** (`versionCode 2701001`)

## Screenshots

| Apps | Tools | Lists | Package details | Settings |
| --- | --- | --- | --- | --- |
| <img src="docs/screenshots/apps.jpg" alt="AppHarbor Apps inventory" width="180"> | <img src="docs/screenshots/tools.jpg" alt="AppHarbor Tools screen" width="180"> | <img src="docs/screenshots/lists.jpg" alt="AppHarbor Lists screen" width="180"> | <img src="docs/screenshots/package-details.jpg" alt="AppHarbor package details" width="180"> | <img src="docs/screenshots/settings.jpg" alt="AppHarbor Settings screen" width="180"> |

## Features

- Browse the complete installed-package inventory with user, system, and disabled package counts.
- Search by app label or package ID.
- Filter by all, user, system, or disabled packages.
- Sort by name or most recently updated.
- Select multiple packages for export, saved lists, and batch root actions.
- Inspect package metadata, including:
  - version name and version code;
  - first-install and last-update dates;
  - base and split APK paths;
  - APK size, target and minimum SDK, and signer SHA-256 fingerprint;
  - requested permissions and grant state;
  - activities, services, receivers, and providers.
- Open an app or its Android app-info page directly from package details.
- Inspect a single APK before installing it through Android's package installer, including a warning when the archive is older than the installed version.
- Export selected apps' complete base and split APK sets to a ZIP archive.
- Save package selections as local lists and reapply them later.
- Refresh the inventory on demand; import and export show progress and can be cancelled.
- Follow the system theme or force light or dark mode.
- Use Android dynamic color on supported devices, with a built-in Material 3 fallback palette.
- Adapt between bottom navigation on compact screens and a navigation rail on wider screens.

## Root actions

Root is optional. AppHarbor works as an inventory, inspection, import, export, and saved-list tool without it.

When a root manager is available, AppHarbor can request authorization through `su` for these confirmed actions:

- force stop;
- enable or disable;
- clear app data;
- uninstall for the current user.

Root actions can change or remove apps and their data. AppHarbor asks for confirmation with the full package list before running them and blocks a small set of critical system packages, but the final decision and its consequences remain with the device owner.

## Requirements

- Android 7.0 (API 24) or newer.
- Root access only for root-powered package actions.
- For local builds: JDK 21, Android SDK Platform 37.1, and Android SDK Build Tools 36.0.0.

AppHarbor targets Android 15 (API 35) and compiles against API 37.1.

## Download

Signed APK builds are published on the [GitHub Releases page](https://github.com/AzeoLXC/AppHarbor/releases).

Versions use the `YY.month.patch` format: the two-digit year, the release month, and a patch number that increments for each additional release within the same month. For example, `27.1.1` is the first January 2027 release and `27.1.2` would be the next release that month. Release tags match the version, such as `v27.1.1`. Each release publishes five APKs named after the tag: `AppHarbor-v27.1.1-universal.apk` plus one per ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`). The universal APK works on every supported device and is the default choice. The per-ABI APKs carry the same version and signing and are slightly smaller for people who know their device architecture. GitHub shows the SHA-256 digest of each asset on the release page, so no separate checksum file is published.

## Permissions and privacy

AppHarbor requests only two Android permissions:

- `QUERY_ALL_PACKAGES`: required to build a device-wide inventory of user and system packages.
- `REQUEST_INSTALL_PACKAGES`: required to hand an inspected APK to Android's package installer.

AppHarbor does not request the `INTERNET` permission. Settings and saved lists stay in local app storage, and Android backup is disabled for the app.

Distribution platforms may apply additional package-visibility or APK-installation policies.

## Important behavior and limitations

- APK inspection and installation support one `.apk` file at a time. Android App Bundles and multi-APK install sets are not supported as inputs.
- Installation is handled by Android's package installer, which may show its own confirmation screens.
- APK export copies the base APK and every split APK exposed by Android. A package whose base or any split is unreadable is skipped and reported instead of being archived incomplete. Export does not back up private app data.
- Export reports exported and skipped packages instead of treating a partial or empty archive as a complete success.
- Saved lists store package IDs, not APK files or app data. Packages that are no longer installed are reported as missing.
- AppHarbor does not provide private app-data backup or restore, app-op editing, component editing, tracker analysis, remote ADB access, network-policy controls, or usage-history reports.

## Build from source

Clone the repository and build the debug APK with the Gradle Wrapper:

```bash
bash ./gradlew assembleDebug
```

The universal debug APK is written to:

```text
app/build/outputs/apk/debug/app-universal-debug.apk
```

Run the local validation tasks with:

```bash
bash ./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease
```

Release builds use R8 minification and resource shrinking. Without signing properties, `assembleRelease` produces an unsigned release APK for validation.

## Project structure

AppHarbor is a single-module Android project:

- `app/src/main/java/dev/appharbor/` contains the Activity, ViewModel, repository, archive handling, preferences, and root controller.
- `app/src/main/java/dev/appharbor/ui/` contains the Compose shell, dialogs, shared components, screens, icons, and Material 3 Expressive theme.
- `app/src/test/` contains JVM unit tests for UI state and package-selection logic.
- `docs/screenshots/` contains the README screenshots.

The app uses a single `ComponentActivity`, a ViewModel with `StateFlow`, and typed in-app destinations. It does not use Navigation Compose, Hilt, DataStore, Coil, or the extended Material icons dependency.

## GitHub Actions and signed releases

Build CI and Release are separate workflows. The **Build CI** workflow runs on pushes and pull requests with read-only permission and no signing secrets. It validates the Gradle Wrapper, installs JDK 21 and Android SDK Platform 37.1, then runs unit tests, lint, and the debug and unsigned release builds in a single Gradle invocation, reports APK sizes, verifies the ABI packaging, and uploads an artifact with the five unsigned release variants and the universal debug APK. A push never publishes a GitHub Release.

The **Release** workflow runs only when started manually from the Actions tab or when a signed `v<versionName>` tag pointing at a `main` commit is pushed. It is the only workflow that uses the signing secrets and write permission: it builds the signed release APKs and publishes the GitHub Release with the universal and per-ABI APKs as its only assets. If no release has been published for seven days and `main` carries unreleased commits with green Build CI, the maintainer's assistant may push a signed `v<versionName>` tag to trigger one release for that seven-day window. To enable signed releases, generate a keystore locally and keep it outside the repository:

```bash
keytool -genkeypair -v -storetype JKS -keystore appharbor-release.jks -alias appharbor -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 appharbor-release.jks
```

Add these repository Actions secrets under **Settings → Secrets and variables → Actions**:

- `APPHARBOR_KEYSTORE_BASE64`: output from the `base64` command.
- `APPHARBOR_KEYSTORE_PASSWORD`: keystore password.
- `APPHARBOR_KEY_ALIAS`: `appharbor`, or the alias selected above.
- `APPHARBOR_KEY_PASSWORD`: key password.

Keep a secure backup of the keystore and passwords. Android requires the same signing key for future APK updates. Without signing configuration, the Release workflow fails with an error and publishes nothing; Build CI is unaffected.

## License

AppHarbor is licensed under GPL-3.0. See [LICENSE](LICENSE) for the full text.
