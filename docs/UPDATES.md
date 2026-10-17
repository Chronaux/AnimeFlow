# AnimeFlow OTA-style updates (0.1.3+)

## Current state

- Source: **private** `Chronaux/AnimeFlow`
- Public installers/metadata: **public** `Chronaux/AnimeFlow-Updates`
- `latest.json` is served by `raw.githubusercontent.com`, no GitHub login required
- Android checks on application startup and via the download/update icon next to the version
- Newer `versionCode` shows an update dialog; user may defer it
- APK downloaded over HTTPS; file size is limited; downloaded bytes verified by SHA-256
- Only matching package ID (`dev.animeflow`) and declared version are accepted
- FileProvider lets the system package installer access the private cached APK
- **Android must ask for installation confirmation.** Android 8+ may ask to allow unknown-app installs from AnimeFlow
- After an upgraded version first runs, installer cache is removed

## Required ONE-TIME release setup (must be completed by repository owner)

**Why:** GitHub Actions `GITHUB_TOKEN` from private source repository is unable to write releases in another repository. Also, APK updates must always use exactly the same signing certificate. Neither secret should be committed to git.

1. Install JDK 17+ (with `keytool`) and [GitHub CLI](https://cli.github.com/) on Windows.
2. Run `gh auth login` as `Chronaux`.
3. Create a **fine-grained Personal Access Token** under GitHub Settings → Developer settings → Personal access tokens → Fine-grained tokens. Restrict it to **only** `Chronaux/AnimeFlow-Updates`; repository permission **Contents: Read and write** (Metadata read is automatic). Do not paste the token in chat or commit it.
4. In a PowerShell terminal in the private source checkout run:
   ```powershell
   .\scripts\setup-update-secrets.ps1
   ```
   The script creates/reuses `~/AnimeFlow-Signing-Backup/animeflow-release.p12` (interactive `keytool`) and uploads the following encrypted GitHub Actions secrets to the **private** source repository:
   - `ANDROID_KEYSTORE_BASE64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `UPDATES_REPO_TOKEN`
5. **Back up** `animeflow-release.p12` and its password securely outside GitHub. Losing them means Android will refuse upgrades signed with a replacement key.

### Manual secret setup (instead of PowerShell script)

Create a PKCS#12 keystore using `keytool -genkeypair -storetype PKCS12 -alias animeflow -keyalg RSA -keysize 3072 -validity 10000 -keystore animeflow-release.p12`, then add the same five secrets at **Chronaux/AnimeFlow → Settings → Secrets and variables → Actions → New repository secret**.

For `ANDROID_KEYSTORE_BASE64` use `[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\path\to\animeflow-release.p12"))`. Store the keystore and the password **only** in secure private storage. Do not commit them.

## First public update

1. Open [Publish Android Update](https://github.com/Chronaux/AnimeFlow/actions/workflows/publish-update.yml) in the private source repo.
2. Select **Run workflow → main**, optionally add the release notes.
3. The pipeline runs unit tests, builds the **signed release** APK, checks its signature/manifest, creates a GitHub Release (`v0.1.3`) in `AnimeFlow-Updates`, then updates `latest.json` with APK URL, version code, SHA-256, and notes. On any missing secret it fails clearly before build. If publishing fails after creating a release, inspect/resolve the partial release before retrying.
4. Download the initial signed APK from [the public Releases page](https://github.com/Chronaux/AnimeFlow-Updates/releases) and install it on the phone.

**Migration warning:** v0.1.2 and earlier were GitHub Actions **debug** builds, signed using per-run debug keys. The new fixed release signing certificate will not match. For the FIRST transition, Android will likely require uninstalling the old debug version, which clears its local favorites and progress. Starting from the signed v0.1.3, later updates preserve data.

## Following updates

1. Increment both `versionCode` (strictly increasing integer) and `versionName` (e.g. `0.1.4`) in `app/build.gradle.kts`.
2. Push to `main`, let `Build Android APK` CI pass.
3. Manually launch **Publish Android Update** with a human-readable change description.
4. The public release and public `latest.json` will be refreshed automatically. On next launch, installed AnimeFlow offers to download/install it.

We **do not** publish on each push: early development builds could be broken, and tagged releases are immutable. This permits testing changes before shipping them to phones.

## Publishing / troubleshooting

- `latest.json` is initially versionCode=0; this intentionally means "nothing published".
- Never upload a debug APK to Releases. Signed release APKs only.
- VersionCode, package name, URL and SHA-256 must agree with the signed APK; the client rejects invalid metadata.
- Public update files remain available without granting the app permission to read private source code.
- GitHub may be inaccessible from some networks. The app's manual check reports failures; no network error interrupts catalog browsing.
- After download, Android's *Install unknown apps* permission must be explicitly granted for AnimeFlow, and Android will still request install confirmation.
- Deleting an existing published release and reusing its versionCode/tag can break caching and lead to inconsistent upgrades; publish a new incremented version instead.
- Signing credentials are not available to the connected GitHub application. The owner must configure them using GitHub Secrets; until then, regular debug CI still works, but public signed releases **cannot** be created.
