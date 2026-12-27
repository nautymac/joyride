# Mack development branch / 한국어 지원

This branch extends upstream Joyride without changing the service authorization, screen-sharing prompts, or session limits.

- Voice: use the existing voice button, Quick Settings tile, or widget. Android Korean system/app locale translates the app controls. Skydive's actual Korean speech understanding is server-side and must be tested on a real account.
- Text: use the Text command button on the home screen. The existing typed Skydive session transports Unicode instructions; no microphone permission is required for text mode. The command is kept in memory only; if the Activity is recreated during approval, re-enter it. One text request per session.
- Wake phrase (beta): choose **More options → Wake phrase** and set an uncommon phrase such as 헤이 나우티맥. After explicitly arming the listener, it uses Android on-device Korean speech recognition, not OpenAI, for a bounded 10-minute window, stops on screen-off, and only matches a final complete phrase (low-confidence results rejected when confidence is provided). No partial or substring match. This is not speaker authentication or a low-power dedicated always-on hotword detector. If the app cannot surface itself, tap the notification. The screen sharing and accessibility prompts are not bypassed. Devices lacking compatible Korean offline recognition cannot use the beta; no cloud fallback.
- Use Android Settings → Apps → Joyride → Language to choose Korean (한국어).

## Acceptance checks (physical Android 13+)
1. Start voice using each of the original launch methods. Ask in Korean to open a non-sensitive app, then stop.
2. Deny microphone permission. Start a Korean text request, approve screen sharing, observe the app acting; verify no microphone indicator. Cancel screen sharing on another attempt; verify no session starts. Empty/whitespace and oversized commands must not submit. Rotate during approval; a pending text instruction must not silently turn into voice.
3. On Korean app language verify setup, voice, text, wake mode, and error messages. Try Korean mixed with numbers and a newline in a notes app.
4. Enable wake mode explicitly; try unrelated speech, a partial phrase, the phrase embedded inside another sentence, the exact configured phrase, and low-confidence pronunciation. Check only exact recognition surfaces the app; user must still approve screen sharing. Test stopping it, locking screen, expiry, notification fallback, and unsupported offline Korean recognition.
5. Make no purchases, send no messages, and open no sensitive apps during tests.

Protocol tests: `node --test tests/*.test.mjs`. Android tests: `./gradlew testDebugUnitTest lintDebug assembleDebug` and `./gradlew connectedDebugAndroidTest`.
