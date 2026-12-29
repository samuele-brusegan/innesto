//! Clipboard channel for the bundled scrcpy 5.2 server. No audio or video.
use crate::device::{self, Result};
use std::{
    io::{Read, Write},
    net::TcpStream,
    process::Child,
    sync::mpsc,
    thread,
    time::{Duration, Instant},
};
pub struct Session {
    pub done: mpsc::Receiver<String>,
    _stop: mpsc::Sender<()>,
}
struct Channel {
    id: String,
    port: String,
    process: Option<Child>,
}
impl Drop for Channel {
    fn drop(&mut self) {
        if let Some(p) = self.process.as_mut() {
            let _ = p.kill();
            let _ = p.wait();
        }
        if self.port.is_empty() {
            return;
        }
        if let Ok(mut adb) = device::adb() {
            let _ = adb
                .args([
                    "-s",
                    &self.id,
                    "forward",
                    "--remove",
                    &format!("tcp:{}", self.port),
                ])
                .output();
        }
    }
}
pub fn start() -> Session {
    let (tx, done) = mpsc::channel();
    let (_stop, stop) = mpsc::channel();
    thread::spawn(move || {
        let result = device::serial().and_then(|id| sync(id, stop));
        let _ = tx.send(
            result
                .map(|_| "Sessione appunti terminata".to_string())
                .unwrap_or_else(|e| format!("Appunti non disponibili · {e}")),
        );
    });
    Session { done, _stop }
}
fn connect(id: String) -> Result<(Channel, TcpStream)> {
    let scid = format!(
        "{:08x}",
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)?
            .subsec_nanos()
    );
    let path = format!("/data/local/tmp/innesto-{scid}.jar");
    let source = device::runtime()?.join("scrcpy-server");
    if !device::adb()?
        .args(["-s", &id, "push"])
        .arg(source)
        .arg(&path)
        .output()?
        .status
        .success()
    {
        return Err("Connessione Android assente".into());
    }
    let result = device::adb()?
        .args([
            "-s",
            &id,
            "forward",
            "tcp:0",
            &format!("localabstract:scrcpy_{scid}"),
        ])
        .output()?;
    if !result.status.success() {
        return Err("Canale ADB non disponibile".into());
    }
    let port = String::from_utf8(result.stdout)?.trim().to_owned();
    let mut channel = Channel {
        id,
        port,
        process: None,
    };
    channel.process = Some(
        device::adb()?
            .args([
                "-s",
                &channel.id,
                "shell",
                &format!("CLASSPATH={path}"),
                "app_process",
                "/",
                "com.genymobile.scrcpy.Server",
                "5.2",
                &format!("scid={scid}"),
                "video=false",
                "audio=false",
                "control=true",
                "tunnel_forward=true",
                "send_device_meta=false",
                "power_on=false",
                "cleanup=false",
            ])
            .spawn()?,
    );
    for _ in 0..40 {
        thread::sleep(Duration::from_millis(120));
        if let Ok(mut s) = TcpStream::connect(("127.0.0.1", channel.port.parse::<u16>()?)) {
            s.set_read_timeout(Some(Duration::from_millis(500)))?;
            let mut hello = [0u8; 1];
            if s.read_exact(&mut hello).is_ok() && hello == [0] {
                s.set_read_timeout(None)?;
                s.set_write_timeout(Some(Duration::from_secs(2)))?;
                let _ = device::adb()?
                    .args([
                        "-s",
                        &channel.id,
                        "forward",
                        "--remove",
                        &format!("tcp:{}", channel.port),
                    ])
                    .output();
                let _ = device::adb()?
                    .args(["-s", &channel.id, "shell", "rm", &path])
                    .output();
                channel.port.clear();
                return Ok((channel, s));
            }
        }
    }
    Err("Il telefono non risponde".into())
}
fn send(stream: &mut TcpStream, text: &str) -> Result<()> {
    let mut packet = vec![9, 0, 0, 0, 0, 0, 0, 0, 0, 0];
    packet.extend_from_slice(&(text.len() as u32).to_be_bytes());
    packet.extend_from_slice(text.as_bytes());
    stream.write_all(&packet)?;
    Ok(())
}
fn receive(s: &mut TcpStream) -> Result<String> {
    let mut kind = [0];
    s.read_exact(&mut kind)?;
    if kind != [0] {
        return Err("Messaggio appunti inatteso".into());
    }
    let mut len = [0; 4];
    s.read_exact(&mut len)?;
    let n = u32::from_be_bytes(len) as usize;
    if n > 262144 {
        return Err("Testo troppo lungo".into());
    }
    let mut bytes = vec![0; n];
    s.read_exact(&mut bytes)?;
    Ok(String::from_utf8(bytes)?)
}
fn sync(id: String, stop: mpsc::Receiver<()>) -> Result<()> {
    let (_channel, mut stream) = connect(id)?;
    let mut input = stream.try_clone()?;
    let (tx, rx) = mpsc::sync_channel(4);
    thread::spawn(move || {
        while let Ok(text) = receive(&mut input) {
            if tx.send(text).is_err() {
                break;
            }
        }
    });
    let mut board = arboard::Clipboard::new()?;
    let mut last = board.get_text().unwrap_or_default();
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(900)
        && matches!(stop.try_recv(), Err(mpsc::TryRecvError::Empty))
    {
        match rx.recv_timeout(Duration::from_millis(400)) {
            Ok(text) => {
                if text != last && !text.is_empty() && text.len() <= 65536 {
                    board.set_text(text.clone())?;
                    last = text;
                }
            }
            Err(mpsc::RecvTimeoutError::Disconnected) => {
                return Err("Collegamento interrotto".into());
            }
            Err(mpsc::RecvTimeoutError::Timeout) => {
                if let Ok(text) = board.get_text()
                    && text != last
                    && !text.is_empty()
                    && text.len() <= 65536
                {
                    send(&mut stream, &text)?;
                    last = text;
                }
            }
        }
    }
    stream.shutdown(std::net::Shutdown::Both)?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    #[ignore = "requires a dedicated Android emulator with two isolated channels"]
    fn emulator_clipboard() -> Result<()> {
        assert_eq!(
            std::env::var("INNESTO_ISOLATED_CLIPBOARD").as_deref(),
            Ok("1")
        );
        let mut board = arboard::Clipboard::new()?;
        let (stop, rx) = mpsc::channel();
        let serial = std::env::var("INNESTO_TEST_EMULATOR").unwrap_or_else(|_| "emulator-5582".into());
        assert!(serial.starts_with("emulator-"));
        let target = serial.clone();
        let session = thread::spawn(move || sync(target, rx).map_err(|e| e.to_string()));
        thread::sleep(Duration::from_secs(2));
        let (_b, mut b) = connect(serial)?;

        b.set_read_timeout(Some(Duration::from_secs(4)))?;
        let t = format!("Innesto · {:?}", Instant::now());
        board.set_text(t.clone())?;
        assert_eq!(receive(&mut b)?, t);
        let t = format!("Risposta · {:?}", Instant::now());
        send(&mut b, &t)?;
        thread::sleep(Duration::from_secs(1));
        assert_eq!(board.get_text()?, t);
        drop(stop);
        session.join().unwrap().unwrap();
        Ok(())
    }
}
