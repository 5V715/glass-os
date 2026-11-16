# AR Boosteroid

Android app that shows web services such as Boosteroid and Jellyfin full-screen on display glasses
(built for the RayNeo Air 4 Pro, should work with any USB-C DisplayPort glasses)
and turns the phone into the input controller.

## Services and sign-in

- The glasses show a **Home** launcher with a clock and a tile for each service.
  Open a tile with the touchpad/mouse, or with the arrow keys and Enter.
- **Free browsing:** the address bar on the phone takes URLs or search terms
  (DuckDuckGo). The glasses Home screen has its own search box too.
  *Save as service* turns the current page into a Home tile.
- Add, edit and delete services on the phone under *Services*. Presets are
  available for Jellyfin, Boosteroid and YouTube.
- **Sign in on phone** opens the service in a WebView on the phone screen.
  Cookies and web storage are shared with the glasses WebView, so after
  logging in, tap *Open on glasses* and the session carries over.
- Caveat: Google sign-in often refuses embedded WebViews. Prefer
  email/password logins where a service offers them.

## How it works

- The phone app finds the glasses as a presentation display and opens a
  fullscreen `Presentation` with a `WebView` on it.
- All input is handled on the phone and forwarded to the WebView:
  - **Physical mouse:** tap *Capture mouse* (pointer capture). Raw relative
    movement is scaled by the sensitivity slider and forwarded. **Right Ctrl**
    releases capture.
  - **Physical keyboard:** keys are forwarded as native key events.
  - **No physical mouse:** the phone shows a touchpad (tap = left click,
    long-press = right click, strip on the right = scroll).
  - **No physical keyboard:** a key row and a *Keyboard* button that opens the
    phone's soft keyboard; typed text is forwarded as key events.
  - Devices are detected automatically. *Settings → Always show touchpad +
    keyboard* forces the touch UI.
- Mouse injection modes:
  - **Native:** injects Android `MotionEvent`s (trusted events in the page).
  - **Script:** dispatches DOM events via an injected JS shim.
  - **Auto (default):** script events while the page holds pointer lock
    (relative in-game mouse), native otherwise.
- **Fake pointer lock:** WebView doesn't reliably support the Pointer Lock
  API, so the shim fakes it by default. Turn it off in settings to test the
  real implementation.

## Build

CI builds a debug APK on every push. Download it from the workflow run under
*Actions → Build APK → Artifacts*. To build locally:

```sh
./gradlew assembleDebug
```

The repo includes a debug keystore, so every build has the same signature and
installs as an update.

## Debugging

- The status block and log on the phone show display, input device, pointer
  lock and injection events.
- WebView debugging is enabled: connect the phone over USB/ADB and open
  `chrome://inspect` on a desktop to inspect the page on the glasses.

## Known limitations

- Untested on real hardware so far. The riskiest parts are Boosteroid's
  handling of synthetic (`isTrusted = false`) events and whether native mouse
  button injection works (it needs a hidden API; the status block shows
  whether it's available).
- Gamepads aren't forwarded yet.
- This is an unofficial client wrapper. Check Boosteroid's terms of service.
