# Contract: Shared Core API

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md)

This is the boundary between the Kotlin Multiplatform core (`shared/`) and the two native UIs
(SwiftUI and Jetpack Compose). Both UIs MUST use only this API; they never touch the database,
files or diagnostics SDK directly (Constitution VIII). The signatures are written in Kotlin.
Through SKIE, `Flow` appears in Swift as `AsyncSequence`, `suspend` functions as `async throws`,
and sealed types as exhaustive Swift enums.

This contract is internal to the app, but it is versioned with the code and reviewed like an
external one: changes to it are visible in pull requests and covered by the core's tests.

**Later features.** Feature 003 (share to save) adds capture, details lookups, deleting with undo,
`libraryChangedElsewhere()` and the iOS Share Extension's `CaptureCore`. Its contract is
[`specs/003-share-to-save/contracts/capture-api.md`](../../003-share-to-save/contracts/capture-api.md),
with the lookup requests in
[`details-lookup.md`](../../003-share-to-save/contracts/details-lookup.md) and the share entry
points in [`share-entry.md`](../../003-share-to-save/contracts/share-entry.md).

## Composition root

```kotlin
class AppCore(platform: PlatformServices, schema: LibrarySchema = DefaultLibrarySchema) {
    suspend fun start(): StartupState
    suspend fun libraryCounts(): TableCounts            // rows per table in the open library
    val startupProgress: StateFlow<StartupProgress?>   // non-null only while a repair runs
    val settings: SettingsRepository
    val navigation: NavigationStateStore
    val export: ExportService
    val erase: EraseService
    val storage: StorageUsageService
    val colors: ContentColorEngine
    val diagnostics: DiagnosticsController
}
```

`PlatformServices` is supplied by each app and contains the platform adapters: file system and
app-storage locations, clock, free-space check, app version, image-pixel source and the native
diagnostics bridge. Tests supply fakes.

## Startup

```kotlin
sealed interface StartupState {
    data object Ready : StartupState
    data class ReadyLowStorage(val freeBytes: Long) : StartupState
    data class MigrationFailed(val fromVersion: Int, val toVersion: Int) : StartupState
    data class LibraryRecovered(val report: RecoveryReport) : StartupState
}

data class RecoveryReport(
    val quarantinedAt: Instant,
    val recovered: TableCounts,
    val skipped: TableCounts,
    val timedOut: Boolean,        // true if the 30-second budget ran out
) {
    val nothingRecovered: Boolean get() = recovered.total == 0
}
data class TableCounts(
    val items: Int, val notes: Int, val playlists: Int,
    val playlistEntries: Int, val engagementEvents: Int, val settings: Int,
) { val total: Int get() = items + notes + playlists + playlistEntries + engagementEvents + settings }

data class StartupProgress(val rowsProcessed: Int, val totalRowsEstimate: Int?)
```

- `start()` MUST finish any pending erase, then open, check and migrate the library, in that order
  (see [data-model.md, Startup states](../data-model.md#startup-states)).
- `start()` MUST NOT throw for expected failures. They are returned as states. Unexpected errors
  propagate to the app's top-level handler (Constitution XI).
- `start()` makes no network calls.
- When the integrity check fails, `start()` repairs the library automatically (research.md R4),
  emitting `startupProgress` while it runs, and returns `LibraryRecovered` with the report. It
  MUST return within 30 seconds for a 10,000-item library on a mid-range device.

## Settings

```kotlin
interface SettingsRepository {
    val current: StateFlow<Settings>
    suspend fun setCrashReports(enabled: Boolean, consentedAt: Instant?)
    suspend fun setUsageDiagnostics(enabled: Boolean, consentedAt: Instant?)
}

data class Settings(
    val crashReports: Consent,
    val usageDiagnostics: Consent,
)
data class Consent(val enabled: Boolean, val consentedAt: Instant?)
```

- Later features add plain switches, `{ "enabled": bool }`, each with its own setter:
  `openInSourceApp` / `setOpenInSourceApp` (feature 004, FR-055) and `autoPlayNext` /
  `setAutoPlayNext` ("Play next automatically", 2026-12-11). Both are on by default, and an
  unreadable value counts as off.
- Enabling a setting without a `consentedAt` MUST fail with `IllegalArgumentException`. The UI
  shows the disclosure and passes the confirmation time (FR-016, User Story 3 scenario 2).
- Writes are persisted before `current` emits the new value (FR-018).
- Changing a privacy setting MUST immediately start or stop the matching diagnostics capture
  through `DiagnosticsController`.

## Navigation

```kotlin
enum class Area { LIBRARY, PLAYLISTS, INSIGHTS, SETTINGS }

interface NavigationStateStore {
    suspend fun initialArea(): Area          // last area if saved < 24 h ago, else LIBRARY
    suspend fun recordArea(area: Area)       // call on every area change
    suspend fun recordBackgrounded()         // call when the app goes to the background
}
```

## Export

```kotlin
interface ExportService {
    fun export(): Flow<ExportProgress>
    fun salvageExport(): Flow<ExportProgress>   // only after MigrationFailed or LibraryRecovered
}

sealed interface ExportProgress {
    data class Writing(val itemsWritten: Int, val totalItems: Int) : ExportProgress
    data class Completed(val file: FilePath, val itemCount: Int) : ExportProgress
    data class Failed(val reason: ExportFailure) : ExportProgress
}

enum class ExportFailure { NOT_ENOUGH_SPACE, LIBRARY_UNREADABLE, CANCELLED, IO_ERROR }
```

- Output MUST validate against [library-export.schema.json](./library-export.schema.json).
- `Completed` is emitted only after the file has been flushed and atomically renamed (FR-021).
  The UI then opens the system share/save sheet with `file`.
- Cancelling collection deletes the temporary file.

## Erase

```kotlin
interface EraseService {
    suspend fun eraseAll(): EraseResult
}

sealed interface EraseResult {
    data object Completed : EraseResult
    data class Failed(val reason: String) : EraseResult
}
```

- The two-step confirmation is the UI's responsibility. `eraseAll()` assumes it has been confirmed.
- MUST delete only inside app-owned storage (see
  [data-model.md, Files outside the database](../data-model.md#files-outside-the-database)).
- After `Completed`, the UI calls `AppCore.start()` again and shows the first-launch state.
- An interrupted erase is completed by the next `start()`.

## Storage usage

```kotlin
interface StorageUsageService {
    fun usage(): Flow<StorageUsage>   // emits running totals, then the final total
}
data class StorageUsage(val totalBytes: Long, val isFinal: Boolean)
```

## Content color

```kotlin
class ContentColorEngine(val brandSeed: Int = BRAND_SEED) {   // AppCore.colors
    fun paletteFromImage(pixels: IntArray, width: Int, height: Int): ContentPalettes
    fun paletteFromSeed(argb: Int): ContentPalettes
    val brand: ContentPalettes
}

data class ContentPalettes(val light: Palette, val dark: Palette)
data class Palette(
    val background: Int, val onBackground: Int,
    val surface: Int, val onSurface: Int,
    val primary: Int, val onPrimary: Int,
    val container: Int, val onContainer: Int,
)
```

- Colors are ARGB ints. Every `x` / `onX` pair MUST have a contrast ratio of at least 4.5:1
  (FR-015b). Tests check this for a corpus of sample images and random seeds.
- `paletteFromImage` expects a downsampled image (at most 128 × 128) and runs off the main
  thread.

## Diagnostics

```kotlin
class DiagnosticsController {                 // AppCore.diagnostics
    fun apply(settings: Settings)             // starts or stops capture to match settings
}

// Supplied by each app (PlatformServices.diagnostics); the SDK lives only behind it.
interface DiagnosticsBridge {
    fun start(config: DiagnosticsConfig)      // init the SDK, or change what it captures
    fun stop()                                // stop, close, delete queued events
}
data class DiagnosticsConfig(val crashReports: Boolean, val usageDiagnostics: Boolean, val installId: String)

object DiagnosticsScrubber { fun scrub(event: DiagnosticEvent): DiagnosticEvent }
```

- The core applies the stored settings when the library opens and after every change, before the
  change is reported to the UI's observers.

- With both settings off, the diagnostics SDK MUST NOT be initialized and no network request may
  be made (FR-024, SC-008).
- Every event passes through a scrubber that removes titles, URLs, file names, paths, notes and
  account IDs (FR-025). The scrubber has unit tests with events seeded with such data.

## Opening items (feature 004)

Added by `specs/004-open-library-item/contracts/open-api.md`, which is the full contract:

```kotlin
class AppCore {
    val opener: ItemOpener        // available once the library is open
    val sources: SourceProfiles   // read-only; the apps' declarations tests read sources.apps
}
interface AppInfo { val appId: String }   // the app's own ID (embed players, research R4)
class LibraryItems {
    suspend fun markFinished(itemId: String): ChangeResult
    suspend fun markNotFinished(itemId: String): ChangeResult
}
data class FeedItem(/* … */, val state: ItemState)
```
