use std::fs;

use denote_bridge::host::Host;
use denote_core::error::AppError;

struct Phone {
    _directory: tempfile::TempDir,
    host: Host,
    vault: String,
}

fn phone() -> Phone {
    let directory = tempfile::tempdir().unwrap();
    let host = Host::open(
        &directory.path().join("data"),
        &directory.path().join("vaults"),
        [3; 32],
        "0.0.0-test",
    )
    .unwrap();
    let vault = host.vaults.create("Notes").unwrap().path;
    Phone {
        _directory: directory,
        host,
        vault,
    }
}

#[test]
fn a_created_vault_is_listed_and_starts_empty() {
    let phone = phone();
    let vaults = phone.host.vaults.list().unwrap();
    assert_eq!(vaults.len(), 1);
    assert_eq!(vaults[0].name, "Notes");
    assert!(!vaults[0].encrypted);
    assert!(phone.host.vaults.entries(&phone.vault).unwrap().is_empty());
    assert!(matches!(
        phone.host.vaults.create("Notes"),
        Err(AppError::Conflict(_))
    ));
    assert!(phone.host.vaults.create("../escape").is_err());
}

#[test]
fn notes_are_created_read_edited_renamed_and_trashed() {
    let phone = phone();
    let vaults = &phone.host.vaults;
    let created = vaults
        .create_note(&phone.vault, "Projects/plan.md", "# Plan\n")
        .unwrap();
    assert!(matches!(
        vaults.create_note(&phone.vault, "Projects/plan.md", "other"),
        Err(AppError::Conflict(_))
    ));

    let read = vaults.read(&phone.vault, "Projects/plan.md").unwrap();
    assert_eq!(read.content, "# Plan\n");
    assert_eq!(read.revision, created.revision);

    let saved = vaults
        .write(
            &phone.vault,
            "Projects/plan.md",
            "# Plan\n\n- first\n",
            Some(&read.revision),
        )
        .unwrap();
    assert_ne!(saved.revision, read.revision);

    vaults
        .rename(&phone.vault, "Projects/plan.md", "Projects/roadmap.md")
        .unwrap();
    let paths: Vec<String> = vaults
        .entries(&phone.vault)
        .unwrap()
        .into_iter()
        .map(|entry| entry.path)
        .collect();
    assert_eq!(paths, ["Projects", "Projects/roadmap.md"]);

    vaults.trash(&phone.vault, "Projects/roadmap.md").unwrap();
    assert!(vaults.read(&phone.vault, "Projects/roadmap.md").is_err());
    let trash = fs::read_dir(std::path::Path::new(&phone.vault).join(".denote/trash")).unwrap();
    assert_eq!(trash.count(), 1, "the note is kept in the vault trash");
}

#[test]
fn a_save_never_overwrites_a_file_that_changed_since_it_was_opened() {
    let phone = phone();
    let vaults = &phone.host.vaults;
    let opened = vaults.create_note(&phone.vault, "a.md", "one").unwrap();
    fs::write(std::path::Path::new(&phone.vault).join("a.md"), "from sync").unwrap();
    assert!(matches!(
        vaults.write(&phone.vault, "a.md", "two", Some(&opened.revision)),
        Err(AppError::Conflict(_))
    ));
    assert_eq!(
        vaults.read(&phone.vault, "a.md").unwrap().content,
        "from sync"
    );
}

#[test]
fn paths_outside_the_vault_and_internal_files_are_refused() {
    let phone = phone();
    let vaults = &phone.host.vaults;
    for path in [
        "../outside.md",
        "/absolute.md",
        ".denote/x.md",
        ".hidden.md",
        "",
    ] {
        assert!(
            vaults.create_note(&phone.vault, path, "x").is_err(),
            "{path:?} must be refused"
        );
    }
    assert!(
        vaults
            .read(&phone.vault, ".denote/locks/vault.lock")
            .is_err()
    );
    assert!(vaults.entries("/not/a/registered/vault").is_err());
}

#[test]
fn search_finds_names_and_lines_without_reading_hidden_files() {
    let phone = phone();
    let vaults = &phone.host.vaults;
    vaults
        .create_note(
            &phone.vault,
            "Garden.md",
            "Tomatoes\nwater the BASIL daily\n",
        )
        .unwrap();
    vaults
        .create_note(&phone.vault, "Other.md", "nothing")
        .unwrap();
    let hits = vaults.search(&phone.vault, "basil").unwrap();
    assert_eq!(hits.len(), 1);
    assert_eq!((hits[0].path.as_str(), hits[0].line), ("Garden.md", 2));
    let by_name = vaults.search(&phone.vault, "garden").unwrap();
    assert_eq!(
        (by_name[0].path.as_str(), by_name[0].line),
        ("Garden.md", 0)
    );
    assert!(vaults.search(&phone.vault, "   ").unwrap().is_empty());
}

#[test]
fn quick_capture_creates_then_appends_to_the_daily_note() {
    let phone = phone();
    let vaults = &phone.host.vaults;
    let first = vaults
        .append_daily(&phone.vault, "2026-01-05", "buy seeds")
        .unwrap();
    assert_eq!(first.path, "Daily/2026-01-05.md");
    assert_eq!(
        first.content,
        "---\ntype: daily\ndate: 2026-01-05\n---\n\nbuy seeds\n"
    );
    let second = vaults
        .append_daily(&phone.vault, "2026-01-05", "call the plumber")
        .unwrap();
    assert!(second.content.ends_with("buy seeds\ncall the plumber\n"));
    assert!(
        vaults
            .append_daily(&phone.vault, "05/01/2026", "x")
            .is_err()
    );
    assert!(
        vaults
            .append_daily(&phone.vault, "2026-01-05", "  ")
            .is_err()
    );
}
