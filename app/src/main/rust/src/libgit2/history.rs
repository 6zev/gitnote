use std::collections::HashSet;
use std::path::Path;

use git2::{Delta, Repository};

use crate::Error;
use crate::mime_types::is_extension_supported;

/// Bounds for the revwalk based queries below: history is an on-demand
/// screen, it must stay responsive on repositories with a long history.
const MAX_COMMITS_SCANNED: usize = 2000;
const MAX_ENTRIES: usize = 100;

#[derive(Debug, Clone)]
pub struct HistoryEntry {
    pub oid: String,
    pub time_millis: i64,
    pub author_name: String,
    pub author_email: String,
    pub message: String,
    /// Path of the file in this commit (differs after a rename).
    pub path: String,
}

#[derive(Debug, Clone)]
pub struct DeletedEntry {
    pub path: String,
    /// Commit that deleted the file.
    pub deletion_oid: String,
    /// Parent of the deletion commit: the file content lives there.
    pub parent_oid: String,
    pub time_millis: i64,
    pub author_name: String,
    pub author_email: String,
    pub message: String,
}

fn entry_of(commit: &git2::Commit, path: String) -> HistoryEntry {
    let author = commit.author();
    HistoryEntry {
        oid: commit.id().to_string(),
        time_millis: commit.time().seconds() * 1000,
        author_name: author.name().unwrap_or_default().to_string(),
        author_email: author.email().unwrap_or_default().to_string(),
        message: commit.message().unwrap_or_default().trim().to_string(),
        path,
    }
}

fn delta_paths(delta: &git2::DiffDelta) -> (Option<String>, Option<String>) {
    let to_string = |file: git2::DiffFile| {
        file.path()
            .map(|p| p.to_string_lossy().to_string())
    };
    (to_string(delta.old_file()), to_string(delta.new_file()))
}

fn diff_against_parent<'a>(
    repo: &'a Repository,
    commit: &git2::Commit<'a>,
) -> Result<git2::Diff<'a>, Error> {
    let tree = commit.tree().map_err(|e| Error::git2(e, "tree"))?;
    let parent_tree = if commit.parent_count() > 0 {
        Some(
            commit
                .parent(0)
                .and_then(|p| p.tree())
                .map_err(|e| Error::git2(e, "parent tree"))?,
        )
    } else {
        None
    };

    let mut diff = repo
        .diff_tree_to_tree(parent_tree.as_ref(), Some(&tree), None)
        .map_err(|e| Error::git2(e, "diff_tree_to_tree"))?;

    // follow renames so the history of a renamed note stays complete
    // (find_similar(None) does not enable rename detection)
    let mut find_opts = git2::DiffFindOptions::new();
    find_opts.renames(true);
    let _ = diff.find_similar(Some(&mut find_opts));

    Ok(diff)
}

/// Commits that touched `path`, newest first, following renames.
pub fn file_history(repo: &Repository, path: &str) -> Result<Vec<HistoryEntry>, Error> {
    let mut revwalk = repo.revwalk().map_err(|e| Error::git2(e, "revwalk"))?;
    if revwalk.push_head().is_err() {
        // empty repository: no history
        return Ok(Vec::new());
    }
    // TOPOLOGICAL matters: commits made within the same second (auto
    // commits!) have equal times, and TIME alone may visit a parent
    // before its child, which breaks rename following.
    revwalk
        .set_sorting(git2::Sort::TOPOLOGICAL | git2::Sort::TIME)
        .map_err(|e| Error::git2(e, "revwalk sorting"))?;

    let mut tracked = path.to_string();
    let mut entries = Vec::new();

    for (scanned, oid) in revwalk.enumerate() {
        if scanned >= MAX_COMMITS_SCANNED || entries.len() >= MAX_ENTRIES {
            break;
        }
        let oid = oid.map_err(|e| Error::git2(e, "revwalk oid"))?;
        let commit = repo
            .find_commit(oid)
            .map_err(|e| Error::git2(e, "find_commit"))?;

        let diff = diff_against_parent(repo, &commit)?;

        for delta in diff.deltas() {
            let (old_path, new_path) = delta_paths(&delta);

            let touched = new_path.as_deref() == Some(tracked.as_str())
                || old_path.as_deref() == Some(tracked.as_str());

            if !touched {
                continue;
            }

            let path_at_commit = new_path.clone().unwrap_or_else(|| tracked.clone());
            entries.push(entry_of(&commit, path_at_commit));

            // going further back in time, the file had its old name
            if let (Some(old), Some(new)) = (old_path, new_path) {
                if new == tracked && old != tracked {
                    tracked = old;
                }
            }
            break;
        }
    }

    Ok(entries)
}

/// Content of `path` in the given commit, `None` if absent there.
pub fn file_content_at(
    repo: &Repository,
    oid: &str,
    path: &str,
) -> Result<Option<String>, Error> {
    let oid = git2::Oid::from_str(oid).map_err(|e| Error::git2(e, "parse oid"))?;
    let commit = repo
        .find_commit(oid)
        .map_err(|e| Error::git2(e, "find_commit"))?;
    let tree = commit.tree().map_err(|e| Error::git2(e, "tree"))?;

    let entry = match tree.get_path(Path::new(path)) {
        Ok(entry) => entry,
        Err(_) => return Ok(None),
    };

    let object = entry
        .to_object(repo)
        .map_err(|e| Error::git2(e, "to_object"))?;

    match object.as_blob() {
        Some(blob) => Ok(Some(String::from_utf8_lossy(blob.content()).to_string())),
        None => Ok(None),
    }
}

/// Notes deleted in history and still absent from HEAD, newest deletion
/// first. Restoring one is a normal new commit, history is never rewritten.
pub fn deleted_files(repo: &Repository) -> Result<Vec<DeletedEntry>, Error> {
    let head_tree = repo
        .head()
        .and_then(|h| h.peel_to_tree())
        .map_err(|e| Error::git2(e, "head tree"))?;

    let mut revwalk = repo.revwalk().map_err(|e| Error::git2(e, "revwalk"))?;
    if revwalk.push_head().is_err() {
        return Ok(Vec::new());
    }
    // TOPOLOGICAL matters: commits made within the same second (auto
    // commits!) have equal times, and TIME alone may visit a parent
    // before its child, which breaks rename following.
    revwalk
        .set_sorting(git2::Sort::TOPOLOGICAL | git2::Sort::TIME)
        .map_err(|e| Error::git2(e, "revwalk sorting"))?;

    let mut seen: HashSet<String> = HashSet::new();
    let mut entries = Vec::new();

    for (scanned, oid) in revwalk.enumerate() {
        if scanned >= MAX_COMMITS_SCANNED || entries.len() >= MAX_ENTRIES {
            break;
        }
        let oid = oid.map_err(|e| Error::git2(e, "revwalk oid"))?;
        let commit = repo
            .find_commit(oid)
            .map_err(|e| Error::git2(e, "find_commit"))?;

        if commit.parent_count() == 0 {
            continue;
        }
        let parent = commit.parent(0).map_err(|e| Error::git2(e, "parent"))?;

        let diff = diff_against_parent(repo, &commit)?;

        for delta in diff.deltas() {
            if delta.status() != Delta::Deleted {
                continue;
            }
            let (old_path, _) = delta_paths(&delta);
            let Some(path) = old_path else { continue };

            let extension = Path::new(&path)
                .extension()
                .and_then(|e| e.to_str())
                .unwrap_or("");
            if !is_extension_supported(extension) {
                continue;
            }

            // recreated since, or a newer deletion already reported
            if head_tree.get_path(Path::new(&path)).is_ok() || !seen.insert(path.clone()) {
                continue;
            }

            let author = commit.author();
            entries.push(DeletedEntry {
                path,
                deletion_oid: commit.id().to_string(),
                parent_oid: parent.id().to_string(),
                time_millis: commit.time().seconds() * 1000,
                author_name: author.name().unwrap_or_default().to_string(),
                author_email: author.email().unwrap_or_default().to_string(),
                message: commit.message().unwrap_or_default().trim().to_string(),
            });
        }
    }

    Ok(entries)
}
