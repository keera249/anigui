use crate::theme;
use egui::{Color32, CornerRadius, Pos2, Rect, Sense, Stroke, StrokeKind, Vec2};
use std::hash::Hash;

pub fn lerp_color(a: Color32, b: Color32, t: f32) -> Color32 {
    let t = t.clamp(0.0, 1.0);
    Color32::from_rgba_unmultiplied(
        (a.r() as f32 + (b.r() as f32 - a.r() as f32) * t).round() as u8,
        (a.g() as f32 + (b.g() as f32 - a.g() as f32) * t).round() as u8,
        (a.b() as f32 + (b.b() as f32 - a.b() as f32) * t).round() as u8,
        (a.a() as f32 + (b.a() as f32 - a.a() as f32) * t).round() as u8,
    )
}

#[inline]
pub fn uses_stacked_deck(count: usize) -> bool {
    count >= 3
}

#[derive(Clone, Copy)]
pub struct DeckCardParams {
    pub focus: f32,
    pub dim: f32,
    pub interactive_actions: bool,
    pub hovered_override: Option<bool>,
    pub draw_shadow: bool,
}

impl Default for DeckCardParams {
    fn default() -> Self {
        Self {
            focus: 0.0,
            dim: 0.0,
            interactive_actions: true,
            hovered_override: None,
            draw_shadow: false,
        }
    }
}

#[derive(Clone, Default)]
struct DeckAnimState {
    hovered_idx: Option<usize>,
    focus: Vec<f32>,
    offset_x: Vec<f32>,
    scale: Vec<f32>,
    lift_y: Vec<f32>,
    dim: Vec<f32>,
    last_rects: Vec<Rect>,
    last_draw_order: Vec<usize>,
}

pub fn deck_draw_order(focus: &[f32], hovered_idx: Option<usize>) -> Vec<usize> {
    let mut order: Vec<usize> = (0..focus.len()).collect();
    order.sort_by_key(|&i| {
        let is_hovered = hovered_idx == Some(i);
        let focus_q = (focus[i].clamp(0.0, 1.0) * 1000.0).round() as i32;
        let dist_rank = match hovered_idx {
            Some(h) => -(i.abs_diff(h) as i32),
            None => -(i as i32),
        };
        (is_hovered, focus_q, dist_rank)
    });
    order
}

pub fn resolve_deck_hover(
    pointer_pos: Option<Pos2>,
    clip_rect: Rect,
    deck_rect: Rect,
    prev_hovered: Option<usize>,
    rendered_rects: &[Rect],
    slot_rects: &[Rect],
    draw_order: &[usize],
) -> Option<usize> {
    let pos = pointer_pos?;
    if !clip_rect.contains(pos) || !deck_rect.contains(pos) {
        return None;
    }
    if let Some(h) = prev_hovered {
        if let Some(r) = rendered_rects.get(h) {
            if r.is_positive() && r.expand(2.0).contains(pos) {
                return Some(h);
            }
        }
    }
    for &idx in draw_order.iter().rev() {
        if let Some(r) = rendered_rects.get(idx) {
            if r.is_positive() && r.contains(pos) {
                return Some(idx);
            }
        }
    }
    for (idx, r) in slot_rects.iter().enumerate() {
        if r.contains(pos) {
            return Some(idx);
        }
    }
    None
}

/// Paints soft elevation shadow and theme-tinted focus glow behind a stacked-deck card.
pub fn paint_deck_card_elevation(
    painter: &egui::Painter,
    card_rect: Rect,
    corner_val: u8,
    focus: f32,
    glass: bool,
) {
    let shadow_rect = card_rect
        .translate(Vec2::new(0.0, 4.0 + 2.0 * focus))
        .expand(2.5 + 3.5 * focus);
    painter.rect_filled(
        shadow_rect,
        CornerRadius::same(corner_val + 4),
        Color32::from_rgba_unmultiplied(4, 6, 10, (68.0 + 48.0 * focus).round() as u8),
    );
    if focus > 0.04 {
        let glow_col = if glass {
            theme::accent_hover()
        } else {
            theme::accent()
        };
        let glow_alpha = ((if glass { 56.0 } else { 40.0 }) * focus).round() as u8;
        painter.rect_filled(
            card_rect.expand(2.0 + 3.0 * focus),
            CornerRadius::same(corner_val + 3),
            Color32::from_rgba_unmultiplied(glow_col.r(), glow_col.g(), glow_col.b(), glow_alpha),
        );
    }
}

/// Paints glass sheen, depth dimming, and focus border stroke on top of a stacked-deck card.
pub fn paint_deck_card_overlay(
    painter: &egui::Painter,
    card_rect: Rect,
    corner_val: u8,
    focus: f32,
    dim: f32,
    glass: bool,
) {
    let card_radius = CornerRadius::same(corner_val);
    if glass {
        theme::paint_glass_sheen(painter, card_rect, corner_val as f32, focus > 0.45);
    }
    if dim > 0.005 {
        let dim_alpha = (255.0 * dim.clamp(0.0, 0.55)).round() as u8;
        painter.rect_filled(
            card_rect,
            card_radius,
            Color32::from_rgba_unmultiplied(7, 9, 15, dim_alpha),
        );
    }
    let active_border = if glass {
        theme::accent_hover()
    } else {
        theme::accent()
    };
    let rest_border = theme::glass_border_subtle();
    let border_col = lerp_color(rest_border, active_border, focus);
    let border_stroke = Stroke::new(1.0 + 0.8 * focus, border_col);
    painter.rect_stroke(card_rect, card_radius, border_stroke, StrokeKind::Inside);
}

/// Renders an interactive iOS App Switcher-style overlapping card deck with hover-to-front
/// z-ordering and neighbor spreading.
pub fn render_stacked_deck<F>(
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    id_salt: impl Hash + std::fmt::Debug,
    count: usize,
    base_w: f32,
    base_h: f32,
    mut render_card: F,
) where
    F: FnMut(&mut egui::Ui, usize, Rect, DeckCardParams),
{
    const REST_SCALE_FRONT: f32 = 0.98;
    const REST_SCALE_NEAR: f32 = 0.95;
    const REST_SCALE_FAR: f32 = 0.93;
    const HOVER_SCALE: f32 = 1.06;
    const NEIGHBOR_SCALE_NEAR: f32 = 0.92;
    const NEIGHBOR_SCALE_FAR: f32 = 0.89;
    const HOVER_LIFT_Y: f32 = -6.0;
    const SMOOTH_K: f32 = 14.0;

    if count == 0 {
        return;
    }

    let overlap = (base_w * 0.24).clamp(32.0, 46.0).round();
    let stride = (base_w - overlap).max(60.0);
    let spread_px = (overlap * 0.68 + 12.0).round();
    let pad_x = (spread_px + 12.0).round();
    let pad_top = 18.0_f32;
    let pad_bottom = 16.0_f32;

    let deck_w = pad_x * 2.0 + base_w + (count.saturating_sub(1) as f32) * stride;
    let deck_h = (base_h * HOVER_SCALE).ceil() + pad_top + pad_bottom;
    let (deck_rect, _) = ui.allocate_exact_size(Vec2::new(deck_w, deck_h), Sense::empty());

    let slot_cy = deck_rect.top() + pad_top + (base_h * HOVER_SCALE) * 0.5;
    let slot_rects: Vec<Rect> = (0..count)
        .map(|i| {
            let cx = deck_rect.left() + pad_x + base_w * 0.5 + (i as f32) * stride;
            Rect::from_center_size(Pos2::new(cx, slot_cy), Vec2::new(base_w, base_h))
        })
        .collect();

    let anim_id = ui.make_persistent_id(("stacked_deck_anim", id_salt));
    let mut anim = ui
        .ctx()
        .data(|d| d.get_temp::<DeckAnimState>(anim_id))
        .unwrap_or_default();

    if anim.focus.len() != count {
        anim.focus = (0..count).map(|i| if i == 0 { 0.25 } else { 0.0 }).collect();
        anim.offset_x = vec![0.0; count];
        anim.scale = (0..count)
            .map(|i| match i {
                0 => REST_SCALE_FRONT,
                1 => REST_SCALE_NEAR,
                _ => REST_SCALE_FAR,
            })
            .collect();
        anim.lift_y = (0..count)
            .map(|i| match i {
                0 => 0.0,
                1 => 1.5,
                _ => (i.min(3) as f32) * 1.5,
            })
            .collect();
        anim.dim = (0..count)
            .map(|i| match i {
                0 => 0.0,
                1 => 0.14,
                _ => 0.22,
            })
            .collect();
        anim.last_rects = slot_rects.clone();
        anim.last_draw_order = deck_draw_order(&anim.focus, None);
        anim.hovered_idx = None;
    }

    let pointer_pos = ctx.input(|i| i.pointer.hover_pos());
    let clip_rect = ui.clip_rect();
    let hovered_idx = resolve_deck_hover(
        pointer_pos,
        clip_rect,
        deck_rect,
        anim.hovered_idx,
        &anim.last_rects,
        &slot_rects,
        &anim.last_draw_order,
    );
    anim.hovered_idx = hovered_idx;

    let dt = ctx.input(|i| i.stable_dt).clamp(0.001, 0.05);
    let alpha = 1.0 - (-SMOOTH_K * dt).exp();
    let mut animating = false;

    for i in 0..count {
        let (t_focus, t_offset, t_scale, t_lift, t_dim) = match hovered_idx {
            Some(h) if i == h => (1.0, 0.0, HOVER_SCALE, HOVER_LIFT_Y, 0.0),
            Some(h) => {
                let dist = i.abs_diff(h);
                let sign = if i < h { -1.0 } else { 1.0 };
                let s = if dist == 1 {
                    NEIGHBOR_SCALE_NEAR
                } else {
                    NEIGHBOR_SCALE_FAR
                };
                let l = if dist == 1 { 2.0 } else { 4.0 };
                let d = if dist == 1 { 0.24 } else { 0.34 };
                (0.0, sign * spread_px, s, l, d)
            }
            None => match i {
                0 => (0.25, 0.0, REST_SCALE_FRONT, 0.0, 0.0),
                1 => (0.0, 0.0, REST_SCALE_NEAR, 1.5, 0.14),
                _ => (0.0, 0.0, REST_SCALE_FAR, (i.min(3) as f32) * 1.5, 0.22),
            },
        };

        let step = |cur: &mut f32, target: f32, eps: f32, animating: &mut bool| {
            *cur += (target - *cur) * alpha;
            if (*cur - target).abs() > eps {
                *animating = true;
            } else {
                *cur = target;
            }
        };

        step(&mut anim.focus[i], t_focus, 0.002, &mut animating);
        step(&mut anim.offset_x[i], t_offset, 0.15, &mut animating);
        step(&mut anim.scale[i], t_scale, 0.002, &mut animating);
        step(&mut anim.lift_y[i], t_lift, 0.15, &mut animating);
        step(&mut anim.dim[i], t_dim, 0.002, &mut animating);
    }

    if animating {
        ctx.request_repaint();
    }

    let draw_order = deck_draw_order(&anim.focus, hovered_idx);
    let mut rendered_rects = vec![Rect::NOTHING; count];
    for i in 0..count {
        let cx = slot_rects[i].center().x + anim.offset_x[i];
        let cy = slot_cy + anim.lift_y[i];
        rendered_rects[i] = Rect::from_center_size(
            Pos2::new(cx, cy),
            Vec2::new(base_w * anim.scale[i], base_h * anim.scale[i]),
        );
    }

    let cull_rect = clip_rect.expand(48.0);
    for &i in &draw_order {
        let card_rect = rendered_rects[i];
        if !cull_rect.intersects(card_rect) {
            continue;
        }
        let is_hovered_card = hovered_idx == Some(i);
        let interactive_actions = match hovered_idx {
            Some(h) => h == i,
            None => i == 0,
        };
        render_card(
            ui,
            i,
            card_rect,
            DeckCardParams {
                focus: anim.focus[i],
                dim: anim.dim[i],
                interactive_actions,
                hovered_override: Some(is_hovered_card),
                draw_shadow: true,
            },
        );
    }

    anim.last_rects = rendered_rects;
    anim.last_draw_order = draw_order;
    ui.ctx().data_mut(|d| d.insert_temp(anim_id, anim));
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn deck_threshold_uses_row_for_under_three_and_deck_for_three_or_more() {
        assert!(!uses_stacked_deck(0));
        assert!(!uses_stacked_deck(1));
        assert!(!uses_stacked_deck(2));
        assert!(uses_stacked_deck(3));
        assert!(uses_stacked_deck(8));
    }

    #[test]
    fn deck_draw_order_places_hovered_card_last_and_front_card_last_at_rest() {
        let rest_focus = [0.25, 0.0, 0.0, 0.0];
        let rest_order = deck_draw_order(&rest_focus, None);
        assert_eq!(rest_order, vec![3, 2, 1, 0]);

        let hover_focus = [0.0, 0.0, 1.0, 0.0];
        let hover_order = deck_draw_order(&hover_focus, Some(2));
        assert_eq!(hover_order.last(), Some(&2));
    }

    #[test]
    fn deck_hover_hysteresis_locks_active_card_and_switches_cleanly() {
        let clip = Rect::from_min_size(Pos2::ZERO, Vec2::new(1000.0, 400.0));
        let deck = Rect::from_min_size(Pos2::ZERO, Vec2::new(800.0, 320.0));
        let slot_rects = vec![
            Rect::from_min_size(Pos2::new(20.0, 20.0), Vec2::new(160.0, 260.0)),
            Rect::from_min_size(Pos2::new(140.0, 20.0), Vec2::new(160.0, 260.0)),
            Rect::from_min_size(Pos2::new(260.0, 20.0), Vec2::new(160.0, 260.0)),
        ];
        let rendered = vec![
            Rect::from_min_size(Pos2::new(0.0, 24.0), Vec2::new(148.0, 240.0)),
            Rect::from_min_size(Pos2::new(135.0, 12.0), Vec2::new(170.0, 276.0)),
            Rect::from_min_size(Pos2::new(295.0, 24.0), Vec2::new(148.0, 240.0)),
        ];
        let draw_order = vec![0, 2, 1];

        let locked = resolve_deck_hover(
            Some(Pos2::new(306.0, 120.0)),
            clip,
            deck,
            Some(1),
            &rendered,
            &slot_rects,
            &draw_order,
        );
        assert_eq!(locked, Some(1));

        let switched = resolve_deck_hover(
            Some(Pos2::new(340.0, 120.0)),
            clip,
            deck,
            Some(1),
            &rendered,
            &slot_rects,
            &draw_order,
        );
        assert_eq!(switched, Some(2));

        let outside = resolve_deck_hover(
            Some(Pos2::new(900.0, 120.0)),
            clip,
            deck,
            Some(2),
            &rendered,
            &slot_rects,
            &draw_order,
        );
        assert_eq!(outside, None);
    }
}
