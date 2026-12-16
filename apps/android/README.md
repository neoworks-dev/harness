# neo for Android

Follow and steer the sessions on your desktop from your phone. Kotlin, Jetpack Compose, no Google services.

## Pair

On the desktop, start the daemon with the remote listener and show the pairing code:

```sh
NEO_REMOTE=tailscale bun run daemon
bun run pair
```

The phone must be on the same tailnet. Scan the QR code (or open the `neo://pair?…` link) and the app connects.

## Build

```sh
cd apps/android
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
./gradlew :app:installDebug           # with a phone on adb
./gradlew :app:installRelease         # minified (~4 MB instead of ~90), signed with the debug key
```

Over Tailscale, without a cable: once on USB `adb tcpip 5555` (until the phone reboots), then `adb connect <phone's tailscale IP>:5555` from anywhere. Use `installRelease` there: the debug APK carries every Phosphor icon unshrunk.

`local.properties` points at the SDK (`sdk.dir=…`, platform 36).

The look is the neoworks design system, `neoworks.dev/packages/ui-compose`, included as a build from a `neoworks.dev` checkout next to this repository (`../../../neoworks.dev`). An included build shares one Android Gradle plugin, so this app keeps ui-compose's AGP, Kotlin and Compose versions (and Gradle 8.14).

## How it works

- `protocol/`: the bus frames and the resolved view (`view.schema.json`), a hand-written subset of the generated types. Unknown tags decode into `Unknown…` variants, so a newer daemon doesn't break the app.
- `bus/BusClient`: one WebSocket to the daemon's remote listener (`/bus`, bearer token), `bus.hello` → `bus.welcome`, requests matched to their replies by id.
- `view/SessionView`: a session's view, the `view.snapshot` with every `view.patch` and `view.page` applied.
- `sessions/`, `session/`: ViewModels and screens for the session list and one session.
- `pairing/`: the pairing link and where it is kept.
- `phone/`: the phone as an app on the bus. On every connection it sends `app.presence` as `phone` with an about line, its skills (the files in `app/src/main/assets/skills`, written for general work from a phone) and its tools; the agent then knows a chat from here is the user's phone. A tool call comes back over the same connection (`app.tool_call` / `app.tool_result`, see `protocol/README.md`). Tools: `notify` (a notification), `pick_photo` and `pick_file` (the user picks in the system's picker, the file goes into the computer's asset store and the agent gets its path and handle). None needs a new permission.
- `assets/`: images. The view names them as the desktop knows them; a desktop path is copied into the asset store (`asset.put {path}`) and loaded from `/assets`. Pictures attached on the phone go the other way.
