# ArchCode

Android AI coding & computer-use assistant powered by Jetpack Compose, Material 3, a local HTTP proxy, OpenCode V2 bridge, 18 built-in skills, and 17 MCP servers.

## Build & Download the APK on GitHub

This repository includes a ready-to-use GitHub Actions workflow at `.github/workflows/build-apk.yml`.

### 1. Push your code to GitHub

```bash
git init
git add .
git commit -m "Initial ArchCode commit"
git branch -M main
git remote add origin https://github.com/<your-username>/<your-repo>.git
git push -u origin main
```

### 2. Download the built APK

Every push to `main` / `master` (or manual run from the **Actions** tab) automatically builds an installable debug APK:

1. Open your repository on GitHub and go to the **Actions** tab.
2. Click the latest **Build & Download APK** run.
3. Scroll down to **Artifacts** and download **`ArchCode-debug-apk`**.
4. Unzip it and install `ArchCode-debug.apk` on your Android device (allow "Install unknown apps" if prompted).

To create a direct **Releases** download page:

```bash
git tag v1.0.0
git push origin v1.0.0
```

GitHub Actions will attach `ArchCode-debug.apk` directly to the new GitHub Release.

## Optional API Keys (Secrets)

The app works with zero-key providers out of the box, and you can enter keys inside the app at any time.

If you want optional keys baked in during GitHub Actions builds, add any of these under **Settings → Secrets and variables → Actions → New repository secret**:

- `NVIDIA_NIM_API_KEY`
- `GOOGLE_AISTUDIO_API_KEY`
- `OPENCODE_API_KEY`

Do **not** commit `.env` or raw API keys to the repository (`.env` is already ignored in `.gitignore`).

## Local Build

Requirements: JDK 17+, Android SDK (API 36.1).

```bash
# Decode the debug signing key if needed (or generate your own debug.keystore)
base64 -d debug.keystore.base64 > debug.keystore

# Build the debug APK
./gradlew :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`
