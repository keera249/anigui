use egui::{Color32, CornerRadius, Margin, RichText, Stroke};

// Cinematic Dark Mode Palette (Crunchyroll / Plex / Stremio aesthetic)
// Deep charcoal/slate canvases, crisp 1px borders, single Crimson accent.
pub const BG_CANVAS: Color32 = Color32::from_rgb(11, 13, 18); // #0B0D12
pub const BG_SURFACE: Color32 = Color32::from_rgb(18, 20, 28); // #12141C
pub const BG_ELEVATED: Color32 = Color32::from_rgb(24, 27, 38); // #181B26
pub const BG_HOVER: Color32 = Color32::from_rgb(33, 37, 50); // #212532

pub const BORDER_SUBTLE: Color32 = Color32::from_rgb(36, 40, 54); // #242836
pub const BORDER_STRONG: Color32 = Color32::from_rgb(54, 60, 80); // #363C50

pub const TEXT_PRIMARY: Color32 = Color32::from_rgb(243, 244, 246); // #F3F4F6
pub const TEXT_SECONDARY: Color32 = Color32::from_rgb(156, 163, 175); // #9CA3AF
pub const TEXT_MUTED: Color32 = Color32::from_rgb(107, 114, 128); // #6B7280

pub const ACCENT: Color32 = Color32::from_rgb(225, 29, 72); // #E11D48 Vibrant Crimson
pub const ACCENT_HOVER: Color32 = Color32::from_rgb(244, 63, 94); // #F43F5E
pub const ACCENT_SUBTLE: Color32 = Color32::from_rgb(48, 18, 28);

pub const BADGE_ARABIC: Color32 = Color32::from_rgb(34, 197, 94); // #22C55E
pub const BADGE_WARN: Color32 = Color32::from_rgb(245, 158, 11); // #F59E0B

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

    visuals.selection.bg_fill = ACCENT_SUBTLE;
    visuals.selection.stroke = Stroke::new(1.0, ACCENT);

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

    visuals.widgets.active.bg_fill = ACCENT;
    visuals.widgets.active.bg_stroke = Stroke::new(1.0, ACCENT_HOVER);
    visuals.widgets.active.fg_stroke = Stroke::new(1.0, Color32::WHITE);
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
        .stroke(Stroke::new(1.0, ACCENT))
}

pub fn primary_button(label: impl Into<String>) -> egui::Button<'static> {
    egui::Button::new(
        RichText::new(label.into())
            .color(Color32::WHITE)
            .strong(),
    )
    .fill(ACCENT)
    .stroke(Stroke::new(1.0, ACCENT_HOVER))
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
                .color(ACCENT),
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
    let layout = if rtl {
        egui::Layout::right_to_left(egui::Align::Center)
    } else {
        egui::Layout::left_to_right(egui::Align::Center)
    };
    let opposite = if rtl {
        egui::Layout::left_to_right(egui::Align::Center)
    } else {
        egui::Layout::right_to_left(egui::Align::Center)
    };
    ui.with_layout(layout, |ui| {
        draw_primary(ui);
        ui.with_layout(opposite, draw_secondary);
    });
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
