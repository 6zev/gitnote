use include_lines::include_lines;

// important: 0 is reserved for None
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ExtensionType {
    Text = 1,
    Markdown = 2,
}

pub fn extension_type(extension: &str) -> Option<ExtensionType> {
    let text_extensions = include_lines!("./supported_extensions/text.txt");
    let markdown_extensions = include_lines!("./supported_extensions/markdown.txt");

    // markdown first: an extension must never be classified as plain text
    // when it is a markdown one (e.g. "md" used to be listed in text.txt too,
    // which made .md notes open in the raw text editor without preview)
    if markdown_extensions.binary_search(&extension).is_ok() {
        return Some(ExtensionType::Markdown);
    }
    if text_extensions.binary_search(&extension).is_ok() {
        return Some(ExtensionType::Text);
    }
    None
}

pub fn is_extension_supported(extension: &str) -> bool {
    extension_type(extension).is_some()
}

#[cfg(test)]
mod test {
    use std::{collections::HashMap, fs, path::Path};

    use super::*;

    #[test]
    fn test1() {
        assert!(is_extension_supported("md"));
        assert!(is_extension_supported("txt"));
        assert!(!is_extension_supported("bin"));
    }

    #[test]
    fn markdown_extension_wins_over_text() {
        // regression: "md" was also listed in text.txt, and the text list was
        // checked first, so .md notes were opened in the raw text editor
        assert_eq!(extension_type("md"), Some(ExtensionType::Markdown));
        assert_eq!(extension_type("markdown"), Some(ExtensionType::Markdown));
        assert_eq!(extension_type("mdx"), Some(ExtensionType::Markdown));
        assert_eq!(extension_type("txt"), Some(ExtensionType::Text));
        assert_eq!(extension_type("rs"), Some(ExtensionType::Text));
        assert_eq!(extension_type("bin"), None);
    }

    // cargo test --lib -- check_extension --nocapture --include-ignored
    #[test]
    #[ignore = "local repo"]
    fn check_extension() {
        let path = Path::new("../../../../../gitnote");
        println!("Scanning: {}", path.canonicalize().unwrap().display());
        let mut counts: HashMap<String, usize> = HashMap::new();

        // Recursively walk through the directory
        fn visit_dir(dir: &Path, counts: &mut HashMap<String, usize>) {
            if let Ok(entries) = fs::read_dir(dir) {
                for entry in entries.flatten() {
                    let path = entry.path();
                    if path.is_dir() {
                        visit_dir(&path, counts);
                    } else if let Some(ext) = path.extension().and_then(|e| e.to_str()) {
                        *counts.entry(ext.to_lowercase()).or_insert(0) += 1;
                    }
                }
            }
        }

        visit_dir(path, &mut counts);

        // Sort by number of files (descending)
        let mut extensions = counts
            .into_iter()
            .map(|(extension, count)| {
                let supported = is_extension_supported(&extension);

                (extension, count, supported)
            })
            .collect::<Vec<_>>();

        extensions.sort_by(|a, b| b.1.cmp(&a.1));
        extensions.sort_by(|a, b| b.2.cmp(&a.2));

        println!("extension     supported     count");
        // Print results
        for (ext, count, supported) in extensions {
            println!("{ext:<10}    {supported:<5}         {count:<6}");
        }
    }
}
