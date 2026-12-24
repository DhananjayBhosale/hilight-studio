# Play Store release lane

The Play Store build is a product flavour of the same app, not a separate codebase.

## Durable workflow

Both editions are built from `main`; there is no separate Play branch.

1. Finish and push normal product work to GitHub `main`.
2. Update `app/src/play` when a shared text or screen it overrides has changed.
3. Increase `versionCode`, confirm the release notes, and review new permissions and SDKs.
4. Run the Play tests, lint, release build, and merged-manifest policy checks.
5. Run `./scripts/build-signed-play-release.sh` to produce and verify the signed APK and App Bundle.
   It reads the same local signing settings as `scripts/build-signed-release.sh` (see
   `docs/RELEASING.md`) and copies the artifacts to `app/release/play/`, or to
   `HILIGHT_PLAY_OUTPUT_DIR` when set.
6. Test the bundle through Play Console's internal testing track before production rollout.
7. Commit and push the Play preparation to `main` with the verification evidence.

## Intentional Play differences

- No in-app GitHub release checker.
- `INTERNET` and `ACCESS_NETWORK_STATE` come only from Google Play Billing; the app itself makes no
  network requests.
- No `QUERY_ALL_PACKAGES`; the picker uses launcher visibility plus apps learned locally from
  notifications.
- Android backup is disabled so remembered chat names and device-specific rules do not enter cloud
  backup or device transfer.

Everything else remains shared unless a specific Play policy decision is documented here.

## Release boundary

A successful local build is not Play approval. Production readiness also requires accurate Play
Console declarations, an accessible hosted privacy policy, store listing assets, internal-track
installation on supported hardware, and approval from Google Play review.

The `.aab` is the Play upload artifact. The signed `.apk` is retained for local certificate,
permission, upgrade, and supported-device checks; it is not a separate GitHub release.
