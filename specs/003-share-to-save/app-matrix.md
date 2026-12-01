# App matrix: sharing to MeTime from real apps

Filled in by T101 and T106 on real devices (quickstart.md scenario 7). Not done yet: it needs
physical Android and iOS devices with current store versions of the apps below, signed in.

For each row record what MeTime saved; the "Last capture" row in each debug menu shows the source,
kind, sharing app and basis, and which step found the picture (never the link or title). Add every
new share shape to `ShareFixtures` and every new lookup response to
`shared/src/commonTest/resources/lookup/`; drop any step-2 address that no longer works from
`LookupPlanner` and `contracts/details-lookup.md`.

## Devices

| Platform | Device | OS version | Date |
|----------|--------|------------|------|
| Android | | | |
| iOS | | | |
| iPadOS | | | |

## Results

| App (version) | Content | Platform | Source | Kind | Sharing app (basis) | Title found | Picture (step) | Notes |
|---------------|---------|----------|--------|------|---------------------|-------------|----------------|-------|
| YouTube | Video | Android | | | | | | |
| YouTube | Short | Android | | | | | | |
| YouTube | Video | iOS | | | | | | |
| Facebook | Post / video / reel | Android | | | | | | |
| Facebook | Post / video / reel | iOS | | | | | | |
| Instagram | Post / reel | Android | | | | | | |
| Instagram | Post / reel | iOS | | | | | | |
| TikTok | Video | Android | | | | | | |
| TikTok | Video | iOS | | | | | | |
| X | Post | Android | | | | | | |
| X | Post | iOS | | | | | | |
| Spotify | Track / episode | Android | | | | | | |
| Spotify | Track / episode | iOS | | | | | | |
| Chrome | Article | Android | | | | | | |
| Safari | Article | iOS | | | | | | |

## Rates (plan.md Open Decisions)

| Measure | Target | Android | iOS | Notes |
|---------|--------|---------|-----|-------|
| SC-004: title and picture within 10 s online | | | | |
| SC-009a: sharing app identified | | | | |

## Timing (T106, 10,000-item library)

| Measure | Target | Android cold | Android warm | iOS cold | iOS warm |
|---------|--------|--------------|--------------|----------|----------|
| SC-001: share confirmed (95th percentile) | ≤ 1 s | | | | |
| SC-004: title and picture (online) | ≤ 10 s | | | | |
