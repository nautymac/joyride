# Joyride Duet backup (experimental)

Goal: stand-alone Android control using an existing Claude Duet account, not a paid Claude model API key. The normal Skydive mode is unchanged in its original branch and installed debug app. This branch has a distinct APK package (`inc.fun.joyride.duet.debug`) so it does not replace the working APK.

## Architecture

Official Claude app (voice/text) → authenticated remote MCP connector → owner's HTTPS relay → Joyride Duet Android app (outbound HTTPS poll). No PC, ADB or root needed **during operation**. The relay needs to be reachable via public HTTPS; do not expose the Android phone directly. No Anthropic model API calls or credentials are integrated. The relay is new infrastructure, not the original SecondPhone public relay. Do not claim Duet compatibility until tested with a user's connector.

The Android adapter uses the existing `SkydiveWindows.target`, `SkydiveGesture`, `SkydiveEditor` and `SkydiveOverlays`, with Android 14+ screenshots and explicit session consent. Full-display mode is the default and requires the Android screen-sharing prompt for each session. Its projection surface is attached only for a requested screenshot; no video recording is saved. The verified foreground application is cropped, system bars and keyboard are excluded, and sensitive/protected/overlapping windows are rejected. The owner can choose one-app mode instead. The last chosen mode is remembered. Original Skydive voice/capture/transport are not sent to Claude. The Duet app itself is the voice/text input; this does not implement a live, wake-word-driven Duet conversation. The Joyride wake phrase remains for Skydive. Full-display mode permits Home and navigation across safe foreground apps; one-app mode remains available. No arbitrary shell, files, clipboard, login or notification access. The user can stop from the ongoing notification or screen. Lock, loss of accessibility, timeout, network failure terminate the local session. A fresh window screenshot and one-use image ID precede each mutation. Do not enable both installed variants at once for accessibility controls. This is NOT suitable for payments, authentication, banking, regulated actions or sensitive personal data. Package-name filtering is not a complete sensitive-app classifier; the owner must choose a safe app.

## Relay configuration (owner-controlled, do not publish secrets)

Deploy the Node 24 process on a trusted always-on cloud host, behind a trusted TLS reverse proxy. Bind localhost by default; for container hosting configure private ingress as appropriate. No third-party public relay is selected or deployed. Confirm the host does not log request bodies, Authorization, or custom headers; do not place credentials in URLs. The relay sees screenshots and commands in memory, so choose the host accordingly. Traffic is encrypted with HTTPS on each link, not end-to-end from the phone through the relay. Separate random tokens, for separate users of the relay:

```sh
# Run on the relay host, save the outputs in the host secret manager.
node -e "console.log(require('crypto').randomBytes(32).toString('base64url'))"
node -e "console.log(require('crypto').randomBytes(32).toString('base64url'))"
# Set JOYRIDE_DEVICE_TOKEN and JOYRIDE_CONNECTOR_TOKEN separately.
node duet-relay/server.mjs
```

Port 8787, set HOST and PORT with hosting environment if needed. The relay is a single in-memory instance, not horizontally replicated. Never publish its non-TLS port. The Dockerfile is optional. Only `POST /mcp`, `/device/poll`, `/device/result`, and `/device/end` are accepted, all authenticated; no public health response. If a browser origin is needed, configure an exact trusted origin via JOYRIDE_ALLOWED_ORIGINS; no wildcard. Neither token grants access to the other side. Rotate both tokens if a compromise is suspected. Local stop makes the phone stop accepting work immediately; online status times out after 4.5 seconds if it cannot notify the relay.

## Connect Claude Duet (manual, no model API key)

1. On claude.ai with an eligible Claude plan that has Duet, Settings → Connectors → Add → Custom Web (names can change).
2. Set the remote MCP URL to `https://your-relay.example/mcp`. Use fixed credential Request Headers; set `X-Joyride-Connector` to your connector token. Do not post the token in a chat. Claude supports fixed credentials via custom connector headers; actual Duet availability must be verified on the user's account. Do not use an undocumented login token, private Duet endpoint, or subscribe via a model API.
3. Install the debug variant on Android 14+. Open the separate "Claude Duet backup" launcher or menu. Enable its accessibility service, allow notifications. Enter your relay HTTPS **origin** and device token locally. The default is full-display navigation; optionally select a safe non-sensitive app, e.g. Calculator. Review consent, start and approve Android screen sharing if prompted, then open the regular Claude app (not the separate Claude Duet app). No remote calls before this explicit opt-in. After explicit session approval, the Android device token is encrypted with an Android Keystore AES-GCM key, bound to the exact HTTPS origin. A blank token field reuses it only for that origin. Use Forget saved device token to remove it; this does not stop an already-active session. A new token is needed after app data is cleared, on a new phone, or for a different origin. The app never auto-starts a session.
4. Ask Claude in a normal chat with the Joyride connector enabled: "Use Joyride to check the phone status. Open my selected calculator app and calculate 321 times 654. Stop the Joyride session when done." Confirm status, image, tap and result visually. No PC should be needed once both endpoints are connected.
5. If no connector header is offered or Duet cannot access custom connectors, stop; do not workaround authentication. Investigate supported OAuth profile in separate change. Turn off the Duet session when testing ends.

## Tests

- `node --test tests/*.test.mjs duet-relay/server.test.mjs`: original protocol tests and authenticated device/MCP mock round trips, denial and expiry.
- `./gradlew testDebugUnitTest lintDebug assembleDebug`: Android tests and APK build.
- Actual Android + Claude chat end-to-end: requires an owner-controlled HTTPS relay, legitimate signed-in Duet account/connector, safe selected test app and owner confirmation. **Not implied by unit tests.** Test no open session, app focus change, stale/image replay, lock/timeout, unauthorized token and stop. Verify original Skydive APK remains installed separately.

Official docs:
- https://support.claude.com/en/articles/11176164-use-connectors-to-extend-claude-s-capabilities
- https://support.claude.com/en/articles/17631495-get-started-with-claude-duet
- https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#takeScreenshotOfWindow(int,java.util.concurrent.Executor,android.accessibilityservice.AccessibilityService.TakeScreenshotCallback)
