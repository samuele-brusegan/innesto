use sha2::{Digest, Sha256};
use std::{
    fs, io,
    path::{Path, PathBuf},
    process::Command,
    thread,
};
pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;
pub fn root() -> PathBuf {
    dirs::data_local_dir()
        .unwrap_or_else(std::env::temp_dir)
        .join("innesto")
}
fn package() -> Result<(&'static str, &'static str)> {
    match (std::env::consts::OS, std::env::consts::ARCH) {
        ("linux", "x86_64") => Ok((
            "linux-x86_64",
            "b5a13b73dd82d39dd2816b68e28c2f1ef8944d116b29b21b7f0ffd4cda174a9d",
        )),
        ("windows", "x86_64") => Ok((
            "win64",
            "f5f70ed1f7fa09577f1b6d79743623bfd52f325c5e4d3c37eec6771d8234e0fa",
        )),
        ("macos", "aarch64") => Ok((
            "macos-aarch64",
            "d17e8898825532316eb8b15fb1cd2a2c23059d621b1d5ff5918469c7b2ecf454",
        )),
        ("macos", "x86_64") => Ok((
            "macos-x86_64",
            "52abe47b42f851d0514c123fee6973e7973603a4f9fa61edadc77aac710daecc",
        )),
        _ => Err("Piattaforma non supportata".into()),
    }
}
fn run(c: &mut Command) -> Result<String> {
    let output = c.output()?;
    if !output.status.success() {
        return Err(String::from_utf8_lossy(&output.stderr)
            .chars()
            .take(140)
            .collect::<String>()
            .into());
    }
    Ok(String::from_utf8_lossy(&output.stdout).trim().to_owned())
}
fn binary(dir: &Path, name: &str) -> PathBuf {
    dir.join(format!("{name}{}", std::env::consts::EXE_SUFFIX))
}
pub fn runtime() -> Result<PathBuf> {
    let (os, sha) = package()?;
    let folder = format!("scrcpy-{os}-v5.2");
    let dest = root().join(&folder);
    if !binary(&dest, "scrcpy").is_file() {
        fs::create_dir_all(root())?;
        let staging = root().join(format!("runtime-{}", std::process::id()));
        fs::create_dir_all(&staging)?;
        let archive = staging.join("package");
        let ext = if cfg!(windows) { "zip" } else { "tar.gz" };
        let src =
            format!("https://github.com/Genymobile/scrcpy/releases/download/v5.2/{folder}.{ext}");
        run(Command::new("curl")
            .args(["--max-time", "120", "-fsSL", &src, "-o"])
            .arg(&archive))?;
        if format!("{:x}", Sha256::digest(fs::read(&archive)?)) != sha {
            return Err("Verifica del pacchetto fallita".into());
        }
        run(Command::new("tar")
            .arg("-xf")
            .arg(&archive)
            .arg("-C")
            .arg(&staging))?;
        fs::rename(staging.join(folder), &dest)?;
        fs::remove_dir_all(staging)?;
    }
    Ok(dest)
}
pub fn adb() -> Result<Command> {
    let dir = runtime()?;
    let mut c = Command::new(binary(&dir, "adb"));
    c.current_dir(dir);
    Ok(c)
}
pub fn serial() -> Result<String> {
    let list = run(adb()?.arg("devices"))?;
    let devices: Vec<_> = list
        .lines()
        .filter_map(|s| s.strip_suffix("\tdevice"))
        .collect();
    if devices.len() != 1 {
        return Err("Collega un solo telefono e autorizza il debug USB o wireless.".into());
    }
    Ok(devices[0].to_owned())
}
fn shell(id: &str, args: &[&str]) -> Result<String> {
    let value = run(adb()?.args(["-s", id, "shell"]).args(args))?;
    if value.contains("Error:") || value.contains("SecurityException") {
        return Err("Comando rifiutato dal telefono".into());
    }
    Ok(value)
}
pub fn monitor_network() {
    if !cfg!(target_os = "linux") {
        return;
    }
    let mut online = false;
    let mut missed = 0;
    loop {
        thread::sleep(std::time::Duration::from_secs(10));
        let Ok(state) = run(Command::new("nmcli").args(["-t", "-f", "CONNECTIVITY", "general"]))
        else {
            continue;
        };
        if state == "full" {
            online = true;
            missed = 0
        } else if online && matches!(state.as_str(), "none" | "limited") {
            missed += 1;
            if missed >= 3 {
                online = false;
                if root().join("auto-hotspot").exists()
                    && let Ok(id) = serial()
                    && !id.contains(':')
                    && !id.contains("._adb")
                    && shell(&id, &["getprop", "sys.usb.state"])
                        .is_ok_and(|usb| usb.contains("adb"))
                {
                    let _ = shell(
                        &id,
                        &[
                            "am",
                            "start",
                            "-n",
                            "it.brusegan.innesto/.Hotspot",
                            "-a",
                            "it.brusegan.innesto.AUTO_HOTSPOT",
                        ],
                    );
                }
            }
        } else {
            missed = 0;
        }
    }
}
pub fn model() -> Result<String> {
    let id = serial()?;
    let name = shell(&id, &["getprop", "ro.product.marketname"])?;
    if name.is_empty() {
        shell(&id, &["getprop", "ro.product.model"])
    } else {
        Ok(name)
    }
}
pub fn send(path: &Path) -> Result<String> {
    let name = path.file_name().ok_or("Nome non valido")?.to_string_lossy();
    if !path.is_file()
        || name.starts_with('.')
        || name.len() > 210
        || path.metadata()?.len() > 268435456
    {
        return Err("Scegli un file visibile entro 256 MiB".into());
    }
    if !cfg!(target_os = "linux") {
        let id = serial()?;
        let stamp = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .as_millis();
        run(adb()?
            .args(["-s", &id, "push"])
            .arg(path)
            .arg(format!("/sdcard/Download/{stamp}-{name}")))?;
        return Ok("File salvato in Download".into());
    }
    let out = root().join("Da inviare");
    fs::create_dir_all(&out)?;
    let mut tmp = tempfile::NamedTempFile::new_in(&out)?;
    io::copy(&mut fs::File::open(path)?, &mut tmp)?;
    for i in 0..1000 {
        let dest = out.join(if i == 0 {
            name.to_string()
        } else {
            format!("{i}-{name}")
        });
        match tmp.persist_noclobber(dest) {
            Ok(_) => return Ok("Pronto sul telefono in Scambio → Ricevi file".into()),
            Err(e) if e.error.kind() == io::ErrorKind::AlreadyExists => tmp = e.file,
            Err(e) => return Err(e.into()),
        }
    }
    Err("Troppi duplicati".into())
}
fn json_string(value: &str) -> String {
    let mut out = String::with_capacity(value.len() + 2);
    out.push('"');
    for ch in value.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if c < '\u{20}' => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

fn pair_profile() -> Result<String> {
    if !cfg!(target_os = "linux") {
        return Err("L'associazione del PC è disponibile solo su Linux".into());
    }
    let config = dirs::config_dir()
        .ok_or("Configurazione utente non trovata")?
        .join("innesto");
    let network = fs::read_to_string(config.join("network"))
        .map_err(|_| "Servizio non configurato: esegui prima l'installer di Innesto")?;
    let ip = network
        .lines()
        .find_map(|line| line.strip_prefix("INNESTO_IP="))
        .ok_or("INNESTO_IP assente in ~/.config/innesto/network")?
        .trim();
    ip.parse::<std::net::Ipv4Addr>()
        .map_err(|_| "INNESTO_IP non è un indirizzo IPv4 valido")?;
    let token = fs::read_to_string(config.join("token"))?.trim().to_owned();
    let certificate = fs::read_to_string(config.join("cert.pem"))?;
    let host = run(&mut Command::new("hostname"))?;
    let radios = run(&mut Command::new("bluetoothctl").arg("list"))
        .unwrap_or_default()
        .lines()
        .filter_map(|line| line.strip_prefix("Controller "))
        .filter_map(|line| line.split_whitespace().next())
        .filter(|mac| mac.len() == 17)
        .map(|mac| format!("    {}", json_string(mac)))
        .collect::<Vec<_>>()
        .join(",\n");
    let stamp = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)?
        .as_nanos();
    let id = format!("{:x}", Sha256::digest(
        format!("{stamp}-{}", std::process::id()).as_bytes(),
    ));
    let name = format!("profile-{}.json", &id[..8]);
    let path = config.join(&name);
    let json = format!(
        "{{\n  \"name\": {},\n  \"host\": {},\n  \"token\": {},\n  \"certificate\": {},\n  \"radio\": [\n{}\n  ]\n}}\n",
        json_string(&host),
        json_string(ip),
        json_string(&token),
        json_string(&certificate),
        radios,
    );
    let mut options = fs::OpenOptions::new();
    options.write(true).create_new(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        options.mode(0o600);
    }
    use std::io::Write;
    options.open(&path)?.write_all(json.as_bytes())?;
    Command::new("xdg-open").arg(&config).spawn()?;
    Ok(format!(
        "Profilo {name} pronto. Aprilo sul telefono ed elimina le copie dopo l'importazione."
    ))
}

pub fn action(key: &str) -> Result<String> {
    if key == "send" {
        let Some(paths) = rfd::FileDialog::new().pick_files() else {
            return Ok("Invio annullato".into());
        };
        let mut msg = String::new();
        for path in paths {
            msg = send(&path)?
        }
        return Ok(msg);
    }
    if key == "pair" {
        return pair_profile();
    }
    if key == "Ricevuti" || key == "Da inviare" {
        let dir = root().join(key);
        fs::create_dir_all(&dir)?;
        Command::new(if cfg!(windows) {
            "explorer"
        } else if cfg!(target_os = "macos") {
            "open"
        } else {
            "xdg-open"
        })
        .arg(dir)
        .spawn()?;
        return Ok("Cartella aperta".into());
    }
    if key == "hfp" || key == "stop-hfp" {
        return run(Command::new("/usr/bin/python3").args([
            "-c",
            include_str!("../../calls.py"),
            key,
        ]));
    }
    let id = serial()?;
    let args: &[&str] = match key {
        "ring" => &["am", "start", "-n", "it.brusegan.innesto/.Ring"],
        "photo" => &[
            "am",
            "start",
            "-n",
            "it.brusegan.innesto/.Main",
            "-a",
            "it.brusegan.innesto.FOTO",
        ],
        "scan" => &[
            "am",
            "start",
            "-n",
            "it.brusegan.innesto/.Main",
            "-a",
            "it.brusegan.innesto.SCAN",
        ],
        "hotspot" => &["am", "start", "-n", "it.brusegan.innesto/.Hotspot"],
        "alerts" => &["cmd", "statusbar", "expand-notifications"],
        "sms" => &[
            "am",
            "start",
            "-a",
            "android.intent.action.MAIN",
            "-c",
            "android.intent.category.APP_MESSAGING",
        ],
        "dial" => &["am", "start", "-a", "android.intent.action.DIAL"],
        "bluetooth" => &["am", "start", "-a", "android.settings.BLUETOOTH_SETTINGS"],
        _ => &[],
    };
    if !args.is_empty() {
        shell(&id, args)?;
    }
    if matches!(key, "ring" | "photo" | "scan") {
        return Ok("Richiesta inviata al telefono".into());
    }
    let dir = runtime()?;
    let mut cmd = Command::new(binary(&dir, "scrcpy"));
    cmd.current_dir(&dir).env("ADB", binary(&dir, "adb")).args([
        "-s",
        &id,
        "--window-title=Innesto · Telefono",
        "--max-size=1600",
        "--no-audio",
    ]);
    if key == "dark" {
        cmd.args(["--turn-screen-off", "--stay-awake"]);
    }
    let mut child = cmd.spawn()?;
    thread::sleep(std::time::Duration::from_millis(900));
    if child.try_wait()?.is_some() {
        return Err("Impossibile aprire il telefono".into());
    }
    thread::spawn(move || {
        let _ = child.wait();
    });
    Ok("Controllo attivo · Appunti sincronizzati tramite scrcpy".into())
}
