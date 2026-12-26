<div align="center">
  <a href="./app/src/main/res/mipmap-nodpi/zenstream_logo.png">
    <img src="./app/src/main/res/mipmap-nodpi/zenstream_logo.png" alt="Logo" width="120" height="120">
  </a>
  <h1 align="center">ZenStream Mobile</h1>
  <p align="center">
    An Android client for <a href="https://zenstream.dev/">ZenStream</a>.
    <br />
    <br />
    <a href="https://github.com/Loco-CTO/zenstream-mobile/issues">Submit Issues</a>
    ·
    <a href="https://zenstream.dev/download/android/">Releases</a> · <a href="https://zenstream.dev/docs/">Documentation</a>
  </p>
</div>

<div align="center">

[![GitHub Forks](https://img.shields.io/github/forks/Loco-CTO/zenstream-mobile.svg?style=for-the-badge)](https://github.com/Loco-CTO/zenstream-mobile)
[![GitHub Stars](https://img.shields.io/github/stars/Loco-CTO/zenstream-mobile.svg?style=for-the-badge)](https://github.com/Loco-CTO/zenstream-mobile)
[![License](https://img.shields.io/github/license/Loco-CTO/zenstream-mobile.svg?style=for-the-badge)](https://github.com/Loco-CTO/zenstream-mobile/blob/main/LICENSE)
[![Github Watchers](https://img.shields.io/github/watchers/Loco-CTO/zenstream-mobile.svg?style=for-the-badge)](https://github.com/Loco-CTO/zenstream-mobile)

</div>

## How it fits together

[Orchestrator](https://github.com/Loco-CTO/zenstream-orchestrator) serves the same library to three ZenStream clients.

- [Web](https://github.com/Loco-CTO/zenstream) runs in your browser and provides the interface and player bundled with Desktop.
- [Mobile](https://github.com/Loco-CTO/zenstream-mobile) supports streaming and offline playback on Android.
- [Desktop](https://github.com/Loco-CTO/zenstream-desktop) runs on Windows with offline downloads, native picture-in-picture and media controls.

## Offline playback

Movies, episodes, and music can be saved in the Android app for playback without a server connection. For the Windows download library, see [Desktop settings](https://github.com/Loco-CTO/zenstream-desktop#configuration). See the [offline downloads guide](docs/offline-downloads.md) for download choices, offline mode, account access, and synchronization behavior.

## Configuration

Enter the Orchestrator URL when the app starts.

- `version.properties` contains the semantic version used for builds.
- `ANDROID_RELEASE_STORE_FILE`, `ANDROID_RELEASE_STORE_PASSWORD`, `ANDROID_RELEASE_KEY_ALIAS`, and `ANDROID_RELEASE_KEY_PASSWORD` configure signed release builds.

Do not commit keystore files or signing credentials.

## Quick start

Requires Android Studio, JDK 21, and Android SDK 37. Open the project in Android Studio or build the debug APK with:

```sh
./gradlew assembleDebug
```

## Deployment

Install a local debug build on a connected device or emulator with:

```sh
./gradlew installDebug
```

[ZenStream downloads](https://zenstream.dev/download/android/) lists release notes and links to signed APKs hosted by GitHub Releases.

## Development checks

```sh
./gradlew spotlessCheck lint test assembleDebug
```

## Developer documentation

- [Contributing](CONTRIBUTING.md)
- [Issue and pull request triage](docs/triage.md)

- [Documentation index](docs/README.md)
- [Architecture and ownership](docs/architecture.md)
- [Android interface design](docs/ui-design.md)
- [Playback and audio](docs/playback.md)
- [Offline downloads](docs/offline.md)

## Troubleshooting

- Open **Connection diagnostics** from server setup, sign-in or the Settings footer. **Test server connection** checks compatibility with the current address without applying it or changing account data. **Copy diagnostics** includes recent connection stages, supported failure categories and device context. The app keeps at most twelve events in memory for up to thirty minutes.
- Use an HTTPS server URL with a certificate trusted by Android for public and LAN deployments of the signed app. A trusted HTTPS reverse proxy can serve an Orchestrator that is listening on HTTP behind the proxy. For a physical device, use a hostname or address the device can reach and allow that port through the firewall. Grant local network access when Android requests it for a LAN server. The app uses Android's standard certificate validation and cleartext rules.
- Debug builds allow HTTP for local development. For an emulator reaching an Orchestrator on the host, use `http://10.0.2.2:<port>` and bind the server to an address the emulator can reach. A successful debug HTTP connection does not verify signed-app LAN compatibility.
- If a release build fails, verify the four `ANDROID_RELEASE_*` signing settings and the keystore path.

## Releases

The latest signed APK is available from [ZenStream downloads](https://zenstream.dev/download/android/). Download the asset named `zenstream-mobile-vX.Y.Z.apk`.

Run **Version and Release** with **prepare-stable** or **prepare-rc**. Choose the version bump and, for a new RC, its sequence number. The Actions summary links to the draft after the artifacts pass verification.

Edit and save the draft's highlights, upgrade notes, features, fixes, and known issues in GitHub. The generated PR history starts at the previous stable release and appears at the bottom. To publish the reviewed notes and verified artifacts, run **publish-draft** with the draft's tag in `retry_version`. To retry preparation while keeping edits, use the matching prepare action with the same tag.

RC downloads carry the RC tag in their filenames. The signed APK displays the full RC version, for example `1.12.0-rc.2`. Android uses the base version to compute the numeric version code. RC publication leaves `main` at its current version. Stable publication checks that `main` still matches its recorded base before promotion.

After publication, the workflow updates `preview` to the highest published RC above the latest stable release that contains its commit. When no newer RC qualifies, `preview` points to the latest stable release. Use the versioned signed APK to install a published test build. In the app, open **My Page → Settings → Updates → Update channel** to opt in to Preview. Both startup and manual checks use the selected channel. Preview offers the signed APK for the release candidate on the `preview` branch or a newer stable release. Returning to Stable resumes stable updates as they become newer than the installed build.

## License

AGPL-3.0-or-later. See [LICENSE](LICENSE).
