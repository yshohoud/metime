# Plan: correct an album's name and cover

**Status**: planned, not built (owner, 2026-12-24). A partial draft is set aside; see "Draft" below.

## Problem

Some albums have a wrong name in their files' tags, or no cover. Example: files tagged "Mrs Kilmart's
Conscience" for an album called "Mrs. Hikmat's Conscience". MeTime takes names only from tags (FR-010),
so today the only fix is to edit the files with another app. Others will meet this too.

## What the user gets

An **Edit album** button (pencil) on the album's screen opens a dialog with:

- **Album name**, filled in. When it differs from the files' name, a line says what the files say.
  Leaving it empty goes back to the files' name.
- **Choose a cover**, which opens the system photo picker, with a preview of the choice.
- A note that only MeTime shows the changes and the music files stay as they are.

The new name and cover show wherever the album does: Library, album screen, playlists and, from the next
track started, the player and lock screen.

## Rules (proposed FR-014c; FR-010 gets an exception for it)

1. The music files are never changed.
2. An edit survives rescans. The album is still matched by its files' names, so its progress, notes and
   playlists stay with it.
3. A chosen cover is never replaced by one from the files, one found online or an artist's photo, however
   small it is.
4. **A name the user typed is never sent online.** The constitution (III) allows only names read from the
   files' tags, so lookups keep using the files' name. Renaming an album therefore doesn't find its cover.
5. If the picture can't be used, nothing changes and the dialog says so, keeping what was typed.
6. An edited album whose files disappear is put away, not removed, and comes back edited with them.

## Design

**Storage**: two keys in the item's existing `metadata` JSON, `album_title_edited` and
`album_cover_chosen`. No database migration. `cover_found_at` is also set when a cover is chosen, so the
apps reload the picture.

**Shared core** (`shared/.../core/music/`)

- New `AlbumEdits.kt`: reads and writes the two keys; finds the title in the files.
- `Music.editAlbum(itemId, title, cover): EditAlbumResult` (`Saved`, `NotFound`, `PictureNotUsable`), in
  one transaction. Typed text goes through `TagText.clean`.
- `MusicRepository.refresh`: the user's name comes before the tags' name; an edit counts as history.
- `AlbumPictures`: no lookups for an album with a chosen cover; lookups send the files' title only.
- `AlbumDetail`: add `titleInFiles` and `pictureVersion`.

**Android** (`androidApp/.../music/`)

- New `AlbumEditDialog.kt`, opened from `AlbumScreen.kt`. Input survives rotation and the picker.
- Picker: `PickVisualMedia` with `ImageOnly`, Android's current recommendation (checked 2026-12-24). It
  gives access only to the picture chosen.
- `CoverWriter.fromChosen`: decodes with `ImageDecoder`, so a sideways photo of a sleeve is kept upright.

**iOS**: with its music screens, which don't exist yet; uses `PhotosPicker`. The core work is shared.

## Steps

1. Spec: FR-014c, the FR-010 exception, `data-model.md`, the API contract and tasks.
2. Core tests, then core: rename and rescan; empty name; unknown album named and unnamed; chosen cover
   kept; unusable picture; typed name never in a request; files gone and back; deleted album.
3. Android dialog and picture reading, with emulator tests: rename from the screen, sideways photo, a
   file that isn't a picture.
4. By hand on the emulator: the real photo picker, rotation, large text, TalkBack, right to left.
5. Full checks, then the code-reviewer agent; fix medium and higher findings.
6. Install on the Pixel (`adb install -r`) and correct "Mrs. Hikmat's Conscience" there. Its cover has to
   be saved to the phone first: Discogs refuses automated downloads.

## Decisions for the owner

| Question | Recommendation |
|---|---|
| Edit the artist as well? | Not in the first version; the same approach would extend to it. |
| A button to go back to the original cover? | Not in the first version; the files would have to be read again. Choosing another picture works. |
| Let a corrected name be used to find a cover online? | No. It needs a constitution change, as it sends something the user typed. |

## Known limit

If the files' tags are corrected later with another app, MeTime sees a different album: a new entry
appears, and the edit stays with the old one.

## Draft

Building had started when the plan was asked for. The draft covers steps 1–3 and is in the git stash
"Edit album draft (FR-014c)", made on top of `abe7810`. Core tests, static analysis, unit and screenshot
tests and the Android build passed. The emulator tests were stopped before finishing, and steps 4–6
haven't been done. The build can start from it or from scratch.
