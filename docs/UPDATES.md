# AnimeFlow automatic Android updates

## Current design

- App source: `Chronaux/AnimeFlow`; public APKs and metadata: `Chronaux/AnimeFlow-Updates`.
- AnimeFlow checks `latest.json` over HTTPS on startup, every return to the foreground (RESUMED), and every 15 minutes while resumed. Checks use unique query parameters and no-cache/no-store headers; the request timeout is 20 seconds. Failed automatic checks are retried on the next scheduled check or resume.
- Automatic offers are deferred while a playback session is open, including the mini-player. Choosing Later suppresses that version for the current UI session; manual checks override this. Checks are serialized and never reset a pending offer or APK download.
- APK downloads are limited in size and checked against the manifest SHA-256, package ID, and version before Android's installer opens.
- Android requires the user to confirm installation. Android 8+ may also require allowing AnimeFlow to install unknown apps.
- A successful `Build Android APK` run on `main` triggers the publishing workflow. A version already published is skipped; a lower version is rejected. Manual dispatch remains available for recovery.
- Releases are immutable. Increment both `versionCode` and `versionName` in `app/build.gradle.kts` for each new app version.

## One-time setup required for the repository owner

GitHub Actions cannot sign updates without a persistent signing key, and its default `GITHUB_TOKEN` cannot publish to the separate updates repository. The signing key and a narrowly scoped token must be saved as encrypted Actions secrets. Never commit or share the private key, passwords, or token.

1. On the machine used for setup, install JDK 17+ (for `keytool`) and [GitHub CLI](https://cli.github.com/). Authenticate `gh` as an account with admin access to `Chronaux/AnimeFlow`.
2. Create a fine-grained personal access token restricted to **only** `Chronaux/AnimeFlow-Updates`, with **Contents: Read and write** permission. Do not send it in chat.
3. In a PowerShell terminal at the AnimeFlow checkout, run:
   ```powershell
   .\scripts\setup-update-secrets.ps1
   ```
   The script creates the PKCS#12 release key once at `~/AnimeFlow-Signing-Backup/animeflow-release.p12` (or reuses the existing one), prompts for the keystore password and token without echoing them, then stores these encrypted secrets in `Chronaux/AnimeFlow`:
   - `ANDROID_KEYSTORE_BASE64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `UPDATES_REPO_TOKEN`
4. Back up the keystore file and its password in secure private storage separate from GitHub. Keep this same key for every release; losing it prevents Android from accepting later updates.

The connected GitHub integration can inspect and edit repository files, but it does not expose a way to create Actions secrets. Do not try to put signing credentials in source files or chat.

## First signed install and later updates

CI build artifacts are debug APKs. The first fixed-key release cannot update an app signed with a different debug key. Android will require uninstalling the old app before installing the first signed APK; uninstalling clears local app data such as favorites, history, progress, and settings. After that one-time migration, later releases signed with the same key install as updates and retain app data.

After the secrets are configured, the next successful main-branch CI run will automatically publish the signed APK and update `latest.json`. The first signed release was 0.5.1 (versionCode 23). For each subsequent release, increment both version fields above the published manifest.

## Troubleshooting

- `latest.json` starts at versionCode 0, meaning no signed release has been published.
- The publishing workflow fails early with a clear missing-secret error until all five secrets are configured.
- If a release was created but the manifest update failed, resolve that partial release before retrying; tags are immutable.
- AnimeFlow does not need access to the private signing key or source repository at runtime. Public release metadata and APKs are served by `Chronaux/AnimeFlow-Updates`.
