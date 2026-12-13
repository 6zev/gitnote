use std::path::{Path, PathBuf};

use git2::{IndexAddOption, Repository, Signature};

use crate::{Error, GitAuthor};

/// Result of a merge: either it completed, or it stopped on conflicts and
/// the repository was left in a proper merge state (MERGE_HEAD + conflicted
/// index) so the user can resolve them, complete the merge, or abort it.
#[derive(Debug, PartialEq)]
pub enum MergeOutcome {
    Clean,
    Conflict(Vec<String>),
}

fn fast_forward(
    repo: &Repository,
    lb: &mut git2::Reference,
    rc: &git2::AnnotatedCommit,
) -> Result<(), git2::Error> {
    let name = match lb.name() {
        Ok(s) => s.to_string(),
        Err(_) => String::from_utf8_lossy(lb.name_bytes()).to_string(),
    };
    let msg = format!("Fast-Forward: Setting {} to id: {}", name, rc.id());
    lb.set_target(rc.id(), &msg)?;
    repo.set_head(&name)?;
    repo.checkout_head(Some(
        git2::build::CheckoutBuilder::default()
            // For some reason the force is required to make the working directory actually get updated
            // I suspect we should be adding some logic to handle dirty working directory states
            // but this is just an example so maybe not.
            .force(),
    ))?;
    Ok(())
}

fn entry_path(entry: &git2::IndexEntry) -> String {
    String::from_utf8_lossy(&entry.path).to_string()
}

/// Paths of the files currently in conflict in the index, sorted.
pub fn conflict_paths(index: &git2::Index) -> Result<Vec<String>, git2::Error> {
    let mut paths: Vec<String> = Vec::new();

    for conflict in index.conflicts()? {
        let conflict = conflict?;
        let entry = conflict
            .our
            .as_ref()
            .or(conflict.their.as_ref())
            .or(conflict.ancestor.as_ref());

        if let Some(entry) = entry {
            let path = entry_path(entry);
            if !paths.contains(&path) {
                paths.push(path);
            }
        }
    }

    paths.sort();
    Ok(paths)
}

fn merge_head_path(repo: &Repository) -> PathBuf {
    repo.path().join("MERGE_HEAD")
}

/// True while a merge is waiting to be completed or aborted, including the
/// case where every conflict is already resolved but not yet committed.
pub fn merge_in_progress(repo: &Repository) -> bool {
    merge_head_path(repo).exists()
}

fn normal_merge(
    repo: &Repository,
    local: &git2::AnnotatedCommit,
    remote: &git2::AnnotatedCommit,
    author: &GitAuthor,
) -> Result<MergeOutcome, git2::Error> {
    let local_tree = repo.find_commit(local.id())?.tree()?;
    let remote_tree = repo.find_commit(remote.id())?.tree()?;
    let ancestor = repo
        .find_commit(repo.merge_base(local.id(), remote.id())?)?
        .tree()?;
    let mut idx = repo.merge_trees(&ancestor, &local_tree, &remote_tree, None)?;

    if idx.has_conflicts() {
        let paths = conflict_paths(&idx)?;
        error!("Merge conflicts detected: {paths:?}");

        // Leave a real merge state behind instead of silently checking out
        // conflict markers and pretending the pull succeeded: the index
        // (with its conflict stages) becomes the repository index,
        // MERGE_HEAD records the commit being merged, and the working tree
        // shows the usual conflict markers until the user resolves them.
        let mut checkout_opts = git2::build::CheckoutBuilder::new();
        checkout_opts
            .allow_conflicts(true)
            .conflict_style_merge(true)
            .force();
        repo.checkout_index(Some(&mut idx), Some(&mut checkout_opts))?;

        repo.set_index(&mut idx)?;
        idx.write()?;

        std::fs::write(merge_head_path(repo), format!("{}\n", remote.id()))
            .map_err(|e| git2::Error::from_str(&format!("write MERGE_HEAD: {e}")))?;
        let _ = std::fs::write(
            repo.path().join("MERGE_MSG"),
            format!("Merge: {} into {}", remote.id(), local.id()),
        );

        return Ok(MergeOutcome::Conflict(paths));
    }
    let result_tree = repo.find_tree(idx.write_tree_to(repo)?)?;
    // now create the merge commit
    let msg = format!("Merge: {} into {}", remote.id(), local.id());
    let sig = Signature::now(&author.name, &author.email)?;

    let local_commit = repo.find_commit(local.id())?;
    let remote_commit = repo.find_commit(remote.id())?;
    // Do our merge commit and set current branch head to that commit.
    let _merge_commit = repo.commit(
        Some("HEAD"),
        &sig,
        &sig,
        &msg,
        &result_tree,
        &[&local_commit, &remote_commit],
    )?;
    // Set working tree to match head.
    let mut checkout_opts = git2::build::CheckoutBuilder::new();
    checkout_opts.force();
    repo.checkout_head(Some(&mut checkout_opts))?;

    Ok(MergeOutcome::Clean)
}

pub fn do_merge<'a>(
    repo: &'a Repository,
    remote_branch: &str,
    fetch_commit: git2::AnnotatedCommit<'a>,
    author: &GitAuthor,
) -> Result<MergeOutcome, Error> {
    // 1. do a merge analysis
    let analysis = repo
        .merge_analysis(&[&fetch_commit])
        .map_err(|e| Error::git2(e, "merge_analysis"))?;

    // 2. Do the appropriate merge
    if analysis.0.is_fast_forward() {
        // do a fast forward
        let refname = format!("refs/heads/{remote_branch}");
        match repo.find_reference(&refname) {
            Ok(mut r) => {
                fast_forward(repo, &mut r, &fetch_commit)?;
            }
            Err(_) => {
                // The branch doesn't exist so just set the reference to the
                // commit directly. Usually this is because you are pulling
                // into an empty repository.
                repo.reference(
                    &refname,
                    fetch_commit.id(),
                    true,
                    &format!("Setting {} to {}", remote_branch, fetch_commit.id()),
                )
                .map_err(|e| Error::git2(e, "reference"))?;
                repo.set_head(&refname)
                    .map_err(|e| Error::git2(e, "set_head"))?;
                repo.checkout_head(Some(
                    git2::build::CheckoutBuilder::default()
                        .allow_conflicts(true)
                        .conflict_style_merge(true)
                        .force(),
                ))
                .map_err(|e| Error::git2(e, "checkout_head"))?;
            }
        };
    } else if analysis.0.is_normal() {
        // do a normal merge
        let head_commit = repo
            .reference_to_annotated_commit(&repo.head()?)
            .map_err(|e| Error::git2(e, "reference_to_annotated_commit"))?;
        return normal_merge(repo, &head_commit, &fetch_commit, author)
            .map_err(|e| Error::git2(e, "normal_merge"));
    } else {
        // Nothing to do...
    }
    Ok(MergeOutcome::Clean)
}

/* ------------------------------------------------------------------ */
/*  conflict resolution                                                */
/* ------------------------------------------------------------------ */

/// Which side of a conflict to read.
#[derive(Clone, Copy)]
pub enum ConflictSide {
    Ancestor,
    Ours,
    Theirs,
}

impl ConflictSide {
    pub fn from_code(code: i32) -> Option<Self> {
        match code {
            0 => Some(Self::Ancestor),
            1 => Some(Self::Ours),
            2 => Some(Self::Theirs),
            _ => None,
        }
    }
}

/// Content of one side of a conflicted file, `None` when that side deleted
/// the file (or there is no ancestor).
pub fn conflict_side_content(
    repo: &Repository,
    path: &str,
    side: ConflictSide,
) -> Result<Option<String>, Error> {
    let index = repo.index().map_err(|e| Error::git2(e, "index"))?;

    for conflict in index.conflicts().map_err(|e| Error::git2(e, "conflicts"))? {
        let conflict = conflict.map_err(|e| Error::git2(e, "conflict"))?;

        let entries = [
            conflict.ancestor.as_ref(),
            conflict.our.as_ref(),
            conflict.their.as_ref(),
        ];

        if !entries
            .iter()
            .flatten()
            .any(|entry| entry_path(entry) == path)
        {
            continue;
        }

        let entry = match side {
            ConflictSide::Ancestor => conflict.ancestor.as_ref(),
            ConflictSide::Ours => conflict.our.as_ref(),
            ConflictSide::Theirs => conflict.their.as_ref(),
        };

        return match entry {
            None => Ok(None),
            Some(entry) => {
                let blob = repo
                    .find_blob(entry.id)
                    .map_err(|e| Error::git2(e, "find_blob"))?;
                Ok(Some(String::from_utf8_lossy(blob.content()).to_string()))
            }
        };
    }

    Err(Error::git2(
        git2::Error::from_str(&format!("no conflict for {path}")),
        "conflict_side_content",
    ))
}

fn checked_workdir_path(repo: &Repository, path: &str) -> Result<PathBuf, Error> {
    let relative = Path::new(path);
    if relative.is_absolute()
        || relative
            .components()
            .any(|c| matches!(c, std::path::Component::ParentDir))
    {
        return Err(Error::git2(
            git2::Error::from_str(&format!("invalid path {path}")),
            "checked_workdir_path",
        ));
    }

    let workdir = repo
        .workdir()
        .ok_or_else(|| Error::git2(git2::Error::from_str("bare repository"), "workdir"))?;

    Ok(workdir.join(relative))
}

/// Resolve one conflicted file with the given content (`None` deletes the
/// file), and stage the result so the conflict stages disappear.
pub fn resolve_conflict(
    repo: &Repository,
    path: &str,
    content: Option<&str>,
) -> Result<(), Error> {
    let full_path = checked_workdir_path(repo, path)?;
    let mut index = repo.index().map_err(|e| Error::git2(e, "index"))?;

    match content {
        Some(content) => {
            if let Some(parent) = full_path.parent() {
                std::fs::create_dir_all(parent)
                    .map_err(|e| Error::git2(git2::Error::from_str(&e.to_string()), "mkdir"))?;
            }
            std::fs::write(&full_path, content)
                .map_err(|e| Error::git2(git2::Error::from_str(&e.to_string()), "write"))?;
            index
                .add_path(Path::new(path))
                .map_err(|e| Error::git2(e, "add_path"))?;
        }
        None => {
            let _ = std::fs::remove_file(&full_path);
            index
                .remove_path(Path::new(path))
                .map_err(|e| Error::git2(e, "remove_path"))?;
        }
    }

    index.write().map_err(|e| Error::git2(e, "index write"))?;
    Ok(())
}

/// Finish a merge whose conflicts are all resolved: stage everything left
/// (copies created by "keep both", manual edits), then create the merge
/// commit with HEAD and MERGE_HEAD as parents.
pub fn complete_merge(repo: &Repository, author: &GitAuthor) -> Result<(), Error> {
    let merge_head = std::fs::read_to_string(merge_head_path(repo))
        .map_err(|e| Error::git2(git2::Error::from_str(&format!("read MERGE_HEAD: {e}")), ""))?;
    let merge_head_oid = git2::Oid::from_str(merge_head.trim())
        .map_err(|e| Error::git2(e, "parse MERGE_HEAD"))?;

    let mut index = repo.index().map_err(|e| Error::git2(e, "index"))?;

    if index.has_conflicts() {
        return Err(Error::git2(
            git2::Error::from_str("unresolved conflicts remain"),
            "complete_merge",
        ));
    }

    index
        .add_all(["*"].iter(), IndexAddOption::DEFAULT, None)
        .map_err(|e| Error::git2(e, "add_all"))?;
    index.write().map_err(|e| Error::git2(e, "index write"))?;

    let tree = repo
        .find_tree(index.write_tree().map_err(|e| Error::git2(e, "write_tree"))?)
        .map_err(|e| Error::git2(e, "find_tree"))?;

    let head_commit = repo
        .head()
        .and_then(|h| h.peel_to_commit())
        .map_err(|e| Error::git2(e, "head commit"))?;
    let merge_commit = repo
        .find_commit(merge_head_oid)
        .map_err(|e| Error::git2(e, "merge head commit"))?;

    let (name, email) = super::sanitize_identity(&author.name, &author.email);
    let sig = Signature::now(&name, &email).map_err(|e| Error::git2(e, "Signature::now"))?;

    let msg = format!("Merge: {} into {}", merge_head_oid, head_commit.id());
    repo.commit(
        Some("HEAD"),
        &sig,
        &sig,
        &msg,
        &tree,
        &[&head_commit, &merge_commit],
    )
    .map_err(|e| Error::git2(e, "merge commit"))?;

    repo.cleanup_state()
        .map_err(|e| Error::git2(e, "cleanup_state"))?;

    let mut checkout_opts = git2::build::CheckoutBuilder::new();
    checkout_opts.force();
    repo.checkout_head(Some(&mut checkout_opts))
        .map_err(|e| Error::git2(e, "checkout_head"))?;

    Ok(())
}

/// Abort an in-progress merge: hard reset the index and working tree back to
/// HEAD (the state before the pull) and clear the merge state.
pub fn abort_merge(repo: &Repository) -> Result<(), Error> {
    if !merge_in_progress(repo) {
        return Err(Error::git2(
            git2::Error::from_str("no merge in progress"),
            "abort_merge",
        ));
    }

    let head = repo
        .head()
        .and_then(|h| h.peel(git2::ObjectType::Commit))
        .map_err(|e| Error::git2(e, "head"))?;

    let mut checkout_opts = git2::build::CheckoutBuilder::new();
    checkout_opts.force();
    repo.reset(&head, git2::ResetType::Hard, Some(&mut checkout_opts))
        .map_err(|e| Error::git2(e, "reset hard"))?;

    repo.cleanup_state()
        .map_err(|e| Error::git2(e, "cleanup_state"))?;

    Ok(())
}
