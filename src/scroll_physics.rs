use egui::{Pos2, Rect, Vec2};
use std::sync::OnceLock;

const WHEEL_DECAY: f32 = 5.8;
const WHEEL_IMPULSE_GAIN: f32 = 1.45;
const WHEEL_MAX_VEL: f32 = 7000.0;
const WHEEL_STOP_SPEED: f32 = 14.0;

const H_DRAG_DECAY: f32 = 4.2;
const H_DRAG_THRESHOLD_PX: f32 = 6.0;
const H_DRAG_MAX_VEL: f32 = 4500.0;
const H_DRAG_MIN_RELEASE_VEL: f32 = 35.0;
const H_DRAG_STOP_SPEED: f32 = 10.0;

static REDUCED_MOTION: OnceLock<bool> = OnceLock::new();

pub fn reduced_motion_enabled() -> bool {
    *REDUCED_MOTION.get_or_init(|| {
        std::env::var("ANI_GUI_REDUCED_MOTION")
            .ok()
            .is_some_and(|v| matches!(v.trim(), "1" | "true" | "TRUE" | "yes"))
            || std::env::var("GTK_ENABLE_ANIMATIONS")
                .ok()
                .is_some_and(|v| matches!(v.trim(), "0" | "false" | "FALSE" | "no"))
    })
}

#[derive(Clone, Copy, Default)]
struct WheelMomentumState {
    vel: Vec2,
    last_step: Vec2,
    last_tab_hash: u64,
}

#[derive(Clone, Copy)]
struct HRowMomentumState {
    offset_x: f32,
    vel_x: f32,
    target_x: Option<f32>,
    viewport_rect: Rect,
    max_offset_x: f32,
    press_origin: Option<Pos2>,
    is_dragging: bool,
    drag_vel_ema: f32,
}

impl Default for HRowMomentumState {
    fn default() -> Self {
        Self {
            offset_x: 0.0,
            vel_x: 0.0,
            target_x: None,
            viewport_rect: Rect::NOTHING,
            max_offset_x: 0.0,
            press_origin: None,
            is_dragging: false,
            drag_vel_ema: 0.0,
        }
    }
}

fn wheel_momentum_id() -> egui::Id {
    egui::Id::new("global_wheel_momentum_state")
}

fn carousel_suppress_click_id() -> egui::Id {
    egui::Id::new("carousel_drag_suppress_click")
}

pub fn is_carousel_click_suppressed(ctx: &egui::Context) -> bool {
    ctx.data(|d| d.get_temp::<bool>(carousel_suppress_click_id()))
        .unwrap_or(false)
}

fn set_carousel_click_suppressed(ctx: &egui::Context, suppressed: bool) {
    ctx.data_mut(|d| d.insert_temp(carousel_suppress_click_id(), suppressed));
}

/// Integrates a single axis of wheel velocity over `dt` using exact exponential decay.
pub fn step_wheel_axis(vel: &mut f32, raw_delta: f32, dt: f32) -> f32 {
    if raw_delta.abs() > 0.001 {
        if raw_delta * *vel < 0.0 {
            *vel = 0.0;
        }
        *vel = (*vel + raw_delta * WHEEL_DECAY * WHEEL_IMPULSE_GAIN)
            .clamp(-WHEEL_MAX_VEL, WHEEL_MAX_VEL);
    }
    if vel.abs() <= 0.001 {
        *vel = 0.0;
        return 0.0;
    }
    let decay = (-WHEEL_DECAY * dt).exp();
    let step = *vel * (1.0 - decay) / WHEEL_DECAY;
    *vel *= decay;
    if vel.abs() < WHEEL_STOP_SPEED && raw_delta.abs() <= 0.001 {
        *vel = 0.0;
    }
    step
}

/// Integrates horizontal drag-release momentum over `dt` and clamps cleanly at `[0.0, max_offset]`.
pub fn step_horizontal_coast(offset_x: &mut f32, vel_x: &mut f32, max_offset: f32, dt: f32) -> bool {
    if vel_x.abs() <= H_DRAG_STOP_SPEED {
        *vel_x = 0.0;
        return false;
    }
    let decay = (-H_DRAG_DECAY * dt).exp();
    let step = *vel_x * (1.0 - decay) / H_DRAG_DECAY;
    *offset_x += step;
    *vel_x *= decay;

    if *offset_x <= 0.0 {
        *offset_x = 0.0;
        if *vel_x < 0.0 {
            *vel_x = 0.0;
        }
    } else if *offset_x >= max_offset {
        *offset_x = max_offset;
        if *vel_x > 0.0 {
            *vel_x = 0.0;
        }
    }
    if vel_x.abs() <= H_DRAG_STOP_SPEED {
        *vel_x = 0.0;
    }
    vel_x.abs() > 0.0
}

pub fn begin_frame_wheel_momentum(ctx: &egui::Context, tab_discriminant: u64) {
    set_carousel_click_suppressed(ctx, false);

    let mut state = ctx
        .data(|d| d.get_temp::<WheelMomentumState>(wheel_momentum_id()))
        .unwrap_or_default();

    let (raw_delta, dt, zoom_delta, any_pressed) = ctx.input(|i| {
        (
            i.smooth_scroll_delta,
            i.stable_dt.clamp(0.001, 0.05),
            i.zoom_delta(),
            i.pointer.any_pressed(),
        )
    });
    let is_zooming = (zoom_delta - 1.0).abs() > 1e-4;
    let is_scrollbar_or_widget_drag = ctx.dragged_id().is_some();

    if state.last_tab_hash != tab_discriminant
        || is_zooming
        || any_pressed
        || is_scrollbar_or_widget_drag
    {
        state.vel = Vec2::ZERO;
        state.last_step = Vec2::ZERO;
        state.last_tab_hash = tab_discriminant;
    }

    if reduced_motion_enabled() || is_zooming {
        state.vel = Vec2::ZERO;
        state.last_step = Vec2::ZERO;
        ctx.data_mut(|d| d.insert_temp(wheel_momentum_id(), state));
        return;
    }

    let step_x = step_wheel_axis(&mut state.vel.x, raw_delta.x, dt);
    let step_y = step_wheel_axis(&mut state.vel.y, raw_delta.y, dt);
    let step = Vec2::new(step_x, step_y);
    state.last_step = step;

    if step != Vec2::ZERO {
        ctx.input_mut(|i| i.smooth_scroll_delta = step);
    }
    if state.vel != Vec2::ZERO {
        ctx.request_repaint();
    }

    ctx.data_mut(|d| d.insert_temp(wheel_momentum_id(), state));
}

pub fn end_frame_wheel_momentum(ctx: &egui::Context) {
    if reduced_motion_enabled() {
        return;
    }
    let leftover = ctx.input(|i| i.smooth_scroll_delta);
    ctx.data_mut(|d| {
        if let Some(mut state) = d.get_temp::<WheelMomentumState>(wheel_momentum_id()) {
            for axis in 0..2 {
                if state.last_step[axis].abs() > 0.25
                    && leftover[axis].abs() > 0.25
                    && state.last_step[axis].signum() == leftover[axis].signum()
                {
                    state.vel[axis] = 0.0;
                }
            }
            d.insert_temp(wheel_momentum_id(), state);
        }
    });
}

/// Renders a horizontal `ScrollArea` with window-tracked click-drag & release inertial momentum.
pub fn horizontal_momentum_scroll<R>(
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    id_salt: impl std::hash::Hash + Copy + std::fmt::Debug,
    pending_target_x: Option<f32>,
    add_contents: impl FnOnce(&mut egui::Ui) -> R,
) -> egui::scroll_area::ScrollAreaOutput<R> {
    let state_id = ui.make_persistent_id(("hrow_momentum", id_salt));
    let mut state = ctx
        .data(|d| d.get_temp::<HRowMomentumState>(state_id))
        .unwrap_or_default();

    let wants_kb = ctx.egui_wants_keyboard_input();
    let (
        primary_pressed,
        primary_down,
        latest_pos,
        pointer_delta,
        wheel_delta,
        dt,
    ) = ctx.input(|i| {
        (
            i.pointer.primary_pressed(),
            i.pointer.primary_down(),
            i.pointer.latest_pos(),
            i.pointer.delta(),
            i.smooth_scroll_delta,
            i.stable_dt.clamp(0.001, 0.05),
        )
    });

    if let Some(nx) = pending_target_x {
        if reduced_motion_enabled() {
            state.offset_x = nx.clamp(0.0, state.max_offset_x.max(nx));
            state.target_x = None;
            state.vel_x = 0.0;
        } else {
            state.target_x = Some(nx.max(0.0));
            state.vel_x = 0.0;
        }
    }

    if state.viewport_rect.is_positive()
        && wheel_delta != Vec2::ZERO
        && latest_pos.is_some_and(|p| state.viewport_rect.contains(p))
    {
        state.vel_x = 0.0;
        state.target_x = None;
    }

    if primary_pressed
        && !wants_kb
        && state.max_offset_x > 1.0
        && state.viewport_rect.is_positive()
        && latest_pos.is_some_and(|p| state.viewport_rect.contains(p))
    {
        state.press_origin = latest_pos;
        state.vel_x = 0.0;
        state.target_x = None;
        state.drag_vel_ema = 0.0;
    }

    let mut suppress_click_this_frame = false;

    if primary_down {
        if let (Some(origin), Some(pos)) = (state.press_origin, latest_pos) {
            if !state.is_dragging {
                let total = pos - origin;
                if total.x.abs() > H_DRAG_THRESHOLD_PX && total.x.abs() >= total.y.abs() * 0.8 {
                    state.is_dragging = true;
                    state.vel_x = 0.0;
                    state.target_x = None;
                    state.drag_vel_ema = 0.0;
                }
            }
            if state.is_dragging {
                ctx.set_cursor_icon(egui::CursorIcon::Grabbing);
                state.offset_x = (state.offset_x - pointer_delta.x).clamp(0.0, state.max_offset_x);
                let inst_vel = (-pointer_delta.x / dt).clamp(-H_DRAG_MAX_VEL, H_DRAG_MAX_VEL);
                state.drag_vel_ema = state.drag_vel_ema * 0.55 + inst_vel * 0.45;
            }
        }
    } else {
        if state.is_dragging {
            suppress_click_this_frame = true;
            if !reduced_motion_enabled() && state.drag_vel_ema.abs() > H_DRAG_MIN_RELEASE_VEL {
                state.vel_x = state.drag_vel_ema.clamp(-H_DRAG_MAX_VEL, H_DRAG_MAX_VEL);
            } else {
                state.vel_x = 0.0;
            }
        }
        state.is_dragging = false;
        state.press_origin = None;
        state.drag_vel_ema = 0.0;
    }

    let mut driving_offset = state.is_dragging || pending_target_x.is_some();

    if !state.is_dragging {
        if let Some(target) = state.target_x {
            let clamped_target = target.clamp(0.0, state.max_offset_x);
            let alpha = 1.0 - (-12.0 * dt).exp();
            state.offset_x += (clamped_target - state.offset_x) * alpha;
            driving_offset = true;
            if (clamped_target - state.offset_x).abs() < 0.75 {
                state.offset_x = clamped_target;
                state.target_x = None;
            } else {
                ctx.request_repaint();
            }
        } else if !reduced_motion_enabled() && state.vel_x.abs() > H_DRAG_STOP_SPEED {
            if step_horizontal_coast(&mut state.offset_x, &mut state.vel_x, state.max_offset_x, dt) {
                ctx.request_repaint();
            }
            driving_offset = true;
        } else {
            state.vel_x = 0.0;
        }
    }

    let mut scroll = egui::ScrollArea::horizontal()
        .id_salt(id_salt)
        .scroll_source(egui::scroll_area::ScrollSource {
            scroll_bar: true,
            drag: egui::scroll_area::DragScroll::Never,
            mouse_wheel: true,
        });
    if driving_offset {
        scroll = scroll.horizontal_scroll_offset(state.offset_x.clamp(0.0, state.max_offset_x.max(0.0)));
    }

    if suppress_click_this_frame {
        set_carousel_click_suppressed(ctx, true);
    }
    let out = scroll.show(ui, add_contents);
    if suppress_click_this_frame {
        set_carousel_click_suppressed(ctx, false);
    }

    state.offset_x = out.state.offset.x;
    state.viewport_rect = out.inner_rect;
    state.max_offset_x = (out.content_size.x - out.inner_rect.width()).max(0.0);
    ctx.data_mut(|d| d.insert_temp(state_id, state));

    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wheel_momentum_decays_to_rest_smoothly() {
        let mut vel = 0.0;
        let mut moved = 0.0;
        moved += step_wheel_axis(&mut vel, -40.0, 1.0 / 60.0);
        assert!(vel < -100.0);
        for _ in 0..180 {
            moved += step_wheel_axis(&mut vel, 0.0, 1.0 / 60.0);
        }
        assert_eq!(vel, 0.0);
        assert!(moved < -40.0);
    }

    #[test]
    fn wheel_momentum_reverses_instantly_on_opposite_input() {
        let mut vel = -600.0;
        let step = step_wheel_axis(&mut vel, 30.0, 1.0 / 60.0);
        assert!(vel > 0.0);
        assert!(step > 0.0);
    }

    #[test]
    fn horizontal_coast_clamps_and_stops_at_bounds() {
        let mut offset = 180.0;
        let mut vel = 1200.0;
        let still_moving = step_horizontal_coast(&mut offset, &mut vel, 200.0, 0.1);
        assert_eq!(offset, 200.0);
        assert_eq!(vel, 0.0);
        assert!(!still_moving);

        offset = 10.0;
        vel = -1200.0;
        let still_moving_left = step_horizontal_coast(&mut offset, &mut vel, 200.0, 0.1);
        assert_eq!(offset, 0.0);
        assert_eq!(vel, 0.0);
        assert!(!still_moving_left);
    }
}
