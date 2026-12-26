use std::{
    collections::HashSet,
    env, io,
    io::Read,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::mpsc,
    thread,
    time::{Duration, Instant},
};

use crate::config;

#[cfg(windows)]
pub const JAVA: &str = "java.exe";
#[cfg(not(windows))]
pub const JAVA: &str = "java";

pub fn find_java() -> Option<PathBuf> {
    if let Some(saved) = config::saved_java().and_then(|java| validated(&java)) {
        return Some(saved);
    }
    let mut candidates = Vec::new();
    if let Some(home) = env::var_os("JAVA_HOME") {
        candidates.push(PathBuf::from(home).join("bin").join(JAVA));
    }
    if let Some(path) = env::var_os("PATH") {
        candidates.extend(env::split_paths(&path).filter(|dir| dir.is_absolute()).map(|dir| dir.join(JAVA)));
    }
    #[cfg(windows)]
    for key in ["ProgramFiles", "ProgramW6432", "ProgramFiles(x86)"] {
        if let Some(dir) = env::var_os(key) {
            let dir = PathBuf::from(dir);
            for vendor in ["Zulu", "Azul Systems", "Java", "Eclipse Adoptium", "BellSoft", "Microsoft"] {
                if let Ok(installs) = std::fs::read_dir(dir.join(vendor)) {
                    candidates.extend(installs.flatten().map(|install| install.path().join("bin").join(JAVA)));
                }
            }
        }
    }
    if let Some(home) = config::cached_java() {
        candidates.push(home.join("bin").join(JAVA));
    }
    let mut checked = HashSet::new();
    candidates.into_iter().filter_map(|path| path.canonicalize().ok())
        .filter(|path| checked.insert(path.clone())).find_map(|path| validated(&path))
}

pub fn validated(path: &Path) -> Option<PathBuf> {
    let path = path.canonicalize().ok()?;
    if !path.is_file() || !path.file_name()?.to_str()?.eq_ignore_ascii_case(JAVA) {
        return None;
    }
    let started = Instant::now();
    config::debug(format_args!("Checking Java: {}", path.display()));
    let result = java_modules(&path);
    config::debug(format_args!("Java check took {} ms: {}", started.elapsed().as_millis(), path.display()));
    match result {
        Ok(modules) if compatible_modules(&modules) => Some(path),
        Ok(_) => {
            config::log(format_args!("Unsupported Java version or JavaFX modules: {}", path.display()));
            None
        }
        Err(error) => {
            config::log(format_args!("Java check failed at {}: {error}", path.display()));
            None
        }
    }
}

fn java_modules(java: &Path) -> io::Result<String> {
    let mut command = Command::new(java);
    #[cfg(windows)]
    std::os::windows::process::CommandExt::creation_flags(&mut command, 0x08000000);
    let mut child = command.arg("--list-modules").stdin(Stdio::null()).stdout(Stdio::piped())
        .stderr(Stdio::null()).spawn()?;
    let stdout = child.stdout.take().expect("Java stdout was piped");
    let (send, receive) = mpsc::channel();
    thread::spawn(move || {
        let mut modules = String::new();
        let _ = send.send(stdout.take(128 * 1024).read_to_string(&mut modules).map(|_| modules));
    });
    let deadline = Instant::now() + Duration::from_secs(5);
    loop {
        if let Some(status) = child.try_wait()? {
            if !status.success() {
                return Err(io::Error::other(format!("Java exited with {status}")));
            }
            return receive.recv_timeout(deadline.saturating_duration_since(Instant::now()))
                .map_err(io::Error::other)?;
        }
        if Instant::now() >= deadline {
            let _ = child.kill();
            let _ = child.wait();
            return Err(io::Error::new(io::ErrorKind::TimedOut, "Java module check timed out"));
        }
        thread::sleep(Duration::from_millis(25));
    }
}

fn compatible_modules(output: &str) -> bool {
    let modules: Vec<_> = output.lines().map(|line| line.split_once('@').unwrap_or((line, ""))).collect();
    let version = modules.iter().find(|(module, _)| *module == "java.base")
        .and_then(|(_, version)| version.split(['.', '+', '-']).next()?.parse::<u32>().ok());
    version.is_some_and(|version| version >= 21)
        && ["base", "graphics", "fxml", "controls", "media", "web"].iter()
            .all(|&module| modules.iter().any(|(name, _)| name.strip_prefix("javafx.") == Some(module)))
}

pub fn relaunch_using_java(java: &Path) -> io::Result<()> {
    #[cfg(windows)]
    let javaw = java.with_file_name("javaw.exe");
    #[cfg(windows)]
    let java = if javaw.is_file() { javaw.as_path() } else { java };
    let mut command = Command::new(java);
    #[cfg(windows)]
    std::os::windows::process::CommandExt::creation_flags(&mut command, 0x08000000);
    if let Some(dir) = config::debug_dir() {
        let log = std::fs::create_dir_all(&dir).and_then(|_| {
            std::fs::OpenOptions::new().create(true).append(true).open(dir.join("Launcher-debug.log"))
        });
        match log {
            Ok(file) => { command.stderr(Stdio::from(file)); }
            Err(error) => config::log(format_args!("Could not open Java diagnostics: {error}")),
        }
    }
    let child = command.arg("-Dlauncher.noJavaCheck=true").arg("-jar").arg(env::current_exe()?)
        .args(env::args_os().skip(1)).spawn()?;
    config::debug(format_args!("Started launcher JVM with PID {}", child.id()));
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::compatible_modules;

    #[test]
    fn requires_java_21_or_newer_with_all_launcher_fx_modules() {
        let modules = "java.base@21.0.9\njavafx.base@21\njavafx.graphics@21\njavafx.fxml@21\njavafx.controls@21\njavafx.media@21\njavafx.web@21\n";
        assert!(compatible_modules(modules));
        assert!(compatible_modules(&modules.replace("21.0.9", "25")));
        assert!(!compatible_modules(&modules.replace("21.0.9", "17.0.9")));
        assert!(!compatible_modules(&modules.replace("javafx.web@21\n", "")));
        assert!(!compatible_modules(""));
    }
}
