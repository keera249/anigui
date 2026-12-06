use egui::{Color32, ColorImage, CornerRadius, Margin, RichText, Sense, Stroke, StrokeKind, TextureHandle, Vec2};
use serde::{Deserialize, Serialize};
use std::sync::atomic::{AtomicU8, Ordering};

// Cinematic Dark Mode Palette (Crunchyroll / Plex / Stremio aesthetic)
// Deep charcoal/slate canvases, crisp 1px borders, dynamic accent theme.
pub const BG_CANVAS: Color32 = Color32::from_rgb(11, 13, 18); // #0B0D12
pub const BG_SURFACE: Color32 = Color32::from_rgb(18, 20, 28); // #12141C
pub const BG_ELEVATED: Color32 = Color32::from_rgb(24, 27, 38); // #181B26
pub const BG_HOVER: Color32 = Color32::from_rgb(33, 37, 50); // #212532

pub const BORDER_SUBTLE: Color32 = Color32::from_rgb(36, 40, 54); // #242836
pub const BORDER_STRONG: Color32 = Color32::from_rgb(54, 60, 80); // #363C50

pub const TEXT_PRIMARY: Color32 = Color32::from_rgb(243, 244, 246); // #F3F4F6
pub const TEXT_SECONDARY: Color32 = Color32::from_rgb(156, 163, 175); // #9CA3AF
pub const TEXT_MUTED: Color32 = Color32::from_rgb(107, 114, 128); // #6B7280

pub const BADGE_ARABIC: Color32 = Color32::from_rgb(34, 197, 94); // #22C55E
pub const BADGE_WARN: Color32 = Color32::from_rgb(245, 158, 11); // #F59E0B

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum AppTheme {
    #[default]
    Crimson,
    Cyan,
    Purple,
    Gold,
    Emerald,
}

impl AppTheme {
    pub const ALL: [AppTheme; 5] = [
        AppTheme::Crimson,
        AppTheme::Cyan,
        AppTheme::Purple,
        AppTheme::Gold,
        AppTheme::Emerald,
    ];

    pub fn id(self) -> &'static str {
        match self {
            AppTheme::Crimson => "crimson",
            AppTheme::Cyan => "cyan",
            AppTheme::Purple => "purple",
            AppTheme::Gold => "gold",
            AppTheme::Emerald => "emerald",
        }
    }

    pub fn i18n_key(self) -> &'static str {
        match self {
            AppTheme::Crimson => "theme.crimson",
            AppTheme::Cyan => "theme.cyan",
            AppTheme::Purple => "theme.purple",
            AppTheme::Gold => "theme.gold",
            AppTheme::Emerald => "theme.emerald",
        }
    }

    pub fn primary_accent(self) -> Color32 {
        match self {
            AppTheme::Crimson => Color32::from_rgb(229, 9, 20),   // #E50914
            AppTheme::Cyan => Color32::from_rgb(0, 229, 255),     // #00E5FF
            AppTheme::Purple => Color32::from_rgb(168, 85, 247),  // #A855F7
            AppTheme::Gold => Color32::from_rgb(245, 158, 11),    // #F59E0B
            AppTheme::Emerald => Color32::from_rgb(16, 185, 129), // #10B981
        }
    }

    pub fn accent_hover(self) -> Color32 {
        match self {
            AppTheme::Crimson => Color32::from_rgb(255, 59, 69),  // #FF3B45
            AppTheme::Cyan => Color32::from_rgb(92, 242, 255),    // #5CF2FF
            AppTheme::Purple => Color32::from_rgb(192, 132, 252), // #C084FC
            AppTheme::Gold => Color32::from_rgb(251, 191, 36),    // #FBBF24
            AppTheme::Emerald => Color32::from_rgb(52, 211, 153), // #34D399
        }
    }

    pub fn accent_subtle(self) -> Color32 {
        match self {
            AppTheme::Crimson => Color32::from_rgb(51, 17, 21), // #331115
            AppTheme::Cyan => Color32::from_rgb(13, 43, 51),    // #0D2B33
            AppTheme::Purple => Color32::from_rgb(40, 22, 58),  // #28163A
            AppTheme::Gold => Color32::from_rgb(51, 35, 10),    // #33230A
            AppTheme::Emerald => Color32::from_rgb(12, 46, 36), // #0C2E24
        }
    }

    pub fn soft_tint(self) -> Color32 {
        let c = self.primary_accent();
        Color32::from_rgba_unmultiplied(c.r(), c.g(), c.b(), 42)
    }

    pub fn on_accent(self) -> Color32 {
        match self {
            AppTheme::Crimson | AppTheme::Purple => Color32::WHITE,
            AppTheme::Cyan => Color32::from_rgb(6, 19, 24),   // #061318
            AppTheme::Gold => Color32::from_rgb(20, 13, 2),   // #140D02
            AppTheme::Emerald => Color32::from_rgb(4, 26, 18), // #041A12
        }
    }

    pub fn logo_png_bytes(self) -> &'static [u8] {
        match self {
            AppTheme::Crimson => include_bytes!("../assets/ema_logo_crimson.png"),
            AppTheme::Cyan => include_bytes!("../assets/ema_logo_cyan.png"),
            AppTheme::Purple => include_bytes!("../assets/ema_logo_purple.png"),
            AppTheme::Gold => include_bytes!("../assets/ema_logo_gold.png"),
            AppTheme::Emerald => include_bytes!("../assets/ema_logo_emerald.png"),
        }
    }

    fn to_u8(self) -> u8 {
        match self {
            AppTheme::Crimson => 0,
            AppTheme::Cyan => 1,
            AppTheme::Purple => 2,
            AppTheme::Gold => 3,
            AppTheme::Emerald => 4,
        }
    }

    fn from_u8(v: u8) -> Self {
        match v {
            1 => AppTheme::Cyan,
            2 => AppTheme::Purple,
            3 => AppTheme::Gold,
            4 => AppTheme::Emerald,
            _ => AppTheme::Crimson,
        }
    }
}

static ACTIVE_THEME: AtomicU8 = AtomicU8::new(0);

pub fn active_theme() -> AppTheme {
    AppTheme::from_u8(ACTIVE_THEME.load(Ordering::Relaxed))
}

pub fn set_active_theme(theme: AppTheme) {
    ACTIVE_THEME.store(theme.to_u8(), Ordering::Relaxed);
}

pub fn accent() -> Color32 {
    active_theme().primary_accent()
}

pub fn accent_hover() -> Color32 {
    active_theme().accent_hover()
}

pub fn accent_subtle() -> Color32 {
    active_theme().accent_subtle()
}

pub fn accent_soft_tint() -> Color32 {
    active_theme().soft_tint()
}

pub fn on_accent() -> Color32 {
    active_theme().on_accent()
}

pub fn draw_ema_brand_logo(ui: &mut egui::Ui, theme: AppTheme, size: f32) {
    let tex_id = ui.make_persistent_id(("ema_brand_logo_tex", theme.id()));
    let tex: Option<TextureHandle> = ui
        .ctx()
        .data(|d| d.get_temp::<TextureHandle>(tex_id))
        .or_else(|| {
            let img = image::load_from_memory(theme.logo_png_bytes()).ok()?.to_rgba8();
            let (w, h) = img.dimensions();
            let color_img =
                ColorImage::from_rgba_unmultiplied([w as usize, h as usize], img.as_raw());
            let handle = ui.ctx().load_texture(
                format!("ema_brand_logo_{}", theme.id()),
                color_img,
                egui::TextureOptions::LINEAR,
            );
            ui.ctx().data_mut(|d| d.insert_temp(tex_id, handle.clone()));
            Some(handle)
        });

    let (rect, _) = ui.allocate_exact_size(Vec2::splat(size), Sense::hover());
    let rounding = CornerRadius::same((size * 0.25).round().clamp(4.0, 12.0) as u8);
    if let Some(handle) = tex {
        ui.painter().image(
            handle.id(),
            rect,
            egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
            Color32::WHITE,
        );
    } else {
        ui.painter().rect_filled(rect, rounding, theme.primary_accent());
    }
    let c = theme.primary_accent();
    ui.painter().rect_stroke(
        rect,
        rounding,
        Stroke::new(1.0, Color32::from_rgba_unmultiplied(c.r(), c.g(), c.b(), 122)),
        StrokeKind::Inside,
    );
}

pub fn apply_cinematic_theme(ctx: &egui::Context) {
    ctx.set_theme(egui::Theme::Dark);
    let mut style = (*ctx.style_of(egui::Theme::Dark)).clone();
    style.spacing.item_spacing = egui::vec2(8.0, 8.0);
    style.spacing.button_padding = egui::vec2(10.0, 6.0);

    let mut visuals = egui::Visuals::dark();
    visuals.panel_fill = BG_CANVAS;
    visuals.window_fill = BG_SURFACE;
    visuals.extreme_bg_color = Color32::from_rgb(8, 9, 13);
    visuals.faint_bg_color = BG_ELEVATED;

    visuals.selection.bg_fill = accent_subtle();
    visuals.selection.stroke = Stroke::new(1.0, accent());

    visuals.widgets.noninteractive.bg_fill = BG_SURFACE;
    visuals.widgets.noninteractive.bg_stroke = Stroke::new(1.0, BORDER_SUBTLE);
    visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0, TEXT_SECONDARY);
    visuals.widgets.noninteractive.corner_radius = CornerRadius::same(6);

    visuals.widgets.inactive.bg_fill = BG_ELEVATED;
    visuals.widgets.inactive.bg_stroke = Stroke::new(1.0, BORDER_SUBTLE);
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.0, TEXT_PRIMARY);
    visuals.widgets.inactive.corner_radius = CornerRadius::same(6);

    visuals.widgets.hovered.bg_fill = BG_HOVER;
    visuals.widgets.hovered.bg_stroke = Stroke::new(1.0, BORDER_STRONG);
    visuals.widgets.hovered.fg_stroke = Stroke::new(1.0, Color32::WHITE);
    visuals.widgets.hovered.corner_radius = CornerRadius::same(6);

    visuals.widgets.active.bg_fill = accent();
    visuals.widgets.active.bg_stroke = Stroke::new(1.0, accent_hover());
    visuals.widgets.active.fg_stroke = Stroke::new(1.0, on_accent());
    visuals.widgets.active.corner_radius = CornerRadius::same(6);

    style.visuals = visuals;
    ctx.set_style_of(egui::Theme::Dark, style);
}

pub fn surface_card() -> egui::Frame {
    egui::Frame::NONE
        .fill(BG_SURFACE)
        .corner_radius(CornerRadius::same(8))
        .inner_margin(Margin::symmetric(14, 12))
        .stroke(Stroke::new(1.0, BORDER_SUBTLE))
}

pub fn active_card() -> egui::Frame {
    egui::Frame::NONE
        .fill(BG_SURFACE)
        .corner_radius(CornerRadius::same(8))
        .inner_margin(Margin::symmetric(14, 12))
        .stroke(Stroke::new(1.0, accent()))
}

pub fn primary_button(label: impl Into<String>) -> egui::Button<'static> {
    egui::Button::new(
        RichText::new(label.into())
            .color(on_accent())
            .strong(),
    )
    .fill(accent())
    .stroke(Stroke::new(1.0, accent_hover()))
    .corner_radius(CornerRadius::same(6))
}

pub fn secondary_button(label: impl Into<String>) -> egui::Button<'static> {
    egui::Button::new(RichText::new(label.into()).color(TEXT_PRIMARY))
        .fill(BG_ELEVATED)
        .stroke(Stroke::new(1.0, BORDER_SUBTLE))
        .corner_radius(CornerRadius::same(6))
}

pub fn pill_badge(ui: &mut egui::Ui, text: &str, fg: Color32, bg: Color32) {
    egui::Frame::NONE
        .fill(bg)
        .corner_radius(CornerRadius::same(4))
        .inner_margin(Margin::symmetric(7, 2))
        .stroke(Stroke::new(1.0, Color32::from_rgba_unmultiplied(fg.r(), fg.g(), fg.b(), 80)))
        .show(ui, |ui| {
            ui.label(RichText::new(text).size(11.0).strong().color(fg));
        });
}

pub fn section_title(ui: &mut egui::Ui, kicker: &str, title: &str) {
    section_title_dir(ui, false, kicker, title);
}

pub fn section_title_dir(ui: &mut egui::Ui, rtl: bool, kicker: &str, title: &str) {
    let align = if rtl { egui::Align::Max } else { egui::Align::Min };
    ui.with_layout(egui::Layout::top_down(align), |ui| {
        ui.label(
            RichText::new(kicker)
                .size(10.5)
                .strong()
                .color(accent()),
        );
        ui.label(
            RichText::new(title)
                .size(20.0)
                .strong()
                .color(TEXT_PRIMARY),
        );
    });
}

/// Renders a directional header row: in LTR, title on left and actions on right;
/// in RTL, title on right and actions on left.
pub fn header_row_dir(
    ui: &mut egui::Ui,
    rtl: bool,
    draw_primary: impl FnOnce(&mut egui::Ui),
    draw_secondary: impl FnOnce(&mut egui::Ui),
) {
    if rtl {
        egui::Sides::new().show(ui, draw_secondary, draw_primary);
    } else {
        egui::Sides::new().show(ui, draw_primary, draw_secondary);
    }
}

/// Computes `(columns, inner_card_width)` so multi-column card grids fit `avail_w`
/// cleanly at any window or monitor size without horizontal clipping.
pub fn responsive_grid_metrics(
    avail_w: f32,
    min_inner_w: f32,
    max_inner_w: f32,
    chrome_w: f32,
    gap: f32,
) -> (usize, f32) {
    let w = avail_w.max(min_inner_w + chrome_w);
    let min_outer = min_inner_w + chrome_w;
    let cols = ((w + gap) / (min_outer + gap)).floor().max(1.0) as usize;
    let outer_w = (w - gap * (cols.saturating_sub(1) as f32)) / cols as f32;
    let inner_w = (outer_w - chrome_w).clamp(min_inner_w, max_inner_w);
    (cols, inner_w.floor())
}
