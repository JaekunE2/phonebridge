# PhoneBridge

Let an agent (Pickle, or any other) **see and operate your Android phone over the network — without ADB, without a PC, without root.**

You install the app, tap **start**, and the phone itself exposes the same control API an
ADB bridge would (`/api/info`, `/api/screen.png`, `/api/ui`, `/api/tap`, …) — served
on-device using Android's own **AccessibilityService** (taps/swipes/text) and
**MediaProjection** (screen capture). An agent reaches it through a control hub.

> Companion to [AdCloser](https://github.com/JaekunE2/adcloser): AdCloser closes ads
> autonomously on-device; PhoneBridge lets a remote agent drive the phone for the
> harder or one-off tasks a fixed rule can't handle.

## Why no ADB

ADB over Wi-Fi (`adb connect …:5555`) drops its authorization whenever the adb server
restarts or the phone reboots, and needs a PC/host to run against. PhoneBridge uses
on-device APIs instead, so there is **no USB-debugging prompt to re-accept and no host
to keep alive**. Enable the accessibility service once; that's it.

## What it can do

| Endpoint | Action | Backed by |
|---|---|---|
| `GET /api/info` | screen size, current app | Accessibility |
| `GET /api/ui` | element list `[{i,text,desc,id,clickable,editable,x,y}]` | Accessibility |
| `GET /api/screen.png` | screenshot | MediaProjection |
| `POST /api/tap` | `{x,y}` \| `{i}` \| `{text}` | gesture |
| `POST /api/swipe` | `{dir}` \| `{x1,y1,x2,y2,ms}` | gesture |
| `POST /api/longpress` | `{x,y,ms}` | gesture |
| `POST /api/text` | `{text}` into the focused field (Korean OK, no extra keyboard) | `ACTION_SET_TEXT` |
| `POST /api/key` | `{key: back\|home\|recents\|notifications\|enter}` | global action |
| `GET /api/apps` · `POST /api/launch` | list / launch apps | PackageManager |
| `POST /api/open` | `{url}` open a link/deep-link | Intent |
| `GET /api/health` | liveness (no token) | — |

Every `/api/*` call (except `/api/health`) requires the token shown in the app, sent as
`X-Agent-Token: <token>` or `?token=<token>`.

## Setup

1. Install the APK and open **PhoneBridge**.
2. **① Enable accessibility** — the app opens the accessibility settings; turn PhoneBridge on.
3. **② Start session + screen share** — Android asks to allow screen capture (the same
   "start recording/casting" consent). A persistent notification shows while a session is active.
   (Or *control-only* if you don't need screenshots.)
4. The app shows `http://<phone-ip>:18080` and a token. Register that address + token
   with your control hub as an Android device; the hub proxies the same API to agents.

## Privacy & safety

- Control works **only while a session is active**; stop it anytime from the app or notification.
- Screen sharing is explicit and per-session; Android shows a cast indicator the whole time.
- Banking / `FLAG_SECURE` screens are blacked out in capture by the OS.
- The token gates all control traffic and can be regenerated.
- This app talks to **no server of its own** — it only listens locally for the hub you point at it.
  No analytics, no hardcoded addresses.

## Build

```
gradle :app:assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
```
JDK 17+, Android SDK 34, minSdk 24. No AndroidX. For a signed release, drop a
`keystore.properties` at the repo root (git-ignored).

## Status

Early (v0.1): control API (accessibility) + on-demand screenshots (MediaProjection) over a
local HTTP server, token-gated, driven through a control hub on the LAN. Next: an
outbound-WebSocket relay so it works off-LAN (cellular/NAT) without any inbound port.

MIT licensed.
