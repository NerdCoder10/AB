# AdShield: an ad blocker for mobile games and streaming apps

AdShield blocks ads in **every app on your phone or tablet**, including games and
streaming/music apps. It runs on **Android** (this folder) and **iPhone/iPad** (the `ios/`
folder). Both use the same blocklist and the same filtering method. You don't need root
or a jailbreak.

## How it works

AdShield runs a private **on-device VPN** that only sees DNS lookups, the step where an app
asks for the address of a server. When a game or app asks for an ad server (AdMob, Unity
Ads, AppLovin, ironSource, Vungle, Chartboost, Mintegral, Pangle, Google IMA, FreeWheel and
others), AdShield answers that the server doesn't exist, so the ad never loads. Every other
lookup is passed to a normal DNS server (Cloudflare by default).

- Your other internet traffic doesn't go through AdShield. Only DNS lookups do.
- There are no accounts, no analytics and no remote server.
- Apps load faster and use less data because ads and ad tracking never download.

## Features

- **One-tap protection.** The status shows how many ads it blocked this session and in total.
- **Choose which apps to filter (Android only).** Filter all apps, or only the games and
  streaming apps you pick. AdShield finds installed games and video/music apps and selects
  them for you. iOS doesn't let apps do this, so on iPhone it always filters every app.
- **Built-in list for games and streaming.** It covers about 150 ad and tracking domains used
  by mobile game ad SDKs and video ad servers. See `app/src/main/assets/blocklist.txt`.
- **Extended lists (optional).** You can download the StevenBlack and AdAway community lists
  to block more than 100,000 extra ad and tracker domains.
- **Activity log.** See each lookup live, blocked in red and allowed in green. Tap a domain
  to always allow it (if something breaks) or always block it.
- **Choice of DNS server.** Cloudflare, Google, Quad9 or AdGuard DNS.
- **Turns itself back on** after a reboot. On Android it also supports the *Always-on VPN*
  setting; on iOS it uses *Connect On Demand*.

## What no DNS ad blocker can do

- **YouTube, Twitch, and the ad tiers of Netflix and Disney+** send their ads from the same
  servers as the video. Blocking those servers would stop the video too, so these ads stay.
  Ad-supported apps that use separate ad servers (Pluto TV, Tubi, Roku, Peacock, Paramount+,
  Crunchyroll's free tier, many games) *are* affected.
- **Rewarded ads** ("watch an ad for 50 coins") won't load, so you won't get the reward.
  If a game needs one, turn AdShield off briefly or allow that domain from the activity log.
- If **Private DNS** in Android settings is set to a specific provider, it bypasses AdShield.
  Set it to *Automatic* or *Off*.
- Only one VPN can run at a time, on both Android and iOS.

## Android: build

You need JDK 17 or newer and the Android SDK (API level 35).

```bash
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Install it with
`adb install` or copy it to your phone.

Run the unit tests (DNS packet parsing and building, domain matching, blocklist checks):

```bash
./gradlew testDebugUnitTest
```

The release build is signed with the debug key so it installs as is. Set up your own signing
key before you distribute it.

## iPhone and iPad

There are two ways to use AdShield on iOS.

### Option A: the full AdShield app (needs a Mac and a paid Apple Developer account)

The app works the same way as on Android: an on-device VPN that filters DNS lookups, with
the same built-in list, activity log, custom rules, extended lists and DNS choice. iOS only
allows apps to create a VPN if they're signed with a **paid Apple Developer Program**
account ($99/year). A free Apple ID can't sign this kind of app.

1. On a Mac with Xcode 15 or newer, install XcodeGen and generate the project:
   ```bash
   brew install xcodegen
   ```
   ```bash
   cd ios && xcodegen
   ```
2. Open `ios/AdShield.xcodeproj`. For **both** targets (AdShield and PacketTunnel), go to
   *Signing & Capabilities* and pick your team.
3. If Xcode says the bundle ID is taken, change `com.adshield.app` to your own, for example
   `com.yourname.adshield`. Change it in `project.yml` (both targets: the tunnel must be
   `<app id>.PacketTunnel`), in the App Group `group.com.adshield.app` in `project.yml`,
   and in `SharedConfig.appGroup` in `ios/AdShieldCore/Sources/AdShieldCore/SharedConfig.swift`.
   Then run `xcodegen` again.
4. Connect your iPhone and press Run. The first time you tap the shield, iOS asks you to
   allow adding a VPN configuration.

Requires iOS 16 or newer.

### Option B: AdShield Lite (no app, no developer account)

Open [`ios/AdShield-DNS-Profile.mobileconfig`](ios/AdShield-DNS-Profile.mobileconfig) on
your iPhone or iPad (AirDrop it, or save it to Files and tap it). Then go to *Settings >
General > VPN & Device Management*, install the profile, and turn it on under *Settings >
General > VPN & Device Management > DNS*. It sends all DNS lookups to AdGuard's public
ad-blocking DNS over HTTPS. This blocks ads in all apps, but it uses AdGuard's list instead
of AdShield's, it has no activity log or custom rules, and AdGuard's servers see your
lookups. To undo it, remove the profile.

### Tests for the shared iOS code

The DNS engine and the blocklist matching are a Swift package that also builds on Linux:

```bash
cd ios/AdShieldCore && swift test
```

## Project layout

```
app/src/main/java/com/adshield/app/
  dns/DnsPacket.kt          IPv4/UDP/DNS parsing and response building
  filter/DomainMatcher.kt   domain and subdomain matching, allowlist wins
  filter/HostsParser.kt     reads hosts files, plain domain lists and ||domain^ lists
  filter/Blocklist.kt       loads the built-in, downloaded and custom rules
  vpn/AdBlockVpnService.kt  the VPN: reads DNS from the tunnel, blocks or forwards it
  vpn/Stats.kt              counters and the recent-activity log
  vpn/BootReceiver.kt       turns protection back on after a reboot
  ui/                       main screen, app picker, activity log
app/src/main/assets/blocklist.txt   the built-in list, shared by Android and iOS

ios/
  project.yml               XcodeGen spec (app + packet tunnel extension)
  AdShieldCore/             Swift package: DNS packets, domain matching, list parsing, shared settings
  PacketTunnel/             NEPacketTunnelProvider: the on-device DNS filter
  AdShield/                 SwiftUI app: on/off, stats, filters, activity log, rules
  AdShield-DNS-Profile.mobileconfig   the no-app option (AdShield Lite)
```

Android needs version 8.0 (API 26) or newer. iOS needs version 16 or newer.
