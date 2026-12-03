use serde::Deserialize;
use std::{fs, io, io::Write, path::{Path, PathBuf}};

fn store() -> Option<PathBuf> {
    Some(dirs_next::data_dir()?.join("GravitLauncherStore"))
}

pub fn saved_java() -> Option<PathBuf> {
    let contents = fs::read(store()?.join("gdworld-java.json")).ok()?;
    serde_json::from_slice(&contents).ok()
}

pub fn save_java(java: &Path) -> io::Result<()> {
    let store = store().ok_or_else(|| io::Error::other("AppData is unavailable"))?;
    fs::create_dir_all(&store)?;
    let pending = store.join(format!("gdworld-java-{}.new", std::process::id()));
    fs::write(&pending, serde_json::to_vec(java)?)?;
    fs::rename(pending, store.join("gdworld-java.json"))
}

pub fn cached_java() -> Option<PathBuf> {
    #[derive(Deserialize)]
    struct Config {
        java_feature_version: u32,
    }
    let store = store()?;
    let contents = fs::read(store.join("prestarter-config.json")).ok()?;
    let config: Config = serde_json::from_slice(&contents).ok()?;
    let home = store.join(format!("JRE-{}", config.java_feature_version));
    home.join("success-extracted-mark").is_file().then_some(home)
}

pub fn log(message: impl std::fmt::Display) {
    if let Some(store) = store() {
        let file = fs::create_dir_all(&store).and_then(|_| {
            fs::OpenOptions::new().create(true).append(true).open(store.join("gdworld-prestarter.log"))
        });
        if let Ok(mut file) = file {
            let _ = writeln!(file, "{message}");
        }
    }
}
