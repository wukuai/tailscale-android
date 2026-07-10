# App split tunneling

Per-app control over which apps use Tailscale. Reached from **Settings → App
split tunneling**.

## Modes

There are three modes, switched with the segmented control at the top of the
screen. Switching is instant (it briefly reconnects the VPN) and **never
discards a mode's app list** — Include and Exclude keep separate lists.

| Mode | Behavior |
| --- | --- |
| **Global** | Every app uses Tailscale — the default. No per-app selection. |
| **Include** | Only the apps you select use Tailscale; everything else bypasses it. |
| **Exclude** | The apps you select bypass Tailscale; everything else uses it. |

Because the Include list and the Exclude list are stored independently, you can
flip Global ⇄ Include ⇄ Exclude freely without losing either selection.

### Always-excluded apps

A built-in set of apps is **always kept out of the tunnel**, in every mode,
because routing them through a VPN is known to break them (local-network
discovery, in-car connectivity, carrier features). These show with a locked
checkbox and the note *"Always excluded by Tailscale — this app breaks over a
VPN, so it can't be changed."* The list lives in
`UninitializedApp.builtInDisallowedPackageNames` (Google Messages/RCS, Android
Auto, Chromecast/Home, Sonos, GoPro, visual-voicemail apps, …).

## Dependencies between apps

In **Include** mode a selected app routes *all* of its traffic through Tailscale
and nothing else — so any helper it relies on must also be included:

- **Google apps (YouTube, Gmail, …)** delegate networking and auth to **Google
  Play Services** (`com.google.android.gms`), a separate package/UID. Include it
  too (enable "Show system apps" in the overflow menu to find it), or those apps
  fail to connect. The mode's info dialog (ⓘ) reminds you of this.

## Import / export

The overflow menu (⋮) can **Export** and **Import** the selection, for moving it
to a new device or restoring after a reset.

- **Export**: Save to file (Storage Access Framework), Share, or Copy to
  clipboard. Produces a small JSON backup.
- **Import**: Open file or Paste from clipboard. The backup is validated, then a
  dialog shows the mode, how many apps it contains, and how many aren't installed
  yet, before you apply it as **Replace** (overwrite + switch to the backup's
  mode) or **Merge** (union into the current list; offered only when the modes
  match).
- Apps in a backup that aren't installed on this device are **kept**, not
  dropped — they take effect once the app is installed.

Backup format (`SplitTunnelBackup`):

```json
{
  "type": "tailscale-split-tunnel",
  "version": 2,
  "mode": "include",
  "apps": [ { "pkg": "com.android.chrome", "label": "Chrome" } ]
}
```

`version` is the *format* version (bumped to 2 when Global was added); a newer
backup is refused rather than mis-imported, and version-1 backups still import.

## MDM

When the selection is managed by MDM (`IncludedPackageNames` /
`ExcludedPackageNames` restrictions), the picker is read-only and the mode
switcher / backup controls are hidden — the admin's list wins.

## Implementation

| Concern | Location |
| --- | --- |
| Mode enum | `ui/model/SplitTunnelMode.kt` |
| Storage + migration | `App.kt` (`UninitializedApp`): `splitTunnelMode()`, `includedPackageNames()`, `excludedPackageNames()`, `setSplitTunnelMode()`, `updateIncluded/ExcludedPackages()`, `applyImportedSelection()` |
| VPN builder | `IPNService.newBuilder()` |
| Backup format | `ui/model/SplitTunnelBackup.kt` |
| ViewModel | `ui/viewModel/SplitTunnelAppPickerViewModel.kt` |
| UI | `ui/view/SplitTunnelAppPickerView.kt` |

### Storage

State is kept in unencrypted SharedPreferences:

- `splitTunnelMode` — `global` / `include` / `exclude`.
- `includedApps`, `excludedApps` — the two independent package sets.

The older scheme (a single `disallowedApps` set whose meaning depended on the
`allowSelectedApps` boolean) is migrated once, on first read, into the above.
Package names that aren't installed are preserved through edits so a restored
backup isn't silently trimmed.

### How the VPN is built

`IPNService.newBuilder()` resolves the effective mode (MDM overrides the user's
choice) to an allow- or disallow-list:

- **Global** → disallow only `builtInDisallowedPackageNames`.
- **Exclude** → disallow the exclude list + built-ins.
- **Include** → allow the include list.

### Include mode + exit node: route our own app too

In allow-list (Include) mode the builder also adds **Tailscale's own package**
to the allowed applications. This is required for exit-node DNS: on Android the
exit-node DNS forwarder dials the exit node's peerapi over a real OS socket
bound to our UID (Android doesn't use netstack for peer dials). If our own UID
isn't in the tunnel, that socket can't reach the exit node's tailnet address, so
DNS times out and every included app fails to resolve. Global/Exclude route our
app implicitly, so this only applies to Include. WireGuard transport sockets are
`protect()`ed and bypass the VPN regardless, so this doesn't create a loop.

## Troubleshooting

- **An included app can't reach the internet, only the tailnet.** Include mode
  binds the app entirely to Tailscale; without a working exit node the tunnel
  only routes the tailnet. Set an exit node, or don't include that app.
- **An included app times out through an exit node while others work.** Some
  services (e.g. ChatGPT/OpenAI, streaming apps) block **datacenter/VPN exit
  IPs**. The routing is fine; the service is refusing the exit node's IP. Use a
  residential exit node for those apps.
- **A Google app fails in Include mode.** Also include Google Play Services (see
  Dependencies above).
