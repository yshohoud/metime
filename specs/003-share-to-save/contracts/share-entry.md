# Contract: Share entry points and confirmation

**Feature**: [spec.md](../spec.md) | **Plan**: [plan.md](../plan.md) | **Research**: R1, R2, R8

What each platform accepts from other apps, what it hands to the core, and what the user sees.

## What MeTime accepts

| | Android | iOS |
|-|---------|-----|
| Registration | `ShareActivity`, `<intent-filter>` `android.intent.action.SEND`, `text/plain`, category `DEFAULT` | `MeTimeShare` Share Extension, `NSExtensionActivationRule`: `NSExtensionActivationSupportsWebURLWithMaxCount = 1`, `NSExtensionActivationSupportsText = true` |
| Link | `EXTRA_TEXT` (first http/https link in it) | `public.url` attachment (web URLs only), else the first link in `public.plain-text` |
| Text | `EXTRA_TEXT` | `public.plain-text` attachment(s), joined |
| Title | `EXTRA_SUBJECT`, `EXTRA_TITLE` | `attributedContentText`, `attributedTitle` |
| Sharing app | `Activity.referrer`, `EXTRA_CALLING_PACKAGE` | not available (inferred in the core) |
| Preview from the sharing app | `Intent.clipData` image URI (read under the share's temporary grant), `EXTRA_TITLE` | `NSItemProvider.loadPreviewImage(options:)` on the URL attachment; `LPLinkMetadata` if the host app provided one |
| Not accepted | `ACTION_SEND_MULTIPLE`, images, files | file URLs, images, files (not in the activation rule) |

Each becomes one `SharePayload` ([capture-api.md](./capture-api.md)). The entry points don't parse
links or decide anything else.

## What the user sees

| Outcome | Message (localised) | Android | iOS |
|---------|--------------------|---------|-----|
| `Saved`, `Queued` | "Saved to MeTime" | Toast, short | Glass card, closes after 0.8 s |
| `AlreadySaved` | "Item was already in MeTime" | Toast, short | Glass card, closes after 0.8 s |
| `NoLink` | "MeTime can only save links for now. There's no link in what was shared." | Bottom card, closes after the recommended accessibility timeout (≥ 6 s) | Glass card, ≥ 6 s, tap to close |
| `UnsupportedLink` | "MeTime can't save this link. It needs to be a web address (starting with https)." | as above | as above |
| `Failed(OutOfSpace)` | "Not saved. Your device is out of storage. Free up some space and share again." | as above | as above |
| `Failed(StorageError)` | "Not saved. MeTime couldn't write to its library. Try sharing again." | as above | as above |

Rules for every message (FR-006, FR-006a, FR-022): appears within 1 s of choosing MeTime; no
buttons; no sound; no full-screen view; announced to screen readers; readable at the largest text
size; follows light and dark; right-to-left layouts mirror; Reduce Motion uses a fade.

After the message the user is back in the app they shared from, with nothing to dismiss.

## After the confirmation

- Android: `ShareActivity` enqueues the `details-lookup` work and finishes.
- iOS: the extension posts the `app.metime.library-changed` Darwin notification, starts the
  background `URLSession` task for the first lookup if `backgroundLookupRequest` returns one, and
  calls `completeRequest`.
