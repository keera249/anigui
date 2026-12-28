use egui::{Color32, ColorImage, CornerRadius, Margin, Pos2, Rect, RichText, Sense, Stroke, StrokeKind, TextureHandle, TextureId, Vec2};
use serde::{Deserialize, Serialize};
use std::sync::atomic::{AtomicBool, AtomicU8, Ordering};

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

pub const RADIUS_XS: u8 = 4; // badges, checkboxes, micro bars, skeleton text bars
pub const RADIUS_SM: u8 = 6; // buttons, inputs, icon buttons, nav items, dropdown rows
pub const RADIUS_MD: u8 = 8; // cards, posters, search bar, episode tiles, filter chips
pub const RADIUS_LG: u8 = 10; // modals, hero/section panels, nav capsule, autocomplete dropdown

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum AppTheme {
    #[default]
    #[serde(alias = "black")]
    Obsidian,
    Crimson,
    Cyan,
    Purple,
    Gold,
    Emerald,
}

impl AppTheme {
    pub const ALL: [AppTheme; 6] = [
        AppTheme::Obsidian,
        AppTheme::Crimson,
        AppTheme::Cyan,
        AppTheme::Purple,
        AppTheme::Gold,
        AppTheme::Emerald,
    ];

    pub fn is_oled_black(self) -> bool {
        matches!(self, AppTheme::Obsidian)
    }

    pub fn id(self) -> &'static str {
        match self {
            AppTheme::Obsidian => "obsidian",
            AppTheme::Crimson => "crimson",
            AppTheme::Cyan => "cyan",
            AppTheme::Purple => "purple",
            AppTheme::Gold => "gold",
            AppTheme::Emerald => "emerald",
        }
    }

    pub fn i18n_key(self) -> &'static str {
        match self {
            AppTheme::Obsidian => "theme.obsidian",
            AppTheme::Crimson => "theme.crimson",
            AppTheme::Cyan => "theme.cyan",
            AppTheme::Purple => "theme.purple",
            AppTheme::Gold => "theme.gold",
            AppTheme::Emerald => "theme.emerald",
        }
    }

    pub fn primary_accent(self) -> Color32 {
        match self {
            AppTheme::Obsidian => Color32::from_rgb(255, 255, 255), // #FFFFFF Platinum White
            AppTheme::Crimson => Color32::from_rgb(229, 9, 20),     // #E50914
            AppTheme::Cyan => Color32::from_rgb(0, 229, 255),       // #00E5FF
            AppTheme::Purple => Color32::from_rgb(168, 85, 247),    // #A855F7
            AppTheme::Gold => Color32::from_rgb(245, 158, 11),      // #F59E0B
            AppTheme::Emerald => Color32::from_rgb(16, 185, 129),   // #10B981
        }
    }

    pub fn accent_hover(self) -> Color32 {
        match self {
            AppTheme::Obsidian => Color32::from_rgb(228, 228, 231), // #E4E4E7 Platinum Silver
            AppTheme::Crimson => Color32::from_rgb(255, 59, 69),    // #FF3B45
            AppTheme::Cyan => Color32::from_rgb(92, 242, 255),      // #5CF2FF
            AppTheme::Purple => Color32::from_rgb(192, 132, 252),   // #C084FC
            AppTheme::Gold => Color32::from_rgb(251, 191, 36),      // #FBBF24
            AppTheme::Emerald => Color32::from_rgb(52, 211, 153),   // #34D399
        }
    }

    pub fn accent_subtle(self) -> Color32 {
        match self {
            AppTheme::Obsidian => Color32::from_rgb(24, 24, 29),  // #18181D
            AppTheme::Crimson => Color32::from_rgb(51, 17, 21),   // #331115
            AppTheme::Cyan => Color32::from_rgb(13, 43, 51),      // #0D2B33
            AppTheme::Purple => Color32::from_rgb(40, 22, 58),    // #28163A
            AppTheme::Gold => Color32::from_rgb(51, 35, 10),      // #33230A
            AppTheme::Emerald => Color32::from_rgb(12, 46, 36),   // #0C2E24
        }
    }

    pub fn soft_tint(self) -> Color32 {
        if self.is_oled_black() {
            return Color32::from_rgba_unmultiplied(255, 255, 255, 24);
        }
        let c = self.primary_accent();
        Color32::from_rgba_unmultiplied(c.r(), c.g(), c.b(), 42)
    }

    pub fn on_accent(self) -> Color32 {
        match self {
            AppTheme::Obsidian => Color32::from_rgb(9, 9, 11), // #09090B dark ink
            AppTheme::Crimson | AppTheme::Purple => Color32::WHITE,
            AppTheme::Cyan => Color32::from_rgb(6, 19, 24),    // #061318
            AppTheme::Gold => Color32::from_rgb(20, 13, 2),    // #140D02
            AppTheme::Emerald => Color32::from_rgb(4, 26, 18), // #041A12
        }
    }

    pub fn ep_watched_border(self) -> Color32 {
        match self {
            AppTheme::Obsidian => Color32::from_rgba_unmultiplied(16, 185, 129, 97),
            AppTheme::Crimson => Color32::from_rgba_unmultiplied(244, 63, 94, 102),
            AppTheme::Cyan => Color32::from_rgba_unmultiplied(0, 229, 255, 97),
            AppTheme::Purple => Color32::from_rgba_unmultiplied(168, 85, 247, 107),
            AppTheme::Gold => Color32::from_rgba_unmultiplied(245, 158, 11, 102),
            AppTheme::Emerald => Color32::from_rgba_unmultiplied(52, 211, 153, 107),
        }
    }

    pub fn ep_watched_bg(self) -> Color32 {
        match self {
            AppTheme::Obsidian => Color32::from_rgba_unmultiplied(16, 185, 129, 20),
            AppTheme::Crimson => Color32::from_rgba_unmultiplied(229, 9, 20, 23),
            AppTheme::Cyan => Color32::from_rgba_unmultiplied(0, 229, 255, 23),
            AppTheme::Purple => Color32::from_rgba_unmultiplied(168, 85, 247, 26),
            AppTheme::Gold => Color32::from_rgba_unmultiplied(245, 158, 11, 23),
            AppTheme::Emerald => Color32::from_rgba_unmultiplied(16, 185, 129, 26),
        }
    }

    pub fn ep_watched_accent(self) -> Color32 {
        match self {
            AppTheme::Obsidian => Color32::from_rgb(16, 185, 129),  // #10B981
            AppTheme::Crimson => Color32::from_rgb(251, 113, 133),  // #FB7185
            AppTheme::Cyan => Color32::from_rgb(34, 211, 238),      // #22D3EE
            AppTheme::Purple => Color32::from_rgb(192, 132, 252),   // #C084FC
            AppTheme::Gold => Color32::from_rgb(251, 191, 36),      // #FBBF24
            AppTheme::Emerald => Color32::from_rgb(52, 211, 153),   // #34D399
        }
    }

    pub fn ep_progress_bar(self) -> Color32 {
        match self {
            AppTheme::Obsidian => Color32::from_rgb(228, 228, 231), // #E4E4E7
            AppTheme::Crimson => Color32::from_rgb(255, 59, 69),    // #FF3B45
            AppTheme::Cyan => Color32::from_rgb(92, 242, 255),      // #5CF2FF
            AppTheme::Purple => Color32::from_rgb(216, 180, 254),   // #D8B4FE
            AppTheme::Gold => Color32::from_rgb(252, 211, 77),      // #FCD34D
            AppTheme::Emerald => Color32::from_rgb(110, 231, 183),  // #6EE7B7
        }
    }

    pub fn ep_next_border(self) -> Color32 {
        match self {
            AppTheme::Obsidian => Color32::from_rgba_unmultiplied(255, 255, 255, 184),
            AppTheme::Crimson => Color32::from_rgba_unmultiplied(255, 107, 114, 199),
            AppTheme::Cyan => Color32::from_rgba_unmultiplied(92, 242, 255, 199),
            AppTheme::Purple => Color32::from_rgba_unmultiplied(192, 132, 252, 204),
            AppTheme::Gold => Color32::from_rgba_unmultiplied(251, 191, 36, 199),
            AppTheme::Emerald => Color32::from_rgba_unmultiplied(110, 231, 183, 204),
        }
    }

    pub fn logo_png_bytes(self) -> &'static [u8] {
        match self {
            AppTheme::Obsidian => include_bytes!("../assets/ema_logo_obsidian.png"),
            AppTheme::Crimson => include_bytes!("../assets/ema_logo_crimson.png"),
            AppTheme::Cyan => include_bytes!("../assets/ema_logo_cyan.png"),
            AppTheme::Purple => include_bytes!("../assets/ema_logo_purple.png"),
            AppTheme::Gold => include_bytes!("../assets/ema_logo_gold.png"),
            AppTheme::Emerald => include_bytes!("../assets/ema_logo_emerald.png"),
        }
    }

    #[cfg_attr(not(target_os = "windows"), allow(dead_code))]
    pub fn icon_ico_bytes(self) -> &'static [u8] {
        match self {
            AppTheme::Obsidian => include_bytes!("../assets/e-ma-obsidian.ico"),
            AppTheme::Crimson => include_bytes!("../assets/e-ma-crimson.ico"),
            AppTheme::Cyan => include_bytes!("../assets/e-ma-cyan.ico"),
            AppTheme::Purple => include_bytes!("../assets/e-ma-purple.ico"),
            AppTheme::Gold => include_bytes!("../assets/e-ma-gold.ico"),
            AppTheme::Emerald => include_bytes!("../assets/e-ma-emerald.ico"),
        }
    }

    fn to_u8(self) -> u8 {
        match self {
            AppTheme::Obsidian => 0,
            AppTheme::Crimson => 1,
            AppTheme::Cyan => 2,
            AppTheme::Purple => 3,
            AppTheme::Gold => 4,
            AppTheme::Emerald => 5,
        }
    }

    fn from_u8(v: u8) -> Self {
        match v {
            1 => AppTheme::Crimson,
            2 => AppTheme::Cyan,
            3 => AppTheme::Purple,
            4 => AppTheme::Gold,
            5 => AppTheme::Emerald,
            _ => AppTheme::Obsidian,
        }
    }
}

static ACTIVE_THEME: AtomicU8 = AtomicU8::new(0);
static LIQUID_GLASS: AtomicBool = AtomicBool::new(true);

pub fn is_liquid_glass() -> bool {
    LIQUID_GLASS.load(Ordering::Relaxed)
}

pub fn set_liquid_glass(enabled: bool) {
    LIQUID_GLASS.store(enabled, Ordering::Relaxed);
}

pub fn active_theme() -> AppTheme {
    AppTheme::from_u8(ACTIVE_THEME.load(Ordering::Relaxed))
}

pub fn set_active_theme(theme: AppTheme) {
    ACTIVE_THEME.store(theme.to_u8(), Ordering::Relaxed);
}

pub fn is_oled_black() -> bool {
    active_theme().is_oled_black()
}

pub fn canvas_bg() -> Color32 {
    if is_oled_black() {
        Color32::from_rgb(0, 0, 0) // #000000 True OLED Black
    } else if is_liquid_glass() {
        Color32::from_rgb(7, 9, 15)
    } else {
        BG_CANVAS
    }
}

pub fn elevated_bg() -> Color32 {
    if is_oled_black() {
        Color32::from_rgb(21, 21, 25) // #151519 Elevated Charcoal
    } else {
        BG_ELEVATED
    }
}

pub fn hover_bg() -> Color32 {
    if is_oled_black() {
        Color32::from_rgb(30, 30, 36) // #1E1E24
    } else {
        BG_HOVER
    }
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

pub fn ep_watched_border() -> Color32 {
    active_theme().ep_watched_border()
}

pub fn ep_watched_bg() -> Color32 {
    active_theme().ep_watched_bg()
}

pub fn ep_watched_accent() -> Color32 {
    active_theme().ep_watched_accent()
}

pub fn ep_progress_bar() -> Color32 {
    active_theme().ep_progress_bar()
}

pub fn ep_next_border() -> Color32 {
    active_theme().ep_next_border()
}

fn get_or_load_ema_brand_logo_texture(
    ctx: &egui::Context,
    theme: AppTheme,
) -> Option<TextureHandle> {
    let tex_id = egui::Id::new(("ema_brand_logo_tex", theme.id()));
    ctx.data(|d| d.get_temp::<TextureHandle>(tex_id))
        .or_else(|| {
            let img = image::load_from_memory(theme.logo_png_bytes()).ok()?.to_rgba8();
            let (w, h) = img.dimensions();
            let color_img =
                ColorImage::from_rgba_unmultiplied([w as usize, h as usize], img.as_raw());
            let handle = ctx.load_texture(
                format!("ema_brand_logo_{}", theme.id()),
                color_img,
                egui::TextureOptions::LINEAR,
            );
            ctx.data_mut(|d| d.insert_temp(tex_id, handle.clone()));
            Some(handle)
        })
}

pub fn draw_ema_brand_logo_at(
    painter: &egui::Painter,
    ctx: &egui::Context,
    theme: AppTheme,
    rect: Rect,
    alpha: f32,
) {
    let a = alpha.clamp(0.0, 1.0);
    let side = rect.width().min(rect.height());
    let rounding = CornerRadius::same((side * 0.20).round().clamp(4.0, 12.0) as u8);
    if let Some(handle) = get_or_load_ema_brand_logo_texture(ctx, theme) {
        let shape = egui::epaint::RectShape::filled(
            rect,
            rounding,
            Color32::WHITE.gamma_multiply(a),
        )
        .with_texture(
            handle.id(),
            egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
        );
        painter.add(egui::Shape::Rect(shape));
    } else {
        painter.rect_filled(rect, rounding, theme.primary_accent().gamma_multiply(a));
    }
    let c = theme.primary_accent();
    let border_alpha = if theme.is_oled_black() { 64.0 } else { 122.0 };
    painter.rect_stroke(
        rect,
        rounding,
        Stroke::new(
            1.0,
            Color32::from_rgba_unmultiplied(c.r(), c.g(), c.b(), (border_alpha * a).round() as u8),
        ),
        StrokeKind::Inside,
    );
}

pub fn draw_ema_brand_logo(ui: &mut egui::Ui, theme: AppTheme, size: f32) {
    let (rect, _) = ui.allocate_exact_size(Vec2::splat(size), Sense::hover());
    draw_ema_brand_logo_at(ui.painter(), ui.ctx(), theme, rect, 1.0);
}

pub fn apply_cinematic_theme(ctx: &egui::Context) {
    ctx.set_theme(egui::Theme::Dark);
    let mut style = (*ctx.style_of(egui::Theme::Dark)).clone();
    style.spacing.item_spacing = egui::vec2(8.0, 8.0);
    style.spacing.button_padding = egui::vec2(10.0, 6.0);

    let glass = is_liquid_glass();
    let oled = is_oled_black();
    let mut visuals = egui::Visuals::dark();
    let radius = CornerRadius::same(RADIUS_SM);
    visuals.window_corner_radius = CornerRadius::same(RADIUS_LG);
    visuals.menu_corner_radius = CornerRadius::same(RADIUS_MD);
    visuals.panel_fill = if oled {
        Color32::from_rgb(0, 0, 0)
    } else if glass {
        Color32::from_rgb(7, 9, 15)
    } else {
        BG_CANVAS
    };
    visuals.window_fill = if oled {
        if glass {
            Color32::from_rgba_unmultiplied(14, 14, 17, 232)
        } else {
            Color32::from_rgb(14, 14, 17)
        }
    } else if glass {
        Color32::from_rgba_unmultiplied(16, 21, 34, 224)
    } else {
        BG_SURFACE
    };
    visuals.extreme_bg_color = if oled {
        Color32::from_rgb(5, 5, 7)
    } else if glass {
        Color32::from_rgba_unmultiplied(8, 10, 18, 210)
    } else {
        Color32::from_rgb(8, 9, 13)
    };
    visuals.faint_bg_color = if oled {
        if glass {
            Color32::from_rgba_unmultiplied(21, 21, 25, 195)
        } else {
            Color32::from_rgb(21, 21, 25)
        }
    } else if glass {
        Color32::from_rgba_unmultiplied(24, 30, 46, 175)
    } else {
        BG_ELEVATED
    };

    visuals.selection.bg_fill = accent_subtle();
    visuals.selection.stroke = Stroke::new(1.0, accent());

    let subtle_stroke = if oled {
        Color32::from_rgba_unmultiplied(255, 255, 255, 20)
    } else if glass {
        Color32::from_rgba_unmultiplied(255, 255, 255, 36)
    } else {
        BORDER_SUBTLE
    };
    let strong_stroke = if oled {
        Color32::from_rgba_unmultiplied(255, 255, 255, 56)
    } else if glass {
        Color32::from_rgba_unmultiplied(255, 255, 255, 72)
    } else {
        BORDER_STRONG
    };
    let primary_text = if oled {
        Color32::from_rgb(249, 250, 251) // #F9FAFB
    } else {
        TEXT_PRIMARY
    };

    visuals.widgets.noninteractive.bg_fill = if oled {
        if glass {
            Color32::from_rgba_unmultiplied(14, 14, 17, 184)
        } else {
            Color32::from_rgb(14, 14, 17)
        }
    } else if glass {
        Color32::from_rgba_unmultiplied(19, 24, 36, 175)
    } else {
        BG_SURFACE
    };
    visuals.widgets.noninteractive.bg_stroke = Stroke::new(1.0, subtle_stroke);
    visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0, TEXT_SECONDARY);
    visuals.widgets.noninteractive.corner_radius = radius;

    visuals.widgets.inactive.bg_fill = if oled {
        if glass {
            Color32::from_rgba_unmultiplied(21, 21, 25, 204)
        } else {
            Color32::from_rgb(21, 21, 25)
        }
    } else if glass {
        Color32::from_rgba_unmultiplied(26, 32, 48, 185)
    } else {
        BG_ELEVATED
    };
    visuals.widgets.inactive.bg_stroke = Stroke::new(1.0, subtle_stroke);
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.0, primary_text);
    visuals.widgets.inactive.corner_radius = radius;

    visuals.widgets.hovered.bg_fill = if oled {
        if glass {
            Color32::from_rgba_unmultiplied(32, 32, 38, 224)
        } else {
            Color32::from_rgb(30, 30, 36)
        }
    } else if glass {
        Color32::from_rgba_unmultiplied(38, 46, 68, 215)
    } else {
        BG_HOVER
    };
    visuals.widgets.hovered.bg_stroke = Stroke::new(1.0, strong_stroke);
    visuals.widgets.hovered.fg_stroke = Stroke::new(1.0, Color32::WHITE);
    visuals.widgets.hovered.corner_radius = radius;

    visuals.widgets.active.bg_fill = accent();
    visuals.widgets.active.bg_stroke = Stroke::new(1.0, accent_hover());
    visuals.widgets.active.fg_stroke = Stroke::new(1.0, on_accent());
    visuals.widgets.active.corner_radius = radius;

    style.visuals = visuals;
    ctx.set_style_of(egui::Theme::Dark, style);
}

fn blend_tint(base: Color32, tint: Color32, tint_weight: f32, alpha: u8) -> Color32 {
    let w = tint_weight.clamp(0.0, 1.0);
    let r = (base.r() as f32 * (1.0 - w) + tint.r() as f32 * w).round() as u8;
    let g = (base.g() as f32 * (1.0 - w) + tint.g() as f32 * w).round() as u8;
    let b = (base.b() as f32 * (1.0 - w) + tint.b() as f32 * w).round() as u8;
    Color32::from_rgba_unmultiplied(r, g, b, alpha)
}

pub fn glass_card_fill() -> Color32 {
    if is_oled_black() {
        if is_liquid_glass() {
            Color32::from_rgba_unmultiplied(14, 14, 17, 184) // rgba(14, 14, 17, 0.72)
        } else {
            Color32::from_rgb(14, 14, 17) // #0E0E11
        }
    } else if is_liquid_glass() {
        blend_tint(Color32::from_rgb(18, 23, 36), accent(), 0.05, 178)
    } else {
        BG_SURFACE
    }
}

pub fn glass_elevated_fill() -> Color32 {
    if is_oled_black() {
        if is_liquid_glass() {
            Color32::from_rgba_unmultiplied(21, 21, 25, 204)
        } else {
            Color32::from_rgb(21, 21, 25) // #151519
        }
    } else if is_liquid_glass() {
        blend_tint(Color32::from_rgb(26, 32, 48), accent(), 0.06, 194)
    } else {
        BG_ELEVATED
    }
}

pub fn glass_border_subtle() -> Color32 {
    if is_oled_black() {
        Color32::from_rgba_unmultiplied(255, 255, 255, 20) // rgba(255,255,255,0.08)
    } else if is_liquid_glass() {
        Color32::from_rgba_unmultiplied(255, 255, 255, 42)
    } else {
        BORDER_SUBTLE
    }
}

pub fn glass_border_strong() -> Color32 {
    if is_oled_black() {
        Color32::from_rgba_unmultiplied(255, 255, 255, 56) // rgba(255,255,255,0.22)
    } else if is_liquid_glass() {
        Color32::from_rgba_unmultiplied(255, 255, 255, 72)
    } else {
        BORDER_STRONG
    }
}

pub(crate) fn draw_radial_glow(
    painter: &egui::Painter,
    center: Pos2,
    radius: f32,
    color: Color32,
    center_alpha: u8,
) {
    if radius <= 1.0 || center_alpha == 0 {
        return;
    }
    let steps = 28usize;
    let mut mesh = egui::Mesh::default();
    let center_col = Color32::from_rgba_unmultiplied(color.r(), color.g(), color.b(), center_alpha);
    let edge_col = Color32::from_rgba_unmultiplied(color.r(), color.g(), color.b(), 0);
    mesh.vertices.push(egui::epaint::Vertex {
        pos: center,
        uv: egui::epaint::WHITE_UV,
        color: center_col,
    });
    for i in 0..=steps {
        let a = (i as f32 / steps as f32) * std::f32::consts::TAU;
        mesh.vertices.push(egui::epaint::Vertex {
            pos: Pos2::new(center.x + a.cos() * radius, center.y + a.sin() * radius),
            uv: egui::epaint::WHITE_UV,
            color: edge_col,
        });
    }
    for i in 1..=steps {
        mesh.indices.push(0);
        mesh.indices.push(i as u32);
        mesh.indices.push((i + 1) as u32);
    }
    painter.add(egui::Shape::mesh(mesh));
}

/// Paints the deep obsidian + theme-tinted radial ambient backdrop behind Liquid Glass surfaces,
/// or solid `BG_CANVAS` when Liquid Glass is disabled.
pub fn draw_ambient_backdrop(painter: &egui::Painter, rect: Rect) {
    let oled = is_oled_black();
    if !is_liquid_glass() {
        painter.rect_filled(
            rect,
            CornerRadius::ZERO,
            if oled { Color32::from_rgb(0, 0, 0) } else { BG_CANVAS },
        );
        return;
    }
    if oled {
        // True OLED Black canvas with whisper-soft cool silver (#A1A1AA) obsidian sheen
        painter.rect_filled(rect, CornerRadius::ZERO, Color32::from_rgb(0, 0, 0));
        let w = rect.width().max(1.0);
        let h = rect.height().max(1.0);
        let silver = Color32::from_rgb(161, 161, 170);
        draw_radial_glow(
            painter,
            Pos2::new(rect.left() + w * 0.16, rect.top() + h * 0.14),
            w.max(h) * 0.52,
            silver,
            16,
        );
        draw_radial_glow(
            painter,
            Pos2::new(rect.left() + w * 0.86, rect.top() + h * 0.30),
            w.min(h) * 0.58,
            silver,
            9,
        );
        draw_radial_glow(
            painter,
            Pos2::new(rect.left() + w * 0.78, rect.top() + h * 0.88),
            w.max(h) * 0.48,
            silver,
            12,
        );
        return;
    }
    painter.rect_filled(rect, CornerRadius::ZERO, Color32::from_rgb(7, 9, 15));
    let w = rect.width().max(1.0);
    let h = rect.height().max(1.0);
    let primary = accent();
    let hover = accent_hover();
    draw_radial_glow(
        painter,
        Pos2::new(rect.left() + w * 0.16, rect.top() + h * 0.14),
        w.max(h) * 0.56,
        primary,
        40,
    );
    draw_radial_glow(
        painter,
        Pos2::new(rect.left() + w * 0.86, rect.top() + h * 0.30),
        w.min(h) * 0.62,
        hover,
        22,
    );
    draw_radial_glow(
        painter,
        Pos2::new(rect.left() + w * 0.78, rect.top() + h * 0.88),
        w.max(h) * 0.52,
        primary,
        30,
    );
}

pub fn paint_glass_modal_rim(painter: &egui::Painter, rect: Rect, radius: f32) {
    if !is_liquid_glass() || rect.width() < 16.0 || rect.height() < 16.0 {
        return;
    }
    paint_glass_sheen(painter, rect, radius, false);
}

pub fn ass_bgr(c: Color32) -> String {
    format!("{:02X}{:02X}{:02X}", c.b(), c.g(), c.r())
}

/// Paints a delicate top inner gloss sheen + specular top/left rim on a glass container.
pub fn paint_glass_sheen(painter: &egui::Painter, rect: Rect, radius: f32, active: bool) {
    paint_glass_sheen_alpha(painter, rect, radius, active, 1.0);
}

/// Alpha-scaled variant of `paint_glass_sheen` for animated overlays and drawers.
pub fn paint_glass_sheen_alpha(
    painter: &egui::Painter,
    rect: Rect,
    radius: f32,
    active: bool,
    alpha_scale: f32,
) {
    let scale = alpha_scale.clamp(0.0, 1.0);
    if !is_liquid_glass() || rect.width() < 8.0 || rect.height() < 8.0 || scale <= 0.01 {
        return;
    }
    let sheen_h = (rect.height() * 0.30).clamp(6.0, 44.0);
    let sheen_rect = Rect::from_min_size(rect.min, Vec2::new(rect.width(), sheen_h));
    let top_alpha = ((if active { 22.0 } else { 15.0 }) * scale).round() as u8;
    let top_col = Color32::from_rgba_unmultiplied(255, 255, 255, top_alpha);
    let bot_col = Color32::from_rgba_unmultiplied(255, 255, 255, 0);
    let mut mesh = egui::Mesh::default();
    let inset = (radius * 0.35).min(rect.width() * 0.15);
    let tl = Pos2::new(sheen_rect.left() + inset, sheen_rect.top() + 1.0);
    let tr = Pos2::new(sheen_rect.right() - inset, sheen_rect.top() + 1.0);
    let bl = Pos2::new(sheen_rect.left() + 1.0, sheen_rect.bottom());
    let br = Pos2::new(sheen_rect.right() - 1.0, sheen_rect.bottom());
    mesh.vertices.extend_from_slice(&[
        egui::epaint::Vertex { pos: tl, uv: egui::epaint::WHITE_UV, color: top_col },
        egui::epaint::Vertex { pos: tr, uv: egui::epaint::WHITE_UV, color: top_col },
        egui::epaint::Vertex { pos: br, uv: egui::epaint::WHITE_UV, color: bot_col },
        egui::epaint::Vertex { pos: bl, uv: egui::epaint::WHITE_UV, color: bot_col },
    ]);
    mesh.indices.extend_from_slice(&[0, 1, 2, 0, 2, 3]);
    painter.add(egui::Shape::mesh(mesh));

    // Specular top highlight line
    let rim_col = if active {
        let a = accent_hover();
        Color32::from_rgba_unmultiplied(a.r(), a.g(), a.b(), (145.0 * scale).round() as u8)
    } else {
        Color32::from_rgba_unmultiplied(255, 255, 255, (62.0 * scale).round() as u8)
    };
    let line_inset = (radius * 0.6).clamp(3.0, rect.width() * 0.25);
    painter.line_segment(
        [
            Pos2::new(rect.left() + line_inset, rect.top() + 1.0),
            Pos2::new(rect.right() - line_inset, rect.top() + 1.0),
        ],
        Stroke::new(1.0, rim_col),
    );
}

/// Draws a rounded-corner textured image so square image corners never bleed outside rounded frames.
pub fn draw_rounded_image(
    painter: &egui::Painter,
    tex_id: TextureId,
    rect: Rect,
    uv: Rect,
    radius: CornerRadius,
) {
    let shape = egui::epaint::RectShape::filled(rect, radius, Color32::WHITE)
        .with_texture(tex_id, uv);
    painter.add(egui::Shape::Rect(shape));
}

pub fn glass_toggle_switch(ui: &mut egui::Ui, on: &mut bool) -> egui::Response {
    let desired_size = Vec2::new(42.0, 22.0);
    let (rect, mut resp) = ui.allocate_exact_size(desired_size, Sense::click());
    if resp.clicked() {
        *on = !*on;
        resp.mark_changed();
    }
    if resp.hovered() {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }
    let how_on = ui.ctx().animate_bool_responsive(resp.id, *on);
    let track_fill = if *on {
        accent()
    } else if is_oled_black() {
        Color32::from_rgba_unmultiplied(32, 32, 38, 220)
    } else if is_liquid_glass() {
        Color32::from_rgba_unmultiplied(36, 44, 62, 200)
    } else {
        BG_HOVER
    };
    let track_stroke = if *on {
        accent_hover()
    } else {
        glass_border_strong()
    };
    let r = rect.height() * 0.5;
    ui.painter()
        .rect_filled(rect, CornerRadius::same(r.round() as u8), track_fill);
    ui.painter().rect_stroke(
        rect,
        CornerRadius::same(r.round() as u8),
        Stroke::new(1.0, track_stroke),
        StrokeKind::Inside,
    );
    let knob_x = egui::lerp((rect.left() + r)..=(rect.right() - r), how_on);
    let knob_col = if *on { on_accent() } else { TEXT_PRIMARY };
    ui.painter()
        .circle_filled(Pos2::new(knob_x, rect.center().y), r - 3.0, knob_col);
    resp
}

pub fn surface_card() -> egui::Frame {
    if is_oled_black() {
        egui::Frame::NONE
            .fill(glass_card_fill())
            .corner_radius(CornerRadius::same(RADIUS_MD))
            .inner_margin(Margin::symmetric(14, 12))
            .stroke(Stroke::new(1.0, glass_border_subtle()))
    } else if is_liquid_glass() {
        egui::Frame::NONE
            .fill(glass_card_fill())
            .corner_radius(CornerRadius::same(RADIUS_MD))
            .inner_margin(Margin::symmetric(14, 12))
            .stroke(Stroke::new(1.0, glass_border_subtle()))
    } else {
        egui::Frame::NONE
            .fill(BG_SURFACE)
            .corner_radius(CornerRadius::same(RADIUS_MD))
            .inner_margin(Margin::symmetric(14, 12))
            .stroke(Stroke::new(1.0, BORDER_SUBTLE))
    }
}

pub fn active_card() -> egui::Frame {
    if is_oled_black() {
        egui::Frame::NONE
            .fill(if is_liquid_glass() {
                Color32::from_rgba_unmultiplied(21, 21, 25, 212)
            } else {
                Color32::from_rgb(21, 21, 25)
            })
            .corner_radius(CornerRadius::same(RADIUS_MD))
            .inner_margin(Margin::symmetric(14, 12))
            .stroke(Stroke::new(1.1, Color32::from_rgba_unmultiplied(255, 255, 255, 76)))
    } else if is_liquid_glass() {
        egui::Frame::NONE
            .fill(blend_tint(Color32::from_rgb(20, 26, 40), accent(), 0.09, 196))
            .corner_radius(CornerRadius::same(RADIUS_MD))
            .inner_margin(Margin::symmetric(14, 12))
            .stroke(Stroke::new(1.2, accent()))
    } else {
        egui::Frame::NONE
            .fill(BG_SURFACE)
            .corner_radius(CornerRadius::same(RADIUS_MD))
            .inner_margin(Margin::symmetric(14, 12))
            .stroke(Stroke::new(1.0, accent()))
    }
}

pub fn modal_frame() -> egui::Frame {
    if is_oled_black() {
        egui::Frame::NONE
            .fill(if is_liquid_glass() {
                Color32::from_rgba_unmultiplied(14, 14, 17, 236)
            } else {
                Color32::from_rgb(14, 14, 17)
            })
            .corner_radius(CornerRadius::same(RADIUS_LG))
            .inner_margin(Margin::same(18))
            .stroke(Stroke::new(1.0, glass_border_strong()))
    } else if is_liquid_glass() {
        egui::Frame::NONE
            .fill(blend_tint(Color32::from_rgb(15, 20, 32), accent(), 0.06, 232))
            .corner_radius(CornerRadius::same(RADIUS_LG))
            .inner_margin(Margin::same(18))
            .stroke(Stroke::new(1.0, glass_border_strong()))
    } else {
        egui::Frame::NONE
            .fill(BG_SURFACE)
            .corner_radius(CornerRadius::same(RADIUS_LG))
            .inner_margin(Margin::same(18))
            .stroke(Stroke::new(1.0, BORDER_STRONG))
    }
}

pub fn chrome_bar_frame() -> egui::Frame {
    let bottom_round = CornerRadius {
        nw: 0,
        ne: 0,
        sw: RADIUS_MD,
        se: RADIUS_MD,
    };
    if is_oled_black() {
        egui::Frame::NONE
            .fill(if is_liquid_glass() {
                Color32::from_rgba_unmultiplied(10, 10, 13, 214)
            } else {
                Color32::from_rgb(14, 14, 17)
            })
            .corner_radius(bottom_round)
            .inner_margin(Margin::symmetric(14, 10))
            .stroke(Stroke::new(1.0, glass_border_subtle()))
    } else if is_liquid_glass() {
        egui::Frame::NONE
            .fill(blend_tint(Color32::from_rgb(14, 19, 31), accent(), 0.05, 212))
            .corner_radius(bottom_round)
            .inner_margin(Margin::symmetric(14, 10))
            .stroke(Stroke::new(1.0, glass_border_subtle()))
    } else {
        egui::Frame::NONE
            .fill(BG_SURFACE)
            .corner_radius(bottom_round)
            .inner_margin(Margin::symmetric(14, 10))
            .stroke(Stroke::new(1.0, BORDER_SUBTLE))
    }
}

pub fn floating_nav_capsule_frame() -> egui::Frame {
    if is_oled_black() {
        egui::Frame::NONE
            .fill(if is_liquid_glass() {
                Color32::from_rgba_unmultiplied(14, 14, 17, 216)
            } else {
                Color32::from_rgb(14, 14, 17)
            })
            .corner_radius(CornerRadius::same(RADIUS_LG))
            .inner_margin(Margin::symmetric(8, 12))
            .stroke(Stroke::new(1.0, glass_border_strong()))
    } else if is_liquid_glass() {
        egui::Frame::NONE
            .fill(blend_tint(Color32::from_rgb(15, 20, 34), accent(), 0.06, 206))
            .corner_radius(CornerRadius::same(RADIUS_LG))
            .inner_margin(Margin::symmetric(8, 12))
            .stroke(Stroke::new(1.0, glass_border_strong()))
    } else {
        egui::Frame::NONE
            .fill(BG_SURFACE)
            .corner_radius(CornerRadius::same(RADIUS_LG))
            .inner_margin(Margin::symmetric(8, 12))
            .stroke(Stroke::new(1.0, BORDER_SUBTLE))
    }
}

pub fn primary_button(label: impl Into<String>) -> egui::Button<'static> {
    egui::Button::new(
        RichText::new(label.into())
            .color(on_accent())
            .strong(),
    )
    .fill(accent())
    .stroke(Stroke::new(1.0, accent_hover()))
    .corner_radius(CornerRadius::same(RADIUS_SM))
}

pub fn secondary_button(label: impl Into<String>) -> egui::Button<'static> {
    egui::Button::new(RichText::new(label.into()).color(TEXT_PRIMARY))
        .fill(glass_elevated_fill())
        .stroke(Stroke::new(1.0, glass_border_subtle()))
        .corner_radius(CornerRadius::same(RADIUS_SM))
}

pub fn destructive_button(label: impl Into<String>) -> egui::Button<'static> {
    egui::Button::new(
        RichText::new(label.into())
            .color(Color32::WHITE)
            .strong(),
    )
    .fill(Color32::from_rgb(148, 28, 38))
    .stroke(Stroke::new(1.0, Color32::from_rgb(220, 68, 82)))
    .corner_radius(CornerRadius::same(RADIUS_SM))
}

pub fn pill_badge(ui: &mut egui::Ui, text: &str, fg: Color32, bg: Color32) {
    egui::Frame::NONE
        .fill(bg)
        .corner_radius(CornerRadius::same(RADIUS_XS))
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

pub(crate) fn ease_out_cubic(x: f32) -> f32 {
    let inv = 1.0 - x.clamp(0.0, 1.0);
    1.0 - inv * inv * inv
}

pub(crate) fn ease_out_back(x: f32) -> f32 {
    let c1 = 1.70158_f32;
    let c3 = c1 + 1.0;
    let t = x.clamp(0.0, 1.0) - 1.0;
    1.0 + c3 * t * t * t + c1 * t * t
}

pub(crate) fn ease_in_out_cubic(x: f32) -> f32 {
    let t = x.clamp(0.0, 1.0);
    if t < 0.5 {
        4.0 * t * t * t
    } else {
        1.0 - (-2.0 * t + 2.0).powi(3) / 2.0
    }
}

/// Draws the E-MA hero medallion (glass/solid frame, top sheen, diagonal shimmer sweep, and logo).
pub fn draw_ema_medallion(
    painter: &egui::Painter,
    ctx: &egui::Context,
    medallion_rect: Rect,
    theme: AppTheme,
    glass_on: bool,
    alpha: f32,
    sweep_p: f32,
) {
    let primary = theme.primary_accent();
    let hover = theme.accent_hover();
    let medallion_size = medallion_rect.width().min(medallion_rect.height());
    let rounding_val = ((medallion_size * 0.16).round() as u8).clamp(8, 14);
    let medallion_rounding = CornerRadius::same(rounding_val);

    if glass_on {
        let med_fill = if theme.is_oled_black() {
            Color32::from_rgba_unmultiplied(14, 14, 17, (215.0 * alpha).round() as u8)
        } else {
            Color32::from_rgba_unmultiplied(24, 29, 43, (182.0 * alpha).round() as u8)
        };
        painter.rect_filled(medallion_rect, medallion_rounding, med_fill);
        let cp = painter.with_clip_rect(medallion_rect);
        let sheen_h = medallion_size * 0.36;
        let mut sheen_mesh = egui::Mesh::default();
        let top_c = Color32::from_rgba_unmultiplied(255, 255, 255, (34.0 * alpha).round() as u8);
        let bot_c = Color32::from_rgba_unmultiplied(255, 255, 255, 0);
        sheen_mesh.vertices.extend_from_slice(&[
            egui::epaint::Vertex {
                pos: medallion_rect.left_top(),
                uv: egui::epaint::WHITE_UV,
                color: top_c,
            },
            egui::epaint::Vertex {
                pos: medallion_rect.right_top(),
                uv: egui::epaint::WHITE_UV,
                color: top_c,
            },
            egui::epaint::Vertex {
                pos: Pos2::new(medallion_rect.right(), medallion_rect.top() + sheen_h),
                uv: egui::epaint::WHITE_UV,
                color: bot_c,
            },
            egui::epaint::Vertex {
                pos: Pos2::new(medallion_rect.left(), medallion_rect.top() + sheen_h),
                uv: egui::epaint::WHITE_UV,
                color: bot_c,
            },
        ]);
        sheen_mesh.indices.extend_from_slice(&[0, 1, 2, 0, 2, 3]);
        cp.add(egui::Shape::mesh(sheen_mesh));

        if sweep_p > 0.0 && sweep_p < 1.0 {
            let travel = medallion_size * 2.2;
            let sx = medallion_rect.left() - medallion_size * 0.6 + travel * sweep_p;
            let band_w = 24.0;
            let sw_c = Color32::from_rgba_unmultiplied(255, 255, 255, (64.0 * alpha).round() as u8);
            let edge_c = Color32::from_rgba_unmultiplied(255, 255, 255, 0);
            let mut sw_mesh = egui::Mesh::default();
            sw_mesh.vertices.extend_from_slice(&[
                egui::epaint::Vertex {
                    pos: Pos2::new(sx - band_w, medallion_rect.top()),
                    uv: egui::epaint::WHITE_UV,
                    color: edge_c,
                },
                egui::epaint::Vertex {
                    pos: Pos2::new(sx, medallion_rect.top()),
                    uv: egui::epaint::WHITE_UV,
                    color: sw_c,
                },
                egui::epaint::Vertex {
                    pos: Pos2::new(sx + band_w, medallion_rect.top()),
                    uv: egui::epaint::WHITE_UV,
                    color: edge_c,
                },
                egui::epaint::Vertex {
                    pos: Pos2::new(sx + 20.0 - band_w, medallion_rect.bottom()),
                    uv: egui::epaint::WHITE_UV,
                    color: edge_c,
                },
                egui::epaint::Vertex {
                    pos: Pos2::new(sx + 20.0, medallion_rect.bottom()),
                    uv: egui::epaint::WHITE_UV,
                    color: sw_c,
                },
                egui::epaint::Vertex {
                    pos: Pos2::new(sx + 20.0 + band_w, medallion_rect.bottom()),
                    uv: egui::epaint::WHITE_UV,
                    color: edge_c,
                },
            ]);
            sw_mesh
                .indices
                .extend_from_slice(&[0, 1, 4, 0, 4, 3, 1, 2, 5, 1, 5, 4]);
            cp.add(egui::Shape::mesh(sw_mesh));
        }

        painter.rect_stroke(
            medallion_rect,
            medallion_rounding,
            Stroke::new(
                1.2,
                Color32::from_rgba_unmultiplied(
                    hover.r(),
                    hover.g(),
                    hover.b(),
                    (130.0 * alpha).round() as u8,
                ),
            ),
            StrokeKind::Inside,
        );
    } else {
        painter.rect_filled(
            medallion_rect,
            medallion_rounding,
            if theme.is_oled_black() {
                Color32::from_rgba_unmultiplied(14, 14, 17, (255.0 * alpha).round() as u8)
            } else {
                Color32::from_rgba_unmultiplied(20, 23, 32, (255.0 * alpha).round() as u8)
            },
        );
        painter.rect_stroke(
            medallion_rect,
            medallion_rounding,
            Stroke::new(
                1.0,
                Color32::from_rgba_unmultiplied(
                    primary.r(),
                    primary.g(),
                    primary.b(),
                    (132.0 * alpha).round() as u8,
                ),
            ),
            StrokeKind::Inside,
        );
    }

    let logo_rect = Rect::from_center_size(
        medallion_rect.center(),
        Vec2::splat(medallion_size * 0.75),
    );
    draw_ema_brand_logo_at(painter, ctx, theme, logo_rect, alpha);
}

/// Draws the symmetric expanding horizontal accent shimmer bar used in Launch Intro & Login.
pub fn draw_expanding_accent_bar(
    painter: &egui::Painter,
    center_x: f32,
    bar_y: f32,
    bar_w: f32,
    hover: Color32,
    alpha: f32,
) {
    if bar_w <= 2.0 || alpha <= 0.005 {
        return;
    }
    let half = bar_w * 0.5;
    let a_bar = (240.0 * alpha.clamp(0.0, 1.0)).round() as u8;
    let mid_c = Color32::from_rgba_unmultiplied(hover.r(), hover.g(), hover.b(), a_bar);
    let end_c = Color32::from_rgba_unmultiplied(hover.r(), hover.g(), hover.b(), 0);
    let mut bar_mesh = egui::Mesh::default();
    bar_mesh.vertices.extend_from_slice(&[
        egui::epaint::Vertex {
            pos: Pos2::new(center_x - half, bar_y),
            uv: egui::epaint::WHITE_UV,
            color: end_c,
        },
        egui::epaint::Vertex {
            pos: Pos2::new(center_x, bar_y),
            uv: egui::epaint::WHITE_UV,
            color: mid_c,
        },
        egui::epaint::Vertex {
            pos: Pos2::new(center_x + half, bar_y),
            uv: egui::epaint::WHITE_UV,
            color: end_c,
        },
        egui::epaint::Vertex {
            pos: Pos2::new(center_x - half, bar_y + 2.0),
            uv: egui::epaint::WHITE_UV,
            color: end_c,
        },
        egui::epaint::Vertex {
            pos: Pos2::new(center_x, bar_y + 2.0),
            uv: egui::epaint::WHITE_UV,
            color: mid_c,
        },
        egui::epaint::Vertex {
            pos: Pos2::new(center_x + half, bar_y + 2.0),
            uv: egui::epaint::WHITE_UV,
            color: end_c,
        },
    ]);
    bar_mesh
        .indices
        .extend_from_slice(&[0, 1, 4, 0, 4, 3, 1, 2, 5, 1, 5, 4]);
    painter.add(egui::Shape::mesh(bar_mesh));
}

/// Renders the startup splash animation across the viewport.
/// Returns `true` while active, or `false` once finished or skipped by user input.
pub fn render_launch_intro_overlay(
    ctx: &egui::Context,
    theme: AppTheme,
    lang: crate::i18n::AppLanguage,
    version: &str,
    elapsed_secs: f32,
) -> bool {
    const DURATION_SECS: f32 = 1.35;
    if elapsed_secs >= DURATION_SECS {
        return false;
    }
    if ctx.input(|i| {
        i.key_pressed(egui::Key::Escape)
            || i.key_pressed(egui::Key::Space)
            || i.key_pressed(egui::Key::Enter)
    }) {
        return false;
    }

    let t = (elapsed_secs / DURATION_SECS).clamp(0.0, 1.0);
    let exit_eased = ease_in_out_cubic(((t - 0.72) / 0.28).clamp(0.0, 1.0));
    let overlay_alpha = (1.0 - exit_eased).clamp(0.0, 1.0);

    let emblem_p = (t / 0.42).clamp(0.0, 1.0);
    let emblem_alpha = ease_out_cubic((t / 0.22).clamp(0.0, 1.0)) * overlay_alpha;
    let emblem_scale =
        (0.66 + 0.34 * ease_out_back(emblem_p)) * (1.0 + 0.08 * exit_eased);
    let emblem_lift_y = 16.0 * (1.0 - ease_out_cubic(emblem_p));

    let title_p = ease_out_cubic(((t - 0.18) / 0.30).clamp(0.0, 1.0));
    let bar_p = ease_out_cubic(((t - 0.26) / 0.30).clamp(0.0, 1.0));
    let sub_p = ease_out_cubic(((t - 0.34) / 0.26).clamp(0.0, 1.0));
    let bloom_p = ease_out_cubic((t / 0.44).clamp(0.0, 1.0));
    let sweep_p = ((t - 0.28) / 0.38).clamp(0.0, 1.0);
    let ring1_p = ((t - 0.08) / 0.64).clamp(0.0, 1.0);
    let ring2_p = ((t - 0.20) / 0.62).clamp(0.0, 1.0);

    let glass_on = is_liquid_glass();
    let screen_rect = ctx.input(|i| i.content_rect());
    let mut clicked_skip = false;

    egui::Area::new(egui::Id::new("app_launch_intro_overlay"))
        .order(egui::Order::Tooltip)
        .fixed_pos(screen_rect.min)
        .show(ctx, |ui| {
            let (rect, resp) = ui.allocate_exact_size(screen_rect.size(), Sense::click());
            if resp.clicked() {
                clicked_skip = true;
            }
            let painter = ui.painter();
            let oled = theme.is_oled_black();
            let base_col = if oled {
                Color32::from_rgb(0, 0, 0)
            } else if glass_on {
                Color32::from_rgb(7, 9, 15)
            } else {
                BG_CANVAS
            };
            painter.rect_filled(
                rect,
                CornerRadius::ZERO,
                Color32::from_rgba_unmultiplied(
                    base_col.r(),
                    base_col.g(),
                    base_col.b(),
                    (255.0 * overlay_alpha).round() as u8,
                ),
            );

            let w = rect.width().max(1.0);
            let h = rect.height().max(1.0);
            let min_dim = w.min(h);
            let center = Pos2::new(rect.center().x, rect.top() + h * 0.46);
            let primary = theme.primary_accent();
            let hover = theme.accent_hover();
            let glow_primary = if oled { Color32::from_rgb(161, 161, 170) } else { primary };
            let glow_hover = if oled { Color32::from_rgb(228, 228, 231) } else { hover };

            if glass_on {
                draw_radial_glow(
                    painter,
                    Pos2::new(rect.left() + w * 0.16, rect.top() + h * 0.14),
                    min_dim * 0.72,
                    glow_primary,
                    ((if oled { 20.0 } else { 46.0 }) * bloom_p * overlay_alpha).round() as u8,
                );
                draw_radial_glow(
                    painter,
                    Pos2::new(rect.left() + w * 0.84, rect.top() + h * 0.86),
                    min_dim * 0.68,
                    glow_hover,
                    ((if oled { 14.0 } else { 32.0 }) * bloom_p * overlay_alpha).round() as u8,
                );
            }

            // Center hero radial aurora behind medallion
            let glow_radius = min_dim * (0.28 + 0.32 * bloom_p);
            let center_alpha = if oled {
                if glass_on { 30.0 } else { 22.0 }
            } else if glass_on {
                68.0
            } else {
                46.0
            };
            draw_radial_glow(
                painter,
                center,
                glow_radius.max(80.0),
                glow_hover,
                (center_alpha * bloom_p * overlay_alpha).round() as u8,
            );

            // Concentric pulse rings
            if ring1_p > 0.0 && ring1_p < 1.0 {
                let r1 = 56.0 + min_dim * 0.34 * ease_out_cubic(ring1_p);
                let a1 = (130.0 * (1.0 - ring1_p).powf(1.4) * overlay_alpha).round() as u8;
                painter.circle_stroke(
                    center,
                    r1,
                    Stroke::new(
                        2.0,
                        Color32::from_rgba_unmultiplied(hover.r(), hover.g(), hover.b(), a1),
                    ),
                );
            }
            if ring2_p > 0.0 && ring2_p < 1.0 {
                let r2 = 56.0 + min_dim * 0.28 * ease_out_cubic(ring2_p);
                let a2 = (100.0 * (1.0 - ring2_p).powf(1.4) * overlay_alpha).round() as u8;
                painter.circle_stroke(
                    center,
                    r2,
                    Stroke::new(
                        1.5,
                        Color32::from_rgba_unmultiplied(primary.r(), primary.g(), primary.b(), a2),
                    ),
                );
            }

            // Center medallion container
            let medallion_size = 104.0 * emblem_scale;
            let medallion_center = Pos2::new(center.x, center.y - 26.0 + emblem_lift_y);
            let medallion_rect =
                Rect::from_center_size(medallion_center, Vec2::splat(medallion_size));
            draw_ema_medallion(
                painter,
                ctx,
                medallion_rect,
                theme,
                glass_on,
                emblem_alpha,
                sweep_p,
            );

            // Wordmark "E-MA"
            let title_alpha = (title_p * overlay_alpha).clamp(0.0, 1.0);
            let title_y = medallion_rect.bottom() + 26.0 + 10.0 * (1.0 - title_p);
            painter.text(
                Pos2::new(center.x, title_y),
                egui::Align2::CENTER_TOP,
                "E-MA",
                egui::FontId::proportional(28.0),
                Color32::from_rgba_unmultiplied(
                    TEXT_PRIMARY.r(),
                    TEXT_PRIMARY.g(),
                    TEXT_PRIMARY.b(),
                    (255.0 * title_alpha).round() as u8,
                ),
            );

            // Expanding horizontal accent bar
            let bar_w = 112.0 * bar_p;
            let bar_y = title_y + 40.0;
            draw_expanding_accent_bar(painter, center.x, bar_y, bar_w, hover, bar_p * overlay_alpha);

            // Subtitle & version pill
            let sub_alpha = (sub_p * overlay_alpha).clamp(0.0, 1.0);
            let sub_y = bar_y + 14.0 + 6.0 * (1.0 - sub_p);
            let tagline = if lang == crate::i18n::AppLanguage::Arabic {
                crate::arabic_text::shape_for_egui("أنمي · أفلام · مسلسلات")
            } else {
                "ANIME · MOVIES · SERIES".to_string()
            };
            painter.text(
                Pos2::new(center.x, sub_y),
                egui::Align2::CENTER_TOP,
                tagline,
                egui::FontId::proportional(11.5),
                Color32::from_rgba_unmultiplied(
                    TEXT_SECONDARY.r(),
                    TEXT_SECONDARY.g(),
                    TEXT_SECONDARY.b(),
                    (235.0 * sub_alpha).round() as u8,
                ),
            );

            let ver_y = sub_y + 24.0;
            let ver_rect = Rect::from_center_size(Pos2::new(center.x, ver_y + 10.0), Vec2::new(66.0, 20.0));
            painter.rect_filled(
                ver_rect,
                CornerRadius::same(RADIUS_SM),
                Color32::from_rgba_unmultiplied(
                    primary.r(),
                    primary.g(),
                    primary.b(),
                    (36.0 * sub_alpha).round() as u8,
                ),
            );
            painter.rect_stroke(
                ver_rect,
                CornerRadius::same(RADIUS_SM),
                Stroke::new(
                    0.8,
                    Color32::from_rgba_unmultiplied(
                        primary.r(),
                        primary.g(),
                        primary.b(),
                        (92.0 * sub_alpha).round() as u8,
                    ),
                ),
                StrokeKind::Inside,
            );
            painter.text(
                ver_rect.center(),
                egui::Align2::CENTER_CENTER,
                format!("v{version}"),
                egui::FontId::proportional(10.5),
                Color32::from_rgba_unmultiplied(
                    hover.r(),
                    hover.g(),
                    hover.b(),
                    (245.0 * sub_alpha).round() as u8,
                ),
            );
        });

    if clicked_skip {
        return false;
    }
    ctx.request_repaint();
    true
}
