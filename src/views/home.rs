use crate::arabic_text::shape_for_egui;
use crate::i18n::{AppLanguage, icon_label, ltr_iso, t, t_raw, ui_text, ui_wrapped};
use crate::models::{HistoryEntry, ResumeInfo};
use crate::posters::{cover_crop_uv, draw_poster_2_3, format_release_age};
use crate::theme;
use crate::ui::{AniGuiApp, NavTab};
use egui::{
    Align2, Color32, CornerRadius, FontId, Margin, Pos2, Rect, RichText, Sense, Stroke, StrokeKind,
    UiBuilder, Vec2,
};
use egui_phosphor::regular as icons;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const NETFLIX_CARD_BG: Color32 = Color32::from_rgb(20, 20, 24);
const NETFLIX_CARD_HOVER_BG: Color32 = Color32::from_rgb(28, 28, 35);
const NETFLIX_HERO_BG: Color32 = Color32::from_rgb(17, 17, 22);
const NETFLIX_TRACK_BG: Color32 = Color32::from_rgb(58, 58, 66);

fn format_remaining_short(lang: AppLanguage, resume: &ResumeInfo) -> Option<String> {
    if resume.duration_secs <= resume.pos_secs {
        return None;
    }
    let rem_secs = (resume.duration_secs - resume.pos_secs).max(0.0) as u64;
    let mins = (rem_secs / 60).max(1);
    if lang == AppLanguage::Arabic {
        let dur = if mins >= 60 {
            format!("{}h {}m", mins / 60, mins % 60)
        } else {
            format!("{mins}m")
        };
        Some(ui_text(lang, &format!("متبقي {}", ltr_iso(&dur))))
    } else if mins >= 60 {
        Some(format!("{}h {}m left", mins / 60, mins % 60))
    } else {
        Some(format!("{mins}m left"))
    }
}

fn draw_painted_play_triangle(painter: &egui::Painter, center: Pos2, radius: f32, color: Color32) {
    let offset_x = radius * 0.14;
    let p1 = Pos2::new(center.x - radius * 0.42 + offset_x, center.y - radius * 0.56);
    let p2 = Pos2::new(center.x - radius * 0.42 + offset_x, center.y + radius * 0.56);
    let p3 = Pos2::new(center.x + radius * 0.62 + offset_x, center.y);
    painter.add(egui::Shape::convex_polygon(
        vec![p1, p2, p3],
        color,
        Stroke::NONE,
    ));
}

fn draw_scrim_band(painter: &egui::Painter, rect: Rect) {
    let steps = 5;
    let scrim_top = rect.top() + rect.height() * 0.48;
    let band_h = (rect.bottom() - scrim_top) / steps as f32;
    let alphas = [24u8, 64, 115, 168, 220];
    for (idx, alpha) in alphas.into_iter().enumerate() {
        let y0 = scrim_top + idx as f32 * band_h;
        let band = Rect::from_min_max(
            Pos2::new(rect.left(), y0),
            Pos2::new(rect.right(), (y0 + band_h + 0.5).min(rect.bottom())),
        );
        painter.rect_filled(
            band,
            CornerRadius::ZERO,
            Color32::from_rgba_unmultiplied(12, 12, 16, alpha),
        );
    }
}

fn draw_netflix_poster(
    painter: &egui::Painter,
    app: &AniGuiApp,
    anilist_id: &str,
    title: &str,
    rect: Rect,
    top_radius: u8,
) {
    let radius = CornerRadius {
        nw: top_radius,
        ne: top_radius,
        sw: 0,
        se: 0,
    };
    if let Some(tex) = app.posters.textures.get(anilist_id) {
        let uv = cover_crop_uv(tex.size(), rect.size());
        painter.image(tex.id(), rect, uv, Color32::WHITE);
    } else {
        painter.rect_filled(rect, radius, theme::BG_ELEVATED);
        painter.rect_filled(
            Rect::from_min_size(rect.min, Vec2::new(rect.width(), 3.0)),
            CornerRadius::ZERO,
            theme::accent(),
        );
        let initials: String = title
            .split_whitespace()
            .filter_map(|w| w.chars().next())
            .take(3)
            .collect::<String>()
            .to_uppercase();
        if !initials.is_empty() {
            painter.text(
                Pos2::new(rect.center().x, rect.center().y - rect.height() * 0.08),
                Align2::CENTER_CENTER,
                initials,
                FontId::proportional((rect.width() * 0.2).clamp(13.0, 26.0)),
                theme::TEXT_MUTED,
            );
        }
    }
}

fn render_netflix_cw_card(
    app: &mut AniGuiApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    entry: &HistoryEntry,
    card_w: f32,
) {
    let cat_title = app
        .library
        .get_anime(&entry.anilist_id)
        .map(|a| a.title.clone())
        .unwrap_or_else(|| entry.title.clone());

    let poster_h = (card_w * 1.38).round();
    let footer_h = 52.0_f32;
    let total_size = Vec2::new(card_w, poster_h + footer_h);

    let hover_id = ui.make_persistent_id(("cw_nf_hover", &entry.anilist_id));
    let was_hovered = ui
        .ctx()
        .data(|d| d.get_temp::<bool>(hover_id))
        .unwrap_or(false);

    let (card_rect, card_resp) =
        ui.allocate_exact_size(total_size, Sense::click());

    let poster_rect = Rect::from_min_size(card_rect.min, Vec2::new(card_w, poster_h));
    let footer_rect = Rect::from_min_max(
        Pos2::new(card_rect.left(), poster_rect.bottom()),
        card_rect.max,
    );

    let painter = ui.painter_at(card_rect);
    let card_bg = if was_hovered {
        NETFLIX_CARD_HOVER_BG
    } else {
        NETFLIX_CARD_BG
    };
    painter.rect_filled(card_rect, CornerRadius::same(8), card_bg);

    // Full-bleed poster with rounded top corners
    draw_netflix_poster(
        &painter,
        app,
        &entry.anilist_id,
        &cat_title,
        poster_rect,
        8,
    );
    draw_scrim_band(&painter, poster_rect);

    // Centered circular Play button on artwork (Netflix style)
    let play_center = poster_rect.center();
    let play_r = if was_hovered { 23.0 } else { 20.0 };
    let circle_fill = if was_hovered {
        theme::accent_hover()
    } else {
        Color32::from_rgba_unmultiplied(15, 15, 20, 175)
    };
    let circle_stroke = if was_hovered {
        Stroke::new(2.0, Color32::WHITE)
    } else {
        Stroke::new(1.5, Color32::from_rgba_unmultiplied(255, 255, 255, 210))
    };
    painter.circle_filled(play_center, play_r, circle_fill);
    painter.circle_stroke(play_center, play_r, circle_stroke);
    draw_painted_play_triangle(
        &painter,
        play_center,
        play_r * 0.62,
        if was_hovered {
            theme::on_accent()
        } else {
            Color32::WHITE
        },
    );

    // Iconic Netflix thin red progress bar pinned to bottom of poster
    let bar_h = 4.0_f32;
    let bar_rect = Rect::from_min_max(
        Pos2::new(poster_rect.left(), poster_rect.bottom() - bar_h),
        poster_rect.max,
    );
    painter.rect_filled(bar_rect, CornerRadius::ZERO, NETFLIX_TRACK_BG);
    if let Some(ref r) = entry.resume {
        let frac = r.progress_fraction().clamp(0.03, 1.0);
        let fill_rect = Rect::from_min_size(
            bar_rect.min,
            Vec2::new((bar_rect.width() * frac).max(5.0), bar_h),
        );
        painter.rect_filled(fill_rect, CornerRadius::ZERO, theme::accent());
    } else {
        // Episode completed; subtle indicator showing ready for next episode
        let fill_rect = Rect::from_min_size(bar_rect.min, Vec2::new(bar_rect.width(), bar_h));
        let ac = theme::accent();
        painter.rect_filled(
            fill_rect,
            CornerRadius::ZERO,
            Color32::from_rgba_unmultiplied(ac.r(), ac.g(), ac.b(), 110),
        );
    }

    // Top-right quick action circular pills (Info & Remove)
    let btn_sz = Vec2::new(24.0, 24.0);
    let remove_rect = Rect::from_min_size(
        Pos2::new(poster_rect.right() - 8.0 - btn_sz.x, poster_rect.top() + 8.0),
        btn_sz,
    );
    let info_rect = Rect::from_min_size(
        Pos2::new(remove_rect.left() - 6.0 - btn_sz.x, poster_rect.top() + 8.0),
        btn_sz,
    );

    let pill_alpha = if was_hovered { 225u8 } else { 135u8 };
    let info_resp = ui
        .scope_builder(UiBuilder::new().max_rect(info_rect), |ui| {
            ui.add(
                egui::Button::new(
                    RichText::new(icons::INFO.to_string())
                        .size(12.5)
                        .color(Color32::WHITE),
                )
                .fill(Color32::from_rgba_unmultiplied(16, 16, 22, pill_alpha))
                .stroke(Stroke::new(
                    1.0,
                    Color32::from_rgba_unmultiplied(255, 255, 255, if was_hovered { 120 } else { 55 }),
                ))
                .corner_radius(CornerRadius::same(12))
                .min_size(btn_sz),
            )
        })
        .inner
        .on_hover_text(
            if entry.anilist_id.starts_with("mv_")
                || app
                    .library
                    .get_anime(&entry.anilist_id)
                    .is_some_and(|a| a.is_movie_display())
            {
                "Movie Info"
            } else {
                "Episodes & Info"
            },
        );

    let remove_resp = ui
        .scope_builder(UiBuilder::new().max_rect(remove_rect), |ui| {
            ui.add(
                egui::Button::new(
                    RichText::new(icons::X.to_string())
                        .size(12.5)
                        .color(Color32::WHITE),
                )
                .fill(Color32::from_rgba_unmultiplied(16, 16, 22, pill_alpha))
                .stroke(Stroke::new(
                    1.0,
                    Color32::from_rgba_unmultiplied(255, 255, 255, if was_hovered { 120 } else { 55 }),
                ))
                .corner_radius(CornerRadius::same(12))
                .min_size(btn_sz),
            )
        })
        .inner
        .on_hover_text("Remove from Continue Watching");

    // Clean metadata footer (Title + Episode & Time)
    let footer_pad_x = 10.0;
    let text_max_w = (card_w - footer_pad_x * 2.0).max(40.0);
    let title_galley = painter.layout(
        shape_for_egui(&cat_title),
        FontId::proportional(13.0),
        Color32::WHITE,
        f32::INFINITY,
    );
    let title_clip = Rect::from_min_size(
        Pos2::new(footer_rect.left() + footer_pad_x, footer_rect.top() + 7.0),
        Vec2::new(text_max_w, 18.0),
    );
    ui.painter_at(title_clip)
        .galley(title_clip.min, title_galley, Color32::WHITE);

    let lang = app.lang();
    let is_movie = entry.anilist_id.starts_with("mv_")
        || app
            .library
            .get_anime(&entry.anilist_id)
            .is_some_and(|a| a.is_movie_display());
    let is_series = entry.anilist_id.starts_with("tv_");
    let ep_tag = if is_movie {
        t_raw(lang, "details.full_movie").to_string()
    } else if is_series {
        entry.ep_no.clone()
    } else {
        format!("Ep {}", entry.ep_no)
    };
    let sub_text = if let Some(ref r) = entry.resume {
        let base_meta = if r.pos_str.trim().is_empty() {
            ep_tag.clone()
        } else {
            format!("{ep_tag} · {}", r.pos_str.trim())
        };
        match format_remaining_short(lang, r) {
            Some(rem) => ui_text(
                lang,
                &format!("{} · {rem}", ltr_iso(&base_meta)),
            ),
            None => base_meta,
        }
    } else if is_movie {
        if lang == AppLanguage::Arabic {
            ui_text(
                lang,
                &format!("{} · {}", ltr_iso(&ep_tag), t_raw(lang, "details.play_movie")),
            )
        } else {
            format!("{ep_tag} · {}", t_raw(lang, "details.play_movie"))
        }
    } else if lang == AppLanguage::Arabic {
        ui_text(
            lang,
            &format!("{} · {}", ltr_iso(&ep_tag), t_raw(lang, "home.play_next")),
        )
    } else {
        format!("{ep_tag} · {}", t_raw(lang, "home.play_next"))
    };
    let sub_galley = painter.layout(
        sub_text,
        FontId::proportional(11.2),
        Color32::from_rgb(175, 178, 188),
        f32::INFINITY,
    );
    let sub_clip = Rect::from_min_size(
        Pos2::new(footer_rect.left() + footer_pad_x, footer_rect.top() + 27.0),
        Vec2::new(text_max_w, 16.0),
    );
    ui.painter_at(sub_clip).galley(
        sub_clip.min,
        sub_galley,
        Color32::from_rgb(175, 178, 188),
    );

    // Outer border (subtle white/crimson ring on hover)
    let border_stroke = if was_hovered {
        Stroke::new(1.5, theme::accent())
    } else {
        Stroke::new(1.0, Color32::from_rgb(38, 38, 48))
    };
    painter.rect_stroke(card_rect, CornerRadius::same(8), border_stroke, StrokeKind::Inside);

    let hovered_now = card_resp.hovered() || info_resp.hovered() || remove_resp.hovered();
    ui.ctx().data_mut(|d| d.insert_temp(hover_id, hovered_now));
    if hovered_now {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }

    if remove_resp.clicked() {
        app.pending_remove_history = Some((entry.anilist_id.clone(), cat_title));
        return;
    }
    if info_resp.clicked() {
        app.open_details_by_history(entry.clone(), ctx.clone());
        return;
    }

    let hover_tip = if is_movie {
        let act = if entry.is_resume() {
            t_raw(lang, "details.resume_movie")
        } else {
            t_raw(lang, "details.play_movie")
        };
        ui_text(lang, &format!("{act} — {}", ltr_iso(&cat_title)))
    } else if entry.is_resume() {
        let ep_part = if is_series {
            ltr_iso(&entry.ep_no)
        } else {
            format!("{} {}", t_raw(lang, "home.resume_ep"), ltr_iso(&entry.ep_no))
        };
        ui_text(
            lang,
            &if is_series {
                format!("{} {} — {}", t_raw(lang, "common.play"), ep_part, ltr_iso(&cat_title))
            } else {
                format!("{ep_part} — {}", ltr_iso(&cat_title))
            },
        )
    } else {
        let ep_badge = if is_series {
            entry.ep_no.clone()
        } else {
            format!("Ep {}", entry.ep_no)
        };
        ui_text(
            lang,
            &format!(
                "{} — {} ({})",
                t_raw(lang, "home.play_next_ep"),
                ltr_iso(&cat_title),
                ltr_iso(&ep_badge)
            ),
        )
    };
    let card_with_tip = card_resp.on_hover_text(hover_tip);
    if card_with_tip.clicked() && !info_resp.hovered() && !remove_resp.hovered() {
        app.trigger_history_action(entry.clone(), entry.is_resume(), false, ctx.clone());
    }
    card_with_tip.context_menu(|ui| {
        let play_lbl = if is_movie {
            if entry.is_resume() {
                t(lang, "details.resume_movie")
            } else {
                t(lang, "details.play_movie")
            }
        } else if entry.is_resume() {
            if is_series {
                ui_text(lang, &format!("{} {}", t_raw(lang, "common.play"), ltr_iso(&entry.ep_no)))
            } else {
                ui_text(
                    lang,
                    &format!("{} {}", t_raw(lang, "home.resume_ep"), ltr_iso(&entry.ep_no)),
                )
            }
        } else {
            t(lang, "home.play_next_ep")
        };
        if ui.button(play_lbl).clicked() {
            app.trigger_history_action(entry.clone(), entry.is_resume(), false, ctx.clone());
            ui.close();
        }
        if ui
            .button(if is_movie {
                t(lang, "nav.details")
            } else {
                t(lang, "home.episodes_info")
            })
            .clicked()
        {
            app.open_details_by_history(entry.clone(), ctx.clone());
            ui.close();
        }
        if ui.button(t(lang, "home.remove_cw")).clicked() {
            app.pending_remove_history = Some((entry.anilist_id.clone(), cat_title));
            ui.close();
        }
    });
}

pub fn render(app: &mut AniGuiApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    egui::ScrollArea::vertical()
        .id_salt("home_scroll")
        .show(ui, |ui| {
            let cw_last_x_id = ui.make_persistent_id("cw_netflix_last_x");
            let cw_pending_x_id = ui.make_persistent_id("cw_netflix_pending_x");

            ui.horizontal_wrapped(|ui| {
                for f in crate::models::MediaFilter::all() {
                    let selected = app.media_filter == *f;
                    let lbl = match f {
                        crate::models::MediaFilter::All => t(lang, "media.all"),
                        crate::models::MediaFilter::Anime => t(lang, "media.anime"),
                        crate::models::MediaFilter::Movie => t(lang, "media.movies"),
                        crate::models::MediaFilter::Series => t(lang, "media.series"),
                    };
                    let btn = egui::Button::new(
                        RichText::new(lbl)
                            .size(12.5)
                            .strong()
                            .color(if selected { theme::on_accent() } else { theme::TEXT_SECONDARY }),
                    )
                    .fill(if selected { theme::accent() } else { theme::BG_SURFACE })
                    .stroke(Stroke::new(
                        1.0,
                        if selected { theme::accent() } else { theme::BORDER_SUBTLE },
                    ))
                    .corner_radius(CornerRadius::same(16))
                    .min_size(Vec2::new(68.0, 28.0));
                    if ui.add(btn).clicked() {
                        app.media_filter = *f;
                    }
                }
            });
            ui.add_space(10.0);

            // Section 1: Netflix-inspired Continue Watching
            let cw_entries: Vec<_> = app
                .continue_watching_entries()
                .into_iter()
                .filter(|e| {
                    let k = if e.anilist_id.starts_with("mv_") {
                        crate::models::MediaKind::Movie
                    } else if e.anilist_id.starts_with("tv_") {
                        crate::models::MediaKind::Series
                    } else {
                        crate::models::MediaKind::Anime
                    };
                    app.media_filter.matches(k)
                })
                .collect();
            let cw_len = cw_entries.len();
            let home_avail_w = ui.available_width().max(200.0);
            let cw_btn_layout = if rtl {
                egui::Layout::left_to_right(egui::Align::Center)
            } else {
                egui::Layout::right_to_left(egui::Align::Center)
            };
            let draw_cw_controls = |ui: &mut egui::Ui, app: &mut AniGuiApp| {
                ui.with_layout(cw_btn_layout, |ui| {
                    if ui
                        .add(theme::secondary_button(icon_label(
                            lang,
                            icons::TRASH,
                            t_raw(lang, "home.clear_history"),
                        )))
                        .on_hover_text(t(lang, "home.remove_cw"))
                        .clicked()
                    {
                        app.clear_history_action();
                    }
                    if ui
                        .add(theme::secondary_button(icon_label(
                            lang,
                            icons::ARROWS_CLOCKWISE,
                            t_raw(lang, "home.refresh"),
                        )))
                        .clicked()
                    {
                        app.refresh_history();
                        app.check_missing_history_episodes(ctx.clone());
                        app.request_missing_posters(ctx);
                    }
                    if cw_len > 2 {
                        let mut target_offset: Option<f32> = None;
                        let cur_x = ui
                            .ctx()
                            .data(|d| d.get_temp::<f32>(cw_last_x_id))
                            .unwrap_or(0.0);
                        if ui
                            .add(
                                theme::secondary_button(icons::CARET_RIGHT.to_string())
                                    .min_size(Vec2::new(28.0, 26.0)),
                            )
                            .clicked()
                        {
                            target_offset = Some(cur_x + 360.0);
                        }
                        if ui
                            .add(
                                theme::secondary_button(icons::CARET_LEFT.to_string())
                                    .min_size(Vec2::new(28.0, 26.0)),
                            )
                            .clicked()
                        {
                            target_offset = Some((cur_x - 360.0).max(0.0));
                        }
                        if let Some(nx) = target_offset {
                            ui.ctx()
                                .data_mut(|d| d.insert_temp(cw_pending_x_id, nx));
                        }
                    }
                });
            };
            let draw_cw_title = |ui: &mut egui::Ui, hist_len: usize| {
                ui.label(
                    RichText::new(t(lang, "home.cw_title"))
                        .size(21.0)
                        .strong()
                        .color(Color32::WHITE),
                );
                if hist_len > 0 {
                    theme::pill_badge(
                        ui,
                        &hist_len.to_string(),
                        Color32::WHITE,
                        Color32::from_rgb(38, 38, 46),
                    );
                }
            };
            if home_avail_w < 520.0 {
                ui.horizontal_wrapped(|ui| draw_cw_title(ui, cw_len));
                ui.horizontal(|ui| draw_cw_controls(ui, app));
            } else {
                let row_layout = if rtl {
                    egui::Layout::right_to_left(egui::Align::Center)
                } else {
                    egui::Layout::left_to_right(egui::Align::Center)
                };
                ui.allocate_ui_with_layout(Vec2::new(home_avail_w, 30.0), row_layout, |ui| {
                    draw_cw_title(ui, cw_len);
                    draw_cw_controls(ui, app);
                });
            }
            ui.add_space(10.0);

            if cw_entries.is_empty() {
                egui::Frame::NONE
                    .fill(NETFLIX_HERO_BG)
                    .corner_radius(CornerRadius::same(10))
                    .inner_margin(Margin::same(18))
                    .stroke(Stroke::new(1.0, Color32::from_rgb(42, 42, 52)))
                    .show(ui, |ui| {
                        ui.horizontal_wrapped(|ui| {
                            ui.label(
                                RichText::new(ui_wrapped(lang, t_raw(lang, "home.cw_empty"), 82))
                                    .color(theme::TEXT_SECONDARY),
                            );
                            if ui
                                .add(theme::primary_button(icon_label(
                                    lang,
                                    icons::MAGNIFYING_GLASS,
                                    t_raw(lang, "home.browse_anime"),
                                )))
                                .clicked()
                            {
                                app.tab = NavTab::Search;
                            }
                        });
                    });
            } else {
                let entries = cw_entries;

                // Horizontal Netflix-style card carousel
                let pending_x = ui.ctx().data_mut(|d| {
                    let v = d.get_temp::<f32>(cw_pending_x_id);
                    if v.is_some() {
                        d.remove::<f32>(cw_pending_x_id);
                    }
                    v
                });
                let mut scroll = egui::ScrollArea::horizontal()
                    .id_salt("continue_watching_hscroll");
                if let Some(x) = pending_x {
                    scroll = scroll.horizontal_scroll_offset(x);
                }
                let cw_card_w = (home_avail_w * 0.17).clamp(142.0, 184.0).floor();
                let scroll_out = scroll.show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.spacing_mut().item_spacing = Vec2::new(14.0, 0.0);
                        for entry in &entries {
                            render_netflix_cw_card(app, ui, ctx, entry, cw_card_w);
                        }
                    });
                });
                let actual_x = scroll_out.state.offset.x;
                ui.ctx()
                    .data_mut(|d| d.insert_temp(cw_last_x_id, actual_x));
                ui.add_space(6.0);
            }

            ui.add_space(22.0);

            // Section 2: Latest Episodes (from Continue Watching, Watching list, and Collections)
            let tracked_count = app.tracked_latest_anime_count();
            ui.with_layout(
                egui::Layout::top_down(if rtl { egui::Align::Max } else { egui::Align::Min }),
                |ui| {
                    ui.label(
                        RichText::new(t(lang, "home.latest_title"))
                            .size(20.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                },
            );
            ui.add_space(10.0);

            if tracked_count == 0 {
                theme::surface_card().show(ui, |ui| {
                    ui.horizontal_wrapped(|ui| {
                        ui.label(
                            RichText::new(ui_wrapped(lang, t_raw(lang, "home.empty_latest"), 82))
                                .color(theme::TEXT_SECONDARY),
                        );
                        if ui
                            .add(theme::secondary_button(icon_label(
                                lang,
                                icons::MAGNIFYING_GLASS,
                                t_raw(lang, "home.browse_anime"),
                            )))
                            .clicked()
                        {
                            app.tab = NavTab::Search;
                        }
                    });
                });
            } else if app.watching_feed_loading && app.watching_alerts.is_empty() {
                theme::surface_card().show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.spinner();
                        ui.label(
                            RichText::new(t(lang, "home.checking_latest"))
                                .color(theme::TEXT_SECONDARY),
                        );
                    });
                });
            } else if app.watching_alerts.is_empty() {
                theme::surface_card().show(ui, |ui| {
                    ui.label(
                        RichText::new(t(lang, "home.no_new_7d"))
                            .color(theme::TEXT_SECONDARY),
                    );
                });
            } else {
                let now_unix = SystemTime::now()
                    .duration_since(UNIX_EPOCH)
                    .unwrap_or(Duration::ZERO)
                    .as_secs();
                let alerts = app.watching_alerts.clone();
                let avail_w = ui.available_width().max(200.0);
                let (cols, card_w) =
                    theme::responsive_grid_metrics(avail_w, 136.0, 178.0, 22.0, 14.0);

                for row_chunk in alerts.chunks(cols) {
                    ui.horizontal(|ui| {
                        ui.spacing_mut().item_spacing = Vec2::new(14.0, 14.0);
                        let row_iter: Box<dyn Iterator<Item = _>> = if rtl {
                            Box::new(row_chunk.iter().rev())
                        } else {
                            Box::new(row_chunk.iter())
                        };
                        for alert in row_iter {
                            let is_unwatched_new = match alert.watched_ep.as_deref() {
                                None => true,
                                Some(w) => alert
                                    .episodes
                                    .iter()
                                    .position(|e| e == w)
                                    .is_none_or(|pos| pos + 1 < alert.episodes.len()),
                            };
                            let age_suffix = alert
                                .aired_at
                                .map(|ts| format!(" · {}", format_release_age(ts, now_unix)))
                                .unwrap_or_default();
                            let badge = if is_unwatched_new {
                                format!("NEW · Ep {}{}", alert.latest_ep, age_suffix)
                            } else {
                                format!("Ep {}{}", alert.latest_ep, age_suffix)
                            };

                            theme::surface_card()
                                .inner_margin(egui::Margin::same(10))
                                .show(ui, |ui| {
                                    ui.vertical(|ui| {
                                        ui.set_width(card_w);
                                        let poster_resp = draw_poster_2_3(
                                            ui,
                                            &app.posters.textures,
                                            &alert.anilist_id,
                                            &alert.title,
                                            card_w,
                                            Some(&badge),
                                            Sense::click(),
                                        );
                                        if poster_resp.clicked() {
                                            app.open_anime_details(
                                                alert.anime.clone(),
                                                Some(alert.episodes.clone()),
                                                ctx.clone(),
                                            );
                                        }

                                        ui.add_space(6.0);
                                        ui.add(
                                            egui::Label::new(
                                                RichText::new(shape_for_egui(&alert.title))
                                                    .size(13.5)
                                                    .strong()
                                                    .color(theme::TEXT_PRIMARY),
                                            )
                                            .truncate(),
                                        );
                                        let sub = if rtl {
                                            match &alert.watched_ep {
                                                Some(w) if w != &alert.latest_ep => ui_text(
                                                    lang,
                                                    &format!(
                                                        "شاهدت {} · الأحدث {}",
                                                        ltr_iso(&format!("Ep {w}")),
                                                        ltr_iso(&format!("Ep {}", alert.latest_ep))
                                                    ),
                                                ),
                                                Some(w) => ui_text(
                                                    lang,
                                                    &format!("واصلت حتى {}", ltr_iso(&format!("Ep {w}"))),
                                                ),
                                                None => ui_text(
                                                    lang,
                                                    &format!(
                                                        "الأحدث: {} ({})",
                                                        ltr_iso(&format!("Ep {}", alert.latest_ep)),
                                                        alert.total_count
                                                    ),
                                                ),
                                            }
                                        } else {
                                            match &alert.watched_ep {
                                                Some(w) if w != &alert.latest_ep => format!(
                                                    "Watched Ep {w} · Latest Ep {}",
                                                    alert.latest_ep
                                                ),
                                                Some(w) => format!("Caught up at Ep {w}"),
                                                None => format!(
                                                    "Latest: Ep {} ({} total)",
                                                    alert.latest_ep, alert.total_count
                                                ),
                                            }
                                        };
                                        ui.label(RichText::new(sub).size(11.5).color(
                                            if is_unwatched_new {
                                                theme::accent_hover()
                                            } else {
                                                theme::TEXT_SECONDARY
                                            },
                                        ));
                                        ui.add_space(6.0);
                                        ui.horizontal(|ui| {
                                            let play_ep_lbl = if rtl {
                                                ui_text(
                                                    lang,
                                                    &format!(
                                                        "{} {} {}",
                                                        icons::PLAY,
                                                        t_raw(lang, "common.play"),
                                                        ltr_iso(&format!("Ep {}", alert.latest_ep))
                                                    ),
                                                )
                                            } else {
                                                format!("{} Play Ep {}", icons::PLAY, alert.latest_ep)
                                            };
                                            if ui
                                                .add(
                                                    theme::primary_button(play_ep_lbl)
                                                        .min_size(Vec2::new(card_w - 38.0, 26.0)),
                                                )
                                                .clicked()
                                            {
                                                app.trigger_play_episode(
                                                    alert.anime.clone(),
                                                    alert.latest_ep.clone(),
                                                    alert.episodes.clone(),
                                                    false,
                                                    ctx.clone(),
                                                );
                                            }
                                            if ui
                                                .add(
                                                    theme::secondary_button(icons::INFO.to_string())
                                                        .min_size(Vec2::new(30.0, 26.0)),
                                                )
                                                .clicked()
                                            {
                                                app.open_anime_details(
                                                    alert.anime.clone(),
                                                    Some(alert.episodes.clone()),
                                                    ctx.clone(),
                                                );
                                            }
                                        });
                                    });
                                });
                        }
                    });
                    ui.add_space(12.0);
                }
            }
        });
}
