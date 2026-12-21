use crate::arabic_text::shape_for_egui;
use crate::i18n::{AppLanguage, icon_label, ltr_iso, t, t_raw, ui_text, ui_wrapped};
use crate::models::{HistoryEntry, ResumeInfo};
use crate::posters::{cover_crop_uv, draw_poster_2_3, format_release_age};
use crate::theme;
use crate::ui::{EmaApp, NavTab};
use crate::views::deck::{self, DeckCardParams, lerp_color};
use egui::{
    Align2, Color32, CornerRadius, FontId, Margin, Pos2, Rect, RichText, Sense, Stroke,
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
    app: &EmaApp,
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
        theme::draw_rounded_image(painter, tex.id(), rect, uv, radius);
    } else {
        painter.rect_filled(rect, radius, theme::glass_elevated_fill());
        painter.rect_filled(
            Rect::from_min_size(rect.min, Vec2::new(rect.width(), 3.0)),
            CornerRadius {
                nw: top_radius,
                ne: top_radius,
                sw: 0,
                se: 0,
            },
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

fn render_netflix_cw_card_in_rect(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    entry: &HistoryEntry,
    card_rect: Rect,
    params: DeckCardParams,
) {
    let cat_title = app
        .library
        .get_anime(&entry.anilist_id)
        .map(|a| a.title.clone())
        .unwrap_or_else(|| entry.title.clone());

    let card_w = card_rect.width().max(60.0);
    let poster_h = ((card_w * 1.5).round()).min((card_rect.height() - 38.0).max(40.0));
    let poster_rect = Rect::from_min_size(card_rect.min, Vec2::new(card_w, poster_h));
    let footer_rect = Rect::from_min_max(
        Pos2::new(card_rect.left(), poster_rect.bottom()),
        card_rect.max,
    );

    let hover_id = ui.make_persistent_id(("cw_nf_hover", &entry.anilist_id, &entry.ep_no));
    let was_hovered = params.hovered_override.unwrap_or_else(|| {
        ui.ctx()
            .data(|d| d.get_temp::<bool>(hover_id))
            .unwrap_or(false)
    });
    let focus = if was_hovered {
        params.focus.max(1.0)
    } else {
        params.focus.clamp(0.0, 1.0)
    };
    let glass = theme::is_liquid_glass();
    let corner_val: u8 = theme::RADIUS_MD;
    let card_radius = CornerRadius::same(corner_val);

    // Soft elevation shadow & theme-tinted focus glow behind the card
    if params.draw_shadow {
        deck::paint_deck_card_elevation(ui.painter(), card_rect, corner_val, focus, glass);
    }

    let card_id = ui.make_persistent_id(("cw_nf_card", &entry.anilist_id, &entry.ep_no));
    let card_resp = ui.interact(card_rect, card_id, Sense::click());

    let painter = ui.painter_at(card_rect);
    let card_bg = if glass {
        lerp_color(theme::glass_card_fill(), theme::glass_elevated_fill(), focus)
    } else {
        lerp_color(NETFLIX_CARD_BG, NETFLIX_CARD_HOVER_BG, focus)
    };
    painter.rect_filled(card_rect, card_radius, card_bg);

    // Full-bleed poster with rounded top corners
    draw_netflix_poster(
        &painter,
        app,
        &entry.anilist_id,
        &cat_title,
        poster_rect,
        corner_val,
    );
    draw_scrim_band(&painter, poster_rect);

    // Centered circular Play button on artwork (Netflix style)
    let scale_ratio = (card_w / 160.0).clamp(0.84, 1.15);
    let play_center = poster_rect.center();
    let play_r = (20.0 + 3.0 * focus) * scale_ratio;
    let circle_fill = lerp_color(
        Color32::from_rgba_unmultiplied(15, 15, 20, 175),
        theme::accent_hover(),
        focus,
    );
    let circle_stroke = Stroke::new(
        1.5 + 0.5 * focus,
        lerp_color(
            Color32::from_rgba_unmultiplied(255, 255, 255, 210),
            Color32::WHITE,
            focus,
        ),
    );
    painter.circle_filled(play_center, play_r, circle_fill);
    painter.circle_stroke(play_center, play_r, circle_stroke);
    draw_painted_play_triangle(
        &painter,
        play_center,
        play_r * 0.62,
        if focus > 0.55 {
            theme::on_accent()
        } else {
            Color32::WHITE
        },
    );

    // Iconic Netflix thin progress bar pinned to bottom of poster
    let bar_h = 4.0_f32;
    let bar_rect = Rect::from_min_max(
        Pos2::new(poster_rect.left(), poster_rect.bottom() - bar_h),
        poster_rect.max,
    );
    painter.rect_filled(bar_rect, CornerRadius::same(2), NETFLIX_TRACK_BG);
    if let Some(ref r) = entry.resume {
        let frac = r.progress_fraction().clamp(0.03, 1.0);
        let fill_rect = Rect::from_min_size(
            bar_rect.min,
            Vec2::new((bar_rect.width() * frac).max(5.0), bar_h),
        );
        painter.rect_filled(fill_rect, CornerRadius::same(2), theme::accent());
    } else {
        let fill_rect = Rect::from_min_size(bar_rect.min, Vec2::new(bar_rect.width(), bar_h));
        let ac = theme::accent();
        painter.rect_filled(
            fill_rect,
            CornerRadius::same(2),
            Color32::from_rgba_unmultiplied(ac.r(), ac.g(), ac.b(), 110),
        );
    }

    // Top-right quick action circular pills (Info & Remove)
    let btn_sz = Vec2::splat((24.0 * scale_ratio).clamp(20.0, 26.0));
    let remove_rect = Rect::from_min_size(
        Pos2::new(poster_rect.right() - 8.0 - btn_sz.x, poster_rect.top() + 8.0),
        btn_sz,
    );
    let info_rect = Rect::from_min_size(
        Pos2::new(remove_rect.left() - 6.0 - btn_sz.x, poster_rect.top() + 8.0),
        btn_sz,
    );

    let pill_alpha = (135.0 + 90.0 * focus).round() as u8;
    let stroke_alpha = (55.0 + 65.0 * focus).round() as u8;
    let is_movie = entry.anilist_id.starts_with("mv_")
        || app
            .library
            .get_anime(&entry.anilist_id)
            .is_some_and(|a| a.is_movie_display());

    let mut info_clicked = false;
    let mut info_hovered = false;
    let mut remove_clicked = false;
    let mut remove_hovered = false;

    if params.interactive_actions {
        let mut info_ui = ui.new_child(
            UiBuilder::new()
                .max_rect(info_rect)
                .layout(egui::Layout::centered_and_justified(egui::Direction::LeftToRight)),
        );
        let info_resp = info_ui
            .add(
                egui::Button::new(
                    RichText::new(icons::INFO.to_string())
                        .size(12.5 * scale_ratio)
                        .color(Color32::WHITE),
                )
                .fill(Color32::from_rgba_unmultiplied(16, 16, 22, pill_alpha))
                .stroke(Stroke::new(
                    1.0,
                    Color32::from_rgba_unmultiplied(255, 255, 255, stroke_alpha),
                ))
                .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                .min_size(btn_sz),
            )
            .on_hover_text(if is_movie {
                "Movie Info"
            } else {
                "Episodes & Info"
            });
        info_clicked = info_resp.clicked();
        info_hovered = info_resp.hovered();

        let mut remove_ui = ui.new_child(
            UiBuilder::new()
                .max_rect(remove_rect)
                .layout(egui::Layout::centered_and_justified(egui::Direction::LeftToRight)),
        );
        let remove_resp = remove_ui
            .add(
                egui::Button::new(
                    RichText::new(icons::X.to_string())
                        .size(12.5 * scale_ratio)
                        .color(Color32::WHITE),
                )
                .fill(Color32::from_rgba_unmultiplied(16, 16, 22, pill_alpha))
                .stroke(Stroke::new(
                    1.0,
                    Color32::from_rgba_unmultiplied(255, 255, 255, stroke_alpha),
                ))
                .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                .min_size(btn_sz),
            )
            .on_hover_text("Remove from Continue Watching");
        remove_clicked = remove_resp.clicked();
        remove_hovered = remove_resp.hovered();
    } else {
        for (r, icon) in [(info_rect, icons::INFO), (remove_rect, icons::X)] {
            painter.rect_filled(
                r,
                CornerRadius::same(theme::RADIUS_SM),
                Color32::from_rgba_unmultiplied(16, 16, 22, pill_alpha),
            );
            painter.rect_stroke(
                r,
                CornerRadius::same(theme::RADIUS_SM),
                Stroke::new(1.0, Color32::from_rgba_unmultiplied(255, 255, 255, stroke_alpha)),
                egui::StrokeKind::Inside,
            );
            painter.text(
                r.center(),
                Align2::CENTER_CENTER,
                icon,
                FontId::proportional(12.0 * scale_ratio),
                Color32::from_rgba_unmultiplied(255, 255, 255, 200),
            );
        }
    }

    // Clean metadata footer (Title + Episode & Time with clean ellipsis truncation)
    let footer_pad_x = (10.0 * scale_ratio).round();
    let text_max_w = (card_w - footer_pad_x * 2.0).max(40.0);
    let title_top_pad = ((footer_rect.height() - 36.0) * 0.42).clamp(4.0, 8.0);
    let title_clip = Rect::from_min_size(
        Pos2::new(footer_rect.left() + footer_pad_x, footer_rect.top() + title_top_pad),
        Vec2::new(text_max_w, 18.0),
    );
    let mut title_ui = ui.new_child(
        UiBuilder::new()
            .max_rect(title_clip)
            .layout(egui::Layout::left_to_right(egui::Align::Center)),
    );
    title_ui.add(
        egui::Label::new(
            RichText::new(shape_for_egui(&cat_title))
                .size((13.0 * scale_ratio).clamp(11.5, 14.0))
                .strong()
                .color(Color32::WHITE),
        )
        .truncate(),
    );

    let lang = app.lang();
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
    let sub_clip = Rect::from_min_size(
        Pos2::new(
            footer_rect.left() + footer_pad_x,
            footer_rect.top() + title_top_pad + 19.0,
        ),
        Vec2::new(text_max_w, 16.0),
    );
    let mut sub_ui = ui.new_child(
        UiBuilder::new()
            .max_rect(sub_clip)
            .layout(egui::Layout::left_to_right(egui::Align::Center)),
    );
    sub_ui.add(
        egui::Label::new(
            RichText::new(sub_text)
                .size((11.2 * scale_ratio).clamp(10.0, 12.0))
                .color(Color32::from_rgb(175, 178, 188)),
        )
        .truncate(),
    );

    deck::paint_deck_card_overlay(&painter, card_rect, corner_val, focus, params.dim, glass);

    let hovered_now = card_resp.hovered() || info_hovered || remove_hovered;
    if params.hovered_override.is_none() {
        ui.ctx().data_mut(|d| d.insert_temp(hover_id, hovered_now));
    }
    if hovered_now || params.hovered_override == Some(true) {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }

    if remove_clicked {
        app.pending_remove_history = Some((entry.anilist_id.clone(), cat_title));
        return;
    }
    if info_clicked {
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
    if card_with_tip.clicked()
        && !info_hovered
        && !remove_hovered
        && !crate::scroll_physics::is_carousel_click_suppressed(ctx)
    {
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

fn render_netflix_cw_card(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    entry: &HistoryEntry,
    card_w: f32,
) {
    let poster_h = (card_w * 1.5).round();
    let footer_h = 52.0_f32;
    let total_size = Vec2::new(card_w, poster_h + footer_h);
    let (card_rect, _) = ui.allocate_exact_size(total_size, Sense::empty());
    render_netflix_cw_card_in_rect(app, ui, ctx, entry, card_rect, DeckCardParams::default());
}

fn render_cw_stacked_deck(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    entries: &[HistoryEntry],
    base_w: f32,
) {
    let base_h = (base_w * 1.5).round() + 52.0;
    deck::render_stacked_deck(
        ui,
        ctx,
        "cw_stacked_deck",
        entries.len(),
        base_w,
        base_h,
        |ui, i, card_rect, params| {
            render_netflix_cw_card_in_rect(app, ui, ctx, &entries[i], card_rect, params);
        },
    );
}

pub fn render_upcoming_watchlist_strip(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    media_filter: Option<crate::models::MediaFilter>,
) {
    if app.next_episode_map.is_empty() {
        return;
    }
    let lang = app.lang();
    let rtl = app.is_rtl();
    let now_unix = crate::next_episode::now_unix_secs();

    let mut active_ids = std::collections::HashSet::new();
    for list_id in ["watching", "plan_to_watch"] {
        if let Some(list) = app.library.status_lists.iter().find(|l| l.id == list_id) {
            for raw in &list.items {
                active_ids.insert(crate::miruro::extract_anilist_id(raw).trim().to_string());
            }
        }
    }
    for h in &app.history {
        active_ids.insert(crate::miruro::extract_anilist_id(&h.anilist_id).trim().to_string());
    }

    let mut entries: Vec<(crate::next_episode::NextEpisodeInfo, String)> = app
        .next_episode_map
        .values()
        .filter(|info| {
            let cid = crate::miruro::extract_anilist_id(&info.anilist_id).trim();
            let in_list = active_ids.is_empty() || active_ids.contains(cid);
            let kind_ok = media_filter.is_none_or(|f| f.matches(info.media_kind));
            in_list && kind_ok
        })
        .filter_map(|info| {
            let badge = crate::next_episode::format_compact_badge(info, now_unix, lang)?;
            Some((info.clone(), badge))
        })
        .collect();

    if entries.is_empty() {
        return;
    }
    entries.sort_by_key(|(info, _)| info.airing_at_unix);

    ui.with_layout(
        egui::Layout::top_down(if rtl { egui::Align::Max } else { egui::Align::Min }),
        |ui| {
            theme::header_row_dir(
                ui,
                rtl,
                |ui| {
                    ui.label(
                        RichText::new(icons::CLOCK)
                            .size(18.0)
                            .color(theme::accent_hover()),
                    );
                    ui.label(
                        RichText::new(t(lang, "home.upcoming_in_list"))
                            .size(18.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    theme::pill_badge(
                        ui,
                        &entries.len().to_string(),
                        theme::on_accent(),
                        theme::accent(),
                    );
                },
                |ui| {
                    if ui.add(theme::secondary_button(t(lang, "home.see_all"))).clicked() {
                        app.tab = NavTab::Upcoming;
                    }
                },
            );
        },
    );
    ui.add_space(8.0);

    let mut clicked: Option<crate::models::AnimeSearchResult> = None;
    crate::scroll_physics::horizontal_momentum_scroll(
        ui,
        ctx,
        "upcoming_list_hscroll",
        None,
        |ui| {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing = Vec2::new(12.0, 0.0);
                let iter: Box<dyn Iterator<Item = _>> = if rtl {
                    Box::new(entries.iter().rev())
                } else {
                    Box::new(entries.iter())
                };
                for (info, badge) in iter {
                    let clean_id = crate::miruro::extract_anilist_id(&info.anilist_id)
                        .trim()
                        .to_string();
                    let anime = app
                        .library
                        .get_anime(&clean_id)
                        .cloned()
                        .unwrap_or_else(|| {
                            let mut item = app.resolve_or_placeholder_anime(&clean_id);
                            if item.title.trim().is_empty() || item.title.starts_with("Anime #") {
                                item.title = info.title.clone();
                            }
                            if item.cover_url.is_none() {
                                item.cover_url = info.cover_url.clone();
                            }
                            item.media_kind = info.media_kind;
                            item
                        });
                    let ep_raw = crate::next_episode::episode_prefix_raw(info, lang);
                    let ep_label = ui_text(lang, &ep_raw);
                    let card_w = 132.0;

                    theme::surface_card()
                        .inner_margin(Margin::same(8))
                        .show(ui, |ui| {
                            ui.vertical(|ui| {
                                ui.set_width(card_w);
                                let resp = draw_poster_2_3(
                                    ui,
                                    &app.posters.textures,
                                    &clean_id,
                                    &info.title,
                                    card_w,
                                    Some(badge.as_str()),
                                    Sense::click(),
                                );
                                if resp.clicked()
                                    && !crate::scroll_physics::is_carousel_click_suppressed(ctx)
                                {
                                    clicked = Some(anime.clone());
                                }
                                ui.add_space(6.0);
                                let title_resp = ui.add(
                                    egui::Label::new(
                                        RichText::new(shape_for_egui(&info.title))
                                            .size(12.5)
                                            .strong()
                                            .color(theme::TEXT_PRIMARY),
                                    )
                                    .truncate()
                                    .sense(Sense::click()),
                                );
                                if title_resp.clicked()
                                    && !crate::scroll_physics::is_carousel_click_suppressed(ctx)
                                {
                                    clicked = Some(anime.clone());
                                }
                                ui.label(
                                    RichText::new(ep_label)
                                        .size(11.0)
                                        .color(theme::accent_hover()),
                                );
                            });
                        });
                }
            });
        },
    );

    if let Some(anime) = clicked {
        app.open_anime_details(anime, None, ctx.clone());
    }
    ui.add_space(12.0);
}

pub fn render_upcoming_full(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let now_unix = crate::next_episode::now_unix_secs();

    let mut active_ids = std::collections::HashSet::new();
    for list_id in ["watching", "plan_to_watch"] {
        if let Some(list) = app.library.status_lists.iter().find(|l| l.id == list_id) {
            for raw in &list.items {
                active_ids.insert(crate::miruro::extract_anilist_id(raw).trim().to_string());
            }
        }
    }
    for h in &app.history {
        active_ids.insert(crate::miruro::extract_anilist_id(&h.anilist_id).trim().to_string());
    }

    let mut entries: Vec<(crate::next_episode::NextEpisodeInfo, String)> = app
        .next_episode_map
        .values()
        .filter(|info| {
            let cid = crate::miruro::extract_anilist_id(&info.anilist_id).trim();
            let in_list = active_ids.is_empty() || active_ids.contains(cid);
            in_list && app.media_filter.matches(info.media_kind)
        })
        .filter_map(|info| {
            let badge = crate::next_episode::format_compact_badge(info, now_unix, lang)?;
            Some((info.clone(), badge))
        })
        .collect();
    entries.sort_by_key(|(info, _)| info.airing_at_unix);

    theme::header_row_dir(
        ui,
        rtl,
        |ui| {
            if ui
                .add(theme::secondary_button(icon_label(
                    lang,
                    if rtl { icons::ARROW_RIGHT } else { icons::ARROW_LEFT },
                    t_raw(lang, "common.back"),
                )))
                .clicked()
            {
                app.tab = NavTab::Home;
            }
            ui.add_space(6.0);
            ui.label(
                RichText::new(icons::CLOCK)
                    .size(18.0)
                    .color(theme::accent_hover()),
            );
            ui.label(
                RichText::new(t(lang, "home.upcoming_in_list"))
                    .size(20.0)
                    .strong()
                    .color(theme::TEXT_PRIMARY),
            );
            theme::pill_badge(
                ui,
                &entries.len().to_string(),
                theme::on_accent(),
                theme::accent(),
            );
        },
        |_ui| {},
    );
    ui.add_space(12.0);

    if entries.is_empty() {
        theme::surface_card().show(ui, |ui| {
            ui.label(RichText::new(t(lang, "home.empty_latest")).color(theme::TEXT_SECONDARY));
        });
        return;
    }

    let mut clicked: Option<crate::models::AnimeSearchResult> = None;
    egui::ScrollArea::vertical()
        .id_salt("upcoming_full_scroll")
        .show(ui, |ui| {
            let avail_w = ui.available_width().max(200.0);
            let cols = ((avail_w / 172.0).floor() as usize).clamp(2, 6);
            let card_w = ((avail_w - (cols.saturating_sub(1) as f32) * 12.0) / cols as f32 - 18.0)
                .clamp(110.0, 190.0);

            egui::Grid::new("upcoming_full_grid")
                .spacing([12.0, 12.0])
                .show(ui, |ui| {
                    for (idx, (info, badge)) in entries.iter().enumerate() {
                        let clean_id = crate::miruro::extract_anilist_id(&info.anilist_id)
                            .trim()
                            .to_string();
                        let anime = app
                            .library
                            .get_anime(&clean_id)
                            .cloned()
                            .unwrap_or_else(|| {
                                let mut item = app.resolve_or_placeholder_anime(&clean_id);
                                if item.title.trim().is_empty() || item.title.starts_with("Anime #") {
                                    item.title = info.title.clone();
                                }
                                if item.cover_url.is_none() {
                                    item.cover_url = info.cover_url.clone();
                                }
                                item.media_kind = info.media_kind;
                                item
                            });
                        let ep_raw = crate::next_episode::episode_prefix_raw(info, lang);
                        let ep_label = ui_text(lang, &ep_raw);

                        theme::surface_card()
                            .inner_margin(Margin::same(8))
                            .show(ui, |ui| {
                                ui.vertical(|ui| {
                                    ui.set_width(card_w);
                                    let resp = draw_poster_2_3(
                                        ui,
                                        &app.posters.textures,
                                        &clean_id,
                                        &info.title,
                                        card_w,
                                        Some(badge.as_str()),
                                        Sense::click(),
                                    );
                                    if resp.clicked() {
                                        clicked = Some(anime.clone());
                                    }
                                    ui.add_space(6.0);
                                    let title_resp = ui.add(
                                        egui::Label::new(
                                            RichText::new(shape_for_egui(&info.title))
                                                .size(13.0)
                                                .strong()
                                                .color(theme::TEXT_PRIMARY),
                                        )
                                        .truncate()
                                        .sense(Sense::click()),
                                    );
                                    if title_resp.clicked() {
                                        clicked = Some(anime.clone());
                                    }
                                    ui.label(
                                        RichText::new(ep_label)
                                            .size(11.5)
                                            .color(theme::accent_hover()),
                                    );
                                });
                            });
                        if (idx + 1) % cols == 0 {
                            ui.end_row();
                        }
                    }
                });
        });

    if let Some(anime) = clicked {
        app.open_anime_details(anime, None, ctx.clone());
    }
}

pub fn render(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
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
                    .fill(if selected { theme::accent() } else { theme::glass_card_fill() })
                    .stroke(Stroke::new(
                        1.0,
                        if selected { theme::accent() } else { theme::glass_border_subtle() },
                    ))
                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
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
            let draw_cw_controls = |ui: &mut egui::Ui, app: &mut EmaApp| {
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
                    .fill(if theme::is_liquid_glass() { theme::glass_card_fill() } else { NETFLIX_HERO_BG })
                    .corner_radius(CornerRadius::same(theme::RADIUS_LG))
                    .inner_margin(Margin::same(18))
                    .stroke(Stroke::new(1.0, theme::glass_border_subtle()))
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
                let cw_card_w = (home_avail_w * 0.17).clamp(142.0, 184.0).floor();
                let scroll_out = crate::scroll_physics::horizontal_momentum_scroll(
                    ui,
                    ctx,
                    "continue_watching_hscroll",
                    pending_x,
                    |ui| {
                        if deck::uses_stacked_deck(entries.len()) {
                            render_cw_stacked_deck(app, ui, ctx, &entries, cw_card_w);
                        } else {
                            ui.horizontal(|ui| {
                                ui.spacing_mut().item_spacing = Vec2::new(14.0, 0.0);
                                for entry in &entries {
                                    render_netflix_cw_card(app, ui, ctx, entry, cw_card_w);
                                }
                            });
                        }
                    },
                );
                let actual_x = scroll_out.state.offset.x;
                ui.ctx()
                    .data_mut(|d| d.insert_temp(cw_last_x_id, actual_x));
                ui.add_space(6.0);
            }

            ui.add_space(12.0);

            // Section 2: Latest Episodes (from Continue Watching and Watching list)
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
                                        ui.add(
                                            egui::Label::new(
                                                RichText::new(sub)
                                                    .size(11.5)
                                                    .color(if is_unwatched_new {
                                                        theme::accent_hover()
                                                    } else {
                                                        theme::TEXT_SECONDARY
                                                    }),
                                            )
                                            .truncate(),
                                        );
                                        ui.add_space(6.0);
                                        ui.horizontal(|ui| {
                                            ui.spacing_mut().item_spacing = Vec2::new(6.0, 0.0);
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
                                            let play_w = (card_w - 36.0).max(64.0);
                                            if ui
                                                .add(
                                                    theme::primary_button(play_ep_lbl)
                                                        .truncate()
                                                        .min_size(Vec2::new(play_w, 26.0)),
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
            ui.add_space(18.0);
        });
}
