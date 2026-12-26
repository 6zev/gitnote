# Changelog

All notable changes to this project will be documented in this file.
This project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [26.12.25]

### Fixed

- find in edit mode no longer steals focus from the query field when it jumps to a match (auto-jump, previous/next, Search, replace): typing more query text edits the query instead of replacing the selected match in the document; closing find returns focus to the editor at the current match
- clearing the find query or toggling match-case now always clears/updates the highlight in the code editor instead of leaving stale spans
- markdown preview current-match (orange) ordinal now counts only painted occurrences, so matches in frontmatter, code fences, code spans and link destinations no longer shift it onto the wrong match; a query containing markdown syntax highlights its visible text in the preview
- replacing the last match stays at the end on the new last match instead of teleporting back to the first
- replace all uses the settled (debounced) query, is disabled while the query is still settling, and computes in the background as one undo step

## [26.12.24]

### Fixed

- find bar redesigned: wide query field, clear match count, compact "Aa" match-case toggle, 48dp previous/next/close buttons on their own row, surface background; the fast-scroll thumb no longer covers the find buttons, and the query field takes focus with the keyboard when find opens
- find now highlights every match (current match in orange) in markdown read preview and in both editors, not only in code read mode; closing find clears the highlight everywhere

## [26.12.23]

### Fixed

- select all in read mode is now Android's own selection over the whole file (native selectable text view), replacing the toolbar interception that still only highlighted the lines on screen; copying after select all copies the entire file

## [26.12.22]

### Fixed

- select all in read mode now selects the whole file, not just the lines on screen, and copying after it copies the entire file

## [26.12.21]

### Removed

- syntax highlighting entirely: code files are plain text in read mode, edit mode and list/grid previews (find-in-file match highlighting stays)

## [26.12.20]

### Added

- move a note to another folder from its long-press menu (Move to folder), with a folder picker, name-collision check and pin following the note

### Fixed

- the notes list no longer jumps while dragging its fast-scroll thumb: the fraction-to-index mapping is frozen for the drag, so paging loading more notes mid-drag cannot remap the same finger position further
- find in file highlights every match (current match in orange), jumps to the first match as the query settles instead of sitting at 0/N, Enter/Search goes to the next match, and the save button no longer covers the find bar's close button
- long-pressing code in read mode now shows the native selection handles and copy/select-all popup like edit mode, instead of silently copying the whole line

## [26.12.19]

### Fixed

- the keyboard now dismisses when switching to read mode and when leaving the note, instead of staying up over the read view and the note list
- lock mode is now read mode: eye/edit icons and Read mode / Edit mode labels replace the padlock
- syntax colours no longer flash off when switching between edit and read mode: both surfaces cache the highlight for the current text and reuse it instantly

## [26.12.18]

### Fixed

- grabbing the fast-scroll thumb while the editor is still flinging now works: the thumb jump kills the running fling instead of being overridden by it frame after frame

## [26.12.17]

### Fixed

- the edit-mode fast-scroll thumb scrubs live again, content following the finger like the locked viewer, instead of jumping only on release; the native editor now draws in software so fast scrubbing no longer leaves overlapping ghost text from stale hardware-layer pixels

## [26.12.16]

### Fixed

- dragging the fast-scroll thumb in edit mode now moves only the thumb and its percent bubble, and releasing jumps once to the target: live scrubbing redrew the native editor every drag frame and ghosted overlapping text, while the locked viewer was already fine

## [26.12.15]

### Fixed

- dragging the fast-scroll thumb no longer ghosts overlapping text: caret moves during the drag no longer report back and recompose the whole screen every frame, and large jumps force a clean full redraw

## [26.12.14]

### Fixed

- dragging the fast-scroll thumb in the code editor works again: the caret now moves to the target line with the jump, instead of EditText snapping the scroll straight back to the caret so the drag appeared to do nothing

## [26.12.13]

### Fixed

- dragging the fast-scroll thumb in the code editor no longer ghosts and stutters: the coloured window now shifts at most every 120ms during fast scrolls and always settles coloured at the resting position, instead of removing and re-adding hundreds of spans on every drag frame

## [26.12.12]

### Fixed

- syntax colours now follow scrolling in edit mode on their own: the coloured window shifts directly from the scroll callback instead of waiting for a recomposition that never happens during a fling, so newly revealed lines are coloured without tapping to place the caret; the editor also leaves the right-edge strip to the fast-scroll thumb so thumb drags are not stolen by the text gesture

## [26.12.11]

### Fixed

- swiping in the code editor now scrolls the file with fling, like MT Manager/QuickEdit: a quick vertical drag scrolls instead of dragging the caret, while a tap still places the caret and a long press still starts text selection

## [26.12.10]

### Fixed

- scrolling in edit mode no longer stutters on long code files: only the visible region (plus a margin) carries highlight colours and the coloured window slides with the viewport, so colours stay on screen while scrolling like MT Manager/QuickEdit, and the editor stops rescanning every span and re-comparing the whole file text on each update. Read mode was already smooth and is unchanged

## [26.12.9]

### Added

- code files now preview with syntax colours on their grid/list cards, in monospace like the editor

### Fixed

- scrolling a long code file no longer stutters frame by frame: adjacent highlight spans are merged into fewer, longer spans, the fast-scroll thumb only updates when its position visibly moves, and its auto-hide timer no longer restarts an effect on every scroll frame; while dragging, the thumb and its percent bubble follow the finger instead of the content's estimated position, and the locked viewer drops its selection container (long-press a line to copy it) for lighter line rendering

## [26.12.8]

### Fixed

- editing a long code file no longer lags: code files now edit in a native text field whose layout updates only the edited lines and draws only the visible region, instead of a Compose field relayouting the whole file on every keystroke and scroll frame. Undo/redo, find/replace, fast-scroll thumb, syntax colours (recomputed after typing settles) and lock/unlock scroll position are kept; markdown and plain-text notes keep the existing editor

## [26.12.7]

### Fixed

- locked code viewer is now virtualized by line: only visible lines compose/draw, so scrolling and fast-scroll thumb dragging on a long highlighted file no longer ghost, stutter or land erratically, and tapping locked text no longer raises the keyboard. Highlight spans are baked into per-line text off the main thread; long-press selection/copy, find/outline jumps and lock position restore are kept

## [26.12.6]

### Fixed

- scrolling a long highlighted code file no longer ghosts/stutters: locked code files now render in a native selectable viewer that only draws visible lines (long-press copy, fast-scroll thumb and find/outline jumps kept), while the editor drops syntax colours during scrolling and settles them 250ms after typing stops instead of rescanning on every keystroke. The fast-scroll percent bubble also no longer wraps vertically inside the thumb hit area, and thumb drag events are coalesced

## [26.12.5]

### Added

- MT Manager-style syntax highlighting in the editor for code files (Python, JS/TS, Kotlin/Java, C/C++, Go, Rust, shell, SQL, JSON, YAML/TOML, HTML/XML, CSS, diff and more): orange keywords, green strings, blue numbers, grey italic comments, amber function names, purple builtins, with a light-theme variant. It applies while editing and while locked for reading/copying, only adds span styles so caret/selection are unchanged, and files over 300k characters stay plain to avoid rescanning lag

### Changed

- the fast-scroll thumb (editor, locked preview, notes grid/list) now follows the MT Manager style: a slim neutral-grey pill with no track or grip marks that shows while scrolling or touching the right edge and fades out about a second after stopping. The touch area stays active while it is hidden, so pressing or dragging along the right edge still jumps/fast-scrolls and brings the thumb back

## [26.12.4]

### Added

- a draggable fast-scroll thumb on the right edge of the notes grid and list, with a percent bubble while dragging

### Fixed

- the editor fast-scroll thumb now follows the actual scroll position instead of the caret: scrolling through a locked file by hand no longer leaves it stuck at the top. It is also slimmer and translucent at rest (no full-height track line), sized by the visible share of the file, and only fills with colour and grip marks while dragged

## [26.12.3]

### Added

- a draggable fast-scroll thumb on the right edge of a long file: drag or tap the track to jump through the note, with a percent bubble while dragging. In the editor it moves the caret (and hides the keyboard); in the locked markdown preview it scrolls the preview
- find & replace in a note (editor More menu): match count, previous/next, match-case toggle, replace one or all as a single undo step; in the locked preview it scrolls to the match
- note outline (editor More menu): markdown headings and code class/function declarations, tap to jump
- word / character / line count and reading time in the editor More menu
- pin notes: long-press a note (or use multi-select) to pin it to the top of the grid/list, with a pin marker on the card/row. Pins are stored on the device, work for every file type and create no git commits
- quick sort order in the notes overflow menu, without opening Settings

### Changed

- deep performance pass: folder tree queries join on a stored indexed parent column instead of a custom SQL function per row (and the root view skips the folder CTE entirely), grid pages read a stored preview column instead of substr-ing large note rows, tag filtering uses the covering index, search matches without accents (unicode61 remove_diacritics, so "ghi chu" finds "ghi chú"), indexing parses tags/links/images in one pass instead of masking the note ~6 times, the locked preview preprocesses off the main thread with a remembered markdown parser, wikilink autocomplete is one query instead of N+1, selection no longer remaps all paging data, list thumbnails decode at list size with capped/coalesced decodes, and the editor avoids full-text copies/comparisons per keystroke and caret move
- the derived-index database moves to v6 and re-indexes once on first open; note files are not touched

## [26.12.2]

### Fixed

- text can be selected again: a long press showed the magnifier but the selection did not stick (only Paste/Select all, no Copy), because the selection was not written back into the controlled text field value. Only the clamped selection is written back, never the field's own copy of the text, so the caret still does not jump on long notes

## [26.12.1]

### Added

- a lock button in the notes list top bar toggles read-only mode without opening the overflow menu, and the save/done button (and the editor bottom bar) stays visible while a note is locked, so edits made before locking can still be saved

### Changed

- performance: grid/list pages only load a short content preview per note instead of the full text (the editor fetches the whole note when one is opened), the duplicate-name check and grid ordering use indices instead of a window count over every matching note, paging no longer uses placeholder rows, card previews parse less markdown, and thumbnails reserve their space and decode off the main thread

### Fixed

- the caret/selection no longer jumps to the end of a long note when text is long-pressed to copy, and locking/unlocking a note keeps the reading position instead of restarting at the top or the end
- leaving a note returns to the previous position in the notes list instead of jumping back to the top

## [26.12]

### Added

- merge conflict resolution: a pull that conflicts no longer leaves sync stuck. The app lists the conflicted files, shows ours/theirs with a diff, and lets you keep one side, keep both (the other side becomes a conflict copy) or edit the result by hand, then completes the merge and pushes; aborting restores the state from before the pull. Committing and pushing are blocked while a conflict is unresolved
- note history: view the commits of a note (following renames), read an old version, diff it against the current one and restore it as a new commit. Deleted notes can be listed and restored from the git history, without overwriting a file that now sits at the old path
- credentials are encrypted with an Android Keystore key (AES-GCM) instead of being stored in plain preferences, with a one-time verified migration, and excluded from backup. Optional app lock with fingerprint or device PIN/password in Settings, re-locking after a minute in the background

- wikilinks: `[[note]]`, `[[folder/note|alias]]` and `![[image]]` embeds in the preview, `[[` autocomplete in the editor, backlinks at the end of a note, and an offer to create a linked note that does not exist yet. Duplicate names resolve to the same folder first, then ask
- tags: inline `#tag` (nested `#parent/child`) and YAML frontmatter tags are indexed; the drawer lists tags with note counts, tapping one (or typing `#tag` in search, or tapping a tag in a note) filters the grid
- attachments: attach images/files from the editor (picker or clipboard paste) or share them into the app (including several images at once); files are stored in a configurable assets folder, deduplicated by content, referenced with relative markdown paths, previewed/thumbnail-ed with downsampled decoding, and files above 25 MB need a confirmation. Shared files are copied immediately and kept pending before setup or during a merge conflict, like shared text
- quick capture: home-screen widget (new note, daily note, most recent note), launcher shortcuts, and sharing text/links into an inbox folder (also from the text selection menu). A capture made before setup or during a merge conflict is kept and saved once the repository can be written again
- daily notes: open or create today's note (yyyy-MM-dd) from the grid, the widget or a shortcut, with a configurable folder and template (`{{date}}` placeholder). Inbox/daily folders are configurable in Settings and validated to stay inside the repository
- change the extension of a note (.md / .txt / .adoc / .asciidoc) from the edit screen
- no keystore is stored in the repository anymore: the release and the nightly builds take theirs from the `KEY_*` / `NIGHTLY_KEY_*` secrets, the debug build uses the standard machine debug key
- the git author email is read from `/user/emails` when the token allows it, and falls back to the github noreply address
- the title field of the editor shows the extension too (`note.txt`): the extension is changed there, the file is renamed on save (the extension picker of the sheet is gone)
- notes can use source code and config extensions (`.py`, `.go`, `.rs`, `.js`, `.ts`, `.java`, `.kt`, `.c`, `.cpp`, `.cs`, `.php`, `.rb`, `.sh`, `.sql`, `.json`, `.yaml`, `.toml`, `.html`, `.css`, `.xml`, `.lua`, ...), they are edited in a monospace font

### Changed

- performance: grid/list cards only parse a capped markdown preview instead of the whole note, scrolling and typing no longer recompose the surrounding bars, search is debounced before running full-text search, paging is bounded, the editor undo history is capped, and preferences are cached instead of being read with `runBlocking` on the main thread
- the debug and nightly GitHub Actions builds publish their APK to a rolling GitHub prerelease (`debug-latest` / `nightly`) instead of a workflow artifact
- saving a note no longer waits for git: the commit is debounced and the push happens in the background
- incremental index: only the files that changed since the last index are read again
- grid and drawer queries use indexed `parentPath` / `fileName` columns instead of `LIKE 'path%'` scans and sql functions
- opening a repository and building the index no longer block the main thread
- the file extension of a note is now matched case insensitively and markdown extensions are never classified as plain text

### Fixed

- markdown notes were displayed as raw text (no preview) when the read only mode was active
- the notes of the sub folders were missing in the grid: at home every note of the repository is listed, and a folder lists its own notes and the ones of its sub folders
- a note created in a folder that was not indexed yet was invisible until the next index
- a commit could fail (or be refused by github) when no git email was known
- the git author email is no longer stored as the literal `null` (that is what `JSONObject.optString` returns for a json null): a value from the provider, or from the author of the existing commits, is used instead, and it is fetched again at the next launch when it is still unknown
- the caret does not jump back to the top of a long note anymore when a text is selected with a long press (in that case the text field gives an older copy of the value, it is not used as is anymore)

## [26.10.2]

### Added

- native lib compression

## [26.10.1]

### Added

- armv7a support

## [26.08.1]

### Changed

- Improve timestamp algorithm. O(n \* m) to O(n)
- Improve performance of the database creation. Use transaction and batch insert

## [26.08]

## [26.05.1]

### Fixed

- disable click of link in grid view

## [26.05]

### Changed

- new markdown rendering lib. Made in compose.
- markdown rendering in grid view

### Added

- popup when leaving the edit of a note without saving

## [26.01]

### Changed

- add note button was simplified

### Added

- shallow clone
- list view
- show log in clone page
- support active branch

### Fixed

- merge incomplete
- add timeout on push and pull

## [25.12]

### Changed

- new markdown rendering lib

### Added

- load keys from devices

## [25.11]

### Changed

- optimization for big repo
  - use fts in libsql
  - use a padger (only load notes visibles)

### Added

- cloning page
- pat authentification
- default path for new notes

## [25.08]

### Changed

- new rust backend for libgit2
- ssh support and strong github integration (list repos, create a new one)

## [25.07]

### Added

- markdown dedicated editor

## [25.07]

### Added

- izzy support

## [25.06]

### Added

- read only mode with markdown rendering

## [25.05]

### Added

- f-droid support

## [24.08]

- delete folder (#42)
- remove fuzzy for searching. Use substring instead

### Changed

- kotlin 2.0

### Fixed

- provider dd
