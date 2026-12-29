#![cfg_attr(target_os = "windows", windows_subsystem = "windows")]

mod clipboard;
mod device;

use dark_light::Mode;
use eframe::egui::*;
use std::{sync::mpsc, thread, time::Duration};

#[derive(Clone, Copy)]
struct Palette {
    bg: Color32,
    sidebar: Color32,
    titlebar: Color32,
    panel: Color32,
    panel_hover: Color32,
    selected: Color32,
    hero: Color32,
    accent: Color32,
    on_accent: Color32,
    muted: Color32,
    text: Color32,
    border: Color32,
    inactive_control: Color32,
}

impl Palette {
    fn for_theme(theme: Theme) -> Self {
        match theme {
            Theme::Dark => Self {
                bg: Color32::from_rgb(12, 24, 28),
                sidebar: Color32::from_rgb(15, 32, 36),
                titlebar: Color32::from_rgb(18, 36, 40),
                panel: Color32::from_rgb(21, 40, 44),
                panel_hover: Color32::from_rgb(31, 62, 65),
                selected: Color32::from_rgb(28, 72, 65),
                hero: Color32::from_rgb(23, 60, 57),
                accent: Color32::from_rgb(126, 232, 198),
                on_accent: Color32::from_rgb(12, 24, 28),
                muted: Color32::from_rgb(164, 189, 190),
                text: Color32::from_rgb(240, 249, 246),
                border: Color32::from_rgb(42, 70, 72),
                inactive_control: Color32::from_rgb(91, 108, 109),
            },
            Theme::Light => Self {
                bg: Color32::from_rgb(243, 247, 245),
                sidebar: Color32::from_rgb(229, 238, 234),
                titlebar: Color32::from_rgb(236, 242, 239),
                panel: Color32::from_rgb(255, 255, 255),
                panel_hover: Color32::from_rgb(225, 238, 233),
                selected: Color32::from_rgb(190, 226, 214),
                hero: Color32::from_rgb(207, 235, 226),
                accent: Color32::from_rgb(0, 137, 105),
                on_accent: Color32::from_rgb(255, 255, 255),
                muted: Color32::from_rgb(83, 105, 101),
                text: Color32::from_rgb(18, 36, 33),
                border: Color32::from_rgb(194, 214, 208),
                inactive_control: Color32::from_rgb(181, 192, 188),
            },
        }
    }
}

type Item = (&'static str, &'static str, &'static str);

const HOME: &[Item] = &[
    ("mirror", "Apri telefono", "Usa mouse e tastiera"),
    ("dark", "Schermo spento", "Controlla senza illuminare"),
    ("send", "Invia file", "Scegli o trascina qui"),
    ("Ricevuti", "File ricevuti", "Apri la cartella sul PC"),
    ("photo", "Scatta una foto", "Usa la fotocamera Android"),
    ("scan", "Scansiona PDF", "Un documento in scala di grigi"),
];
const PHONE: &[Item] = &[
    ("alerts", "Notifiche", "Apri il pannello Android"),
    ("sms", "Messaggi", "Leggi e rispondi"),
    ("dial", "Chiamate", "Apri il tastierino"),
    ("ring", "Fai squillare", "Per ritrovare il telefono"),
    ("hotspot", "Hotspot", "Gestisci la rete mobile"),
    ("bluetooth", "Bluetooth", "Associa il computer"),
];
const FILES: &[Item] = &[
    ("send", "Invia file", "Anche più file alla volta"),
    ("pair", "Associa telefono", "Genera il profilo privato"),
    ("Da inviare", "In attesa", "Gestisci i file disponibili"),
    ("Ricevuti", "File ricevuti", "Foto, documenti e scansioni"),
    (
        "mirror",
        "Appunti condivisi",
        "Copia dal telefono e usa Ctrl+V",
    ),
];
const CALLS: &[Item] = &[
    ("bluetooth", "Associa telefono", "Apri Bluetooth su Android"),
    ("dial", "Telefono", "Gestisci la chiamata"),
    ("hfp", "Audio sul PC", "Usa microfono e altoparlanti"),
    ("stop-hfp", "Ferma audio", "Chiudi il collegamento audio"),
];

struct App {
    page: usize,
    model: Option<String>,
    note: String,
    tx: mpsc::Sender<(bool, String)>,
    rx: mpsc::Receiver<(bool, String)>,
    busy: bool,
    sync: Option<clipboard::Session>,
    system_mode: Mode,
    theme_rx: mpsc::Receiver<Mode>,
}

impl App {
    fn launch(&mut self, key: &'static str) {
        if self.busy {
            return;
        }
        self.busy = true;
        self.note = "Connessione in corso…".into();
        let tx = self.tx.clone();
        thread::spawn(move || {
            let result = if key == "refresh" {
                device::model()
            } else {
                device::action(key)
            };
            let _ = tx.send((
                key == "refresh" && result.is_ok(),
                result.unwrap_or_else(|e| e.to_string()),
            ));
        });
    }

    fn system_theme(&mut self, ctx: &Context) -> Theme {
        while let Ok(mode) = self.theme_rx.try_recv() {
            self.system_mode = mode;
        }
        match self.system_mode {
            Mode::Dark => Theme::Dark,
            Mode::Light => Theme::Light,
            Mode::Unspecified => ctx.system_theme().unwrap_or(Theme::Dark),
        }
    }
}

fn text(p: &Painter, pos: Pos2, s: &str, size: f32, c: Color32) {
    p.text(pos, Align2::LEFT_CENTER, s, FontId::proportional(size), c);
}

fn mark(p: &Painter, x: Pos2, c: Color32) {
    for dy in [-5., 5.] {
        p.rect_stroke(
            Rect::from_center_size(x + vec2(dy, dy), vec2(16., 16.)),
            5,
            Stroke::new(2.5, c),
            StrokeKind::Inside,
        );
    }
}

#[derive(Clone, Copy)]
enum TrafficKind {
    Close,
    Minimize,
    Maximize,
}

fn traffic_light(ui: &mut Ui, color: Color32, kind: TrafficKind) -> Response {
    let (rect, response) = ui.allocate_exact_size(vec2(20., 20.), Sense::click());
    let center = rect.center();
    let painter = ui.painter();

    painter.circle_filled(center, 6.5, color);
    painter.circle_stroke(center, 6.5, Stroke::new(0.8, Color32::from_black_alpha(45)));

    if response.hovered() {
        let stroke = Stroke::new(1.25, Color32::from_black_alpha(165));
        match kind {
            TrafficKind::Close => {
                painter.line_segment([center + vec2(-2.8, -2.8), center + vec2(2.8, 2.8)], stroke);
                painter.line_segment([center + vec2(-2.8, 2.8), center + vec2(2.8, -2.8)], stroke);
            }
            TrafficKind::Minimize => {
                painter.line_segment([center + vec2(-3.1, 0.), center + vec2(3.1, 0.)], stroke);
            }
            TrafficKind::Maximize => {
                painter.line_segment([center + vec2(0., -3.1), center + vec2(0., 3.1)], stroke);
                painter.line_segment([center + vec2(-3.1, 0.), center + vec2(3.1, 0.)], stroke);
            }
        }
    }

    response.on_hover_cursor(CursorIcon::PointingHand)
}

fn window_titlebar(ctx: &Context, palette: Palette) {
    TopBottomPanel::top("window-titlebar")
        .exact_height(34.)
        .resizable(false)
        .frame(Frame::new().fill(palette.titlebar))
        .show(ctx, |ui| {
            let rect = ui.max_rect();
            let mut drag_rect = rect;
            drag_rect.min.x += 72.;
            let drag = ui.interact(
                drag_rect,
                Id::new("window-titlebar-drag"),
                Sense::click_and_drag(),
            );

            if drag.double_clicked() {
                let maximized = ui.input(|i| i.viewport().maximized.unwrap_or(false));
                ui.ctx()
                    .send_viewport_cmd(ViewportCommand::Maximized(!maximized));
            }
            if drag.drag_started_by(PointerButton::Primary) {
                ui.ctx().send_viewport_cmd(ViewportCommand::StartDrag);
            }

            ui.painter().text(
                rect.center(),
                Align2::CENTER_CENTER,
                "Innesto",
                FontId::proportional(13.),
                palette.muted,
            );
            ui.painter().line_segment(
                [rect.left_bottom(), rect.right_bottom()],
                Stroke::new(1., palette.border),
            );

            ui.scope_builder(
                UiBuilder::new()
                    .max_rect(rect)
                    .layout(Layout::left_to_right(Align::Center)),
                |ui| {
                    ui.spacing_mut().item_spacing.x = 0.;
                    ui.add_space(10.);
                    let focused = ui.input(|i| i.viewport().focused.unwrap_or(true));
                    let (close_color, minimize_color, maximize_color) = if focused {
                        (
                            Color32::from_rgb(255, 95, 87),
                            Color32::from_rgb(254, 188, 46),
                            Color32::from_rgb(40, 200, 64),
                        )
                    } else {
                        (
                            palette.inactive_control,
                            palette.inactive_control,
                            palette.inactive_control,
                        )
                    };

                    if traffic_light(ui, close_color, TrafficKind::Close)
                        .on_hover_text("Chiudi")
                        .clicked()
                    {
                        ui.ctx().send_viewport_cmd(ViewportCommand::Close);
                    }
                    if traffic_light(ui, minimize_color, TrafficKind::Minimize)
                        .on_hover_text("Riduci a icona")
                        .clicked()
                    {
                        ui.ctx().send_viewport_cmd(ViewportCommand::Minimized(true));
                    }
                    let maximized = ui.input(|i| i.viewport().maximized.unwrap_or(false));
                    if traffic_light(ui, maximize_color, TrafficKind::Maximize)
                        .on_hover_text(if maximized {
                            "Ripristina"
                        } else {
                            "Ingrandisci"
                        })
                        .clicked()
                    {
                        ui.ctx()
                            .send_viewport_cmd(ViewportCommand::Maximized(!maximized));
                    }
                },
            );
        });
}

fn resize_sensor(ui: &mut Ui, rect: Rect, direction: ResizeDirection, salt: &'static str) {
    let response = ui.interact(rect, ui.id().with(("window-resize", salt)), Sense::drag());
    let cursor = match direction {
        ResizeDirection::North => CursorIcon::ResizeNorth,
        ResizeDirection::South => CursorIcon::ResizeSouth,
        ResizeDirection::East => CursorIcon::ResizeEast,
        ResizeDirection::West => CursorIcon::ResizeWest,
        ResizeDirection::NorthEast => CursorIcon::ResizeNorthEast,
        ResizeDirection::SouthEast => CursorIcon::ResizeSouthEast,
        ResizeDirection::NorthWest => CursorIcon::ResizeNorthWest,
        ResizeDirection::SouthWest => CursorIcon::ResizeSouthWest,
    };
    let response = response.on_hover_cursor(cursor);
    if response.drag_started_by(PointerButton::Primary) {
        ui.ctx()
            .send_viewport_cmd(ViewportCommand::BeginResize(direction));
    }
}

fn window_resize_handles(ctx: &Context) {
    if ctx.input(|i| i.viewport().maximized.unwrap_or(false)) {
        return;
    }

    let screen = ctx.screen_rect();
    Area::new(Id::new("window-resize-handles"))
        .order(Order::Foreground)
        .interactable(false)
        .fixed_pos(screen.min)
        .show(ctx, |ui| {
            let thickness = 6.;
            let corner = 14.;
            let min = screen.min;
            let max = screen.max;

            resize_sensor(
                ui,
                Rect::from_min_max(min, pos2(min.x + corner, min.y + thickness)),
                ResizeDirection::NorthWest,
                "north-west",
            );
            resize_sensor(
                ui,
                Rect::from_min_max(
                    pos2(min.x + corner, min.y),
                    pos2(max.x - corner, min.y + thickness),
                ),
                ResizeDirection::North,
                "north",
            );
            resize_sensor(
                ui,
                Rect::from_min_max(pos2(max.x - corner, min.y), pos2(max.x, min.y + thickness)),
                ResizeDirection::NorthEast,
                "north-east",
            );
            resize_sensor(
                ui,
                Rect::from_min_max(
                    pos2(min.x, min.y + corner),
                    pos2(min.x + thickness, max.y - corner),
                ),
                ResizeDirection::West,
                "west",
            );
            resize_sensor(
                ui,
                Rect::from_min_max(
                    pos2(max.x - thickness, min.y + corner),
                    pos2(max.x, max.y - corner),
                ),
                ResizeDirection::East,
                "east",
            );
            resize_sensor(
                ui,
                Rect::from_min_max(pos2(min.x, max.y - corner), pos2(min.x + corner, max.y)),
                ResizeDirection::SouthWest,
                "south-west",
            );
            resize_sensor(
                ui,
                Rect::from_min_max(
                    pos2(min.x + corner, max.y - thickness),
                    pos2(max.x - corner, max.y),
                ),
                ResizeDirection::South,
                "south",
            );
            resize_sensor(
                ui,
                Rect::from_min_max(pos2(max.x - corner, max.y - corner), max),
                ResizeDirection::SouthEast,
                "south-east",
            );
        });
}

impl eframe::App for App {
    fn update(&mut self, ctx: &Context, _: &mut eframe::Frame) {
        let theme = self.system_theme(ctx);
        ctx.set_theme(theme);
        let palette = Palette::for_theme(theme);

        while let Ok((model, value)) = self.rx.try_recv() {
            self.busy = false;
            if model {
                self.model = Some(value);
                self.note = "Telefono disponibile".into()
            } else {
                self.note = value
            }
        }
        if self.busy {
            ctx.request_repaint_after(Duration::from_millis(100));
        }
        if let Some(sync) = &self.sync {
            ctx.request_repaint_after(Duration::from_millis(500));
            if let Ok(status) = sync.done.try_recv() {
                self.note = status;
                self.sync = None;
            }
        }
        let dropped = ctx.input(|i| i.raw.dropped_files.clone());
        if !self.busy && !dropped.is_empty() {
            let tx = self.tx.clone();
            self.busy = true;
            self.note = "Invio in corso…".into();
            thread::spawn(move || {
                let mut msg = String::new();
                for file in dropped {
                    if let Some(path) = file.path {
                        match device::send(&path) {
                            Ok(s) => msg = s,
                            Err(e) => {
                                msg = e.to_string();
                                break;
                            }
                        }
                    }
                }
                let _ = tx.send((false, msg));
            });
        }

        if !cfg!(target_os = "linux") {
            window_titlebar(ctx, palette);
        }

        SidePanel::left("sidebar")
            .exact_width(197.)
            .resizable(false)
            .frame(Frame::new().fill(palette.sidebar).inner_margin(16))
            .show(ctx, |ui| {
                ui.add_space(16.);
                let (r, _) = ui.allocate_exact_size(vec2(165., 48.), Sense::hover());
                mark(ui.painter(), r.min + vec2(16., 20.), palette.accent);
                text(
                    ui.painter(),
                    r.min + vec2(42., 19.),
                    "Innesto",
                    26.,
                    palette.text,
                );
                ui.add_space(44.);
                for (i, name) in ["Panoramica", "Telefono", "Scambio", "Audio chiamate"]
                    .iter()
                    .enumerate()
                {
                    if i == 3 && !cfg!(target_os = "linux") {
                        continue;
                    }
                    let (r, res) =
                        ui.allocate_exact_size(vec2(ui.available_width(), 45.), Sense::click());
                    if res.clicked() {
                        self.page = i
                    }
                    let sel = self.page == i;
                    if sel || res.hovered() {
                        ui.painter().rect_filled(
                            r,
                            10,
                            if sel { palette.selected } else { palette.panel },
                        );
                    }
                    ui.painter().circle_filled(
                        r.left_center() + vec2(17., 0.),
                        3.5,
                        if sel { palette.accent } else { palette.muted },
                    );
                    text(
                        ui.painter(),
                        r.left_center() + vec2(33., 0.),
                        name,
                        15.,
                        if sel { palette.accent } else { palette.text },
                    );
                    res.on_hover_cursor(CursorIcon::PointingHand);
                    ui.add_space(4.);
                }
                ui.with_layout(Layout::bottom_up(Align::Min), |ui| {
                    ui.add_space(9.);
                    ui.label(
                        RichText::new("Innesto   /   0.2")
                            .color(palette.muted)
                            .size(12.),
                    );
                    if self.sync.is_some() && ui.button("Ferma appunti").clicked() {
                        self.sync = None;
                        self.note = "Appunti disattivati".into();
                    }
                });
            });

        CentralPanel::default()
            .frame(Frame::new().fill(palette.bg).inner_margin(28))
            .show(ctx, |ui| {
                let width = ui.available_width();
                let (head, _) = ui.allocate_exact_size(vec2(width, 51.), Sense::hover());
                text(
                    ui.painter(),
                    head.left_center(),
                    ["Panoramica", "Telefono", "Scambio", "Audio chiamate"][self.page],
                    29.,
                    palette.text,
                );
                ui.add_space(14.);

                let (r, _) = ui.allocate_exact_size(vec2(width, 91.), Sense::hover());
                let p = ui.painter();
                p.rect_filled(r, 16, palette.hero);
                let d = r.min + vec2(36., 45.);
                p.rect_stroke(
                    Rect::from_center_size(d, vec2(24., 41.)),
                    6,
                    Stroke::new(2., palette.accent),
                    StrokeKind::Inside,
                );
                p.line_segment(
                    [d + vec2(-4., 15.), d + vec2(4., 15.)],
                    Stroke::new(2., palette.accent),
                );
                text(
                    p,
                    r.min + vec2(69., 32.),
                    self.model.as_deref().unwrap_or("Telefono Android"),
                    20.,
                    palette.text,
                );
                text(
                    p,
                    r.min + vec2(69., 59.),
                    if self.model.is_some() {
                        "Debug autorizzato"
                    } else {
                        "Verifica il collegamento"
                    },
                    14.,
                    palette.accent,
                );
                let btn = Rect::from_center_size(r.right_center() - vec2(73., 0.), vec2(112., 37.));
                if ui
                    .put(
                        btn,
                        Button::new(
                            RichText::new("Riconnetti")
                                .color(palette.on_accent)
                                .size(14.),
                        )
                        .fill(palette.accent)
                        .corner_radius(10),
                    )
                    .clicked()
                {
                    self.model = None;
                    self.launch("refresh")
                }
                ui.add_space(47.);

                let items = [HOME, PHONE, FILES, CALLS][self.page];
                ui.label(
                    RichText::new(
                        [
                            "ACCESSO RAPIDO",
                            "COMANDI ANDROID",
                            "FILE E APPUNTI",
                            "VIVAVOCE BLUETOOTH",
                        ][self.page],
                    )
                    .color(palette.accent)
                    .size(12.)
                    .strong(),
                );
                ui.add_space(9.);
                for row in items.chunks(2) {
                    ui.horizontal(|ui| {
                        ui.spacing_mut().item_spacing.x = 12.;
                        for &(key, title, desc) in row {
                            if !cfg!(target_os = "linux")
                                && matches!(key, "Ricevuti" | "Da inviare" | "scan" | "photo")
                            {
                                continue;
                            }
                            let (rect, res) =
                                ui.allocate_exact_size(vec2((width - 12.) / 2., 85.), Sense::click());
                            let p = ui.painter().with_clip_rect(rect);
                            p.rect_filled(
                                rect,
                                14,
                                if res.hovered() {
                                    palette.panel_hover
                                } else {
                                    palette.panel
                                },
                            );
                            text(&p, rect.min + vec2(17., 28.), title, 17., palette.text);
                            text(&p, rect.min + vec2(17., 56.), desc, 13.5, palette.muted);
                            text(&p, rect.right_top() + vec2(-31., 27.), "↗", 19., palette.accent);
                            if res.clicked() {
                                self.launch(key)
                            }
                            res.on_hover_cursor(CursorIcon::PointingHand);
                        }
                    });
                    ui.add_space(8.);
                }

                if self.page == 1 && cfg!(target_os = "linux") {
                    let flag = device::root().join("auto-hotspot");
                    let mut active = flag.exists();
                    if ui
                        .checkbox(&mut active, "Richiedi hotspot via USB dopo 30 secondi senza rete")
                        .changed()
                    {
                        let result = if active {
                            std::fs::write(flag, b"enabled")
                        } else {
                            std::fs::remove_file(flag)
                        };
                        self.note = if result.is_err() {
                            "Impostazione non salvata"
                        } else if active {
                            "Abilita anche Hotspot personale in Scambio su Android."
                        } else {
                            "Hotspot automatico disattivato"
                        }
                        .into();
                    }
                }
                if self.page == 2 {
                    ui.add_space(8.);
                    ui.label(
                        RichText::new("Appunti in background")
                            .color(palette.text)
                            .size(18.),
                    );
                    ui.label(
                        RichText::new(
                            "Sincronizza il nuovo testo per 15 minuti, anche con Innesto ridotto. Può includere password e codici. Usa solo dispositivi fidati.",
                        )
                        .color(palette.muted),
                    );
                    if self.sync.is_none() && ui.button("Attiva per 15 minuti").clicked() {
                        self.sync = Some(clipboard::start());
                        self.note = "Avvio sessione appunti…".into();
                    }
                }
                if self.page == 3 {
                    ui.label(
                        RichText::new(
                            "Associa Android al PC e seleziona il PC come uscita nella chiamata. Usa cuffie per evitare il ritorno audio.",
                        )
                        .color(palette.muted),
                    );
                }
                ui.add_space(10.);
                ui.separator();
                ui.add_space(8.);
                ui.horizontal_wrapped(|ui| {
                    if self.busy {
                        ui.spinner();
                    }
                    ui.label(RichText::new(&self.note).size(14.).color(palette.muted));
                });
            });

        if !cfg!(target_os = "linux") {
            window_resize_handles(ctx);
        }
    }
}

fn main() -> eframe::Result {
    if cfg!(target_os = "linux") {
        if let Some(key) = std::env::args().nth(1) {
            if key == "--monitor" {
                device::monitor_network();
                return Ok(());
            }
            if key == "--clipboard" {
                let session = clipboard::start();
                let (tx, rx) = mpsc::channel();
                thread::spawn(move || {
                    let _ = std::io::stdin().read_line(&mut String::new());
                    let _ = tx.send(());
                });
                while rx.try_recv().is_err() {
                    match session.done.recv_timeout(Duration::from_millis(250)) {
                        Ok(msg) => {
                            println!("{msg}");
                            break;
                        }
                        Err(mpsc::RecvTimeoutError::Disconnected) => break,
                        _ => (),
                    }
                }
                drop(session);
                thread::sleep(Duration::from_millis(500));
                return Ok(());
            }
            if let Some(action) = key.strip_prefix("--action=") {
                let result = if action == "model" {
                    device::model()
                } else {
                    device::action(action)
                };
                match result {
                    Ok(msg) => println!("{msg}"),
                    Err(e) => {
                        eprintln!("{e}");
                        std::process::exit(1);
                    }
                }
                return Ok(());
            }
        }
        thread::spawn(device::monitor_network);
    }
    let opts = eframe::NativeOptions {
        viewport: ViewportBuilder::default()
            .with_inner_size([895., 672.])
            .with_min_inner_size([785., 654.])
            .with_decorations(cfg!(target_os = "linux")),
        ..Default::default()
    };
    eframe::run_native(
        "Innesto",
        opts,
        Box::new(|cc| {
            cc.egui_ctx.set_theme(ThemePreference::System);
            let (tx, rx) = mpsc::channel();
            let (theme_tx, theme_rx) = mpsc::channel();
            let theme_ctx = cc.egui_ctx.clone();
            thread::spawn(move || {
                if let Ok(watcher) = dark_light::subscribe() {
                    for mode in watcher.iter() {
                        if theme_tx.send(mode).is_err() {
                            break;
                        }
                        theme_ctx.request_repaint();
                    }
                }
            });
            let mut app = App {
                page: 0,
                model: None,
                note: String::new(),
                tx,
                rx,
                busy: false,
                sync: None,
                system_mode: dark_light::detect().unwrap_or(Mode::Unspecified),
                theme_rx,
            };
            app.launch("refresh");
            Ok(Box::new(app))
        }),
    )
}
