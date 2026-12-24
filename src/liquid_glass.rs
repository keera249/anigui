use crate::theme;
use egui::{
    Color32, CornerRadius, FontId, Id, Pos2, Rect, Sense, Stroke, StrokeKind, Vec2,
};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LiquidGlassTier {
    /// Tier-A: Floating chrome, modals, nav capsule, storage header.
    OpticalFloating,
    /// Tier-B: Scrollable cards, rows, dense lists.
    LightweightScroll,
}

#[derive(Clone, Copy)]
struct SpringState {
    pos: f32,
    vel: f32,
    last_sec: f64,
}

/// Physically damped harmonic spring animator backed by `ctx.data_mut`.
/// Requests repaints only while settling; snaps cleanly at rest or when Liquid Glass is OFF.
pub fn spring_animate(
    ctx: &egui::Context,
    id: Id,
    target: f32,
    stiffness: f32,
    damping_ratio: f32,
) -> f32 {
    if !theme::is_liquid_glass() {
        return target;
    }
    let now = ctx.input(|i| i.time);
    let mut state = ctx
        .data(|d| d.get_temp::<SpringState>(id))
        .unwrap_or(SpringState {
            pos: target,
            vel: 0.0,
            last_sec: now,
        });

    let dt = ((now - state.last_sec) as f32).clamp(0.001, 0.033);
    state.last_sec = now;

    let diff = target - state.pos;
    if diff.abs() <= 0.001 && state.vel.abs() <= 0.005 {
        state.pos = target;
        state.vel = 0.0;
        ctx.data_mut(|d| d.insert_temp(id, state));
        return target;
    }

    let c = 2.0 * damping_ratio * stiffness.sqrt();
    let acc = stiffness * diff - c * state.vel;
    state.vel += acc * dt;
    state.pos += state.vel * dt;

    if (target - state.pos).abs() <= 0.001 && state.vel.abs() <= 0.005 {
        state.pos = target;
        state.vel = 0.0;
    } else {
        ctx.request_repaint();
    }
    ctx.data_mut(|d| d.insert_temp(id, state));
    state.pos
}

/// Paints subtle, lightweight translucent sheen on Liquid Glass panels without heavy shaders or glowing rims.
pub fn paint_liquid_glass_panel(
    painter: &egui::Painter,
    _ctx: &egui::Context,
    rect: Rect,
    radius: f32,
    _tier: LiquidGlassTier,
    accent_glow: bool,
) {
    if !theme::is_liquid_glass() || rect.width() < 8.0 || rect.height() < 8.0 {
        return;
    }
    theme::paint_glass_sheen_alpha(painter, rect, radius, accent_glow, 0.72);
}

pub fn paint_liquid_glass_modal_chrome(
    ui: &egui::Ui,
    ctx: &egui::Context,
    _id: Id,
    rect: Rect,
    radius: f32,
) {
    paint_liquid_glass_panel(
        ui.painter(),
        ctx,
        rect,
        radius,
        LiquidGlassTier::OpticalFloating,
        false,
    );
}

pub fn liquid_glass_button(
    ui: &mut egui::Ui,
    label: &str,
    primary: bool,
    min_size: Vec2,
) -> egui::Response {
    let font_id = FontId::proportional(13.0);
    let text_col = if primary {
        theme::on_accent()
    } else {
        theme::TEXT_PRIMARY
    };
    let galley = ui
        .painter()
        .layout_no_wrap(label.to_string(), font_id, text_col);
    let desired = Vec2::new(
        (galley.size().x + 24.0).max(min_size.x),
        (galley.size().y + 12.0).max(min_size.y),
    );
    let (rect, resp) = ui.allocate_exact_size(desired, Sense::click());
    if resp.hovered() {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }

    let glass = theme::is_liquid_glass();
    let press_target = if resp.is_pointer_button_down_on() {
        if glass { 0.96 } else { 0.98 }
    } else {
        1.0
    };
    let scale = spring_animate(
        ui.ctx(),
        resp.id.with("lg_btn_press"),
        press_target,
        420.0,
        0.65,
    );
    let draw_rect = Rect::from_center_size(rect.center(), rect.size() * scale);
    let r = theme::RADIUS_SM;
    let corner = CornerRadius::same(r);
    let hov = resp.hovered();

    if primary {
        let fill = if hov { theme::accent_hover() } else { theme::accent() };
        ui.painter().rect_filled(draw_rect, corner, fill);
        if glass {
            theme::paint_glass_sheen_alpha(ui.painter(), draw_rect, r as f32, false, 0.55);
        }
        ui.painter().rect_stroke(
            draw_rect,
            corner,
            Stroke::new(0.85, theme::glass_border_subtle()),
            StrokeKind::Inside,
        );
    } else {
        let fill = if glass {
            if hov {
                if theme::is_oled_black() {
                    Color32::from_rgba_unmultiplied(36, 36, 42, 220)
                } else {
                    Color32::from_rgba_unmultiplied(40, 48, 70, 200)
                }
            } else {
                theme::glass_elevated_fill()
            }
        } else if hov {
            theme::hover_bg()
        } else {
            theme::elevated_bg()
        };
        ui.painter().rect_filled(draw_rect, corner, fill);
        if glass {
            theme::paint_glass_sheen_alpha(ui.painter(), draw_rect, r as f32, false, 0.55);
        }
        ui.painter().rect_stroke(
            draw_rect,
            corner,
            Stroke::new(0.85, if glass { theme::glass_border_subtle() } else { theme::BORDER_SUBTLE }),
            StrokeKind::Inside,
        );
    }

    let text_pos = Pos2::new(
        draw_rect.center().x - galley.size().x * 0.5,
        draw_rect.center().y - galley.size().y * 0.5,
    );
    ui.painter().galley(text_pos, galley, text_col);
    resp
}

pub fn liquid_glass_pill(
    ui: &mut egui::Ui,
    label: &str,
    selected: bool,
    min_size: Vec2,
) -> egui::Response {
    liquid_glass_button(ui, label, selected, min_size)
}

pub fn liquid_glass_segmented_control(
    ui: &mut egui::Ui,
    id: Id,
    labels: &[String],
    selected_idx: usize,
) -> Option<usize> {
    if labels.is_empty() {
        return None;
    }
    let avail_w = ui.available_width().max(180.0);
    let h = 34.0;
    let (trough_rect, _) = ui.allocate_exact_size(Vec2::new(avail_w, h), Sense::hover());
    let glass = theme::is_liquid_glass();
    let trough_r = CornerRadius::same(theme::RADIUS_MD);

    let trough_fill = if glass {
        theme::glass_card_fill()
    } else {
        theme::BG_SURFACE
    };
    let trough_stroke = if glass {
        theme::glass_border_subtle()
    } else {
        theme::BORDER_SUBTLE
    };
    ui.painter().rect_filled(trough_rect, trough_r, trough_fill);
    ui.painter().rect_stroke(
        trough_rect,
        trough_r,
        Stroke::new(0.85, trough_stroke),
        StrokeKind::Inside,
    );

    let pad = 3.0;
    let inner = trough_rect.shrink(pad);
    let seg_w = inner.width() / labels.len() as f32;
    let anim_idx = spring_animate(
        ui.ctx(),
        id.with("seg_idx"),
        selected_idx.min(labels.len() - 1) as f32,
        320.0,
        0.70,
    );

    let pill_rect = Rect::from_min_size(
        Pos2::new(inner.left() + seg_w * anim_idx, inner.top()),
        Vec2::new(seg_w, inner.height()),
    );
    let pill_r = CornerRadius::same(theme::RADIUS_SM);
    ui.painter().rect_filled(pill_rect, pill_r, theme::accent());
    if glass {
        theme::paint_glass_sheen_alpha(ui.painter(), pill_rect, theme::RADIUS_SM as f32, false, 0.50);
    }

    let mut clicked = None;
    for (idx, lbl) in labels.iter().enumerate() {
        let seg_rect = Rect::from_min_size(
            Pos2::new(inner.left() + seg_w * idx as f32, inner.top()),
            Vec2::new(seg_w, inner.height()),
        );
        let resp = ui.interact(seg_rect, id.with(("seg_btn", idx)), Sense::click());
        if resp.hovered() {
            ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
        }
        if resp.clicked() {
            clicked = Some(idx);
        }
        let col = if idx == selected_idx {
            theme::on_accent()
        } else if resp.hovered() {
            theme::TEXT_PRIMARY
        } else {
            theme::TEXT_SECONDARY
        };
        let galley = ui
            .painter()
            .layout_no_wrap(lbl.clone(), FontId::proportional(12.5), col);
        let pos = Pos2::new(
            seg_rect.center().x - galley.size().x * 0.5,
            seg_rect.center().y - galley.size().y * 0.5,
        );
        ui.painter().galley(pos, galley, col);
    }
    clicked
}

pub fn liquid_glass_progress_bar(
    ui: &mut egui::Ui,
    fraction: f32,
    color: Color32,
    height: f32,
    animating: bool,
) {
    let frac = fraction.clamp(0.0, 1.0);
    let avail_w = ui.available_width().max(40.0);
    let (track_rect, _) = ui.allocate_exact_size(Vec2::new(avail_w, height), Sense::hover());
    let glass = theme::is_liquid_glass();
    let r = (height * 0.5).round().clamp(2.0, 16.0) as u8;
    let corner = CornerRadius::same(r);

    let track_fill = if theme::is_oled_black() {
        if glass {
            Color32::from_rgba_unmultiplied(24, 24, 29, 205)
        } else {
            Color32::from_rgb(39, 39, 42)
        }
    } else if glass {
        Color32::from_rgba_unmultiplied(18, 24, 38, 170)
    } else {
        Color32::from_rgb(38, 42, 56)
    };
    ui.painter().rect_filled(track_rect, corner, track_fill);
    if glass {
        ui.painter().rect_stroke(
            track_rect,
            corner,
            Stroke::new(0.8, Color32::from_rgba_unmultiplied(255, 255, 255, 26)),
            StrokeKind::Inside,
        );
    }

    if frac > 0.0 {
        let fill_w = (track_rect.width() * frac).max(height.max(4.0)).min(track_rect.width());
        let fill_rect = Rect::from_min_size(track_rect.min, Vec2::new(fill_w, height));
        ui.painter().rect_filled(fill_rect, corner, color);
        if glass && animating {
            let t = (ui.ctx().input(|i| i.time) * 0.85).fract() as f32;
            let cx = fill_rect.left() + fill_rect.width() * t;
            let cp = ui.painter().with_clip_rect(fill_rect);
            theme::draw_radial_glow(
                &cp,
                Pos2::new(cx, fill_rect.center().y),
                (fill_rect.width() * 0.25).clamp(16.0, 48.0),
                Color32::WHITE,
                48,
            );
            ui.ctx().request_repaint();
        }
    }
}
