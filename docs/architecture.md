# MeTime architecture

Kept current with the code (task T106). The original design is in
`specs/001-app-core-settings/plan.md` and `research.md`.

## Overview

MeTime is two native apps on one shared core:

- **iosApp**: SwiftUI, iOS/iPadOS 26+. Uses Apple's current design language (Liquid Glass).
- **androidApp**: Jetpack Compose with Material 3 Expressive, Android 10+ (API 29).
- **shared**: Kotlin Multiplatform. Domain model, the on-device library (SQLite via SQLDelight),
  settings, navigation state, export, erase and the content-color engine. Compiles to an Android
  library and the `MeTimeCore` XCFramework. SKIE exposes flows and suspend functions to Swift.

```text
SwiftUI app ─┐                          ┌─ Compose app
             └──> shared-core API <─────┘
                    AppCore (composition root)
                    domain · data (SQLDelight) · platform adapters (expect/actual)
```

The UIs only call the shared-core API (`specs/001-app-core-settings/contracts/shared-core-api.md`).
They never touch the database, files or diagnostics SDK directly (Constitution VIII).

## Startup

`AppCore.start()` finishes any pending erase, opens and checks the library, repairs it if it is
damaged, migrates it if needed, checks free space, and returns a `StartupState`.
