// An archive's contents as folders, listed one at a time.

use std::collections::HashMap;

use hatchzip_core::archive::Kind;
use hatchzip_core::engine::Job;
use serde::Serialize;

#[derive(Default)]
struct Node {
    name: String,
    size: u64,
    dir: bool,
    link: bool,
    // Files below a folder, links included.
    files: u64,
    mtime: Option<i64>,
    children: Vec<usize>,
}

#[derive(Debug, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Entry {
    pub name: String,
    // From the archive's top, with / between names.
    pub path: String,
    pub dir: bool,
    pub link: bool,
    pub size: u64,
    pub files: u64,
    // Seconds since 1970, when recorded.
    pub mtime: Option<i64>,
}

pub struct Tree {
    nodes: Vec<Node>,
    // Folder path to node.
    folders: HashMap<String, usize>,
}

fn epoch(t: std::time::SystemTime) -> Option<i64> {
    match t.duration_since(std::time::UNIX_EPOCH) {
        Ok(d) => i64::try_from(d.as_secs()).ok(),
        Err(e) => i64::try_from(e.duration().as_secs()).ok().map(|s| -s),
    }
}

impl Tree {
    pub fn new(job: Option<&Job>) -> Self {
        let mut tree = Self::empty();
        let Some(job) = job else { return tree };
        // Reversed into the archive's own order.
        for item in job.units.iter().rev().flat_map(|u| &u.items) {
            let is_dir = item.kind == Kind::Dir;
            tree.add(&item.path.to_string_lossy(), is_dir, !is_dir && item.kind != Kind::File, item.size, item.mtime);
        }
        tree.sort();
        tree
    }

    // From RAR items read without the engine: (path, folder, link, size, mtime).
    #[cfg(all(feature = "openrar", not(feature = "rar")))]
    pub fn from_items<'a>(items: impl Iterator<Item = (&'a str, bool, bool, u64, Option<std::time::SystemTime>)>) -> Self {
        let mut tree = Self::empty();
        for (path, dir, link, size, mtime) in items {
            tree.add(path, dir, link, size, mtime);
        }
        tree.sort();
        tree
    }

    fn empty() -> Self {
        Self {
            nodes: vec![Node {
                dir: true,
                ..Default::default()
            }],
            folders: HashMap::from([(String::new(), 0)]),
        }
    }

    fn add(&mut self, text: &str, is_dir: bool, link: bool, size: u64, mtime: Option<std::time::SystemTime>) {
        let tree = self;
        let parts: Vec<&str> = text
            .split(['/', '\\'])
            .filter(|p| !p.is_empty() && *p != ".")
            .collect();
        if parts.is_empty() {
            return;
        }
        let mut parent = 0;
        let mut path = String::new();
        let mut ancestors = vec![0];
        for (i, part) in parts.iter().enumerate() {
            let last = i + 1 == parts.len();
            if !path.is_empty() {
                path.push('/');
            }
            path.push_str(part);
            let dir = !last || is_dir;
            if dir {
                let child = match tree.folders.get(&path) {
                    Some(&c) => c,
                    None => {
                        let c = tree.push(parent, part, true);
                        tree.folders.insert(path.clone(), c);
                        c
                    }
                };
                if last {
                    tree.nodes[child].mtime = mtime.and_then(epoch);
                }
                parent = child;
                ancestors.push(child);
            } else {
                let c = tree.push(parent, part, false);
                let node = &mut tree.nodes[c];
                node.size = size;
                node.link = link;
                node.mtime = mtime.and_then(epoch);
                for &a in &ancestors {
                    let a = &mut tree.nodes[a];
                    a.size = a.size.saturating_add(size);
                    a.files += 1;
                }
            }
        }
    }

    fn sort(&mut self) {
        let tree = self;
        for i in 0..tree.nodes.len() {
            let mut children = std::mem::take(&mut tree.nodes[i].children);
            children.sort_by_cached_key(|&c| {
                let n = &tree.nodes[c];
                (!n.dir, n.name.to_lowercase(), n.name.clone())
            });
            tree.nodes[i].children = children;
        }
    }

    fn push(&mut self, parent: usize, name: &str, dir: bool) -> usize {
        let c = self.nodes.len();
        self.nodes.push(Node {
            name: name.to_string(),
            dir,
            ..Default::default()
        });
        self.nodes[parent].children.push(c);
        c
    }

    fn entry(&self, node: usize, path: String) -> Entry {
        let n = &self.nodes[node];
        Entry {
            name: n.name.clone(),
            path,
            dir: n.dir,
            link: n.link,
            size: n.size,
            files: if n.dir { n.files } else { 1 },
            mtime: n.mtime,
        }
    }

    // Direct children, folders first; "" is the top.
    pub fn list(&self, dir: &str) -> Option<Vec<Entry>> {
        let dir = dir.trim_matches('/');
        let &node = self.folders.get(dir)?;
        Some(
            self.nodes[node]
                .children
                .iter()
                .map(|&c| {
                    let name = &self.nodes[c].name;
                    let path = if dir.is_empty() {
                        name.clone()
                    } else {
                        format!("{dir}/{name}")
                    };
                    self.entry(c, path)
                })
                .collect(),
        )
    }

    // Names containing query, ignoring case, up to limit.
    pub fn search(&self, query: &str, limit: usize) -> Vec<Entry> {
        let query = query.to_lowercase();
        let mut found = Vec::new();
        if query.is_empty() {
            return found;
        }
        let mut stack = vec![(0usize, String::new())];
        while let Some((node, path)) = stack.pop() {
            for &c in self.nodes[node].children.iter().rev() {
                let n = &self.nodes[c];
                let child = if path.is_empty() {
                    n.name.clone()
                } else {
                    format!("{path}/{}", n.name)
                };
                if n.name.to_lowercase().contains(&query) {
                    found.push(self.entry(c, child.clone()));
                    if found.len() >= limit {
                        return found;
                    }
                }
                if n.dir {
                    stack.push((c, child));
                }
            }
        }
        found
    }

    pub fn files(&self) -> u64 {
        self.nodes[0].files
    }

    pub fn top_level(&self) -> usize {
        self.nodes[0].children.len()
    }
}
