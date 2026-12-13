use git2::{Repository, Signature};
use std::path::Path;
use std::{fs, io};

use crate::GitAuthor;
use crate::libgit2::history::{deleted_files, file_content_at, file_history};
use crate::libgit2::merge::{
    ConflictSide, MergeOutcome, abort_merge, complete_merge, conflict_paths,
    conflict_side_content, do_merge, merge_in_progress, resolve_conflict,
};

fn clear_dir<P: AsRef<Path>>(path: P) -> io::Result<()> {
    for entry in fs::read_dir(path)? {
        let entry = entry?;
        let path = entry.path();
        if path.is_dir() {
            fs::remove_dir_all(path)?;
        } else {
            fs::remove_file(path)?;
        }
    }
    Ok(())
}

fn signature() -> Signature<'static> {
    Signature::now("Moi", "test@example.com").unwrap()
}

fn author() -> GitAuthor {
    GitAuthor::from(signature())
}

fn commit_all(repo: &Repository, message: &str) -> git2::Oid {
    let sig = signature();
    let mut index = repo.index().unwrap();
    index
        .add_all(["*"].iter(), git2::IndexAddOption::DEFAULT, None)
        .unwrap();
    index.write().unwrap();
    let tree = repo.find_tree(index.write_tree().unwrap()).unwrap();
    let parent = repo.head().ok().and_then(|h| h.peel_to_commit().ok());
    let parents: Vec<&git2::Commit> = parent.iter().collect();
    repo.commit(Some("HEAD"), &sig, &sig, message, &tree, &parents)
        .unwrap()
}

fn write(repo: &Repository, path: &str, content: &str) {
    let full = repo.workdir().unwrap().join(path);
    if let Some(parent) = full.parent() {
        fs::create_dir_all(parent).unwrap();
    }
    fs::write(full, content).unwrap();
}

fn read(repo: &Repository, path: &str) -> String {
    fs::read_to_string(repo.workdir().unwrap().join(path)).unwrap()
}

fn switch_to_branch(repo: &Repository, branch_name: &str) {
    let ref_name = format!("refs/heads/{branch_name}");
    let obj = repo.revparse_single(&ref_name).unwrap();
    let mut opts = git2::build::CheckoutBuilder::new();
    opts.force();
    repo.checkout_tree(&obj, Some(&mut opts)).unwrap();
    repo.set_head(&ref_name).unwrap();
    // checkout_tree does not reset the index: sync it with the branch
    let tree = obj.peel_to_tree().unwrap();
    repo.index().unwrap().read_tree(&tree).unwrap();
    repo.index().unwrap().write().unwrap();
}

/// Repo on master with a conflicting change on dev, merge not yet attempted.
fn conflicting_repo(path: &str) -> Repository {
    let _ = clear_dir(path);
    let repo = Repository::init(path).unwrap();

    write(&repo, "note.md", "base\n");
    let base = commit_all(&repo, "base");
    {
        let base_commit = repo.find_commit(base).unwrap();
        repo.branch("dev", &base_commit, false).unwrap();
    }

    switch_to_branch(&repo, "dev");
    write(&repo, "note.md", "theirs\n");
    write(&repo, "only-dev.md", "dev file\n");
    commit_all(&repo, "dev change");

    switch_to_branch(&repo, "master");
    write(&repo, "note.md", "ours\n");
    commit_all(&repo, "master change");

    repo
}

fn merge_dev(repo: &Repository) -> MergeOutcome {
    let annotated = {
        let dev_ref = repo.find_reference("refs/heads/dev").unwrap();
        repo.reference_to_annotated_commit(&dev_ref).unwrap()
    };
    do_merge(repo, "master", annotated, &author()).expect("merge")
}

#[test]
fn conflict_is_reported_and_can_be_resolved_and_completed() {
    let repo = conflicting_repo("repo_test/conflict_repo");

    let outcome = merge_dev(&repo);
    assert_eq!(
        outcome,
        MergeOutcome::Conflict(vec!["note.md".to_string()])
    );
    assert!(merge_in_progress(&repo));

    let index = repo.index().unwrap();
    assert_eq!(conflict_paths(&index).unwrap(), vec!["note.md"]);

    assert_eq!(
        conflict_side_content(&repo, "note.md", ConflictSide::Ancestor)
            .unwrap()
            .as_deref(),
        Some("base\n")
    );
    assert_eq!(
        conflict_side_content(&repo, "note.md", ConflictSide::Ours)
            .unwrap()
            .as_deref(),
        Some("ours\n")
    );
    assert_eq!(
        conflict_side_content(&repo, "note.md", ConflictSide::Theirs)
            .unwrap()
            .as_deref(),
        Some("theirs\n")
    );

    // completing with unresolved conflicts must fail, not commit markers
    assert!(complete_merge(&repo, &author()).is_err());
    assert!(merge_in_progress(&repo));

    resolve_conflict(&repo, "note.md", Some("resolved\n")).unwrap();
    assert!(!repo.index().unwrap().has_conflicts());

    complete_merge(&repo, &author()).unwrap();
    assert!(!merge_in_progress(&repo));
    assert_eq!(read(&repo, "note.md"), "resolved\n");
    // the non-conflicting file from dev came along
    assert_eq!(read(&repo, "only-dev.md"), "dev file\n");

    let head = repo.head().unwrap().peel_to_commit().unwrap();
    assert_eq!(head.parent_count(), 2, "merge commit must have 2 parents");
}

#[test]
fn conflict_can_be_aborted_back_to_before_the_pull() {
    let repo = conflicting_repo("repo_test/conflict_abort_repo");

    let outcome = merge_dev(&repo);
    assert!(matches!(outcome, MergeOutcome::Conflict(_)));

    abort_merge(&repo).unwrap();

    assert!(!merge_in_progress(&repo));
    assert!(!repo.index().unwrap().has_conflicts());
    assert_eq!(read(&repo, "note.md"), "ours\n");
    assert!(!repo.workdir().unwrap().join("only-dev.md").exists());
}

#[test]
fn history_follows_renames_and_deleted_files_are_listed() {
    let path = "repo_test/history_repo";
    let _ = clear_dir(path);
    let repo = Repository::init(path).unwrap();

    write(&repo, "old-name.md", "v1\n");
    write(&repo, "gone.md", "to be deleted\n");
    commit_all(&repo, "create notes");

    write(&repo, "old-name.md", "v2\n");
    commit_all(&repo, "edit note");

    fs::rename(
        repo.workdir().unwrap().join("old-name.md"),
        repo.workdir().unwrap().join("new-name.md"),
    )
    .unwrap();
    commit_all(&repo, "rename note");

    fs::remove_file(repo.workdir().unwrap().join("gone.md")).unwrap();
    commit_all(&repo, "delete gone");

    let history = file_history(&repo, "new-name.md").unwrap();
    let messages: Vec<&str> = history.iter().map(|e| e.message.as_str()).collect();
    assert_eq!(
        messages,
        vec!["rename note", "edit note", "create notes"],
        "history must follow the rename back to the old name"
    );
    assert_eq!(history[2].path, "old-name.md");

    // content of an old version, by the path it had then
    let old_content = file_content_at(&repo, &history[2].oid, "old-name.md").unwrap();
    assert_eq!(old_content.as_deref(), Some("v1\n"));

    let deleted = deleted_files(&repo).unwrap();
    assert_eq!(deleted.len(), 1);
    assert_eq!(deleted[0].path, "gone.md");

    // the deleted content is readable from the parent of the deletion
    let restored = file_content_at(&repo, &deleted[0].parent_oid, "gone.md").unwrap();
    assert_eq!(restored.as_deref(), Some("to be deleted\n"));
}
