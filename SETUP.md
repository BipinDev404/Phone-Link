# Automatic APK Releases & In-App Updates Setup

This guide walks you through setting up signed release APK builds with GitHub Actions so every push to `main` publishes a new GitHub Release that your installed app can detect and install automatically.

---

## 1. Generate a Release Keystore

Run `keytool` (included with JDK 17+) to create a release keystore file:

```bash
keytool -genkeypair \
  -v \
  -storetype PKCS12 \
  -keystore phonelink-release.jks \
  -alias upload \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000
```

- When prompted, choose a strong **keystore password** and **key password** (you can use the same password for both with PKCS12).
- Keep `-alias upload` because `app/build.gradle.kts` uses `keyAlias = "upload"` in its protected `signingConfigs.release` block (required by AI Studio).
- **Never commit `phonelink-release.jks` to Git.**

> **Important:** Keep this exact keystore file and its passwords backed up forever in a safe place (e.g., a password manager or encrypted cloud drive). Android requires every update to be signed with the exact same key — if you lose or replace the keystore, future updates will fail to install over the existing app and users will have to uninstall and lose their app data.

---

## 2. Convert the Keystore to Base64

Convert `phonelink-release.jks` into a single-line Base64 string:

- **macOS:**
  ```bash
  base64 -i phonelink-release.jks | tr -d '\n' | pbcopy
  ```
- **Linux:**
  ```bash
  base64 -w 0 phonelink-release.jks
  ```
- **Windows (PowerShell):**
  ```powershell
  [Convert]::ToBase64String([IO.File]::ReadAllBytes("phonelink-release.jks")) | Set-Clipboard
  ```

---

## 3. Add the 4 GitHub Secrets

In your GitHub repository, go to **Settings → Secrets and variables → Actions → New repository secret** and add these four secrets:

| Secret Name | Value |
| --- | --- |
| `KEYSTORE_BASE64` | The single-line Base64 output from step 2 |
| `KEYSTORE_PASSWORD` | Your keystore password from step 1 |
| `KEY_ALIAS` | `upload` |
| `KEY_PASSWORD` | Your key password from step 1 |

> Note: `app/build.gradle.kts` preserves AI Studio's protected `signingConfigs` block (which reads `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` with alias `upload`). The workflow `.github/workflows/release.yml` automatically maps `KEYSTORE_PASSWORD` to `STORE_PASSWORD` and verifies `KEY_ALIAS` is `upload` before running `./gradlew assembleRelease`.

---

## 4. Configure the In-App Update Checker

Open `app/src/main/java/com/example/system/AppUpdateChecker.kt` and update this single constant to match your GitHub repository:

```kotlin
const val GITHUB_REPO = "your-github-username/your-repo-name"
```

Note: The in-app update checker uses the public GitHub Releases API (`https://api.github.com/repos/<owner>/<repo>/releases/latest`), so your repository must be public for unauthenticated devices to check and download updates.

---

## 5. Trigger a Release

1. Push your changes to the `main` branch (or run **Actions → Build & Release Signed APK → Run workflow** manually).
2. GitHub Actions will:
   - Make `gradlew` executable
   - Decode your keystore from `KEYSTORE_BASE64`
   - Build a signed release APK with `versionCode = github.run_number` and `versionName = 1.0.<run_number>`
   - Rename it to `PhoneLink-v1.0.<run_number>.apk`
   - Publish a new GitHub Release tagged `v1.0.<run_number>` titled **Build `<run_number>`** with auto-generated commit notes.
3. Install that APK on your Android device once. Future pushes to `main` produce higher version codes and trigger the **Update available** dialog on app start.

---

## 6. Local Builds Without Secrets

If you build locally without setting `VERSION_CODE` or signing environment variables:
- `versionCode` defaults to `1`
- `versionName` defaults to `"1.0.1"`
- `./gradlew assembleDebug` works without any release keystore or passwords.
