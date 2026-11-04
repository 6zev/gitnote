# Changelog

All notable changes to this project will be documented in this file.
This project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- change the extension of a note (.md / .txt / .adoc / .asciidoc) from the edit screen
- the release build is signed with the keystore provided by the `KEY_BASE64` / `KEY_ALIAS` / `KEY_PASSWORD` / `STORE_PASSWORD` secrets, so every release is signed with the same certificate without storing the key in the repository
- the git author email is read from `/user/emails` when the token allows it, and falls back to the github noreply address

### Changed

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
