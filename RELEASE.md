# Release conventions

CourseTable releases follow semantic versioning and use GitHub-friendly artifact names.

Public release notes describe user-facing changes and installation instructions. Do not include a validation section or internal test, lint, device-testing, or build-verification details.

For each formal release, update `HIGHLIGHTS_VERSION` and the offline highlights in `app/src/main/java/com/coursetable/app/ui/ReleaseHighlights.kt` alongside the release notes. Use the final semantic version and three to five short user-facing changes. The app omits the dialog if the bundled copy belongs to a different version.

## Versioning

- Git tag: `v{versionName}`
- Release title: `CourseTable v{versionName}`
- `versionName`: semantic version in `MAJOR.MINOR.PATCH` format
- `versionCode`: a positive integer incremented for every published Android release
- Normally, breaking changes suggest `MAJOR`, backward-compatible features suggest `MINOR`, and fixes or UI refinements suggest `PATCH`; the user's explicitly chosen release number takes precedence.
- Before any `MINOR` or `MAJOR` increase (for example, `1.9.x` to `1.10.0`), explain the reason and obtain the user's explicit approval for that version. Do not treat a general instruction to continue work or publish as approval for a larger version jump. Once an exact version is approved, do not ask again for the same version.

## Git version management

Use Git as the source of truth for every feature and release so that changes can be reviewed and rolled back safely.

- Commit related changes in focused commits before building a release.
- Create an annotated tag named `v{versionName}` for every formal release.
- After the formal build, commit the script-updated version file, create the annotated `v{versionName}` tag on that commit, and push `main` and the tag. Replace `{versionName}` with the version actually verified in the APKs.

- Keep APKs and checksums as GitHub Release assets; do not add generated APKs to source commits.
- To roll back code, inspect `git log` and recover a known-good tag or revert the problematic commit. Do not rewrite shared history with force-pushes.

## Android artifacts

APK files use this format:

`CourseTable-v{versionName}-{ABI}-{buildType}.apk`

Examples:

- `CourseTable-v1.2.23-arm64-v8a-release.apk`
- `CourseTable-v1.2.23-armeabi-v7a-release.apk`
- `CourseTable-v1.2.23-universal-release.apk`

Release artifacts must be signed and have their package name, version, ABI, and checksum verified before publishing.

Formal APKs, including the universal build, target approximately 30 MB. Small overruns are acceptable; the packaging script uses a 31,500,000-byte guard (5% headroom) to prevent substantial growth before handoff.
The universal build contains arm64-v8a and armeabi-v7a. Native libraries are compressed in APKs and extracted by Android during installation.

If the signed universal APK exceeds the guard, the release script runs the Android SDK's lossless `zipalign -z` pass. It compares all decompressed entries against the original, signs with the same local certificate, and checks contents, alignment, signature and size again. This adds build time only when the universal package needs it.

For the measured size baseline, lossless optimization plan, regression requirements, and approaches that must not be used, see [`docs/APK_SIZE_OPTIMIZATION.md`](docs/APK_SIZE_OPTIMIZATION.md).

## Automated builds

Use the project script under PowerShell 7 (`pwsh`) for both preview packages and formal releases (automatically falls back to Windows PowerShell 5.1 if `pwsh` is not installed):

```powershell
# Fast test package: increment the internal build number and build arm64 only.
pwsh .\scripts\build-apk.ps1 preview

# Populate missing dependency/tool cache entries after setup or a cache migration.
pwsh .\scripts\build-apk.ps1 preview -Online

# Formal release: run the full validation and build every configured ABI.
pwsh .\scripts\build-apk.ps1 release

# Override the candidate semantic version when needed.
pwsh .\scripts\build-apk.ps1 release -VersionName 1.6.0
```

From CMD or classic shell, you can also run `.\scripts\build-apk.cmd <preview|release>` directly (prioritizes `pwsh` 7 and falls back to `powershell` 5.1).

Both modes resolve dependencies offline by default. Use `-Online` when the selected
Gradle user home needs missing dependencies or tool metadata; Gradle still reuses
cached artifacts. After a successful online build, the default offline command can
be used again for the same build configuration.

Preview APKs use the same package name and signing certificate as formal releases, so
they update the installed app. Their unique `preview-b{versionCode}` filename avoids
file-transfer caching.

The two modes intentionally use different validation levels:

| Mode | ABI output | Tests / Lint | R8 | Verification |
| --- | --- | --- | --- | --- |
| `preview` | arm64-v8a only | Skipped | Disabled | Package, version, SDK, ABI, signature, SHA-256 |
| `release` | arm64-v8a, armeabi-v7a, universal | Full | Enabled | Package, version, SDK, ABI, signature, SHA-256 |

Gradle output is written to `app/build/logs/{mode}-b{versionCode}.log` instead of being
streamed to the console. A successful build prints only the artifact summary; a failed
build prints the last 80 log lines and the full log path. Both modes copy only the
arm64 APK to the project root.
