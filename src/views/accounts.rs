use crate::accounts::{
    ADMIN_USER_ID, AccountProfile, BUILTIN_AVATARS, decode_avatar_image_bytes, is_valid_pin,
    normalize_pin_digits, preset_avatar_value,
};
use crate::arabic_text::shape_for_egui;
use crate::i18n::{AppLanguage, icon_label, t, t_raw, ui_text, ui_wrapped};
use crate::theme;
use crate::ui::EmaApp;
use egui::{
    Color32, ColorImage, CornerRadius, Margin, Pos2, Rect, RichText, Sense, Stroke,
    TextureHandle, Vec2,
};
use egui_phosphor::regular as icons;
use std::collections::HashMap;

fn avatar_color(id: &str, is_admin: bool) -> Color32 {
    if is_admin || id == ADMIN_USER_ID {
        return theme::accent();
    }
    const PALETTE: [Color32; 8] = [
        Color32::from_rgb(37, 99, 235),  // Blue
        Color32::from_rgb(16, 185, 129), // Emerald
        Color32::from_rgb(245, 158, 11), // Amber
        Color32::from_rgb(139, 92, 246), // Violet
        Color32::from_rgb(6, 182, 212),  // Cyan
        Color32::from_rgb(236, 72, 153), // Pink
        Color32::from_rgb(234, 88, 12),  // Orange
        Color32::from_rgb(99, 102, 241), // Indigo
    ];
    let hash = id
        .bytes()
        .fold(0usize, |acc, b| acc.wrapping_mul(31).wrapping_add(b as usize));
    PALETTE[hash % PALETTE.len()]
}

fn initials_for(name: &str) -> String {
    let mut parts = name.split_whitespace();
    match (parts.next(), parts.next()) {
        (Some(a), Some(b)) => {
            let ca = a.chars().next().unwrap_or('U').to_ascii_uppercase();
            let cb = b.chars().next().unwrap_or(' ').to_ascii_uppercase();
            format!("{ca}{cb}")
        }
        (Some(a), None) => a.chars().take(2).collect::<String>().to_uppercase(),
        _ => "U".to_string(),
    }
}

pub(crate) fn filter_pin_digits(input: &mut String) {
    let filtered: String = normalize_pin_digits(input)
        .chars()
        .filter(|c| c.is_ascii_digit())
        .take(4)
        .collect();
    if *input != filtered {
        *input = filtered;
    }
}

fn decode_circular_avatar_texture(
    ctx: &egui::Context,
    cache: &mut HashMap<String, TextureHandle>,
    avatar_key: &str,
) -> Option<TextureHandle> {
    if let Some(handle) = cache.get(avatar_key) {
        return Some(handle.clone());
    }
    let bytes = decode_avatar_image_bytes(avatar_key)?;
    let img = image::load_from_memory(&bytes).ok()?;
    let (w, h) = (img.width(), img.height());
    let side = w.min(h).max(1);
    let cropped = img.crop_imm((w - side) / 2, (h - side) / 2, side, side);
    let target_dim = side.clamp(96, 192);
    let resized = cropped
        .resize_exact(target_dim, target_dim, image::imageops::FilterType::Triangle)
        .to_rgba8();

    let mut rgba = resized.into_raw();
    let center = (target_dim as f32 - 1.0) * 0.5;
    let radius = (target_dim as f32) * 0.5 - 0.5;
    for y in 0..target_dim {
        for x in 0..target_dim {
            let dx = x as f32 - center;
            let dy = y as f32 - center;
            let dist = (dx * dx + dy * dy).sqrt();
            let alpha_factor = (radius - dist + 0.75).clamp(0.0, 1.0);
            let idx = ((y * target_dim + x) * 4 + 3) as usize;
            rgba[idx] = ((rgba[idx] as f32) * alpha_factor).round() as u8;
        }
    }

    let color_img = ColorImage::from_rgba_unmultiplied([target_dim as usize, target_dim as usize], &rgba);
    let handle = ctx.load_texture(
        format!("avatar_{avatar_key}"),
        color_img,
        egui::TextureOptions::LINEAR,
    );
    cache.insert(avatar_key.to_string(), handle.clone());
    Some(handle)
}

pub fn draw_profile_avatar(
    ui: &mut egui::Ui,
    cache: &mut HashMap<String, TextureHandle>,
    profile: &AccountProfile,
    size: f32,
) {
    draw_avatar_from_value(
        ui,
        cache,
        profile.avatar.as_deref(),
        &profile.id,
        &profile.name,
        profile.is_admin,
        size,
    );
}

pub fn draw_avatar_from_value(
    ui: &mut egui::Ui,
    cache: &mut HashMap<String, TextureHandle>,
    avatar_value: Option<&str>,
    id: &str,
    name: &str,
    is_admin: bool,
    size: f32,
) {
    let (rect, _) = ui.allocate_exact_size(Vec2::splat(size), Sense::hover());
    if let Some(av_key) = avatar_value {
        if let Some(tex) = decode_circular_avatar_texture(ui.ctx(), cache, av_key) {
            ui.painter().image(
                tex.id(),
                rect,
                egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
                Color32::WHITE,
            );
            let ring_color = if is_admin {
                theme::accent()
            } else {
                Color32::from_rgba_unmultiplied(255, 255, 255, 70)
            };
            ui.painter().circle_stroke(
                rect.center(),
                size * 0.5,
                Stroke::new(if is_admin { 2.0 } else { 1.5 }, ring_color),
            );
            return;
        }
    }

    let bg = avatar_color(id, is_admin);
    ui.painter().circle_filled(rect.center(), size * 0.5, bg);
    ui.painter().circle_stroke(
        rect.center(),
        size * 0.5,
        Stroke::new(
            if is_admin { 2.0 } else { 1.5 },
            Color32::from_rgba_unmultiplied(255, 255, 255, 55),
        ),
    );
    ui.painter().text(
        rect.center(),
        egui::Align2::CENTER_CENTER,
        initials_for(name),
        egui::FontId::proportional(size * 0.36),
        if is_admin { theme::on_accent() } else { Color32::WHITE },
    );
}

pub(crate) fn draw_preset_avatar_picker(
    ui: &mut egui::Ui,
    cache: &mut HashMap<String, TextureHandle>,
    current_avatar: Option<&str>,
) -> Option<Option<String>> {
    let mut choice: Option<Option<String>> = None;
    ui.horizontal_wrapped(|ui| {
        ui.spacing_mut().item_spacing = Vec2::new(10.0, 10.0);
        for preset in BUILTIN_AVATARS {
            let val = preset_avatar_value(preset.id);
            let selected = current_avatar == Some(val.as_str());
            let tile_resp = ui
                .vertical(|ui| {
                    ui.set_width(64.0);
                    let (rect, resp) = ui.allocate_exact_size(Vec2::splat(56.0), Sense::click());
                    if let Some(tex) = decode_circular_avatar_texture(ui.ctx(), cache, &val) {
                        ui.painter().image(
                            tex.id(),
                            rect,
                            egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
                            Color32::WHITE,
                        );
                    }
                    let ring = if selected {
                        Stroke::new(2.5, theme::accent())
                    } else if resp.hovered() {
                        Stroke::new(2.0, Color32::WHITE)
                    } else {
                        Stroke::new(1.0, theme::BORDER_STRONG)
                    };
                    ui.painter().circle_stroke(rect.center(), 28.0, ring);
                    ui.add(
                        egui::Label::new(
                            RichText::new(preset.label)
                                .size(10.5)
                                .color(if selected {
                                    theme::TEXT_PRIMARY
                                } else {
                                    theme::TEXT_SECONDARY
                                }),
                        )
                        .truncate(),
                    );
                    resp
                })
                .inner;

            if tile_resp.hovered() {
                ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
            }
            if tile_resp.clicked() {
                choice = Some(Some(val));
            }
        }
    });
    choice
}

pub fn render_login_loading_screen(
    app: &mut EmaApp,
    root_ui: &mut egui::Ui,
    ctx: &egui::Context,
    profile: &AccountProfile,
) {
    ctx.request_repaint();

    let elapsed = app
        .login_loading_started_at
        .map(|t| t.elapsed().as_secs_f32())
        .unwrap_or(0.0);
    let is_ready = app.pending_login_success.is_some();
    let ready_elapsed = app
        .login_loading_ready_at
        .map(|t| t.elapsed().as_secs_f32())
        .unwrap_or(0.0);
    let glass_on = theme::is_liquid_glass();
    let enter_p = theme::ease_out_cubic((elapsed / 0.35).clamp(0.0, 1.0));
    let exit_p = if is_ready {
        theme::ease_in_out_cubic(((ready_elapsed - 0.17) / 0.28).clamp(0.0, 1.0))
    } else {
        0.0
    };
    let overall_alpha = ((1.0 - exit_p) * enter_p).clamp(0.0, 1.0);

    egui::CentralPanel::default()
        .frame(
            egui::Frame::NONE
                .fill(if glass_on { Color32::TRANSPARENT } else { theme::canvas_bg() })
                .inner_margin(Margin::symmetric(24, 24)),
        )
        .show(root_ui, |ui| {
            let max_r = ui.max_rect();
            if glass_on {
                theme::draw_ambient_backdrop(ui.painter(), max_r);
            }
            let min_dim = max_r.width().min(max_r.height()).max(200.0);
            let glow_col = if is_ready {
                theme::BADGE_ARABIC
            } else {
                theme::accent_hover()
            };
            theme::draw_radial_glow(
                ui.painter(),
                Pos2::new(max_r.center().x, max_r.top() + max_r.height() * 0.44),
                min_dim * (0.28 + 0.18 * enter_p),
                glow_col,
                (if glass_on { 52.0 } else { 32.0 } * overall_alpha).round() as u8,
            );
            ui.multiply_opacity(overall_alpha);

            let avail_h = ui.available_height();
            let top_pad = ((avail_h - 300.0) * 0.40).max(24.0);
            ui.add_space(top_pad);

            ui.vertical_centered(|ui| {
                // Animated circular avatar centerpiece with ripple waves + rotating arc
                let box_size = 152.0;
                let (outer_rect, _) =
                    ui.allocate_exact_size(Vec2::splat(box_size), Sense::hover());
                let center = outer_rect.center();

                // Expanding pulse ripples matching Launch Intro
                for phase_offset in [0.0_f32, 0.5] {
                    let t = (elapsed * 0.85 + phase_offset).fract();
                    let ripple_r = 54.0 + t * 32.0;
                    let alpha = ((1.0 - t) * 120.0 * overall_alpha).round() as u8;
                    let ripple_color = if is_ready {
                        Color32::from_rgba_unmultiplied(
                            theme::BADGE_ARABIC.r(),
                            theme::BADGE_ARABIC.g(),
                            theme::BADGE_ARABIC.b(),
                            alpha,
                        )
                    } else {
                        let ac = theme::accent();
                        Color32::from_rgba_unmultiplied(ac.r(), ac.g(), ac.b(), alpha)
                    };
                    ui.painter()
                        .circle_stroke(center, ripple_r, Stroke::new(2.0, ripple_color));
                }

                // Draw circular avatar centered inside outer_rect
                let avatar_size = 104.0 * (0.86 + 0.14 * theme::ease_out_back((elapsed / 0.38).clamp(0.0, 1.0)));
                let avatar_rect = egui::Rect::from_center_size(center, Vec2::splat(avatar_size));
                let mut child_ui = ui.new_child(egui::UiBuilder::new().max_rect(avatar_rect));
                draw_profile_avatar(&mut child_ui, &mut app.avatar_textures, profile, avatar_size);

                // Rotating glowing arc (or solid emerald ring when ready)
                let ring_r = 58.0;
                if is_ready {
                    let sweep = (ready_elapsed / 0.30).clamp(0.35, 1.0);
                    let steps = 48;
                    let max_i = ((steps as f32) * sweep).ceil() as usize;
                    let mut pts = Vec::with_capacity(max_i + 1);
                    for i in 0..=max_i {
                        let a = -std::f32::consts::FRAC_PI_2
                            + (i as f32 / steps as f32) * std::f32::consts::TAU;
                        pts.push(center + Vec2::new(a.cos(), a.sin()) * ring_r);
                    }
                    ui.painter()
                        .add(egui::Shape::line(pts, Stroke::new(3.5, theme::BADGE_ARABIC)));
                } else {
                    let start_angle = elapsed * 4.4;
                    let arc_len = std::f32::consts::PI * 0.72;
                    let steps = 32;
                    let mut pts = Vec::with_capacity(steps + 1);
                    for i in 0..=steps {
                        let a = start_angle + (i as f32 / steps as f32) * arc_len;
                        pts.push(center + Vec2::new(a.cos(), a.sin()) * ring_r);
                    }
                    ui.painter()
                        .add(egui::Shape::line(pts, Stroke::new(3.5, theme::accent_hover())));
                }

                ui.add_space(16.0);
                let title_text = if is_ready {
                    format!("Welcome back, {}!", shape_for_egui(&profile.name))
                } else {
                    format!("Signing in as {}...", shape_for_egui(&profile.name))
                };
                ui.label(
                    RichText::new(title_text)
                        .size(24.0)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );

                ui.add_space(8.0);
                let (bar_slot, _) = ui.allocate_exact_size(Vec2::new(140.0, 4.0), Sense::hover());
                let bar_p = theme::ease_out_cubic((elapsed / 0.45).clamp(0.0, 1.0));
                theme::draw_expanding_accent_bar(
                    ui.painter(),
                    bar_slot.center().x,
                    bar_slot.center().y,
                    112.0 * bar_p,
                    if is_ready { theme::BADGE_ARABIC } else { theme::accent_hover() },
                    bar_p * overall_alpha,
                );

                ui.add_space(8.0);
                let subtitle = if is_ready {
                    "Profile ready — opening E-MA..."
                } else if elapsed < 0.35 {
                    "Verifying 4-digit PIN..."
                } else {
                    "Syncing your lists, collections & watch history..."
                };
                ui.label(
                    RichText::new(subtitle)
                        .size(13.5)
                        .color(if is_ready {
                            theme::BADGE_ARABIC
                        } else {
                            theme::TEXT_SECONDARY
                        }),
                );

                ui.add_space(18.0);
                // Animated sleek progress bar
                let bar_w = 260.0;
                let bar_h = 6.0;
                let (bar_rect, _) =
                    ui.allocate_exact_size(Vec2::new(bar_w, bar_h), Sense::hover());
                ui.painter()
                    .rect_filled(bar_rect, CornerRadius::same(3), theme::BG_ELEVATED);

                if is_ready {
                    let frac = (ready_elapsed / 0.35).clamp(0.25, 1.0);
                    let fill_rect = egui::Rect::from_min_size(
                        bar_rect.min,
                        Vec2::new(bar_w * frac, bar_h),
                    );
                    ui.painter().rect_filled(
                        fill_rect,
                        CornerRadius::same(3),
                        theme::BADGE_ARABIC,
                    );
                } else {
                    let seg_w = 88.0;
                    let osc = ((elapsed * 2.8).sin() * 0.5) + 0.5;
                    let x = bar_rect.left() + osc * (bar_w - seg_w);
                    let seg_rect = egui::Rect::from_min_size(
                        egui::pos2(x, bar_rect.top()),
                        Vec2::new(seg_w, bar_h),
                    );
                    ui.painter()
                        .rect_filled(seg_rect, CornerRadius::same(3), theme::accent());
                }
            });
        });
}

pub fn render_login_screen(
    app: &mut EmaApp,
    root_ui: &mut egui::Ui,
    ctx: &egui::Context,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let active_theme = app.settings.theme;
    let sync_url = app.sync_config.normalized_url();
    // Top bar on login screen
    if theme::is_liquid_glass() {
        theme::draw_ambient_backdrop(root_ui.painter(), root_ui.max_rect());
    }
    egui::Panel::top("login_top_header")
        .frame(theme::chrome_bar_frame())
        .show(root_ui, |ui| {
            theme::header_row_dir(
                ui,
                rtl,
                |ui| {
                    ui.horizontal(|ui| {
                        theme::draw_ema_brand_logo(ui, active_theme, 24.0);
                        ui.add_space(6.0);
                        ui.label(
                            RichText::new("E-MA")
                                .size(18.0)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                    });
                    ui.add_space(8.0);
                    if sync_url.is_some() {
                        theme::pill_badge(
                            ui,
                            &t(lang, "accounts.cloud_sync"),
                            theme::BADGE_ARABIC,
                            theme::BG_ELEVATED,
                        );
                    } else {
                        theme::pill_badge(
                            ui,
                            &t(lang, "accounts.local_profiles"),
                            theme::TEXT_SECONDARY,
                            theme::BG_ELEVATED,
                        );
                    }
                },
                |ui| {
                    let lang_btn_lbl = if lang == AppLanguage::Arabic {
                        "English".to_string()
                    } else {
                        ui_text(AppLanguage::Arabic, "العربية")
                    };
                    if ui
                        .add(theme::secondary_button(format!(
                            "{} {}",
                            icons::TRANSLATE,
                            lang_btn_lbl
                        )))
                        .clicked()
                    {
                        app.toggle_language();
                    }
                },
            );
        });

    egui::CentralPanel::default()
        .frame(
            egui::Frame::NONE
                .fill(if theme::is_liquid_glass() { Color32::TRANSPARENT } else { theme::canvas_bg() })
                .inner_margin(Margin::symmetric(24, 24)),
        )
        .show(root_ui, |ui| {
            if theme::is_liquid_glass() {
                theme::draw_ambient_backdrop(ui.painter(), ui.max_rect());
            }
            egui::ScrollArea::vertical().show(ui, |ui| {
                let avail_h = ui.available_height();
                let top_pad = ((avail_h - 420.0) * 0.35).max(20.0);
                ui.add_space(top_pad);
                ui.vertical_centered(|ui| {
                    render_private_login_card(app, ui, ctx);
                });
            });
        });
}

fn render_private_login_card(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let active_theme = app.settings.theme;
    let glass_on = theme::is_liquid_glass();
    let field_align = if rtl {
        egui::Align::Max
    } else {
        egui::Align::Min
    };

    let elapsed = app
        .login_entered_at
        .map(|t| t.elapsed().as_secs_f32())
        .unwrap_or(1.5);
    if elapsed < 1.15 {
        ctx.request_repaint();
    }
    let card_p = theme::ease_out_cubic((elapsed / 0.48).clamp(0.0, 1.0));
    let emblem_p = (elapsed / 0.45).clamp(0.0, 1.0);
    let emblem_scale = 0.72 + 0.28 * theme::ease_out_back(emblem_p);
    let emblem_alpha = theme::ease_out_cubic((elapsed / 0.24).clamp(0.0, 1.0));
    let bar_p = theme::ease_out_cubic(((elapsed - 0.16) / 0.34).clamp(0.0, 1.0));
    let sweep_p = ((elapsed - 0.24) / 0.42).clamp(0.0, 1.0);
    let ring_p = ((elapsed - 0.05) / 0.65).clamp(0.0, 1.0);

    let max_r = ui.max_rect();
    let min_dim = max_r.width().min(max_r.height()).max(220.0);
    let glow_center = Pos2::new(max_r.center().x, max_r.top() + 190.0);
    theme::draw_radial_glow(
        ui.painter(),
        glow_center,
        min_dim * (0.28 + 0.14 * card_p),
        active_theme.accent_hover(),
        (if glass_on { 50.0 } else { 30.0 } * card_p).round() as u8,
    );
    if ring_p > 0.0 && ring_p < 1.0 {
        let r = 46.0 + min_dim * 0.22 * theme::ease_out_cubic(ring_p);
        let a = (95.0 * (1.0 - ring_p).powf(1.4)).round() as u8;
        let hc = active_theme.accent_hover();
        ui.painter().circle_stroke(
            glow_center,
            r,
            Stroke::new(1.5, Color32::from_rgba_unmultiplied(hc.r(), hc.g(), hc.b(), a)),
        );
    }

    ui.add_space(16.0 * (1.0 - card_p));
    ui.multiply_opacity(card_p.clamp(0.02, 1.0));

    let card_frame = if glass_on {
        theme::modal_frame()
    } else {
        theme::surface_card().stroke(Stroke::new(1.0, theme::BORDER_STRONG))
    };

    let card_resp = card_frame
        .inner_margin(Margin::symmetric(32, 28))
        .show(ui, |ui| {
            let card_w = ui.available_width().clamp(260.0, 390.0);
            ui.set_width(card_w);

            // E-MA Hero Medallion matching Launch Intro + title + shimmer bar
            ui.vertical_centered(|ui| {
                let (med_slot, _) = ui.allocate_exact_size(Vec2::splat(82.0), Sense::hover());
                let med_sz = 76.0 * emblem_scale;
                let med_rect = Rect::from_center_size(med_slot.center(), Vec2::splat(med_sz));
                theme::draw_ema_medallion(
                    ui.painter(),
                    ctx,
                    med_rect,
                    active_theme,
                    glass_on,
                    emblem_alpha,
                    sweep_p,
                );

                ui.add_space(12.0);
                ui.label(
                    RichText::new(t(lang, "accounts.login_title"))
                        .size(22.5)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                ui.add_space(8.0);
                let (bar_slot, _) = ui.allocate_exact_size(Vec2::new(130.0, 4.0), Sense::hover());
                theme::draw_expanding_accent_bar(
                    ui.painter(),
                    bar_slot.center().x,
                    bar_slot.center().y,
                    108.0 * bar_p,
                    active_theme.accent_hover(),
                    bar_p,
                );
                ui.add_space(8.0);
                ui.label(
                    RichText::new(ui_wrapped(lang, t_raw(lang, "accounts.login_subtitle"), 46))
                        .size(12.5)
                        .color(theme::TEXT_SECONDARY),
                );
            });

            ui.add_space(18.0);

            // Username field
            ui.with_layout(egui::Layout::top_down(field_align), |ui| {
                ui.label(
                    RichText::new(icon_label(
                        lang,
                        icons::USER,
                        t_raw(lang, "accounts.username_label"),
                    ))
                    .size(12.5)
                    .strong()
                    .color(theme::TEXT_SECONDARY),
                );
            });
            ui.add_space(5.0);
            let field_bg = if theme::is_oled_black() {
                if glass_on {
                    Color32::from_rgba_unmultiplied(10, 10, 13, 210)
                } else {
                    Color32::from_rgb(5, 5, 7)
                }
            } else if glass_on {
                Color32::from_rgba_unmultiplied(10, 14, 24, 185)
            } else {
                theme::BG_CANVAS
            };
            let user_resp = egui::Frame::NONE
                .fill(field_bg)
                .stroke(Stroke::new(1.0, theme::glass_border_strong()))
                .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                .inner_margin(Margin::symmetric(12, 8))
                .show(ui, |ui| {
                    ui.add_sized(
                        [(card_w - 24.0).max(120.0), 22.0],
                        egui::TextEdit::singleline(&mut app.login_username_input)
                            .frame(egui::Frame::NONE)
                            .hint_text(t(lang, "accounts.username_hint")),
                    )
                })
                .inner;
            if app.login_focus_username {
                user_resp.request_focus();
                app.login_focus_username = false;
            }
            if user_resp.changed() {
                app.login_error = None;
            }

            ui.add_space(14.0);

            // Password field + Show/Hide toggle
            ui.with_layout(egui::Layout::top_down(field_align), |ui| {
                ui.label(
                    RichText::new(icon_label(
                        lang,
                        icons::LOCK_KEY,
                        t_raw(lang, "accounts.password_label"),
                    ))
                    .size(12.5)
                    .strong()
                    .color(theme::TEXT_SECONDARY),
                );
            });
            ui.add_space(5.0);
            let toggle_w = 40.0;
            let gap = 8.0;
            let pass_inner_w = (card_w - toggle_w - gap - 24.0).max(100.0);
            let mut pass_changed = false;
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = gap;
                let pass_resp = egui::Frame::NONE
                    .fill(field_bg)
                    .stroke(Stroke::new(1.0, theme::glass_border_strong()))
                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                    .inner_margin(Margin::symmetric(12, 8))
                    .show(ui, |ui| {
                        ui.add_sized(
                            [pass_inner_w, 22.0],
                            egui::TextEdit::singleline(&mut app.login_password_input)
                                .frame(egui::Frame::NONE)
                                .password(!app.login_show_password)
                                .hint_text(t(lang, "accounts.password_hint")),
                        )
                    })
                    .inner;
                if pass_resp.changed() {
                    let norm = normalize_pin_digits(&app.login_password_input);
                    if norm != app.login_password_input {
                        app.login_password_input = norm;
                    }
                    pass_changed = true;
                }
                let eye_icon = if app.login_show_password {
                    icons::EYE_SLASH
                } else {
                    icons::EYE
                };
                let eye_tip = if app.login_show_password {
                    t(lang, "accounts.hide_password")
                } else {
                    t(lang, "accounts.show_password")
                };
                if ui
                    .add_sized(
                        [toggle_w, 38.0],
                        theme::secondary_button(eye_icon).corner_radius(CornerRadius::same(theme::RADIUS_MD)),
                    )
                    .on_hover_text(eye_tip)
                    .clicked()
                {
                    app.login_show_password = !app.login_show_password;
                }
            });
            if pass_changed {
                app.login_error = None;
            }

            ui.add_space(12.0);

            // Remember Me checkbox (checked by default)
            ui.with_layout(egui::Layout::top_down(field_align), |ui| {
                ui.checkbox(&mut app.login_remember_me, t(lang, "accounts.remember_me"));
            });

            if let Some(ref err) = app.login_error {
                ui.add_space(10.0);
                egui::Frame::NONE
                    .fill(Color32::from_rgb(56, 20, 26))
                    .stroke(Stroke::new(1.0, Color32::from_rgb(153, 27, 27)))
                    .corner_radius(CornerRadius::same(8))
                    .inner_margin(Margin::symmetric(12, 9))
                    .show(ui, |ui| {
                        ui.set_width((card_w - 24.0).max(120.0));
                        ui.label(
                            RichText::new(format!("{}  {}", icons::WARNING_CIRCLE, ui_text(lang, err)))
                                .size(12.5)
                                .color(Color32::from_rgb(252, 165, 165)),
                        );
                    });
            }

            ui.add_space(16.0);

            let can_submit = !app.account_sync_in_flight
                && !app.login_username_input.trim().is_empty()
                && !app.login_password_input.trim().is_empty();
            let enter_pressed = ctx.input(|i| i.key_pressed(egui::Key::Enter)) && can_submit;

            let sign_in_label = if app.account_sync_in_flight {
                t(lang, "accounts.signing_in")
            } else {
                icon_label(lang, icons::SIGN_IN, t_raw(lang, "accounts.sign_in"))
            };
            let sign_in_btn = ui.add_enabled(
                can_submit,
                theme::primary_button(sign_in_label)
                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                    .min_size(Vec2::new(card_w, 42.0)),
            );
            if app.account_sync_in_flight {
                ui.add_space(8.0);
                ui.vertical_centered(|ui| {
                    ui.spinner();
                });
            }
            if sign_in_btn.clicked() || enter_pressed {
                app.attempt_login_credentials(ctx.clone());
            }
        });
    if glass_on {
        theme::paint_glass_sheen(ui.painter(), card_resp.response.rect, theme::RADIUS_LG as f32, false);
    }
}

pub fn render_my_profile_card(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let Some(active_user) = app.logged_in_user.clone() else {
        return;
    };
    let lang = app.lang();
    let rtl = app.is_rtl();
    theme::section_title_dir(
        ui,
        rtl,
        &t(lang, "accounts.my_profile_kicker"),
        &t(lang, "accounts.my_profile"),
    );
    ui.add_space(8.0);

    theme::surface_card().show(ui, |ui| {
        ui.horizontal_wrapped(|ui| {
            draw_profile_avatar(ui, &mut app.avatar_textures, &active_user, 82.0);
            ui.add_space(10.0);
            ui.vertical(|ui| {
                ui.horizontal(|ui| {
                    ui.label(
                        RichText::new(shape_for_egui(&active_user.name))
                            .size(20.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    if active_user.is_admin {
                        theme::pill_badge(
                            ui,
                            &icon_label(lang, icons::CROWN, t_raw(lang, "accounts.admin")),
                            theme::accent_hover(),
                            theme::accent_subtle(),
                        );
                    }
                });
                ui.label(
                    RichText::new(ui_wrapped(lang, t_raw(lang, "accounts.profile_desc"), 64))
                        .size(12.5)
                        .color(theme::TEXT_SECONDARY),
                );
                ui.add_space(6.0);
                ui.horizontal_wrapped(|ui| {
                    if ui
                        .add(theme::primary_button(icon_label(
                            lang,
                            icons::UPLOAD_SIMPLE,
                            t_raw(lang, "accounts.upload_photo"),
                        )))
                        .clicked()
                    {
                        app.upload_profile_avatar_action(&active_user.id, ctx.clone());
                    }
                    if active_user.avatar.is_some()
                        && ui
                            .add(theme::secondary_button(t(lang, "accounts.reset_initials")))
                            .clicked()
                    {
                        app.set_profile_avatar_action(&active_user.id, None, ctx.clone());
                    }
                });
            });
        });

        ui.add_space(12.0);
        ui.horizontal_wrapped(|ui| {
            ui.label(
                RichText::new(t(lang, "settings.language"))
                    .size(12.5)
                    .strong()
                    .color(theme::TEXT_SECONDARY),
            );
            let before = app.settings.language;
            ui.selectable_value(
                &mut app.settings.language,
                AppLanguage::English,
                "English",
            );
            ui.selectable_value(
                &mut app.settings.language,
                AppLanguage::Arabic,
                ui_text(AppLanguage::Arabic, "العربية"),
            );
            if app.settings.language != before {
                app.save_settings_action();
            }
        });

        ui.add_space(10.0);
        ui.label(
            RichText::new(t(lang, "accounts.builtin_avatars"))
                .size(12.5)
                .strong()
                .color(theme::TEXT_SECONDARY),
        );
        ui.add_space(6.0);
        if let Some(chosen) = draw_preset_avatar_picker(
            ui,
            &mut app.avatar_textures,
            active_user.avatar.as_deref(),
        ) {
            app.set_profile_avatar_action(&active_user.id, chosen, ctx.clone());
        }

        ui.add_space(14.0);
        ui.separator();
        ui.add_space(10.0);
        ui.label(
            RichText::new(icon_label(
                lang,
                icons::LOCK_KEY,
                t_raw(lang, "accounts.change_pin_title"),
            ))
            .size(14.0)
            .strong()
            .color(theme::TEXT_PRIMARY),
        );
        ui.add_space(8.0);
        let mut submit_own_pin = false;
        ui.horizontal_wrapped(|ui| {
            ui.label(
                RichText::new(t(lang, "accounts.current_pin"))
                    .size(12.5)
                    .color(theme::TEXT_SECONDARY),
            );
            let cur_resp = ui.add_sized(
                [76.0, 28.0],
                egui::TextEdit::singleline(&mut app.profile_current_pin_input)
                    .password(true)
                    .horizontal_align(egui::Align::Center)
                    .hint_text("••••"),
            );
            filter_pin_digits(&mut app.profile_current_pin_input);
            if cur_resp.changed() {
                app.profile_pin_error = None;
            }

            ui.add_space(6.0);
            ui.label(
                RichText::new(t(lang, "accounts.new_pin"))
                    .size(12.5)
                    .color(theme::TEXT_SECONDARY),
            );
            let new_resp = ui.add_sized(
                [76.0, 28.0],
                egui::TextEdit::singleline(&mut app.profile_new_pin_input)
                    .password(true)
                    .horizontal_align(egui::Align::Center)
                    .hint_text("••••"),
            );
            filter_pin_digits(&mut app.profile_new_pin_input);
            if new_resp.changed() {
                app.profile_pin_error = None;
            }

            ui.add_space(6.0);
            ui.label(
                RichText::new(t(lang, "accounts.confirm_pin"))
                    .size(12.5)
                    .color(theme::TEXT_SECONDARY),
            );
            let conf_resp = ui.add_sized(
                [76.0, 28.0],
                egui::TextEdit::singleline(&mut app.profile_confirm_pin_input)
                    .password(true)
                    .horizontal_align(egui::Align::Center)
                    .hint_text("••••"),
            );
            filter_pin_digits(&mut app.profile_confirm_pin_input);
            if conf_resp.changed() {
                app.profile_pin_error = None;
            }

            ui.add_space(6.0);
            let can_submit = !app.account_sync_in_flight
                && is_valid_pin(&app.profile_current_pin_input)
                && is_valid_pin(&app.profile_new_pin_input)
                && is_valid_pin(&app.profile_confirm_pin_input);
            if ui
                .add_enabled(
                    can_submit,
                    theme::primary_button(t(lang, "accounts.update_pin_btn")),
                )
                .clicked()
            {
                submit_own_pin = true;
            }
        });
        if let Some(ref err) = app.profile_pin_error {
            ui.add_space(6.0);
            ui.label(
                RichText::new(ui_text(lang, err))
                    .size(12.0)
                    .color(Color32::from_rgb(252, 165, 165)),
            );
        }
        if submit_own_pin {
            app.change_own_pin_action(ctx.clone());
        }

        ui.add_space(14.0);
        ui.separator();
        ui.add_space(10.0);
        crate::views::utility::render_download_directory_editor(app, ui, ctx, true);

        ui.add_space(14.0);
        ui.separator();
        ui.add_space(10.0);
        ui.horizontal_wrapped(|ui| {
            if ui
                .add(theme::destructive_button(icon_label(
                    lang,
                    icons::SIGN_OUT,
                    t_raw(lang, "accounts.log_out"),
                )))
                .clicked()
            {
                app.switch_user_logout(ctx.clone());
            }
            let check_lbl = if app.update_checking {
                t(lang, "update.checking")
            } else {
                icon_label(lang, icons::ARROWS_CLOCKWISE, t_raw(lang, "update.check_btn"))
            };
            if ui
                .add_enabled(!app.update_checking && !app.update_installing, theme::secondary_button(check_lbl))
                .clicked()
            {
                app.check_for_updates_async(true, ctx.clone());
            }
            theme::pill_badge(
                ui,
                &format!("v{}", crate::models::VERSION_NUMBER),
                theme::TEXT_SECONDARY,
                theme::BG_ELEVATED,
            );
        });
    });
}

pub fn render_admin_users_view(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
) {
    let rtl = app.is_rtl();
    egui::ScrollArea::vertical()
        .id_salt("admin_users_scroll")
        .show(ui, |ui| {
        render_my_profile_card(app, ui, ctx);
        ui.add_space(14.0);
        let own_stats = crate::stats::compute_watch_stats(&app.library, &app.history, &app.cw_hidden);
        crate::views::stats::render_watch_stats_card(app, ui, &own_stats, ctx);
        ui.add_space(12.0);
        crate::views::stats::render_monthly_recap_section(app, ui, ctx);
        ui.add_space(14.0);
        crate::views::stats::render_bookmarks_showcase(app, ui, ctx);
        ui.add_space(18.0);

        if !app.is_admin_logged_in() {
            return;
        }

        // 2. Keera Admin Panel: Add User & Users Directory
        if app.is_admin_logged_in() {
            theme::section_title_dir(
                ui,
                rtl,
                "KEERA ADMIN PANEL",
                &format!("Users Directory ({})", app.accounts.profiles.len()),
            );
            ui.add_space(8.0);

            // Add New User Card
            theme::surface_card().show(ui, |ui| {
                ui.label(
                    RichText::new("Add New User")
                        .size(15.0)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                ui.add_space(6.0);
                ui.horizontal_wrapped(|ui| {
                    let preview_name = if app.admin_new_user_name.trim().is_empty() {
                        "New"
                    } else {
                        app.admin_new_user_name.trim()
                    };
                    draw_avatar_from_value(
                        ui,
                        &mut app.avatar_textures,
                        app.admin_new_user_avatar.as_deref(),
                        preview_name,
                        preview_name,
                        false,
                        40.0,
                    );
                    if ui
                        .add(theme::secondary_button(format!(
                            "{} Cycle Avatar",
                            icons::SHUFFLE
                        )))
                        .clicked()
                    {
                        let next = match app.admin_new_user_avatar.as_deref() {
                            None => Some(preset_avatar_value(BUILTIN_AVATARS[0].id)),
                            Some(cur) => {
                                let cur_id = cur.strip_prefix("preset:").unwrap_or("");
                                let pos = BUILTIN_AVATARS.iter().position(|a| a.id == cur_id);
                                match pos {
                                    Some(i) if i + 1 < BUILTIN_AVATARS.len() => {
                                        Some(preset_avatar_value(BUILTIN_AVATARS[i + 1].id))
                                    }
                                    _ => None,
                                }
                            }
                        };
                        app.admin_new_user_avatar = next;
                    }

                    ui.label("Name:");
                    ui.add_sized(
                        [180.0, 28.0],
                        egui::TextEdit::singleline(&mut app.admin_new_user_name)
                            .hint_text("e.g. Ahmed"),
                    );
                    ui.label("4-Digit PIN:");
                    ui.add_sized(
                        [88.0, 28.0],
                        egui::TextEdit::singleline(&mut app.admin_new_user_pin)
                            .password(true)
                            .horizontal_align(egui::Align::Center)
                            .hint_text("1234"),
                    );
                    filter_pin_digits(&mut app.admin_new_user_pin);

                    if ui
                        .add(theme::primary_button(format!("{} Add User", icons::USER_PLUS)))
                        .clicked()
                    {
                        let name = app.admin_new_user_name.clone();
                        let pin = app.admin_new_user_pin.clone();
                        app.admin_add_user_action(&name, &pin, ctx.clone());
                    }
                });
            });

            ui.add_space(12.0);

            // Search / filter bar above Users Directory
            ui.horizontal_wrapped(|ui| {
                ui.add_sized(
                    [260.0_f32.min(ui.available_width().max(140.0)), 28.0],
                    egui::TextEdit::singleline(&mut app.admin_search_filter)
                        .hint_text(format!("{} Filter users...", icons::MAGNIFYING_GLASS)),
                );
                if !app.admin_search_filter.is_empty()
                    && ui.add(theme::secondary_button("Clear")).clicked()
                {
                    app.admin_search_filter.clear();
                }
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    theme::pill_badge(
                        ui,
                        &format!("{} total profiles", app.accounts.profiles.len()),
                        theme::TEXT_SECONDARY,
                        theme::BG_ELEVATED,
                    );
                });
            });
            ui.add_space(8.0);

            let filter_q = app.admin_search_filter.trim().to_ascii_lowercase();
            let active_id = app.logged_in_user.as_ref().map(|u| u.id.clone());
            let profiles: Vec<AccountProfile> = app
                .accounts
                .profiles
                .iter()
                .filter(|p| {
                    filter_q.is_empty()
                        || p.name.to_ascii_lowercase().contains(&filter_q)
                        || p.id.to_ascii_lowercase().contains(&filter_q)
                })
                .cloned()
                .collect();

            for profile in profiles {
                let is_active = active_id.as_deref() == Some(profile.id.as_str());
                let name_buf = app
                    .admin_edit_names
                    .entry(profile.id.clone())
                    .or_insert_with(|| profile.name.clone());
                let mut name_val = name_buf.clone();

                let pin_buf = app
                    .admin_edit_pins
                    .entry(profile.id.clone())
                    .or_default();
                let mut pin_val = pin_buf.clone();

                let name_dirty = name_val.trim() != profile.name && !name_val.trim().is_empty();
                let photo_drawer_open =
                    app.admin_avatar_target_id.as_deref() == Some(profile.id.as_str());
                let confirming_delete =
                    app.admin_confirm_delete_id.as_deref() == Some(profile.id.as_str());

                let mut do_rename = false;
                let mut do_change_pin = false;
                let mut do_delete = false;
                let mut toggle_photo_drawer = false;

                let card_frame = if is_active {
                    theme::active_card()
                } else {
                    theme::surface_card()
                };

                card_frame.show(ui, |ui| {
                    ui.horizontal_wrapped(|ui| {
                        let av_resp = ui
                            .horizontal(|ui| {
                                draw_profile_avatar(ui, &mut app.avatar_textures, &profile, 54.0);
                            })
                            .response
                            .interact(Sense::click());
                        if av_resp.hovered() {
                            ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
                        }
                        if av_resp.clicked() {
                            toggle_photo_drawer = true;
                        }

                        ui.add_space(6.0);
                        ui.vertical(|ui| {
                            ui.horizontal_wrapped(|ui| {
                                ui.label(
                                    RichText::new(shape_for_egui(&profile.name))
                                        .size(16.0)
                                        .strong()
                                        .color(theme::TEXT_PRIMARY),
                                );
                                if profile.is_admin {
                                    theme::pill_badge(
                                        ui,
                                        &format!("{} Admin", icons::CROWN),
                                        theme::accent_hover(),
                                        theme::accent_subtle(),
                                    );
                                }
                                if is_active {
                                    theme::pill_badge(
                                        ui,
                                        "Active",
                                        theme::BADGE_ARABIC,
                                        theme::BG_ELEVATED,
                                    );
                                }
                                if profile.using_default_pin {
                                    theme::pill_badge(
                                        ui,
                                        "Default PIN 0000",
                                        theme::BADGE_WARN,
                                        theme::BG_ELEVATED,
                                    );
                                }
                            });
                            let photo_kind = match profile.avatar.as_deref() {
                                Some(a) if a.starts_with("custom:") => "Custom uploaded photo",
                                Some(a) if a.starts_with("preset:") => "Built-in anime avatar",
                                _ => "Initials avatar",
                            };
                            ui.label(
                                RichText::new(format!("ID: {} · {}", profile.id, photo_kind))
                                    .size(11.5)
                                    .color(theme::TEXT_MUTED),
                            );
                        });
                    });

                    ui.add_space(10.0);
                    ui.horizontal_wrapped(|ui| {
                        ui.label("Name:");
                        ui.add_sized([155.0, 26.0], egui::TextEdit::singleline(&mut name_val));
                        let rename_btn = if name_dirty {
                            theme::primary_button("Save Name")
                        } else {
                            theme::secondary_button("Rename")
                        };
                        if ui.add_enabled(name_dirty, rename_btn).clicked() {
                            do_rename = true;
                        }

                        ui.add_space(6.0);
                        ui.label("New PIN:");
                        ui.add_sized(
                            [74.0, 26.0],
                            egui::TextEdit::singleline(&mut pin_val)
                                .password(true)
                                .horizontal_align(egui::Align::Center)
                                .hint_text("••••"),
                        );
                        filter_pin_digits(&mut pin_val);
                        if ui
                            .add_enabled(is_valid_pin(&pin_val), theme::secondary_button("Set PIN"))
                            .clicked()
                        {
                            do_change_pin = true;
                        }

                        ui.add_space(6.0);
                        if ui
                            .add(theme::secondary_button(if photo_drawer_open {
                                format!("{} Close Photo", icons::IMAGE)
                            } else {
                                format!("{} Photo", icons::IMAGE)
                            }))
                            .clicked()
                        {
                            toggle_photo_drawer = true;
                        }

                        if !profile.is_admin {
                            ui.add_space(4.0);
                            if confirming_delete {
                                if ui
                                    .add(theme::destructive_button(format!(
                                        "{} Confirm Delete",
                                        icons::TRASH
                                    )))
                                    .clicked()
                                {
                                    do_delete = true;
                                }
                                if ui.add(theme::secondary_button("Cancel")).clicked() {
                                    app.admin_confirm_delete_id = None;
                                }
                            } else if ui
                                .add(theme::secondary_button(format!("{} Delete", icons::TRASH)))
                                .clicked()
                            {
                                app.admin_confirm_delete_id = Some(profile.id.clone());
                            }
                        }
                    });

                    if photo_drawer_open {
                        ui.add_space(10.0);
                        ui.separator();
                        ui.add_space(6.0);
                        ui.horizontal_wrapped(|ui| {
                            ui.label(
                                RichText::new(format!("Choose Photo for {}", profile.name))
                                    .size(12.5)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                            if ui
                                .add(theme::secondary_button(format!(
                                    "{} Upload from Device",
                                    icons::UPLOAD_SIMPLE
                                )))
                                .clicked()
                            {
                                app.upload_profile_avatar_action(&profile.id, ctx.clone());
                            }
                            if profile.avatar.is_some()
                                && ui
                                    .add(theme::secondary_button("Reset to Initials"))
                                    .clicked()
                            {
                                app.set_profile_avatar_action(&profile.id, None, ctx.clone());
                            }
                        });
                        ui.add_space(6.0);
                        if let Some(chosen) = draw_preset_avatar_picker(
                            ui,
                            &mut app.avatar_textures,
                            profile.avatar.as_deref(),
                        ) {
                            app.set_profile_avatar_action(&profile.id, chosen, ctx.clone());
                        }
                    }
                });
                ui.add_space(8.0);

                app.admin_edit_names.insert(profile.id.clone(), name_val.clone());
                app.admin_edit_pins.insert(profile.id.clone(), pin_val.clone());

                if toggle_photo_drawer {
                    if photo_drawer_open {
                        app.admin_avatar_target_id = None;
                    } else {
                        app.admin_avatar_target_id = Some(profile.id.clone());
                    }
                }
                if do_rename {
                    app.admin_rename_user_action(&profile.id, &name_val, ctx.clone());
                }
                if do_change_pin {
                    app.admin_change_pin_action(&profile.id, &pin_val, ctx.clone());
                }
                if do_delete {
                    app.admin_confirm_delete_id = None;
                    app.admin_delete_user_action(&profile.id, ctx.clone());
                }
            }
            ui.add_space(12.0);
        }
    });
}
