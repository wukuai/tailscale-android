# Building, running and debugging

This is the practical build/run/debug workflow for this fork, including the
arm64-only / side-by-side-with-official debug build and the on-device
techniques used while developing the split-tunneling feature. For the general
upstream build-environment options see the "Preparing a build environment"
section of the top-level [README](../README.md).

## Prerequisites

You need, once:

- **JDK 17** (the Gradle/AGP toolchain targets Java 17). On macOS:
  `brew install openjdk@17`.
- **Android SDK** with the exact components the build pins: `platforms;android-34`,
  `ndk;23.1.7779620`, `build-tools;34.0.0`. Install them with `make androidsdk`.
- **Go toolchain** — no separate install needed; `./tool/go` bootstraps the
  pinned Go version (`go.toolchain.rev`) on first use.

The Go/native side is built with `gomobile bind`, which the Makefile installs
into `$(GOBIN)` for you.

## Environment

The env vars needed to build are kept in [`.build-env.sh`](../.build-env.sh).
Source it before running make/gradle:

```sh
source .build-env.sh
```

It sets `JAVA_HOME` (Homebrew `openjdk@17` on Apple Silicon — adjust for your
machine), `ANDROID_SDK_ROOT` and `ANDROID_HOME` (macOS default SDK location).

## Building a debug APK

### Standard (all ABIs)

```sh
source .build-env.sh
make tailscale-debug          # -> tailscale-debug.apk (all ABIs)
```

This runs the full pipeline: `gomobile bind` produces `libtailscale.aar`, then
Gradle assembles the debug APK.

### arm64-only, side-by-side with the official app

For a smaller APK that installs next to the official Tailscale app, build the
native AAR for arm64 only and pass `-Parm64Only` to Gradle:

```sh
source .build-env.sh
make GOMOBILE_TARGET=android/arm64 libtailscale        # arm64-only libtailscale.aar
(cd android && ./gradlew assembleDebug -Parm64Only)    # arm64-v8a-only APK
```

The knobs (all default-off, so the standard build is unaffected):

- `GOMOBILE_TARGET` (Makefile) — the `gomobile bind -target`. Defaults to
  `android` (all ABIs); set to `android/arm64` for a single-ABI native lib.
- `-Parm64Only` (Gradle) — restricts the packaged ABIs to `arm64-v8a`.
- The **debug** build type has `applicationIdSuffix ".debug"`, so it installs as
  `com.tailscale.ipn.debug` alongside the official `com.tailscale.ipn`, and shows
  as **"Tailscale Debug"** on the launcher (`src/debug` string overlay).

Output APK: `android/build/outputs/apk/debug/android-debug.apk`.

> The AAR only depends on the Go/native code and the code *namespace*
> (`com.tailscale.ipn`), not on the `applicationId`, so changing the applicationId
> or the ABI filter does **not** require rebuilding the AAR — re-running Gradle is
> enough.

## Installing and running

### USB

```sh
adb install -r android/build/outputs/apk/debug/android-debug.apk
```

### Wireless debugging

On the device: Developer options → Wireless debugging → "Pair device with
pairing code". Then from the host:

```sh
adb pair   <ip>:<pair-port> <6-digit-code>
adb connect <ip>:<connect-port>          # the port on the Wireless debugging screen
adb install -r android/build/outputs/apk/debug/android-debug.apk
```

The connect port changes each time wireless debugging restarts; re-`connect`
with the current port.

> Installing over a Tailnet IP works but pushing a ~40 MB APK through a DERP
> relay is slow and drops often. Prefer a LAN address (`192.168.x.x:<port>`) or
> download the APK to the device directly.

### Emulator

```sh
source .build-env.sh
sdkmanager "emulator" "system-images;android-33;google_apis;arm64-v8a"
avdmanager create avd -n tailscale-test -k "system-images;android-33;google_apis;arm64-v8a"
$ANDROID_HOME/emulator/emulator -avd tailscale-test -no-window -no-audio -no-snapshot &
adb -s emulator-5554 install -r android/build/outputs/apk/debug/android-debug.apk
```

Logging into the tailnet needs one manual browser step: launch the app, tap
Log in, and open the auth URL the app hands to a Custom Tab. You can pull that
URL from the host without seeing the screen:

```sh
adb shell dumpsys activity activities | grep -oE 'dat=https://login[^ ]+'
```

## Debugging on device

The split-tunneling behavior is decided in native code (`libtailscale`, logged
as `gojni`) and in `IPNService.newBuilder()`. These are the techniques that
were most useful.

### Logs

```sh
adb logcat -d | grep -E 'gojni|IPNService'
```

Useful lines:

- `IPNService: Split tunnel mode INCLUDE/EXCLUDE/GLOBAL` — the resolved mode.
- `IPNService: Including app: <pkg>` / `Disallowing app: <pkg>` — what the VPN
  builder actually applied.
- `gojni: dns udp query: waiting for response ... <exit-ip>:.../dns-query:
  context deadline exceeded` — exit-node DNS not answering (see split-tunneling
  doc for the include-mode + exit-node case).

### Reading the split-tunnel config (debug builds)

The selection lives in unencrypted SharedPreferences; a debuggable build lets
you read it with `run-as` (no root):

```sh
adb shell run-as com.tailscale.ipn.debug cat shared_prefs/unencrypted.xml
```

Keys: `splitTunnelMode` (`global`/`include`/`exclude`), `includedApps`,
`excludedApps` (and the legacy `disallowedApps` + `allowSelectedApps`, kept for
migration).

### Inspecting VPN routing

Which package currently owns the VPN:

```sh
adb shell "dumpsys activity services | grep -i 'ServiceRecord.*IPNService'"
```

The VPN network's uids, DNS servers and routes (no root needed):

```sh
adb shell dumpsys connectivity | grep -oE 'InterfaceName: tun[0-9]+ .*Uids: <[^>]*>'
adb shell dumpsys connectivity | grep -oE 'DnsAddresses: \[[^]]*\]|Routes: \[[^]]*\]'
```

Per-uid routing rules (root/rootable device only):

```sh
adb root
adb shell ip rule show
adb shell ip route show table <tunN>
```

Map a package to its uid (to check it's actually in the tunnel):

```sh
adb shell pm list packages -U | grep <name>
```

### Gotchas learned the hard way

- **Only one VPN is active at a time.** With multiple Tailscale variants
  installed (`com.tailscale.ipn`, `.debug`, …), configure and test the one that
  actually holds the VPN — see the `ServiceRecord` command above.
- **Foreground service can't start from the background while locked.** Toggling
  the VPN via `adb am start` on a locked screen often won't bring the tunnel up;
  drive it from the unlocked device.
- **Foldables** print a "Multiple displays" warning to stdout that corrupts a
  piped screenshot. Capture to a file instead:
  `adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png`.

## Handy references

- Makefile targets: `make tailscale-debug`, `make libtailscale`,
  `make androidsdk`, `make emulator`, `make clean`.
- Split-tunneling design and behavior: [split-tunneling.md](split-tunneling.md).
