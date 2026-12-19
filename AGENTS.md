# Agent guidance

## Scope

The Desktop repository owns the Windows player and its offline library. Coordinate changes to shared offline APIs with Desktop and Orchestrator.

This repository owns the ZenStream Android client. It is a Jetpack Compose application that uses the Orchestrator for authenticated catalog and account APIs. Keep Android-only navigation, device preferences, playback, and offline behavior here.

## Repository map

- `app/src/main/java/com/zenstream/zenstreammobile/ui/` — Compose screens, components, navigation, and theme.
- `app/src/main/java/com/zenstream/zenstreammobile/data/` — API clients, session store, and local settings.
- `app/src/main/java/com/zenstream/zenstreammobile/audio/` — `AudioPlaybackService` and audio queue/session integration.
- `app/src/main/java/com/zenstream/zenstreammobile/offline/` — offline database, account sync, downloads, and local playback resolution.
- `app/src/test/` — JVM unit tests; `app/src/androidTest/` — device tests.
- `third_party/` and `app/libs/` — pinned or checked-in media artifacts and their provenance.
- `docs/` — architecture, interface design, playback, and offline guides.

## Important boundaries

- The Orchestrator owns catalog and account data. Device-local settings in `SessionStore` must not be moved into account preferences without an API and product decision.
- `AudioPlaybackService` owns audio queue and Android media-session behavior. The active negotiated source is separate from the queue snapshot.
- Offline playback must resolve a verified local asset and must not silently fall back to streaming. Read `docs/offline.md` before changing offline flows.
- Request NetEase lyrics only from the visible Lyrics page or when saving a download. Background attachment refresh uses library lyrics and preserves saved NetEase lyrics on a miss.
- `OfflineMetadataRefreshCoordinator` owns per-asset attachment checks; `OfflineMediaUpdates` owns durable replacement intent. `OfflineCollectionRefresh` discovers newly added members of saved collections. Keep automatic additions and replacements in WorkManager, reserve UIDT jobs for visible user actions, and protect both media and supplements with playback leases.
- Read `docs/playback.md` before changing Media3, MPV, audio service, PiP, decoder recovery, or player UI behavior.
- Remote video viewer controls use the same socket for Direct Play and HLS with an HTTP fallback. See `docs/playback.md`.
- Remote playback access renewal and bounded HTTP authorization recovery belong to `ui/PlaybackAccessRecovery.kt` and `PlaybackViewModel.kt`; keep them separate from decoder/transcoding recovery and local playback.
- Use Material 3 and the generated Lucide resources for new or changed controls. Follow `docs/ui-design.md` and keep music artwork accents routed through `ui/components/ArtworkPalette.kt`.
- Use `ui/components/AppOverlays.kt` for app dialogs, modal sheets, and their track-picker rows. Its palette is scoped to overlays. See [Android interface design](docs/ui-design.md#visual-language).
- Before interface changes, read `docs/ui-design.md` and inspect the closest existing screen. Reuse its visual system and navigation patterns, and review the changed flow against that reference.
- Cold-start motion is owned by MainActivity and `ui/startup/StartupSplash.kt`. Keep readiness tied to the existing route, as described in [the startup design guidance](docs/ui-design.md#cold-startup).

## Commands

- `./gradlew assembleDebug` — build a debug APK.
- `./gradlew spotlessCheck lint test assembleDebug` — standard local checks.
- `./gradlew :app:createDebugAndroidTestCoverageReport -PzenstreamDeviceCoverage=true` — collect emulator coverage. In CI, the connected test script saves each suite's execution data under `app/build/ci-device-coverage`. Run `./gradlew :app:koverXmlReportDebug -PzenstreamDeviceCoverage=true` to combine it with JVM coverage. CI submits the single combined report to DeepSource.
- Android CI builds and smokes the candidate APK with a temporary key. The release workflow re-signs that exact artifact with the production key and repeats the emulator smoke before publication.
- After pushing a version-counter commit, the main-version workflow calls the coverage steps directly. DeepSource reports use the checked-out commit SHA because `GITHUB_TOKEN` pushes do not trigger push CI.
- Release workflows prepare editable GitHub drafts with verified artifacts. Keep PR history at the bottom of the notes and require a separate `publish-draft` dispatch. The workflow-managed `preview` branch follows published releases that contain the latest stable release tag. See the Releases section of `README.md`.
- Android update-channel selection is device-local. Both startup and manual checks honor it. Stable is the default and Preview can install the published candidate tracked by the `preview` branch.
- The session restoration instrumentation and `scripts/test-session-cold-start.py` use the app's real session store and require a disposable, unconfigured debug installation. Use a separate `zenstreamApplicationIdSuffix` for local emulator runs.
- `python third_party/media3-nextlib/verify.py` — verify the checked-in Media3 NextLib artifact.
- RC APKs carry the RC suffix in `versionName` and the in-app version. Derive the numeric `versionCode` from the base `X.Y.Z` components.

## Documentation conventions

- Use the same README structure across ZenStream repositories: `How it fits together`, `Configuration`, `Quick start`, `Deployment`, `Development checks`, `Developer documentation`, `Troubleshooting`, `Releases`, and `License`, in that order where relevant. Keep a project title and one-sentence summary at the top; place optional screenshots after the overview and first-run or platform-specific steps under the relevant section.
- Use sentence-case headings, short paragraphs, descriptive links, and repository-relative paths.
- Architecture documents explain ownership and flows. Keep detailed behavior in one focused guide and link it here; do not duplicate the entire feature specification in `AGENTS.md`.
- Update `docs/ui-design.md` when shared visual or navigation patterns change; keep feature-specific behavior in its focused guide.

## Downloads interface

- `DownloadNotifications` renders system notifications; `DownloadNotificationEstimator` owns transfer speed/ETA and `rememberNotificationPermissionHandler` owns the startup request and blocked-download recovery. Keep UIDT/foreground-service lifecycle ownership in `DownloadExecution` and read [notification guidance](docs/download-notifications.md) before changing these paths.
- OfflineDownloadHost provides profile-scoped download status from Room. Use the shared badge on browse surfaces and DownloadButton for download actions. See docs/ui-design.md for the icon and accessibility treatment.
- Downloads browsing and local container navigation live in `OfflineLibraryUi.kt`; `OfflineTransferUi.kt` groups transfer controls by selection, and `OfflineDownloadSettings.kt` owns connection/storage preferences. The landing list groups shows and albums, while search may return their descendants. Route containers locally before dispatching individual playback, preserve album queues and local Continue Watching/Next Up, and retain filter/search/scroll state through Back navigation. Keep offline UI on the shared theme background and match Library filters and Favorites media rows.

## Contribution guidance

- Follow `CONTRIBUTING.md` for issue reports, PR descriptions, validation evidence, and cross-repository coordination.
- Issue forms and the PR template live in `.github/`; label meanings and the dry-run metadata sync command are documented in `docs/triage.md`.
- Keep shared label semantics consistent across ZenStream repositories and tailor area labels and environment prompts to this repository's ownership.
