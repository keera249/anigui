use crate::accounts::{
    ADMIN_USER_ID, AccountProfile, BUILTIN_AVATARS, decode_avatar_image_bytes, is_valid_pin,
    preset_avatar_value,
};
use crate::arabic_text::shape_for_egui;
use crate::i18n::{AppLanguage, icon_label, t, t_raw, ui_text, ui_wrapped};
use crate::theme;
use crate::ui::AniGuiApp;
use egui::{Color32, ColorImage, CornerRadius, Margin, RichText, Sense, Stroke, TextureHandle, Vec2};
use egui_phosphor::regular as icons;
use std::collections::HashMap;

fn avatar_color(id: &str, is_admin: bool) -> Color32 {
    if is_admin || id == ADMIN_USER_ID {
        return theme::ACCENT;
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

fn filter_pin_digits(input: &mut String) {
    let filtered: String = input.chars().filter(|c| c.is_ascii_digit()).take(4).collect();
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
                theme::ACCENT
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
        Color32::WHITE,
    );
}

fn draw_preset_avatar_picker(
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
                        Stroke::new(2.5, theme::ACCENT)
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
    app: &mut AniGuiApp,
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

    egui::CentralPanel::default()
        .frame(
            egui::Frame::NONE
                .fill(theme::BG_CANVAS)
                .inner_margin(Margin::symmetric(24, 24)),
        )
        .show(root_ui, |ui| {
            let avail_h = ui.available_height();
            let top_pad = ((avail_h - 280.0) * 0.42).max(24.0);
            ui.add_space(top_pad);

            ui.vertical_centered(|ui| {
                // Animated circular avatar centerpiece with ripple waves + rotating arc
                let box_size = 148.0;
                let (outer_rect, _) =
                    ui.allocate_exact_size(Vec2::splat(box_size), Sense::hover());
                let center = outer_rect.center();

                // Expanding pulse ripples
                for phase_offset in [0.0_f32, 0.5] {
                    let t = (elapsed * 0.85 + phase_offset).fract();
                    let ripple_r = 54.0 + t * 30.0;
                    let alpha = ((1.0 - t) * 110.0).round() as u8;
                    let ripple_color = if is_ready {
                        Color32::from_rgba_unmultiplied(
                            theme::BADGE_ARABIC.r(),
                            theme::BADGE_ARABIC.g(),
                            theme::BADGE_ARABIC.b(),
                            alpha,
                        )
                    } else {
                        Color32::from_rgba_unmultiplied(
                            theme::ACCENT.r(),
                            theme::ACCENT.g(),
                            theme::ACCENT.b(),
                            alpha,
                        )
                    };
                    ui.painter()
                        .circle_stroke(center, ripple_r, Stroke::new(2.0, ripple_color));
                }

                // Draw circular avatar centered inside outer_rect
                let avatar_size = 104.0;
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
                        .add(egui::Shape::line(pts, Stroke::new(3.5, theme::ACCENT_HOVER)));
                }

                ui.add_space(18.0);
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

                ui.add_space(6.0);
                let subtitle = if is_ready {
                    "Profile ready — opening Ani-GUI..."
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

                ui.add_space(20.0);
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
                        .rect_filled(seg_rect, CornerRadius::same(3), theme::ACCENT);
                }
            });
        });
}

pub fn render_login_screen(
    app: &mut AniGuiApp,
    root_ui: &mut egui::Ui,
    ctx: &egui::Context,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let sync_url = app.sync_config.normalized_url();
    // Top bar on login screen
    egui::Panel::top("login_top_header")
        .frame(
            egui::Frame::NONE
                .fill(theme::BG_SURFACE)
                .inner_margin(Margin::symmetric(18, 12))
                .stroke(Stroke::new(1.0, theme::BORDER_SUBTLE)),
        )
        .show(root_ui, |ui| {
            theme::header_row_dir(
                ui,
                rtl,
                |ui| {
                    ui.label(
                        RichText::new(format!("{} ANI-GUI", icons::FILM_STRIP))
                            .size(18.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    ui.add_space(8.0);
                    if let Some(ref url) = sync_url {
                        theme::pill_badge(
                            ui,
                            &format!("Cloud Sync: {url}"),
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
                    if ui
                        .add(theme::secondary_button(icon_label(
                            lang,
                            icons::CLOUD,
                            t_raw(lang, "accounts.sync_server"),
                        )))
                        .clicked()
                    {
                        app.login_show_server_setup = !app.login_show_server_setup;
                    }
                    if sync_url.is_some()
                        && ui
                            .add(theme::secondary_button(icon_label(
                                lang,
                                icons::ARROWS_CLOCKWISE,
                                t_raw(lang, "accounts.refresh_users"),
                            )))
                            .clicked()
                    {
                        app.refresh_remote_profiles_async(ctx.clone());
                    }
                },
            );
        });

    egui::CentralPanel::default()
        .frame(
            egui::Frame::NONE
                .fill(theme::BG_CANVAS)
                .inner_margin(Margin::symmetric(24, 24)),
        )
        .show(root_ui, |ui| {
            egui::ScrollArea::vertical().show(ui, |ui| {
                if app.login_show_server_setup {
                    ui.vertical_centered(|ui| {
                        ui.set_max_width(560.0);
                        theme::surface_card().show(ui, |ui| {
                            ui.label(
                                RichText::new(t(lang, "accounts.connect_server"))
                                    .size(15.0)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                            ui.label(
                                RichText::new(ui_wrapped(lang, t_raw(lang, "accounts.connect_desc"), 72))
                                    .size(12.0)
                                    .color(theme::TEXT_SECONDARY),
                            );
                            ui.add_space(8.0);
                            ui.horizontal(|ui| {
                                ui.add_sized(
                                    [340.0, 28.0],
                                    egui::TextEdit::singleline(&mut app.sync_url_input)
                                        .hint_text("https://ani-gui-sync.anisuda.workers.dev"),
                                );
                                if ui.add(theme::primary_button(t(lang, "accounts.connect_btn"))).clicked() {
                                    app.save_sync_url_and_refresh(ctx.clone());
                                }
                                if ui.add(theme::secondary_button(t(lang, "common.close"))).clicked() {
                                    app.login_show_server_setup = false;
                                }
                            });
                        });
                    });
                    ui.add_space(16.0);
                }

                ui.vertical_centered(|ui| {
                    ui.add_space(16.0);

                    if let Some(selected_id) = app.login_selected_user_id.clone() {
                        let Some(profile) = app.accounts.find(&selected_id).cloned() else {
                            app.login_selected_user_id = None;
                            return;
                        };
                        render_pin_entry_card(app, ui, ctx, &profile);
                    } else {
                        render_user_picker_grid(app, ui);
                    }
                });
            });
        });
}

fn render_user_picker_grid(app: &mut AniGuiApp, ui: &mut egui::Ui) {
    let lang = app.lang();
    ui.label(
        RichText::new(t(lang, "accounts.whos_watching"))
            .size(32.0)
            .strong()
            .color(theme::TEXT_PRIMARY),
    );
    ui.add_space(4.0);
    ui.label(
        RichText::new(ui_wrapped(lang, t_raw(lang, "accounts.choose_profile"), 76))
            .size(14.0)
            .color(theme::TEXT_SECONDARY),
    );
    if app.sync_in_flight {
        ui.add_space(8.0);
        ui.horizontal(|ui| {
            ui.spinner();
            ui.label(
                RichText::new(t(lang, "accounts.syncing_profiles"))
                    .size(12.5)
                    .color(theme::TEXT_SECONDARY),
            );
        });
    }
    ui.add_space(28.0);

    let avail_w = ui.available_width().clamp(300.0, 920.0);
    let profiles = app.accounts.profiles.clone();
    let card_w = 168.0;
    let gap = 16.0;
    let cols = ((avail_w + gap) / (card_w + gap)).floor().clamp(1.0, 5.0) as usize;

    ui.allocate_ui(Vec2::new(avail_w, 0.0), |ui| {
        for chunk in profiles.chunks(cols) {
            ui.horizontal(|ui| {
                let row_w =
                    chunk.len() as f32 * card_w + (chunk.len().saturating_sub(1)) as f32 * gap;
                let pad = ((ui.available_width() - row_w) * 0.5).max(0.0);
                if pad > 0.0 {
                    ui.add_space(pad);
                }
                for (idx, profile) in chunk.iter().enumerate() {
                    if idx > 0 {
                        ui.add_space(gap);
                    }
                    let card_resp = theme::surface_card()
                        .inner_margin(Margin::symmetric(14, 20))
                        .show(ui, |ui| {
                            ui.set_width(card_w - 28.0);
                            ui.vertical_centered(|ui| {
                                draw_profile_avatar(ui, &mut app.avatar_textures, profile, 92.0);
                                ui.add_space(12.0);
                                ui.add(
                                    egui::Label::new(
                                        RichText::new(shape_for_egui(&profile.name))
                                            .size(16.5)
                                            .strong()
                                            .color(theme::TEXT_PRIMARY),
                                    )
                                    .truncate(),
                                );
                                ui.add_space(5.0);
                                if profile.is_admin {
                                    theme::pill_badge(
                                        ui,
                                        &icon_label(lang, icons::CROWN, t_raw(lang, "accounts.admin")),
                                        theme::ACCENT_HOVER,
                                        theme::ACCENT_SUBTLE,
                                    );
                                } else {
                                    ui.label(
                                        RichText::new(t(lang, "accounts.pin_4_digit"))
                                            .size(11.5)
                                            .color(theme::TEXT_MUTED),
                                    );
                                }
                            });
                        })
                        .response
                        .interact(Sense::click());

                    if card_resp.hovered() {
                        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
                        ui.painter().rect_stroke(
                            card_resp.rect,
                            CornerRadius::same(8),
                            Stroke::new(2.0, theme::ACCENT),
                            egui::StrokeKind::Outside,
                        );
                    }
                    if card_resp.clicked() {
                        app.login_selected_user_id = Some(profile.id.clone());
                        app.login_pin_input.clear();
                        app.login_error = None;
                        app.login_focus_pin = true;
                    }
                }
            });
            ui.add_space(gap);
        }
    });
}

fn render_pin_entry_card(
    app: &mut AniGuiApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    profile: &AccountProfile,
) {
    let lang = app.lang();
    if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
        app.login_selected_user_id = None;
        app.login_pin_input.clear();
        app.login_error = None;
        return;
    }

    theme::surface_card()
        .inner_margin(Margin::symmetric(30, 26))
        .show(ui, |ui| {
            ui.set_max_width(350.0);
            ui.vertical_centered(|ui| {
                draw_profile_avatar(ui, &mut app.avatar_textures, profile, 92.0);
                ui.add_space(10.0);
                ui.label(
                    RichText::new(shape_for_egui(&profile.name))
                        .size(22.0)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                if profile.is_admin {
                    ui.add_space(4.0);
                    theme::pill_badge(
                        ui,
                        &icon_label(lang, icons::CROWN, t_raw(lang, "accounts.admin_account")),
                        theme::ACCENT_HOVER,
                        theme::ACCENT_SUBTLE,
                    );
                }
                ui.add_space(14.0);
                ui.label(
                    RichText::new(t(lang, "accounts.enter_pin"))
                        .size(13.0)
                        .color(theme::TEXT_SECONDARY),
                );
                ui.add_space(8.0);

                // Visual 4-dot PIN progress indicator
                ui.horizontal(|ui| {
                    let dots_w = 4.0 * 16.0 + 3.0 * 12.0;
                    let pad = ((ui.available_width() - dots_w) * 0.5).max(0.0);
                    ui.add_space(pad);
                    let filled_len = app.login_pin_input.len();
                    for idx in 0..4 {
                        let (r, _) = ui.allocate_exact_size(Vec2::splat(16.0), Sense::hover());
                        if idx < filled_len {
                            ui.painter().circle_filled(r.center(), 6.5, theme::ACCENT);
                        } else {
                            ui.painter().circle_stroke(
                                r.center(),
                                6.5,
                                Stroke::new(1.5, theme::BORDER_STRONG),
                            );
                        }
                        if idx < 3 {
                            ui.add_space(6.0);
                        }
                    }
                });

                ui.add_space(8.0);
                let mut pin_just_edited = false;
                let pin_resp = ui.add_sized(
                    [160.0, 36.0],
                    egui::TextEdit::singleline(&mut app.login_pin_input)
                        .password(true)
                        .horizontal_align(egui::Align::Center)
                        .font(egui::FontId::monospace(20.0))
                        .hint_text("••••"),
                );
                filter_pin_digits(&mut app.login_pin_input);
                if pin_resp.changed() {
                    pin_just_edited = true;
                    app.login_error = None;
                }

                if app.login_focus_pin {
                    pin_resp.request_focus();
                    app.login_focus_pin = false;
                }

                if profile.using_default_pin {
                    ui.add_space(6.0);
                    ui.label(
                        RichText::new("Default Keera PIN: 0000 (change it in Users & Admin)")
                            .size(11.5)
                            .color(theme::BADGE_WARN),
                    );
                }

                // Compact numeric keypad
                ui.add_space(10.0);
                for row in [["1", "2", "3"], ["4", "5", "6"], ["7", "8", "9"]] {
                    ui.horizontal(|ui| {
                        let row_w = 3.0 * 54.0 + 2.0 * 6.0;
                        let pad = ((ui.available_width() - row_w) * 0.5).max(0.0);
                        ui.add_space(pad);
                        for digit in row {
                            if ui
                                .add_sized([54.0, 34.0], theme::secondary_button(digit))
                                .clicked()
                                && app.login_pin_input.len() < 4
                            {
                                app.login_pin_input.push_str(digit);
                                pin_just_edited = true;
                                app.login_error = None;
                            }
                        }
                    });
                }
                ui.horizontal(|ui| {
                    let row_w = 3.0 * 54.0 + 2.0 * 6.0;
                    let pad = ((ui.available_width() - row_w) * 0.5).max(0.0);
                    ui.add_space(pad);
                    if ui
                        .add_sized([54.0, 34.0], theme::secondary_button(t(lang, "accounts.clr")))
                        .clicked()
                    {
                        app.login_pin_input.clear();
                    }
                    if ui
                        .add_sized([54.0, 34.0], theme::secondary_button("0"))
                        .clicked()
                        && app.login_pin_input.len() < 4
                    {
                        app.login_pin_input.push('0');
                        pin_just_edited = true;
                        app.login_error = None;
                    }
                    if ui
                        .add_sized([54.0, 34.0], theme::secondary_button("⌫"))
                        .clicked()
                    {
                        app.login_pin_input.pop();
                    }
                });

                if let Some(ref err) = app.login_error {
                    ui.add_space(8.0);
                    ui.label(
                        RichText::new(shape_for_egui(err))
                            .size(12.5)
                            .color(Color32::from_rgb(252, 165, 165)),
                    );
                }

                ui.add_space(14.0);
                let submit_pressed = ctx.input(|i| i.key_pressed(egui::Key::Enter))
                    && app.login_pin_input.len() == 4;
                let auto_submit = pin_just_edited && is_valid_pin(&app.login_pin_input);

                ui.horizontal(|ui| {
                    let row_w = 122.0 + 8.0 + 122.0;
                    let pad = ((ui.available_width() - row_w) * 0.5).max(0.0);
                    ui.add_space(pad);
                    if ui
                        .add_sized([122.0, 36.0], theme::secondary_button(t(lang, "common.back")))
                        .clicked()
                    {
                        app.login_selected_user_id = None;
                        app.login_pin_input.clear();
                        app.login_error = None;
                    }
                    let login_btn = ui.add_enabled(
                        !app.sync_in_flight && is_valid_pin(&app.login_pin_input),
                        theme::primary_button(if app.sync_in_flight {
                            t(lang, "accounts.signing_in")
                        } else {
                            t(lang, "accounts.sign_in")
                        })
                        .min_size(Vec2::new(122.0, 36.0)),
                    );
                    if login_btn.clicked()
                        || ((submit_pressed || auto_submit) && !app.sync_in_flight)
                    {
                        let id = profile.id.clone();
                        let pin = app.login_pin_input.clone();
                        app.attempt_login(id, pin, ctx.clone());
                    }
                });
            });
        });
}

pub fn render_my_profile_card(app: &mut AniGuiApp, ui: &mut egui::Ui, ctx: &egui::Context) {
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
                            theme::ACCENT_HOVER,
                            theme::ACCENT_SUBTLE,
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
    });
}

pub fn render_admin_users_view(
    app: &mut AniGuiApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
) {
    egui::ScrollArea::vertical().show(ui, |ui| {
        render_my_profile_card(app, ui, ctx);
        ui.add_space(18.0);

        if !app.is_admin_logged_in() {
            return;
        }

        // 2. Keera Admin Panel: Add User & Users Directory
        if app.is_admin_logged_in() {
            theme::section_title(
                ui,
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
            ui.horizontal(|ui| {
                ui.add_sized(
                    [260.0, 28.0],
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
                                        theme::ACCENT_HOVER,
                                        theme::ACCENT_SUBTLE,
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
                                    .add(theme::primary_button(format!(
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

        // 3. Cloud Sync Configuration Section
        theme::section_title(ui, "CLOUD SYNC", "Automatic Sync & Server Connection");
        ui.add_space(6.0);
        theme::surface_card().show(ui, |ui| {
            ui.label(
                RichText::new(
                    "Sync is automatic: logging in pulls your latest data, and any change to profiles, photos, lists, collections, or watch progress pushes automatically. Use the buttons below only if you want to force a manual sync.",
                )
                .size(12.0)
                .color(theme::TEXT_SECONDARY),
            );
            ui.add_space(8.0);
            ui.horizontal_wrapped(|ui| {
                ui.add_sized(
                    [360.0, 28.0],
                    egui::TextEdit::singleline(&mut app.sync_url_input)
                        .hint_text("https://ani-gui-sync.anisuda.workers.dev"),
                );
                if ui.add(theme::primary_button("Save & Connect")).clicked() {
                    app.save_sync_url_and_refresh(ctx.clone());
                }
                if app.sync_config.normalized_url().is_some() {
                    if ui.add(theme::secondary_button("Sync My Profile Now")).clicked() {
                        app.sync_active_profile_now(ctx.clone());
                    }
                    if app.is_admin_logged_in()
                        && ui
                            .add(theme::secondary_button("Push Users to Server"))
                            .clicked()
                    {
                        app.push_admin_accounts_to_server(ctx.clone(), None);
                    }
                }
            });
            if let Some(ref msg) = app.last_sync_status {
                ui.add_space(6.0);
                ui.label(
                    RichText::new(msg)
                        .size(12.0)
                        .color(theme::TEXT_SECONDARY),
                );
            }
        });
    });
}
