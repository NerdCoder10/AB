# AdShield: an ad blocker for mobile games and streaming apps

AdShield is an Android app that blocks ads in **every app on your phone**, including games
and streaming/music apps. You don't need root.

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
- **Choose which apps to filter.** Filter all apps, or only the games and streaming apps you
  pick. AdShield finds installed games and video/music apps and selects them for you.
- **Built-in list for games and streaming.** It covers about 150 ad and tracking domains used
  by mobile game ad SDKs and video ad servers. See `app/src/main/assets/blocklist.txt`.
- **Extended lists (optional).** You can download the StevenBlack and AdAway community lists
  to block more than 100,000 extra ad and tracker domains.
- **Activity log.** See each lookup live, blocked in red and allowed in green. Tap a domain
  to always allow it (if something breaks) or always block it.
- **Choice of DNS server.** Cloudflare, Google, Quad9 or AdGuard DNS.
- **Turns itself back on** after a reboot. It also supports Android's *Always-on VPN* setting.

## What no DNS ad blocker can do

- **YouTube, Twitch, and the ad tiers of Netflix and Disney+** send their ads from the same
  servers as the video. Blocking those servers would stop the video too, so these ads stay.
  Ad-supported apps that use separate ad servers (Pluto TV, Tubi, Roku, Peacock, Paramount+,
  Crunchyroll's free tier, many games) *are* affected.
- **Rewarded ads** ("watch an ad for 50 coins") won't load, so you won't get the reward.
  If a game needs one, turn AdShield off briefly or allow that domain from the activity log.
- If **Private DNS** in Android settings is set to a specific provider, it bypasses AdShield.
  Set it to *Automatic* or *Off*.
- Only one VPN can run at a time on Android.

## Build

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
```

Requires Android 8.0 (API 26) or newer.
