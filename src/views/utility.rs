use crate::accounts::is_valid_pin;
use crate::arabic_text::shape_for_egui;
use crate::downloads::{
    SavedDownload, format_file_size, open_folder_in_file_manager, strip_season_suffix,
};
use crate::history::{next_episode_after, prev_episode_before};
use crate::i18n::{
    AppLanguage, icon_label, localize_collection_name, localize_list_name, ltr_iso, t, t_raw,
    ui_text, ui_wrapped,
};
use crate::models::{DownloadsViewMode, PlayerKind, RawSubtitleRef, ResolvedSubtitle, WatchMode};
use crate::player::format_debug_report;
use crate::posters::{draw_poster_2_3, draw_poster_2_3_in_rect};
use crate::subtitles::subtitles_cache_dir;
use crate::theme;
use crate::ui::{EmaApp, DownloadStatus, NavTab};
use crate::views::deck::{self, DeckCardParams, lerp_color};
use egui::{
    Align2, Color32, CornerRadius, Margin, Pos2, Rect, RichText, Sense, Stroke,
    UiBuilder, Vec2,
};
use egui_phosphor::regular as icons;
use std::collections::{BTreeMap, HashSet};
use std::path::{Path, PathBuf};

fn clean_subtitle_label(lang: AppLanguage, sub: &ResolvedSubtitle) -> String {
    match sub {
        ResolvedSubtitle::None => t(lang, "np.no_ar_sub"),
        ResolvedSubtitle::RemoteNativeArabic(_) => t(lang, "np.native_ar_sub"),
        ResolvedSubtitle::LocalExternalArabic {
            provider,
            sync_note,
            ..
        } => {
            if let Some(note) = sync_note {
                ui_text(
                    lang,
                    &format!(
                        "{} · {} ({})",
                        t_raw(lang, "dl.ar_sub"),
                        ltr_iso(provider),
                        ltr_iso(note)
                    ),
                )
            } else {
                ui_text(
                    lang,
                    &format!("{} · {}", t_raw(lang, "dl.ar_sub"), ltr_iso(provider)),
                )
            }
        }
        ResolvedSubtitle::LocalTranslatedArabic { .. } => t(lang, "np.translated_ar_sub"),
    }
}

pub fn render_episode_transition_pill(
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    banner: &mut Option<(String, std::time::Instant, bool)>,
    lang: crate::i18n::AppLanguage,
) {
    let Some((ep, started_at, is_started)) = banner.clone() else {
        return;
    };
    let elapsed = started_at.elapsed().as_secs_f32();
    let total_dur = if is_started { 2.6_f32 } else { 12.0_f32 };
    if elapsed >= total_dur {
        *banner = None;
        return;
    }
    ctx.request_repaint_after(std::time::Duration::from_millis(16));

    // Smooth pop-in and fade-out envelope + sweeping pulse highlight
    let enter_t = (elapsed / 0.25).clamp(0.0, 1.0);
    let fade_out = if is_started && elapsed > 2.0 {
        ((2.6 - elapsed) / 0.6).clamp(0.0, 1.0)
    } else {
        1.0
    };
    let alpha = enter_t * fade_out;
    let pulse = 0.5 + 0.5 * (elapsed * 6.5).sin();
    let accent = if is_started {
        theme::BADGE_ARABIC
    } else {
        theme::accent_hover()
    };
    let fill = Color32::from_rgba_unmultiplied(
        accent.r(),
        accent.g(),
        accent.b(),
        ((28.0 + pulse * 30.0) * alpha).round() as u8,
    );
    let stroke_col = Color32::from_rgba_unmultiplied(
        accent.r(),
        accent.g(),
        accent.b(),
        ((190.0 + pulse * 65.0) * alpha).round() as u8,
    );
    let txt_col = Color32::from_rgba_unmultiplied(255, 255, 255, (255.0 * alpha).round() as u8);
    let label = if is_started {
        if lang == crate::i18n::AppLanguage::Arabic {
            ui_text(lang, &format!("{} {} {}", icons::PLAY, t_raw(lang, "np.ep_started"), ltr_iso(&ep)))
        } else {
            format!("{} {} {ep}", icons::PLAY, t_raw(lang, "np.ep_started"))
        }
    } else if lang == crate::i18n::AppLanguage::Arabic {
        ui_text(lang, &format!("{} {} {}...", icons::SKIP_FORWARD, t_raw(lang, "np.starting_ep"), ltr_iso(&ep)))
    } else {
        format!("{} {} {ep}...", icons::SKIP_FORWARD, t_raw(lang, "np.starting_ep"))
    };

    egui::Frame::NONE
        .fill(fill)
        .stroke(egui::Stroke::new(1.5, stroke_col))
        .corner_radius(egui::CornerRadius::same(theme::RADIUS_MD))
        .inner_margin(egui::Margin::symmetric(12, 5))
        .show(ui, |ui| {
            ui.horizontal(|ui| {
                if !is_started {
                    ui.spinner();
                }
                ui.label(RichText::new(label).size(12.5).strong().color(txt_col));
            });
        });
}

pub fn render_now_playing(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let header_layout = if rtl {
        egui::Layout::right_to_left(egui::Align::Center)
    } else {
        egui::Layout::left_to_right(egui::Align::Center)
    };
    ui.allocate_ui_with_layout(
        Vec2::new(ui.available_width(), 32.0),
        header_layout,
        |ui| {
            if ui
                .add(theme::secondary_button(icon_label(
                    lang,
                    if rtl { icons::ARROW_RIGHT } else { icons::ARROW_LEFT },
                    t_raw(lang, "common.back"),
                )))
                .clicked()
            {
                app.tab = if app.selected_anime.is_some() {
                    NavTab::Details
                } else {
                    NavTab::Home
                };
            }
            ui.add_space(6.0);
            ui.label(
                RichText::new(t(lang, "np.title"))
                    .size(20.0)
                    .strong()
                    .color(theme::TEXT_PRIMARY),
            );
        },
    );
    ui.add_space(12.0);

    let Some(session) = app.active_session.clone() else {
        theme::surface_card().show(ui, |ui| {
            ui.vertical_centered(|ui| {
                ui.add_space(18.0);
                ui.label(
                    RichText::new(t(lang, "np.empty"))
                        .size(15.0)
                        .color(theme::TEXT_SECONDARY),
                );
                ui.add_space(10.0);
                if ui
                    .add(theme::primary_button(icon_label(
                        lang,
                        icons::HOUSE,
                        t_raw(lang, "np.go_home"),
                    )))
                    .clicked()
                {
                    app.tab = NavTab::Home;
                }
                ui.add_space(18.0);
            });
        });
        return;
    };

    let cand = &session.candidates[session.selected_index];
    egui::ScrollArea::vertical()
        .id_salt("now_playing_scroll")
        .show(ui, |ui| {
            theme::active_card()
                .inner_margin(egui::Margin::same(18))
                .show(ui, |ui| {
                    let avail_w = ui.available_width();
                    let stacked = avail_w < 540.0;
                    let draw_np_body = |ui: &mut egui::Ui, app: &mut EmaApp| {
                        let align = if rtl {
                            egui::Align::Max
                        } else {
                            egui::Align::Min
                        };
                        ui.with_layout(egui::Layout::top_down(align), |ui| {
                            ui.label(
                                RichText::new(shape_for_egui(&session.anime.title))
                                    .size(22.0)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                        });
                        ui.add_space(6.0);
                        let is_movie_np = session.anime.is_movie_display();
                        ui.horizontal_wrapped(|ui| {
                            let ep_badge = if is_movie_np {
                                t(lang, "details.full_movie")
                            } else if session.anime.is_series() {
                                session.episode.clone()
                            } else if rtl {
                                ui_text(
                                    lang,
                                    &format!("الحلقة {}", ltr_iso(&session.episode)),
                                )
                            } else {
                                format!("Episode {}", session.episode)
                            };
                            theme::pill_badge(ui, &ep_badge, theme::on_accent(), theme::accent());
                            theme::pill_badge(
                                ui,
                                &session.mode.as_str().to_uppercase(),
                                theme::TEXT_PRIMARY,
                                theme::BG_ELEVATED,
                            );
                            theme::pill_badge(
                                ui,
                                &cand.quality,
                                theme::TEXT_PRIMARY,
                                theme::BG_ELEVATED,
                            );
                            let sub_lbl = clean_subtitle_label(lang, &session.resolved_subtitle);
                            let sub_fg = if matches!(
                                session.resolved_subtitle,
                                ResolvedSubtitle::None
                            ) {
                                theme::TEXT_SECONDARY
                            } else {
                                theme::BADGE_ARABIC
                            };
                            theme::pill_badge(ui, &sub_lbl, sub_fg, theme::BG_ELEVATED);
                        });
                        if !is_movie_np && app.episode_transition_banner.is_some() {
                            ui.add_space(10.0);
                            render_episode_transition_pill(
                                ui,
                                ctx,
                                &mut app.episode_transition_banner,
                                lang,
                            );
                        }

                        ui.add_space(16.0);
                        let clean_al_np = crate::miruro::extract_anilist_id(&session.anime.anilist_id).trim();
                        let np_filler_map = (!session.anime.is_cinema() && !clean_al_np.is_empty())
                            .then(|| app.filler_cache.get(clean_al_np))
                            .flatten();
                        let np_skip_filler = np_filler_map.is_some_and(|m| m.has_filler_or_recap())
                            && app.hide_filler_ids.contains(clean_al_np);
                        let np_visible_eps: Vec<String> = if np_skip_filler {
                            if let Some(fm) = np_filler_map {
                                session.episodes
                                    .iter()
                                    .filter(|ep| {
                                        *ep == &session.episode
                                            || crate::filler::parse_episode_int(ep)
                                                .map(|n| !fm.is_filler_or_recap(n))
                                                .unwrap_or(true)
                                    })
                                    .cloned()
                                    .collect()
                            } else {
                                session.episodes.clone()
                            }
                        } else {
                            session.episodes.clone()
                        };
                        ui.horizontal_wrapped(|ui| {
                            if !is_movie_np {
                                if let Some(prev_ep) =
                                    prev_episode_before(&np_visible_eps, &session.episode)
                                {
                                    let prev_lbl = if rtl {
                                        ui_text(lang, &format!("{} السابق {}", icons::SKIP_BACK, ltr_iso(&prev_ep)))
                                    } else if session.anime.is_series() {
                                        format!("{} {prev_ep}", icons::SKIP_BACK)
                                    } else {
                                        format!("{} Ep {prev_ep}", icons::SKIP_BACK)
                                    };
                                    if crate::liquid_glass::liquid_glass_button(
                                        ui,
                                        &prev_lbl,
                                        false,
                                        Vec2::new(0.0, 34.0),
                                    )
                                    .clicked()
                                    {
                                        app.trigger_play_episode(
                                            session.anime.clone(),
                                            prev_ep,
                                            session.episodes.clone(),
                                            false,
                                            ctx.clone(),
                                        );
                                    }
                                }
                            }
                            if crate::liquid_glass::liquid_glass_button(
                                ui,
                                &icon_label(
                                    lang,
                                    icons::ARROW_COUNTER_CLOCKWISE,
                                    t_raw(lang, "np.replay"),
                                ),
                                false,
                                Vec2::new(0.0, 34.0),
                            )
                            .clicked()
                            {
                                app.replay_active_session(&session, ctx.clone());
                            }
                            if !is_movie_np {
                                if let Some(next_ep) =
                                    next_episode_after(&np_visible_eps, &session.episode)
                                {
                                    let next_lbl = if rtl {
                                        ui_text(lang, &format!("{} التالي {}", icons::SKIP_FORWARD, ltr_iso(&next_ep)))
                                    } else if session.anime.is_series() {
                                        format!("{} {next_ep}", icons::SKIP_FORWARD)
                                    } else {
                                        format!("{} Next Ep {next_ep}", icons::SKIP_FORWARD)
                                    };
                                    if crate::liquid_glass::liquid_glass_button(
                                        ui,
                                        &next_lbl,
                                        true,
                                        Vec2::new(0.0, 34.0),
                                    )
                                    .clicked()
                                    {
                                        app.trigger_play_episode(
                                            session.anime.clone(),
                                            next_ep,
                                            session.episodes.clone(),
                                            false,
                                            ctx.clone(),
                                        );
                                    }
                                }
                            }
                            if crate::liquid_glass::liquid_glass_button(
                                ui,
                                &icon_label(
                                    lang,
                                    icons::BOOKMARK_SIMPLE,
                                    t_raw(lang, "bm.save_moment"),
                                ),
                                false,
                                Vec2::new(0.0, 34.0),
                            )
                            .clicked()
                            {
                                app.open_bookmark_modal_for_active_session();
                            }
                            if ui
                                .add(
                                    theme::secondary_button(icon_label(
                                        lang,
                                        icons::DOWNLOAD_SIMPLE,
                                        t_raw(lang, "np.download"),
                                    ))
                                    .min_size(Vec2::new(0.0, 34.0)),
                                )
                                .clicked()
                            {
                                app.open_download_quality_prompt(
                                    session.anime.clone(),
                                    vec![session.episode.clone()],
                                    ctx.clone(),
                                );
                            }
                            let details_btn_key = if is_movie_np { "nav.details" } else { "np.episodes" };
                            if ui
                                .add(
                                    theme::secondary_button(icon_label(
                                        lang,
                                        icons::LIST_NUMBERS,
                                        t_raw(lang, details_btn_key),
                                    ))
                                    .min_size(Vec2::new(0.0, 34.0)),
                                )
                                .clicked()
                            {
                                app.selected_anime = Some(session.anime.clone());
                                app.episodes = session.episodes.clone();
                                app.tab = NavTab::Details;
                            }
                            if let Some((member_count, allow_guests)) = app
                                .watch_party_room
                                .as_ref()
                                .map(|r| (r.members.len().max(1), r.allow_guests_control))
                            {
                                let wp_btn_lbl = ui_text(
                                    lang,
                                    &format!(
                                        "{} {} ({})",
                                        icons::TELEVISION,
                                        t_raw(lang, "wp.button"),
                                        member_count
                                    ),
                                );
                                if ui
                                    .add_enabled(
                                        !app.watch_party_busy,
                                        theme::primary_button(wp_btn_lbl)
                                            .min_size(Vec2::new(0.0, 34.0)),
                                    )
                                    .clicked()
                                {
                                    app.open_active_watch_party_modal(ctx.clone());
                                }
                                if !app.is_watch_party_host() && !allow_guests {
                                    if ui
                                        .add(
                                            theme::primary_button(icon_label(
                                                lang,
                                                icons::HAND_PALM,
                                                t_raw(lang, "wp.wait_for_me"),
                                            ))
                                            .min_size(Vec2::new(0.0, 34.0)),
                                        )
                                        .clicked()
                                    {
                                        app.send_watch_party_wait_ping_action(ctx.clone());
                                    }
                                }
                            }
                        });

                        ui.add_space(12.0);
                        ui.horizontal_wrapped(|ui| {
                            let sync_lbl = if rtl {
                                if session.manual_sub_shift_ms == 0 {
                                    ui_text(lang, "تزامن الترجمة (تلقائي · 0.00s):")
                                } else if session.manual_sub_shift_ms < 0 {
                                    ui_text(
                                        lang,
                                        &format!(
                                            "تزامن الترجمة ({} تقديم):",
                                            ltr_iso(&format!("{:+.2}s", session.manual_sub_shift_ms as f64 / 1000.0))
                                        ),
                                    )
                                } else {
                                    ui_text(
                                        lang,
                                        &format!(
                                            "تزامن الترجمة ({} تأخير):",
                                            ltr_iso(&format!("{:+.2}s", session.manual_sub_shift_ms as f64 / 1000.0))
                                        ),
                                    )
                                }
                            } else if session.manual_sub_shift_ms == 0 {
                                "Caption Sync (Automatic · 0.00s):".to_string()
                            } else if session.manual_sub_shift_ms < 0 {
                                format!(
                                    "Caption Sync ({:+.2}s Earlier):",
                                    session.manual_sub_shift_ms as f64 / 1000.0
                                )
                            } else {
                                format!(
                                    "Caption Sync ({:+.2}s Latency):",
                                    session.manual_sub_shift_ms as f64 / 1000.0
                                )
                            };
                            ui.label(
                                RichText::new(sync_lbl)
                                    .size(12.5)
                                    .color(theme::TEXT_SECONDARY),
                            );
                            for (lbl, delta) in [
                                (t(lang, "settings.sub_offset_earlier_1"), -1.0_f64),
                                ("-0.25s".to_string(), -0.25),
                                ("-0.10s".to_string(), -0.10),
                                ("+0.10s".to_string(), 0.10),
                                ("+0.25s".to_string(), 0.25),
                                (t(lang, "settings.sub_offset_later_1"), 1.0),
                            ] {
                                if ui.add(theme::secondary_button(lbl)).clicked() {
                                    app.adjust_active_subtitle_delay(delta);
                                }
                            }
                            if ui.add(theme::secondary_button(t(lang, "np.auto_zero"))).clicked() {
                                app.reset_active_subtitle_delay();
                            }
                            let has_en_track = session.candidates.iter().any(|c| {
                                matches!(c.subtitle, RawSubtitleRef::AutoTranslateEnglish(_))
                            });
                            if has_en_track
                                && ui
                                    .add(theme::secondary_button(t(lang, "np.use_auto_en_ar")))
                                    .clicked()
                            {
                                app.force_auto_translate_active_subtitle(ctx.clone());
                            }
                        });
                    };

                    if stacked {
                        ui.vertical(|ui| {
                            let _ = draw_poster_2_3(
                                ui,
                                &app.posters.textures,
                                &session.anime.anilist_id,
                                &session.anime.title,
                                116.0,
                                None,
                                Sense::hover(),
                            );
                            ui.add_space(12.0);
                            draw_np_body(ui, app);
                        });
                    } else {
                        ui.horizontal_top(|ui| {
                            let _ = draw_poster_2_3(
                                ui,
                                &app.posters.textures,
                                &session.anime.anilist_id,
                                &session.anime.title,
                                (avail_w * 0.16).clamp(112.0, 140.0),
                                None,
                                Sense::hover(),
                            );
                            ui.add_space(18.0);
                            ui.vertical(|ui| {
                                draw_np_body(ui, app);
                            });
                        });
                    }
                });

            ui.add_space(12.0);
            ui.horizontal_wrapped(|ui| {
                let toggle_lbl = if app.show_sources_drawer {
                    icon_label(lang, icons::CARET_UP, t_raw(lang, "np.hide_sources"))
                } else {
                    icon_label(lang, icons::CARET_DOWN, t_raw(lang, "np.show_sources"))
                };
                if ui.add(theme::secondary_button(toggle_lbl)).clicked() {
                    app.show_sources_drawer = !app.show_sources_drawer;
                }

                if cand.server != "Saved on Device" {
                    let sub_toggle_lbl = if app.show_sub_picker {
                        icon_label(lang, icons::CARET_UP, t_raw(lang, "np.hide_subtitle_picker"))
                    } else {
                        icon_label(lang, icons::TRANSLATE, t_raw(lang, "np.change_subtitle"))
                    };
                    if ui.add(theme::secondary_button(sub_toggle_lbl)).clicked() {
                        app.show_sub_picker = !app.show_sub_picker;
                        if app.show_sub_picker {
                            app.load_active_subtitle_options(false, ctx.clone());
                        }
                    }

                    if ui
                        .add(theme::secondary_button(icon_label(
                            lang,
                            icons::ARROW_CLOCKWISE,
                            t_raw(lang, "np.refresh_subtitle"),
                        )))
                        .clicked()
                    {
                        app.clear_and_refetch_active_subtitle(ctx.clone());
                    }
                }
            });

            if app.show_sub_picker && cand.server != "Saved on Device" {
                ui.add_space(8.0);
                theme::surface_card().show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.label(
                            RichText::new(t(lang, "np.change_subtitle"))
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui
                                .add(theme::secondary_button(icon_label(
                                    lang,
                                    icons::ARROW_CLOCKWISE,
                                    t_raw(lang, "np.refresh_subtitle"),
                                )))
                                .clicked()
                            {
                                app.load_active_subtitle_options(true, ctx.clone());
                            }
                        });
                    });
                    ui.add_space(6.0);
                    if app.sub_picker_loading {
                        ui.horizontal(|ui| {
                            ui.spinner();
                            ui.label(
                                RichText::new(t(lang, "np.loading_sub_options"))
                                    .color(theme::TEXT_SECONDARY),
                            );
                        });
                    } else if app.sub_picker_options.is_empty() {
                        ui.label(
                            RichText::new(t(lang, "np.no_sub_options"))
                                .color(theme::TEXT_MUTED),
                        );
                    } else {
                        let mut picked_opt = None;
                        for opt in &app.sub_picker_options {
                            ui.horizontal(|ui| {
                                theme::pill_badge(
                                    ui,
                                    &opt.provider,
                                    theme::BADGE_ARABIC,
                                    theme::BG_ELEVATED,
                                );
                                let lbl_max_w = (ui.available_width() - 96.0).max(80.0);
                                ui.allocate_ui(Vec2::new(lbl_max_w, 22.0), |ui| {
                                    ui.add(
                                        egui::Label::new(
                                            RichText::new(&opt.label)
                                                .color(theme::TEXT_PRIMARY)
                                                .size(12.5),
                                        )
                                        .truncate(),
                                    );
                                });
                                ui.with_layout(
                                    egui::Layout::right_to_left(egui::Align::Center),
                                    |ui| {
                                        if ui
                                            .add(theme::secondary_button(t(lang, "np.apply_sub")))
                                            .clicked()
                                        {
                                            picked_opt = Some(opt.clone());
                                        }
                                    },
                                );
                            });
                            ui.add_space(4.0);
                        }
                        if let Some(opt) = picked_opt {
                            app.apply_active_subtitle_option(opt, ctx.clone());
                        }
                    }
                });
            }

            if app.show_sources_drawer {
                ui.add_space(8.0);
                let mut clicked_idx = None;
                for (idx, c) in session.candidates.iter().enumerate() {
                    let is_active = idx == session.selected_index;
                    let sub_color = match c.subtitle {
                        RawSubtitleRef::NativeArabic(_) => theme::BADGE_ARABIC,
                        RawSubtitleRef::AutoTranslateEnglish(_) => theme::BADGE_WARN,
                        RawSubtitleRef::None => theme::TEXT_MUTED,
                    };
                    let frame = if is_active {
                        theme::active_card()
                    } else {
                        theme::surface_card()
                    };
                    frame.show(ui, |ui| {
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new(format!("{} · {}", c.quality, c.server))
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                            ui.label(RichText::new(c.subtitle.badge_label()).color(sub_color));
                            if c.is_hls {
                                theme::pill_badge(
                                    ui,
                                    "HLS",
                                    theme::TEXT_PRIMARY,
                                    theme::BG_ELEVATED,
                                );
                            }
                            ui.with_layout(
                                egui::Layout::right_to_left(egui::Align::Center),
                                |ui| {
                                    if is_active {
                                        ui.label(
                                            RichText::new(t(lang, "np.active")).color(theme::BADGE_ARABIC),
                                        );
                                    } else if ui
                                        .add(theme::secondary_button(t(lang, "np.switch_play")))
                                        .clicked()
                                    {
                                        clicked_idx = Some(idx);
                                    }
                                },
                            );
                        });
                    });
                    ui.add_space(4.0);
                }

                if let Some(new_i) = clicked_idx {
                    app.switch_candidate(new_i, true);
                }

                if app.settings.developer_debug_mode {
                    ui.add_space(6.0);
                    ui.checkbox(&mut app.show_debug_inspector, t(lang, "np.debug_inspector"));
                    if app.show_debug_inspector {
                        ui.add_space(8.0);
                        let report =
                            format_debug_report(&session.candidates, cand, &session.resolved_subtitle);
                        theme::surface_card().show(ui, |ui| {
                            ui.horizontal(|ui| {
                                ui.label(
                                    RichText::new(t(lang, "np.debug_report"))
                                        .strong()
                                        .color(theme::TEXT_PRIMARY),
                                );
                                if ui
                                    .add(theme::secondary_button(icon_label(
                                        lang,
                                        icons::COPY,
                                        t_raw(lang, "np.copy_report"),
                                    )))
                                    .clicked()
                                {
                                    ctx.copy_text(report.clone());
                                    app.set_status("Copied stream debug report to clipboard.", false);
                                }
                                if ui.add(theme::secondary_button(t(lang, "np.copy_url"))).clicked() {
                                    ctx.copy_text(cand.video_url.clone());
                                    app.set_status("Copied video stream URL to clipboard.", false);
                                }
                            });
                            let mut ro = report;
                            ui.add(
                                egui::TextEdit::multiline(&mut ro)
                                    .font(egui::TextStyle::Monospace)
                                    .desired_rows(7)
                                    .desired_width(f32::INFINITY),
                            );
                        });
                    }
                }
            }
        });
}

pub fn render_download_directory_editor(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    show_title: bool,
) {
    let lang = app.lang();
    if show_title {
        ui.label(
            RichText::new(t(lang, "settings.download_dir"))
                .size(13.0)
                .strong()
                .color(theme::TEXT_PRIMARY),
        );
        ui.add_space(4.0);
    }
    ui.horizontal_wrapped(|ui| {
        let w = (ui.available_width() - 260.0).clamp(180.0, 380.0);
        let resp = ui.add_sized(
            [w, 28.0],
            egui::TextEdit::singleline(&mut app.settings.download_dir),
        );
        if resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) {
            let p = app.settings.download_dir.clone();
            app.apply_download_dir(&p, p.trim() != crate::models::default_download_dir());
        }
        if ui
            .add(theme::secondary_button(icon_label(
                lang,
                icons::FOLDER_OPEN,
                t_raw(lang, "dl.browse_folder"),
            )))
            .clicked()
        {
            app.browse_download_folder_action(ctx.clone());
        }
        if ui
            .add(theme::primary_button(t(lang, "dl.save_folder")))
            .clicked()
        {
            let p = app.settings.download_dir.clone();
            app.apply_download_dir(&p, p.trim() != crate::models::default_download_dir());
        }
        if ui
            .add(theme::secondary_button(t(lang, "dl.reset_folder")))
            .clicked()
        {
            let def = crate::models::default_download_dir();
            app.apply_download_dir(&def, false);
        }
    });
    ui.label(
        RichText::new(ui_wrapped(lang, t_raw(lang, "dl.folder_hint"), 76))
            .size(11.5)
            .color(theme::TEXT_MUTED),
    );
}

#[derive(Clone)]
struct DownloadFolderGroup {
    key: String,
    folder_path: Option<PathBuf>,
    display_title: String,
    folder_label: String,
    season_badge: String,
    season_sort_order: u32,
    is_movie: bool,
    anilist_id: String,
    total_bytes: u64,
    items: Vec<SavedDownload>,
}

fn parse_season_badge_and_order(
    season_name: &str,
    is_movie: bool,
    movie_label: &str,
) -> (String, u32) {
    if is_movie {
        return (movie_label.to_string(), 0);
    }
    let clean = season_name.trim();
    let lower = clean.to_ascii_lowercase();
    if let Some(rest) = lower.strip_prefix("season ") {
        let mut parts = rest.splitn(2, ' ');
        if let Some(num) = parts.next().and_then(|s| s.parse::<u32>().ok()) {
            let orig_rest = clean[7..].trim();
            let badge = if let Some((_, tail)) = orig_rest.split_once(' ') {
                format!("s{num} {}", tail.trim())
            } else {
                format!("s{num}")
            };
            return (badge, num);
        }
    }
    if let Some(rest) = lower.strip_prefix('s') {
        let mut parts = rest.splitn(2, ' ');
        if let Some(num) = parts.next().and_then(|s| s.parse::<u32>().ok()) {
            return (clean.to_string(), num);
        }
    }
    if lower.contains("final") {
        return ("Final".to_string(), 999);
    }
    if !clean.is_empty() {
        return (clean.to_string(), 1);
    }
    ("s1".to_string(), 1)
}

fn natural_episode_sort_key(ep: &str) -> (u64, String) {
    if let Some((s, e)) = crate::cinema::parse_season_episode_token(ep) {
        return ((s as u64) * 100_000_000 + (e as u64) * 1000, ep.to_string());
    }
    if let Ok(f) = ep.trim().parse::<f64>() {
        return ((f * 1000.0).round() as u64, ep.to_string());
    }
    (u64::MAX, ep.to_string())
}

fn group_saved_downloads(
    saved_list: &[SavedDownload],
    dl_dir: &Path,
    app: &EmaApp,
    movie_label: &str,
) -> Vec<DownloadFolderGroup> {
    if saved_list.is_empty() {
        return Vec::new();
    }
    let root_canon = std::fs::canonicalize(dl_dir).unwrap_or_else(|_| dl_dir.to_path_buf());
    let mut grouped: BTreeMap<String, Vec<SavedDownload>> = BTreeMap::new();
    let mut folder_by_key: BTreeMap<String, Option<PathBuf>> = BTreeMap::new();

    for item in saved_list {
        let parent = item.video_path.parent();
        let parent_canon = parent.and_then(|p| std::fs::canonicalize(p).ok());
        let in_root = parent_canon.as_ref().is_some_and(|pc| pc == &root_canon);
        let (key, folder_path) = if let (Some(p), Some(pc)) = (parent, parent_canon)
            && !in_root
        {
            (format!("dir:{}", pc.display()), Some(p.to_path_buf()))
        } else {
            let base_id = if item.anilist_id.is_empty() {
                strip_season_suffix(&item.title).to_ascii_lowercase()
            } else {
                item.anilist_id.clone()
            };
            (
                format!("loose:{base_id}:{}", item.season_name.to_ascii_lowercase()),
                None,
            )
        };
        grouped.entry(key.clone()).or_default().push(item.clone());
        folder_by_key.entry(key).or_insert(folder_path);
    }

    let mut out: Vec<DownloadFolderGroup> = grouped
        .into_iter()
        .map(|(key, mut items)| {
            items.sort_by_key(|it| natural_episode_sort_key(&it.episode));
            let first = &items[0];
            let al_id = items
                .iter()
                .find(|i| !i.anilist_id.is_empty())
                .map(|i| i.anilist_id.clone())
                .unwrap_or_default();
            let is_movie = first.anilist_id.starts_with("mv_")
                || first.season_name.eq_ignore_ascii_case("Movies")
                || first
                    .video_path
                    .file_stem()
                    .is_some_and(|s| s.to_string_lossy().eq_ignore_ascii_case("movie"))
                || (!al_id.is_empty()
                    && app
                        .library
                        .get_anime(&al_id)
                        .is_some_and(|a| a.is_movie_display()));
            let raw_title = if first.title.trim().is_empty() {
                app.library
                    .get_anime(&al_id)
                    .map(|a| a.title.clone())
                    .unwrap_or_else(|| "Unknown".to_string())
            } else {
                first.title.clone()
            };
            let display_title = strip_season_suffix(&raw_title);
            let (season_badge, season_sort_order) =
                parse_season_badge_and_order(&first.season_name, is_movie, movie_label);
            let folder_label = if is_movie {
                display_title.clone()
            } else {
                format!("{display_title} {season_badge}")
            };
            let total_bytes: u64 = items.iter().map(|i| i.file_size_bytes).sum();
            DownloadFolderGroup {
                folder_path: folder_by_key.get(&key).cloned().flatten(),
                key,
                display_title,
                folder_label,
                season_badge,
                season_sort_order,
                is_movie,
                anilist_id: al_id,
                total_bytes,
                items,
            }
        })
        .collect();

    out.sort_by(|a, b| {
        a.display_title
            .to_ascii_lowercase()
            .cmp(&b.display_title.to_ascii_lowercase())
            .then_with(|| a.season_sort_order.cmp(&b.season_sort_order))
            .then_with(|| a.folder_label.cmp(&b.folder_label))
    });
    out
}

fn format_folder_count_label(lang: AppLanguage, group: &DownloadFolderGroup) -> String {
    if group.is_movie {
        format!("1 {}", t_raw(lang, "dl.movie_one"))
    } else if group.items.len() == 1 {
        format!("1 {}", t_raw(lang, "dl.episode_one"))
    } else {
        format!("{} {}", group.items.len(), t_raw(lang, "dl.episodes_many"))
    }
}

fn request_delete_download_folder(app: &mut EmaApp, group: &DownloadFolderGroup) {
    let paths: Vec<PathBuf> = group.items.iter().map(|i| i.video_path.clone()).collect();
    app.pending_delete_download_folder = Some((
        group.folder_label.clone(),
        group.folder_path.clone(),
        paths,
        group.total_bytes,
    ));
}

fn render_download_folder_deck_card_in_rect(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    group: &DownloadFolderGroup,
    card_rect: Rect,
    params: DeckCardParams,
) {
    let lang = app.lang();
    let glass = theme::is_liquid_glass();
    let corner_val: u8 = theme::RADIUS_MD;
    let card_radius = CornerRadius::same(corner_val);
    let was_hovered = params.hovered_override.unwrap_or(false);
    let focus = if was_hovered {
        params.focus.max(1.0)
    } else {
        params.focus.clamp(0.0, 1.0)
    };

    if params.draw_shadow {
        deck::paint_deck_card_elevation(ui.painter(), card_rect, corner_val, focus, glass);
    }

    let card_id = ui.make_persistent_id(("dl_deck_card", &group.key));
    let card_resp = ui.interact(card_rect, card_id, Sense::click());

    let painter = ui.painter_at(card_rect);
    let card_bg = if glass {
        lerp_color(theme::glass_card_fill(), theme::glass_elevated_fill(), focus)
    } else {
        lerp_color(theme::BG_SURFACE, theme::BG_ELEVATED, focus)
    };
    painter.rect_filled(card_rect, card_radius, card_bg);

    let scale_ratio = (card_rect.width() / 160.0).clamp(0.84, 1.15);
    let pad = (9.0 * scale_ratio).round();
    let inner_w = (card_rect.width() - pad * 2.0).max(50.0);
    let poster_h = (inner_w * 1.5).round().min((card_rect.height() - 68.0).max(40.0));
    let poster_rect = Rect::from_min_size(
        Pos2::new(card_rect.left() + pad, card_rect.top() + pad),
        Vec2::new(inner_w, poster_h),
    );

    draw_poster_2_3_in_rect(
        &painter,
        &app.posters.textures,
        &group.anilist_id,
        &group.display_title,
        poster_rect,
        Some(&group.season_badge),
        was_hovered,
        true,
    );

    // Top-left circular delete button on interactive/front card
    let btn_sz = Vec2::splat((24.0 * scale_ratio).clamp(20.0, 26.0));
    let del_rect = Rect::from_min_size(
        Pos2::new(poster_rect.left() + 6.0, poster_rect.top() + 6.0),
        btn_sz,
    );
    let mut del_clicked = false;
    let mut del_hovered = false;
    if params.interactive_actions {
        let mut del_ui = ui.new_child(
            UiBuilder::new()
                .max_rect(del_rect)
                .layout(egui::Layout::centered_and_justified(egui::Direction::LeftToRight)),
        );
        let del_resp = del_ui
            .add(
                egui::Button::new(
                    RichText::new(icons::TRASH.to_string())
                        .size(12.0 * scale_ratio)
                        .color(Color32::from_rgb(254, 202, 202)),
                )
                .fill(Color32::from_rgba_unmultiplied(64, 18, 24, 210))
                .stroke(Stroke::new(1.0, Color32::from_rgb(185, 28, 28)))
                .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                .min_size(btn_sz),
            )
            .on_hover_text(t(lang, "dl.delete_folder"));
        del_clicked = del_resp.clicked();
        del_hovered = del_resp.hovered();
    }

    let mut text_y = poster_rect.bottom() + 6.0;
    let title_rect = Rect::from_min_size(
        Pos2::new(card_rect.left() + pad, text_y),
        Vec2::new(inner_w, 18.0),
    );
    let mut title_ui = ui.new_child(
        UiBuilder::new()
            .max_rect(title_rect)
            .layout(egui::Layout::left_to_right(egui::Align::Center)),
    );
    title_ui.add(
        egui::Label::new(
            RichText::new(shape_for_egui(&group.display_title))
                .size((13.0 * scale_ratio).clamp(11.5, 14.0))
                .strong()
                .color(theme::TEXT_PRIMARY),
        )
        .truncate(),
    );
    text_y += 19.0;

    let count_lbl = format_folder_count_label(lang, group);
    let size_str = format_file_size(group.total_bytes);
    let meta_rect = Rect::from_min_size(
        Pos2::new(card_rect.left() + pad, text_y),
        Vec2::new(inner_w, 16.0),
    );
    let mut meta_ui = ui.new_child(
        UiBuilder::new()
            .max_rect(meta_rect)
            .layout(egui::Layout::left_to_right(egui::Align::Center)),
    );
    meta_ui.add(
        egui::Label::new(
            RichText::new(ui_text(lang, &format!("{count_lbl} · {size_str}")))
                .size((11.2 * scale_ratio).clamp(10.0, 12.0))
                .color(theme::TEXT_SECONDARY),
        )
        .truncate(),
    );

    deck::paint_deck_card_overlay(&painter, card_rect, corner_val, focus, params.dim, glass);

    if card_resp.hovered() || del_hovered || was_hovered {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }
    if del_clicked {
        request_delete_download_folder(app, group);
    } else if card_resp.clicked()
        && !del_hovered
        && !crate::scroll_physics::is_carousel_click_suppressed(ui.ctx())
    {
        app.selected_download_folder = Some(group.key.clone());
        app.downloads_select_mode = false;
        app.selected_saved_downloads.clear();
    }
}

pub fn render_downloads(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let avail_w = ui.available_width().max(220.0);
    let draw_dl_header_title = |ui: &mut egui::Ui| {
        theme::section_title_dir(ui, rtl, &t(lang, "dl.kicker"), &t(lang, "dl.title"));
    };
    let draw_dl_header_actions = |ui: &mut egui::Ui, app: &mut EmaApp| {
        if crate::liquid_glass::liquid_glass_button(
            ui,
            &icon_label(lang, icons::FOLDER_OPEN, t_raw(lang, "dl.open_folder")),
            false,
            Vec2::new(0.0, 32.0),
        )
        .clicked()
        {
            let _ = std::fs::create_dir_all(&app.settings.download_dir);
            if let Err(e) = open_folder_in_file_manager(std::path::Path::new(&app.settings.download_dir)) {
                app.set_status(format!("Could not open folder: {e}"), true);
            }
        }
        if crate::liquid_glass::liquid_glass_button(
            ui,
            &icon_label(lang, icons::ARROWS_CLOCKWISE, t_raw(lang, "dl.scan_folder")),
            false,
            Vec2::new(0.0, 32.0),
        )
        .clicked()
        {
            app.refresh_saved_downloads();
            let msg = if rtl {
                format!(
                    "تم فحص {} (تم العثور على {} حلقات محفوظة)",
                    ltr_iso(&app.settings.download_dir),
                    ltr_iso(&app.saved_downloads.len().to_string())
                )
            } else {
                format!(
                    "Scanned {} ({} saved episodes found)",
                    app.settings.download_dir,
                    app.saved_downloads.len()
                )
            };
            app.set_status(msg, false);
        }
    };

    if avail_w < 540.0 {
        draw_dl_header_title(ui);
        ui.horizontal_wrapped(|ui| draw_dl_header_actions(ui, app));
    } else if rtl {
        ui.horizontal(|ui| {
            draw_dl_header_actions(ui, app);
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                ui.vertical(|ui| draw_dl_header_title(ui));
            });
        });
    } else {
        ui.horizontal(|ui| {
            ui.vertical(|ui| draw_dl_header_title(ui));
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                draw_dl_header_actions(ui, app);
            });
        });
    }

    let folder_txt = if rtl {
        ui_text(
            lang,
            &format!(
                "{} {}",
                t_raw(lang, "dl.target_folder"),
                ltr_iso(&app.settings.download_dir)
            ),
        )
    } else {
        format!("{} {}", t_raw(lang, "dl.target_folder"), app.settings.download_dir)
    };
    ui.label(
        RichText::new(folder_txt)
            .size(12.5)
            .color(theme::TEXT_SECONDARY),
    );
    ui.add_space(6.0);
    render_download_directory_editor(app, ui, ctx, false);
    ui.add_space(10.0);

    // Storage Summary & Smart Auto-Clean Card
    let storage_summary = crate::downloads::compute_storage_summary(&app.saved_downloads);
    let cleanable_count = app
        .saved_downloads
        .iter()
        .filter(|i| !i.pinned && i.progress_percent > 0.90)
        .count();
    let dl_summary_resp = theme::surface_card().show(ui, |ui| {
        let mut auto_clean_toggle = app.settings.auto_clean_downloads;
        let clean_btn_lbl = if cleanable_count > 0 {
            ui_text(
                lang,
                &format!(
                    "{} ({})",
                    t_raw(lang, "dl.clean_completed_now"),
                    ltr_iso(&cleanable_count.to_string())
                ),
            )
        } else {
            t(lang, "dl.clean_completed_now")
        };
        let total_str = format_file_size(storage_summary.total_bytes);
        let ep_word = t_raw(lang, "dl.episodes_many");
        let summary_sub = if rtl {
            ui_text(
                lang,
                &format!(
                    "{} · {} {}",
                    ltr_iso(&total_str),
                    ltr_iso(&storage_summary.episode_count.to_string()),
                    ep_word
                ),
            )
        } else {
            format!("{total_str} · {} {ep_word}", storage_summary.episode_count)
        };
        theme::header_row_dir(
            ui,
            rtl,
            |ui| {
                ui.vertical(|ui| {
                    ui.label(
                        RichText::new(t(lang, "dl.storage_summary"))
                            .size(14.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    ui.label(
                        RichText::new(summary_sub)
                            .size(12.5)
                            .strong()
                            .color(theme::accent_hover()),
                    );
                });
            },
            |ui| {
                if cleanable_count > 0 {
                    if crate::liquid_glass::liquid_glass_button(
                        ui,
                        &clean_btn_lbl,
                        true,
                        Vec2::new(0.0, 30.0),
                    )
                    .clicked()
                    {
                        app.clean_completed_downloads_now();
                    }
                } else {
                    ui.add_enabled(false, theme::secondary_button(clean_btn_lbl));
                }
            },
        );
        if !storage_summary.per_series.is_empty() && storage_summary.total_bytes > 0 {
            ui.add_space(6.0);
            for (title_name, bytes) in storage_summary.per_series.iter().take(4) {
                let frac = (*bytes as f32 / storage_summary.total_bytes.max(1) as f32).clamp(0.03, 1.0);
                theme::header_row_dir(
                    ui,
                    rtl,
                    |ui| {
                        ui.label(
                            RichText::new(shape_for_egui(title_name))
                                .size(11.5)
                                .color(theme::TEXT_SECONDARY),
                        );
                    },
                    |ui| {
                        ui.label(
                            RichText::new(format_file_size(*bytes))
                                .size(11.5)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                    },
                );
                crate::liquid_glass::liquid_glass_progress_bar(
                    ui,
                    frac,
                    theme::accent(),
                    5.0,
                    false,
                );
                ui.add_space(3.0);
            }
        }
        ui.add_space(4.0);
        ui.separator();
        ui.add_space(6.0);
        let draw_ac_text = |ui: &mut egui::Ui| {
            ui.vertical(|ui| {
                ui.label(
                    RichText::new(t(lang, "dl.auto_clean_title"))
                        .size(13.0)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                ui.label(
                    RichText::new(t(lang, "dl.auto_clean_desc"))
                        .size(11.0)
                        .color(theme::TEXT_MUTED),
                );
            });
        };
        if rtl {
            egui::Sides::new().show(
                ui,
                |ui| {
                    if theme::glass_toggle_switch(ui, &mut auto_clean_toggle).changed() {
                        app.settings.auto_clean_downloads = auto_clean_toggle;
                        app.save_settings_action();
                    }
                },
                draw_ac_text,
            );
        } else {
            egui::Sides::new().show(
                ui,
                draw_ac_text,
                |ui| {
                    if theme::glass_toggle_switch(ui, &mut auto_clean_toggle).changed() {
                        app.settings.auto_clean_downloads = auto_clean_toggle;
                        app.save_settings_action();
                    }
                },
            );
        }

        ui.add_space(6.0);
        ui.separator();
        ui.add_space(6.0);

        let mut smart_roll_toggle = app.settings.smart_rolling_downloads;
        let draw_sr_text = |ui: &mut egui::Ui| {
            ui.vertical(|ui| {
                ui.label(
                    RichText::new(t(lang, "dl.smart_rolling_title"))
                        .size(13.0)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                ui.label(
                    RichText::new(t(lang, "dl.smart_rolling_desc"))
                        .size(11.0)
                        .color(theme::TEXT_MUTED),
                );
            });
        };
        let on_sr_changed = |app: &mut EmaApp, val: bool| {
            app.settings.smart_rolling_downloads = val;
            if val {
                let now = crate::history::unix_now() as i64;
                crate::downloads::seed_rolling_buffers_from_saved(
                    &mut app.rolling_buffers,
                    &app.saved_downloads,
                    &app.library.catalog,
                    &app.settings.quality,
                    now,
                );
                crate::downloads::save_rolling_buffers(&app.rolling_buffers);
            }
            app.save_settings_action();
        };
        if rtl {
            egui::Sides::new().show(
                ui,
                |ui| {
                    if theme::glass_toggle_switch(ui, &mut smart_roll_toggle).changed() {
                        on_sr_changed(app, smart_roll_toggle);
                    }
                },
                draw_sr_text,
            );
        } else {
            egui::Sides::new().show(
                ui,
                draw_sr_text,
                |ui| {
                    if theme::glass_toggle_switch(ui, &mut smart_roll_toggle).changed() {
                        on_sr_changed(app, smart_roll_toggle);
                    }
                },
            );
        }
        if app.settings.smart_rolling_downloads {
            ui.add_space(4.0);
            let mut wifi_only_toggle = app.settings.smart_rolling_wifi_only;
            let draw_wo_text = |ui: &mut egui::Ui| {
                ui.label(
                    RichText::new(t(lang, "dl.smart_rolling_wifi_only"))
                        .size(11.5)
                        .color(theme::TEXT_SECONDARY),
                );
            };
            if rtl {
                egui::Sides::new().show(
                    ui,
                    |ui| {
                        if theme::glass_toggle_switch(ui, &mut wifi_only_toggle).changed() {
                            app.settings.smart_rolling_wifi_only = wifi_only_toggle;
                            app.save_settings_action();
                        }
                    },
                    draw_wo_text,
                );
            } else {
                egui::Sides::new().show(
                    ui,
                    draw_wo_text,
                    |ui| {
                        if theme::glass_toggle_switch(ui, &mut wifi_only_toggle).changed() {
                            app.settings.smart_rolling_wifi_only = wifi_only_toggle;
                            app.save_settings_action();
                        }
                    },
                );
            }
        }
    });
    crate::liquid_glass::paint_liquid_glass_panel(
        ui.painter(),
        ctx,
        dl_summary_resp.response.rect,
        theme::RADIUS_MD as f32,
        crate::liquid_glass::LiquidGlassTier::OpticalFloating,
        true,
    );
    ui.add_space(10.0);

    let active_queue: Vec<_> = app.downloads.iter().rev().cloned().collect();
    let any_active = active_queue.iter().any(|d| {
        matches!(
            d.status,
            DownloadStatus::Queued | DownloadStatus::Downloading | DownloadStatus::Paused
        )
    });
    let any_failed = active_queue
        .iter()
        .any(|d| matches!(d.status, DownloadStatus::Failed(_)));

    let mut pause_id: Option<u64> = None;
    let mut resume_id: Option<u64> = None;
    let mut cancel_id: Option<u64> = None;
    let mut retry_id: Option<u64> = None;

    egui::ScrollArea::vertical()
        .id_salt("downloads_scroll")
        .show(ui, |ui| {
            if !active_queue.is_empty() {
                ui.horizontal(|ui| {
                    let hdr = ui_text(
                        lang,
                        &format!(
                            "{} ({})",
                            t_raw(lang, "dl.active_queue"),
                            ltr_iso(&active_queue.len().to_string())
                        ),
                    );
                    if rtl {
                        if !any_active && any_failed {
                            if ui.add(theme::secondary_button(t(lang, "dl.dismiss_failed"))).clicked() {
                                app.dismiss_failed_downloads();
                            }
                        }
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            ui.label(RichText::new(hdr).size(11.5).strong().color(theme::accent()));
                        });
                    } else {
                        ui.label(RichText::new(hdr).size(11.5).strong().color(theme::accent()));
                        if !any_active && any_failed {
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                if ui.add(theme::secondary_button(t(lang, "dl.dismiss_failed"))).clicked() {
                                    app.dismiss_failed_downloads();
                                }
                            });
                        }
                    }
                });
                ui.add_space(6.0);
                for item in &active_queue {
                    let snap = item.control.snapshot();
                    let pct_opt = snap.percent();
                    let frac = snap.fraction();
                    let dl_mb = format!("{:.1} MB", snap.downloaded_bytes as f64 / (1024.0 * 1024.0));
                    let bytes_counter = match snap.total_bytes.filter(|&t| t > 0) {
                        Some(tot) => format!(
                            "{dl_mb} / {:.1} MB",
                            tot as f64 / (1024.0 * 1024.0)
                        ),
                        None => format!("{dl_mb} / ..."),
                    };
                    let size_counter = if snap.total_segments > 0 {
                        format!(
                            "{bytes_counter} · {}/{}",
                            snap.completed_segments, snap.total_segments
                        )
                    } else {
                        bytes_counter
                    };
                    let speed_str = if matches!(item.status, DownloadStatus::Downloading)
                        && snap.speed_bytes_per_sec > 1.0
                    {
                        format!("{:.1} MB/s", snap.speed_bytes_per_sec / (1024.0 * 1024.0))
                    } else if matches!(item.status, DownloadStatus::Downloading) {
                        "0.0 MB/s".to_string()
                    } else {
                        "—".to_string()
                    };
                    let pct_str = match pct_opt {
                        Some(p) => format!("{p}%"),
                        None if snap.downloaded_bytes > 0 => "···".to_string(),
                        None => "0%".to_string(),
                    };

                    theme::surface_card().show(ui, |ui| {
                        let row_title = if item.anime.is_movie_display() {
                            ui_text(
                                lang,
                                &format!("{} — {}", ltr_iso(&item.title), t_raw(lang, "details.full_movie")),
                            )
                        } else if item.anime.is_series() {
                            ui_text(
                                lang,
                                &format!("{} — {}", ltr_iso(&item.title), ltr_iso(&item.episode)),
                            )
                        } else if rtl {
                            ui_text(
                                lang,
                                &format!(
                                    "{} — الحلقة {}",
                                    ltr_iso(&item.title),
                                    ltr_iso(&item.episode)
                                ),
                            )
                        } else {
                            format!("{} — Episode {}", item.title, item.episode)
                        };

                        ui.horizontal_wrapped(|ui| {
                            ui.label(
                                RichText::new(row_title)
                                    .size(14.5)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                            theme::pill_badge(
                                ui,
                                &item.quality,
                                Color32::WHITE,
                                theme::BG_ELEVATED,
                            );
                            let (status_lbl, status_fg, status_bg) = match &item.status {
                                DownloadStatus::Queued => (
                                    t(lang, "dl.queued"),
                                    theme::TEXT_PRIMARY,
                                    theme::BG_ELEVATED,
                                ),
                                DownloadStatus::Downloading => (
                                    t(lang, "dl.downloading"),
                                    theme::on_accent(),
                                    theme::accent(),
                                ),
                                DownloadStatus::Paused => (
                                    t(lang, "dl.paused"),
                                    Color32::BLACK,
                                    theme::BADGE_WARN,
                                ),
                                DownloadStatus::Failed(_) => (
                                    t(lang, "dl.failed"),
                                    Color32::WHITE,
                                    Color32::from_rgb(130, 30, 38),
                                ),
                            };
                            theme::pill_badge(ui, &status_lbl, status_fg, status_bg);

                            ui.with_layout(
                                egui::Layout::right_to_left(egui::Align::Center),
                                |ui| {
                                    if ui
                                        .add(theme::destructive_button(format!(
                                            "{} {}",
                                            icons::X,
                                            t(lang, "dl.cancel")
                                        )))
                                        .clicked()
                                    {
                                        cancel_id = Some(item.id);
                                    }

                                    match &item.status {
                                        DownloadStatus::Downloading | DownloadStatus::Queued => {
                                            if crate::liquid_glass::liquid_glass_button(
                                                ui,
                                                &format!("{} {}", icons::PAUSE, t(lang, "dl.pause")),
                                                false,
                                                Vec2::new(0.0, 28.0),
                                            )
                                            .clicked()
                                            {
                                                pause_id = Some(item.id);
                                            }
                                        }
                                        DownloadStatus::Paused => {
                                            if crate::liquid_glass::liquid_glass_button(
                                                ui,
                                                &format!("{} {}", icons::PLAY, t(lang, "dl.resume")),
                                                true,
                                                Vec2::new(0.0, 28.0),
                                            )
                                            .clicked()
                                            {
                                                resume_id = Some(item.id);
                                            }
                                        }
                                        DownloadStatus::Failed(_) => {
                                            if crate::liquid_glass::liquid_glass_button(
                                                ui,
                                                &format!(
                                                    "{} {}",
                                                    icons::ARROWS_CLOCKWISE,
                                                    t(lang, "dl.retry")
                                                ),
                                                true,
                                                Vec2::new(0.0, 28.0),
                                            )
                                            .clicked()
                                            {
                                                retry_id = Some(item.id);
                                            }
                                        }
                                    }
                                },
                            );
                        });

                        ui.add_space(6.0);

                        // Progress Bar + Percentage (kept strictly LTR for progress reading)
                        let bar_col = if matches!(item.status, DownloadStatus::Paused | DownloadStatus::Failed(_)) {
                            theme::BADGE_WARN
                        } else {
                            theme::accent()
                        };
                        crate::liquid_glass::liquid_glass_progress_bar(
                            ui,
                            frac,
                            bar_col,
                            8.0,
                            matches!(item.status, DownloadStatus::Downloading),
                        );
                        ui.add_space(5.0);

                        // Telemetry strip: Percentage | Downloaded MB / Total MB | Speed (LTR numbers)
                        ui.horizontal_wrapped(|ui| {
                            theme::pill_badge(
                                ui,
                                &pct_str,
                                Color32::WHITE,
                                theme::BG_ELEVATED,
                            );
                            ui.label(
                                RichText::new(&size_counter)
                                    .size(12.5)
                                    .color(theme::TEXT_SECONDARY),
                            );
                            ui.label(
                                RichText::new(format!("·  {speed_str}"))
                                    .size(12.5)
                                    .strong()
                                    .color(if matches!(item.status, DownloadStatus::Downloading) {
                                        theme::BADGE_ARABIC
                                    } else {
                                        theme::TEXT_MUTED
                                    }),
                            );
                            if let DownloadStatus::Failed(ref err) = item.status {
                                ui.label(
                                    RichText::new(format!("·  {}", ui_text(lang, err)))
                                        .size(12.0)
                                        .color(Color32::from_rgb(252, 165, 165)),
                                );
                            }
                        });
                    });
                    ui.add_space(8.0);
                }
                ui.add_space(10.0);
            }

            // Strict State Separation: Saved section explicitly excludes any active/queued/paused item
            let saved_list: Vec<_> = app
                .saved_downloads
                .iter()
                .filter(|s| !app.is_episode_actively_downloading(&s.anilist_id, &s.title, &s.episode))
                .cloned()
                .collect();
            let valid_paths: HashSet<&PathBuf> =
                saved_list.iter().map(|s| &s.video_path).collect();
            app.selected_saved_downloads
                .retain(|p| valid_paths.contains(p));

            let movie_lbl = t_raw(lang, "dl.movie_one");
            let groups = group_saved_downloads(
                &saved_list,
                Path::new(&app.settings.download_dir),
                app,
                movie_lbl,
            );
            let active_group = app
                .selected_download_folder
                .as_ref()
                .and_then(|key| groups.iter().find(|g| &g.key == key).cloned());
            if app.selected_download_folder.is_some() && active_group.is_none() {
                app.selected_download_folder = None;
                app.downloads_select_mode = false;
                app.selected_saved_downloads.clear();
            }

            if let Some(group) = active_group {
                if !ctx.egui_wants_keyboard_input()
                    && ctx.input(|i| i.key_pressed(egui::Key::Escape))
                {
                    app.selected_download_folder = None;
                    app.downloads_select_mode = false;
                    app.selected_saved_downloads.clear();
                } else {
                    let count_lbl = if group.is_movie {
                        format!("1 {}", t_raw(lang, "dl.movie_one"))
                    } else if group.items.len() == 1 {
                        format!("1 {}", t_raw(lang, "dl.episode_one"))
                    } else {
                        format!("{} {}", group.items.len(), t_raw(lang, "dl.episodes_many"))
                    };
                    let size_lbl = format_file_size(group.total_bytes);

                    ui.horizontal_wrapped(|ui| {
                        if ui
                            .add(theme::secondary_button(icon_label(
                                lang,
                                if rtl { icons::ARROW_RIGHT } else { icons::ARROW_LEFT },
                                t_raw(lang, "dl.back_to_folders"),
                            )))
                            .clicked()
                        {
                            app.selected_download_folder = None;
                            app.downloads_select_mode = false;
                            app.selected_saved_downloads.clear();
                        }
                        ui.add_space(6.0);
                        ui.label(
                            RichText::new(shape_for_egui(&group.folder_label))
                                .size(17.0)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui
                                .add(theme::destructive_button(icon_label(
                                    lang,
                                    icons::TRASH,
                                    t_raw(lang, "dl.delete_folder"),
                                )))
                                .clicked()
                            {
                                let paths: Vec<PathBuf> =
                                    group.items.iter().map(|i| i.video_path.clone()).collect();
                                app.pending_delete_download_folder = Some((
                                    group.folder_label.clone(),
                                    group.folder_path.clone(),
                                    paths,
                                    group.total_bytes,
                                ));
                            }
                            if let Some(first_item) = group.items.first() {
                                if !first_item.title.is_empty()
                                    && ui
                                        .add(theme::secondary_button(t(lang, "common.details")))
                                        .clicked()
                                {
                                    app.open_saved_download_details(first_item, ctx.clone());
                                }
                            }
                        });
                    });
                    ui.add_space(8.0);

                    theme::surface_card().show(ui, |ui| {
                        ui.horizontal(|ui| {
                            if !group.anilist_id.is_empty() {
                                let _ = draw_poster_2_3(
                                    ui,
                                    &app.posters.textures,
                                    &group.anilist_id,
                                    &group.display_title,
                                    58.0,
                                    Some(&group.season_badge),
                                    Sense::hover(),
                                );
                                ui.add_space(10.0);
                            }
                            ui.vertical(|ui| {
                                ui.label(
                                    RichText::new(shape_for_egui(&group.display_title))
                                        .size(16.0)
                                        .strong()
                                        .color(theme::TEXT_PRIMARY),
                                );
                                ui.add_space(4.0);
                                ui.horizontal_wrapped(|ui| {
                                    theme::pill_badge(
                                        ui,
                                        &group.season_badge,
                                        theme::on_accent(),
                                        theme::accent(),
                                    );
                                    theme::pill_badge(
                                        ui,
                                        &ui_text(lang, &count_lbl),
                                        Color32::WHITE,
                                        Color32::from_rgb(28, 84, 52),
                                    );
                                    ui.label(
                                        RichText::new(size_lbl)
                                            .size(12.5)
                                            .color(theme::TEXT_SECONDARY),
                                    );
                                    if app.settings.smart_rolling_downloads && !group.is_movie {
                                        let bk = crate::downloads::rolling_show_key(
                                            &group.anilist_id,
                                            &group.display_title,
                                        );
                                        if let Some(buf) = app.rolling_buffers.get(&bk) {
                                            let blbl = ui_text(
                                                lang,
                                                &format!(
                                                    "{}: {} {}",
                                                    t_raw(lang, "dl.smart_rolling_badge"),
                                                    ltr_iso(&buf.target_buffer_size.to_string()),
                                                    t_raw(lang, "dl.eps_short")
                                                ),
                                            );
                                            theme::pill_badge(
                                                ui,
                                                &blbl,
                                                theme::accent_hover(),
                                                theme::accent_subtle(),
                                            );
                                        }
                                    }
                                });
                            });
                        });
                    });
                    ui.add_space(10.0);

                    let folder_items = group.items.clone();
                    let folder_paths: HashSet<PathBuf> =
                        folder_items.iter().map(|i| i.video_path.clone()).collect();
                    app.selected_saved_downloads
                        .retain(|p| folder_paths.contains(p));

                    let confirm_batch_id = ui.make_persistent_id("downloads_confirm_batch_delete");
                    let confirm_batch = ui
                        .ctx()
                        .data(|d| d.get_temp::<bool>(confirm_batch_id))
                        .unwrap_or(false);
                    let mut next_confirm_batch = confirm_batch;
                    let mut do_batch_delete = false;

                    ui.horizontal_wrapped(|ui| {
                        let sel_btn = if app.downloads_select_mode {
                            theme::primary_button(t(lang, "common.cancel"))
                        } else {
                            theme::secondary_button(icon_label(
                                lang,
                                icons::CHECK_SQUARE,
                                t_raw(lang, "dl.select_btn"),
                            ))
                        };
                        if ui.add(sel_btn).clicked() {
                            app.downloads_select_mode = !app.downloads_select_mode;
                            if !app.downloads_select_mode {
                                app.selected_saved_downloads.clear();
                            }
                            next_confirm_batch = false;
                        }
                        if app.downloads_select_mode {
                            if ui
                                .add(theme::secondary_button(t(lang, "dl.select_all")))
                                .clicked()
                            {
                                for s in &folder_items {
                                    app.selected_saved_downloads.insert(s.video_path.clone());
                                }
                                next_confirm_batch = false;
                            }
                            if !app.selected_saved_downloads.is_empty() {
                                if ui
                                    .add(theme::secondary_button(t(lang, "dl.clear_sel")))
                                    .clicked()
                                {
                                    app.selected_saved_downloads.clear();
                                    next_confirm_batch = false;
                                }
                                let sel_cnt = app.selected_saved_downloads.len();
                                if confirm_batch {
                                    if ui
                                        .add(theme::destructive_button(ui_text(
                                            lang,
                                            &format!(
                                                "{} {} ({sel_cnt})",
                                                icons::TRASH,
                                                t_raw(lang, "common.confirm")
                                            ),
                                        )))
                                        .clicked()
                                    {
                                        do_batch_delete = true;
                                        next_confirm_batch = false;
                                    }
                                } else if ui
                                    .add(theme::destructive_button(ui_text(
                                        lang,
                                        &format!(
                                            "{} {} ({sel_cnt})",
                                            icons::TRASH,
                                            t_raw(lang, "dl.delete_selected")
                                        ),
                                    )))
                                    .clicked()
                                {
                                    next_confirm_batch = true;
                                }
                            }
                        }
                    });
                    ui.ctx().data_mut(|d| d.insert_temp(confirm_batch_id, next_confirm_batch));
                    ui.add_space(6.0);

                    if do_batch_delete {
                        let targets: Vec<PathBuf> =
                            app.selected_saved_downloads.iter().cloned().collect();
                        app.delete_saved_downloads_batch(&targets);
                    }

                    let confirm_del_id = ui.make_persistent_id("downloads_confirm_delete_path");
                    let confirm_path = ui
                        .ctx()
                        .data(|d| d.get_temp::<Option<PathBuf>>(confirm_del_id))
                        .flatten();
                    let mut next_confirm: Option<Option<PathBuf>> = None;

                    for item in folder_items {
                        let is_confirming = confirm_path.as_ref() == Some(&item.video_path);
                        let mut is_selected = app.selected_saved_downloads.contains(&item.video_path);
                        let fname = item
                            .video_path
                            .file_name()
                            .and_then(|s| s.to_str())
                            .unwrap_or("episode.mp4")
                            .to_string();
                        let size_str = format_file_size(item.file_size_bytes);

                        let card = if app.downloads_select_mode && is_selected {
                            theme::surface_card().stroke(Stroke::new(1.5, theme::accent()))
                        } else {
                            theme::surface_card()
                        };
                        card.show(ui, |ui| {
                            let row_w = ui.available_width();
                            let stack_actions = row_w < 500.0;
                            let select_mode = app.downloads_select_mode;
                            let draw_info = |ui: &mut egui::Ui, sel_ref: &mut bool| {
                                ui.horizontal(|ui| {
                                    if select_mode {
                                        ui.checkbox(sel_ref, "");
                                        ui.add_space(4.0);
                                    }
                                    ui.vertical(|ui| {
                                        let is_saved_movie = group.is_movie;
                                        let is_saved_series = item.anilist_id.starts_with("tv_");
                                        let ep_title = if is_saved_movie {
                                            t(lang, "details.full_movie")
                                        } else if is_saved_series {
                                            item.episode.clone()
                                        } else if rtl {
                                            ui_text(
                                                lang,
                                                &format!("الحلقة {}", ltr_iso(&item.episode)),
                                            )
                                        } else {
                                            format!("Episode {}", item.episode)
                                        };
                                        ui.label(
                                            RichText::new(ep_title)
                                                .size(14.5)
                                                .strong()
                                                .color(theme::TEXT_PRIMARY),
                                        );
                                        ui.add_space(3.0);
                                        ui.horizontal_wrapped(|ui| {
                                            theme::pill_badge(
                                                ui,
                                                &t(lang, "dl.offline_ready"),
                                                Color32::WHITE,
                                                Color32::from_rgb(28, 84, 52),
                                            );
                                            if item.subtitle_path.is_some()
                                                || item.has_embedded_subtitle
                                            {
                                                theme::pill_badge(
                                                    ui,
                                                    &t(lang, "dl.ar_sub"),
                                                    Color32::WHITE,
                                                    Color32::from_rgb(38, 86, 130),
                                                );
                                            }
                                            if item.pinned {
                                                theme::pill_badge(
                                                    ui,
                                                    &t(lang, "dl.pinned"),
                                                    theme::on_accent(),
                                                    theme::accent(),
                                                );
                                            } else if item.progress_percent > 0.90 {
                                                theme::pill_badge(
                                                    ui,
                                                    &format!("{}%", (item.progress_percent * 100.0).round() as i32),
                                                    Color32::from_rgb(254, 243, 199),
                                                    Color32::from_rgb(120, 74, 16),
                                                );
                                            }
                                            ui.label(
                                                RichText::new(format!("{size_str} · {fname}"))
                                                    .size(12.0)
                                                    .color(theme::TEXT_SECONDARY),
                                            );
                                        });
                                    });
                                });
                            };

                            let mut do_play = false;
                            let mut do_delete = false;
                            let mut do_pin = false;
                            let is_pinned = item.pinned;
                            let mut render_btns = |ui: &mut egui::Ui, reversed: bool| {
                                #[derive(Clone, Copy)]
                                enum EpBtn {
                                    Play,
                                    Pin,
                                    ConfirmDelete,
                                    CancelDelete,
                                    AskDelete,
                                }
                                let mut order: Vec<EpBtn> = vec![EpBtn::Play, EpBtn::Pin];
                                if is_confirming {
                                    order.push(EpBtn::ConfirmDelete);
                                    order.push(EpBtn::CancelDelete);
                                } else {
                                    order.push(EpBtn::AskDelete);
                                }
                                if reversed {
                                    order.reverse();
                                }
                                for act in order {
                                    match act {
                                        EpBtn::Play => {
                                            if ui
                                                .add(theme::primary_button(icon_label(
                                                    lang,
                                                    icons::PLAY,
                                                    t_raw(lang, "common.play"),
                                                )))
                                                .clicked()
                                            {
                                                do_play = true;
                                            }
                                        }
                                        EpBtn::Pin => {
                                            let pin_btn = if is_pinned {
                                                egui::Button::new(
                                                    RichText::new(icons::PUSH_PIN.to_string())
                                                        .size(13.0)
                                                        .color(theme::on_accent()),
                                                )
                                                .fill(theme::accent())
                                                .stroke(Stroke::NONE)
                                                .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                                            } else {
                                                theme::secondary_button(icons::PUSH_PIN.to_string())
                                            };
                                            if ui
                                                .add(pin_btn)
                                                .on_hover_text(t(lang, "dl.pin_keep"))
                                                .clicked()
                                            {
                                                do_pin = true;
                                            }
                                        }
                                        EpBtn::ConfirmDelete => {
                                            if ui
                                                .add(theme::destructive_button(t(
                                                    lang,
                                                    "common.confirm",
                                                )))
                                                .clicked()
                                            {
                                                do_delete = true;
                                                next_confirm = Some(None);
                                            }
                                        }
                                        EpBtn::CancelDelete => {
                                            if ui
                                                .add(theme::secondary_button(t(
                                                    lang,
                                                    "common.cancel",
                                                )))
                                                .clicked()
                                            {
                                                next_confirm = Some(None);
                                            }
                                        }
                                        EpBtn::AskDelete => {
                                            if ui
                                                .add(theme::secondary_button(
                                                    icons::TRASH.to_string(),
                                                ))
                                                .clicked()
                                            {
                                                next_confirm = Some(Some(item.video_path.clone()));
                                            }
                                        }
                                    }
                                }
                            };

                            if stack_actions {
                                draw_info(ui, &mut is_selected);
                                ui.add_space(8.0);
                                if !app.downloads_select_mode {
                                    ui.horizontal_wrapped(|ui| render_btns(ui, false));
                                }
                            } else {
                                ui.horizontal(|ui| {
                                    draw_info(ui, &mut is_selected);
                                    if !app.downloads_select_mode {
                                        ui.with_layout(
                                            egui::Layout::right_to_left(egui::Align::Center),
                                            |ui| render_btns(ui, true),
                                        );
                                    }
                                });
                            }

                            if app.downloads_select_mode {
                                if is_selected {
                                    app.selected_saved_downloads
                                        .insert(item.video_path.clone());
                                } else {
                                    app.selected_saved_downloads.remove(&item.video_path);
                                }
                            }

                            if do_play {
                                app.play_saved_download(item.clone(), None, None, ctx);
                            } else if do_pin {
                                app.toggle_download_pinned(&item.video_path);
                            } else if do_delete {
                                app.delete_saved_download(&item.video_path);
                            }
                        });
                        ui.add_space(6.0);
                    }

                    if let Some(updated) = next_confirm {
                        ui.ctx().data_mut(|d| d.insert_temp(confirm_del_id, updated));
                    }
                }
            } else {
                // Main Downloads Folder View (Grid / Deck / List)
                app.downloads_select_mode = false;
                app.selected_saved_downloads.clear();
                let saved_hdr = ui_text(
                    lang,
                    &format!(
                        "{} ({})",
                        t_raw(lang, "dl.saved_folders"),
                        ltr_iso(&groups.len().to_string())
                    ),
                );
                let active_view = app.settings.downloads_view_mode;
                let draw_view_switcher = |ui: &mut egui::Ui, app: &mut EmaApp| {
                    let pill_frame = egui::Frame::NONE
                        .fill(if theme::is_liquid_glass() {
                            theme::glass_card_fill()
                        } else {
                            theme::BG_ELEVATED
                        })
                        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                        .inner_margin(Margin::symmetric(4, 3))
                        .stroke(Stroke::new(1.0, theme::glass_border_subtle()));
                    pill_frame.show(ui, |ui| {
                        ui.spacing_mut().item_spacing = Vec2::new(3.0, 0.0);
                        let modes = [
                            (DownloadsViewMode::Grid, icons::SQUARES_FOUR, "dl.view_grid"),
                            (DownloadsViewMode::Deck, icons::STACK, "dl.view_deck"),
                            (DownloadsViewMode::List, icons::LIST_BULLETS, "dl.view_list"),
                        ];
                        for (mode, icon, tip_key) in modes {
                            let selected = active_view == mode;
                            let btn = egui::Button::new(
                                RichText::new(format!("{icon} {}", t_raw(lang, tip_key)))
                                    .size(11.5)
                                    .strong()
                                    .color(if selected {
                                        theme::on_accent()
                                    } else {
                                        theme::TEXT_SECONDARY
                                    }),
                            )
                            .fill(if selected {
                                theme::accent()
                            } else {
                                Color32::TRANSPARENT
                            })
                            .stroke(Stroke::NONE)
                            .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                            .min_size(Vec2::new(0.0, 24.0));
                            if ui.add(btn).on_hover_text(t(lang, tip_key)).clicked() {
                                app.set_downloads_view_mode(mode);
                            }
                        }
                    });
                };

                theme::header_row_dir(
                    ui,
                    rtl,
                    |ui| {
                        ui.label(
                            RichText::new(saved_hdr)
                                .size(11.5)
                                .strong()
                                .color(theme::BADGE_ARABIC),
                        );
                    },
                    |ui| draw_view_switcher(ui, app),
                );
                ui.add_space(6.0);

                if groups.is_empty() {
                    theme::surface_card().show(ui, |ui| {
                        ui.label(
                            RichText::new(t(lang, "dl.empty_saved"))
                                .color(theme::TEXT_SECONDARY),
                        );
                    });
                } else {
                    match active_view {
                        DownloadsViewMode::Grid => {
                            let grid_avail_w = ui.available_width().max(200.0);
                            let (cols, card_w) = theme::responsive_grid_metrics(
                                grid_avail_w,
                                148.0,
                                182.0,
                                22.0,
                                14.0,
                            );

                            for row_chunk in groups.chunks(cols) {
                                ui.horizontal_top(|ui| {
                                    ui.spacing_mut().item_spacing = Vec2::new(14.0, 14.0);
                                    let row_iter: Box<dyn Iterator<Item = &DownloadFolderGroup>> =
                                        if rtl {
                                            Box::new(row_chunk.iter().rev())
                                        } else {
                                            Box::new(row_chunk.iter())
                                        };
                                    for group in row_iter {
                                        let count_lbl = format_folder_count_label(lang, group);
                                        let size_str = format_file_size(group.total_bytes);

                                        ui.vertical(|ui| {
                                            ui.set_width(card_w + 22.0);

                                            let hover_id = ui
                                                .make_persistent_id(("dl_folder_hover", &group.key));
                                            let was_hovered = ui
                                                .ctx()
                                                .data(|d| d.get_temp::<bool>(hover_id))
                                                .unwrap_or(false);
                                            let frame = if was_hovered {
                                                theme::surface_card()
                                                    .fill(theme::glass_elevated_fill())
                                                    .stroke(Stroke::new(1.0, theme::accent()))
                                            } else {
                                                theme::surface_card()
                                            };
                                            let card_resp = frame
                                                .inner_margin(Margin::same(10))
                                                .show(ui, |ui| {
                                                    ui.vertical(|ui| {
                                                        ui.set_width(card_w);
                                                        let _ = draw_poster_2_3(
                                                            ui,
                                                            &app.posters.textures,
                                                            &group.anilist_id,
                                                            &group.display_title,
                                                            card_w,
                                                            Some(&group.season_badge),
                                                            Sense::hover(),
                                                        );
                                                        ui.add_space(6.0);
                                                        ui.add(
                                                            egui::Label::new(
                                                                RichText::new(shape_for_egui(
                                                                    &group.display_title,
                                                                ))
                                                                .size(13.5)
                                                                .strong()
                                                                .color(theme::TEXT_PRIMARY),
                                                            )
                                                            .truncate(),
                                                        );
                                                        ui.add_space(3.0);
                                                        ui.horizontal_wrapped(|ui| {
                                                            theme::pill_badge(
                                                                ui,
                                                                &group.season_badge,
                                                                theme::accent_hover(),
                                                                theme::accent_subtle(),
                                                            );
                                                            ui.label(
                                                                RichText::new(ui_text(
                                                                    lang,
                                                                    &count_lbl,
                                                                ))
                                                                .size(11.5)
                                                                .color(theme::TEXT_SECONDARY),
                                                            );
                                                        });
                                                        ui.label(
                                                            RichText::new(size_str)
                                                                .size(11.5)
                                                                .color(theme::TEXT_MUTED),
                                                        );
                                                        if app.settings.smart_rolling_downloads && !group.is_movie {
                                                            let bk = crate::downloads::rolling_show_key(
                                                                &group.anilist_id,
                                                                &group.display_title,
                                                            );
                                                            if let Some(buf) = app.rolling_buffers.get(&bk) {
                                                                let blbl = ui_text(
                                                                    lang,
                                                                    &format!(
                                                                        "{}: {} {}",
                                                                        t_raw(lang, "dl.smart_rolling_badge"),
                                                                        ltr_iso(&buf.target_buffer_size.to_string()),
                                                                        t_raw(lang, "dl.eps_short")
                                                                    ),
                                                                );
                                                                theme::pill_badge(
                                                                    ui,
                                                                    &blbl,
                                                                    theme::accent_hover(),
                                                                    theme::accent_subtle(),
                                                                );
                                                            }
                                                        }
                                                    });
                                                })
                                                .response
                                                .interact(Sense::click());

                                            let hovered_now = card_resp.hovered();
                                            ui.ctx()
                                                .data_mut(|d| d.insert_temp(hover_id, hovered_now));
                                            if hovered_now {
                                                ui.ctx()
                                                    .set_cursor_icon(egui::CursorIcon::PointingHand);
                                            }
                                            if card_resp.clicked() {
                                                app.selected_download_folder =
                                                    Some(group.key.clone());
                                                app.downloads_select_mode = false;
                                                app.selected_saved_downloads.clear();
                                            }

                                            ui.add_space(5.0);

                                            if ui
                                                .add(
                                                    theme::destructive_button(icon_label(
                                                        lang,
                                                        icons::TRASH,
                                                        t_raw(lang, "dl.delete_folder"),
                                                    ))
                                                    .truncate()
                                                    .min_size(Vec2::new(card_w + 22.0, 28.0)),
                                                )
                                                .clicked()
                                            {
                                                request_delete_download_folder(app, group);
                                            }
                                        });
                                    }
                                });
                                ui.add_space(12.0);
                            }
                        }
                        DownloadsViewMode::Deck => {
                            let avail_w = ui.available_width().max(200.0);
                            let card_w = (avail_w * 0.17).clamp(150.0, 186.0).floor();
                            let card_h = (card_w * 1.5).round() + 72.0;
                            let dl_last_x_id = ui.make_persistent_id("dl_deck_last_x");
                            let dl_pending_x_id = ui.make_persistent_id("dl_deck_pending_x");

                            if deck::uses_stacked_deck(groups.len()) {
                                ui.horizontal(|ui| {
                                    ui.with_layout(
                                        if rtl {
                                            egui::Layout::left_to_right(egui::Align::Center)
                                        } else {
                                            egui::Layout::right_to_left(egui::Align::Center)
                                        },
                                        |ui| {
                                            let cur_x = ui
                                                .ctx()
                                                .data(|d| d.get_temp::<f32>(dl_last_x_id))
                                                .unwrap_or(0.0);
                                            if ui
                                                .add(
                                                    theme::secondary_button(
                                                        icons::CARET_RIGHT.to_string(),
                                                    )
                                                    .min_size(Vec2::new(28.0, 26.0)),
                                                )
                                                .clicked()
                                            {
                                                ui.ctx().data_mut(|d| {
                                                    d.insert_temp(dl_pending_x_id, cur_x + 360.0)
                                                });
                                            }
                                            if ui
                                                .add(
                                                    theme::secondary_button(
                                                        icons::CARET_LEFT.to_string(),
                                                    )
                                                    .min_size(Vec2::new(28.0, 26.0)),
                                                )
                                                .clicked()
                                            {
                                                ui.ctx().data_mut(|d| {
                                                    d.insert_temp(
                                                        dl_pending_x_id,
                                                        (cur_x - 360.0).max(0.0),
                                                    )
                                                });
                                            }
                                        },
                                    );
                                });
                            }

                            let pending_x = ui.ctx().data_mut(|d| {
                                let v = d.get_temp::<f32>(dl_pending_x_id);
                                if v.is_some() {
                                    d.remove::<f32>(dl_pending_x_id);
                                }
                                v
                            });
                            let out = crate::scroll_physics::horizontal_momentum_scroll(
                                ui,
                                ctx,
                                "dl_deck_hscroll",
                                pending_x,
                                |ui| {
                                    if deck::uses_stacked_deck(groups.len()) {
                                        deck::render_stacked_deck(
                                            ui,
                                            ctx,
                                            "downloads_folders_deck",
                                            groups.len(),
                                            card_w,
                                            card_h,
                                            |ui, i, card_rect, params| {
                                                render_download_folder_deck_card_in_rect(
                                                    app,
                                                    ui,
                                                    &groups[i],
                                                    card_rect,
                                                    params,
                                                );
                                            },
                                        );
                                    } else {
                                        ui.horizontal(|ui| {
                                            ui.spacing_mut().item_spacing = Vec2::new(14.0, 0.0);
                                            for group in &groups {
                                                let (card_rect, _) = ui.allocate_exact_size(
                                                    Vec2::new(card_w, card_h),
                                                    Sense::empty(),
                                                );
                                                render_download_folder_deck_card_in_rect(
                                                    app,
                                                    ui,
                                                    group,
                                                    card_rect,
                                                    DeckCardParams::default(),
                                                );
                                            }
                                        });
                                    }
                                },
                            );
                            ui.ctx()
                                .data_mut(|d| d.insert_temp(dl_last_x_id, out.state.offset.x));
                        }
                        DownloadsViewMode::List => {
                            for group in &groups {
                                let count_lbl = format_folder_count_label(lang, group);
                                let size_str = format_file_size(group.total_bytes);
                                let row_hover_id =
                                    ui.make_persistent_id(("dl_list_row_hover", &group.key));
                                let was_hovered = ui
                                    .ctx()
                                    .data(|d| d.get_temp::<bool>(row_hover_id))
                                    .unwrap_or(false);
                                let frame = if was_hovered {
                                    theme::surface_card()
                                        .fill(theme::glass_elevated_fill())
                                        .stroke(Stroke::new(1.0, theme::accent()))
                                } else {
                                    theme::surface_card()
                                };

                                let mut open_clicked = false;
                                let mut del_clicked = false;
                                let row_resp = frame
                                    .inner_margin(Margin::same(10))
                                    .show(ui, |ui| {
                                        ui.horizontal(|ui| {
                                            let _ = draw_poster_2_3(
                                                ui,
                                                &app.posters.textures,
                                                &group.anilist_id,
                                                &group.display_title,
                                                48.0,
                                                None,
                                                Sense::hover(),
                                            );
                                            ui.add_space(10.0);
                                            ui.vertical(|ui| {
                                                ui.label(
                                                    RichText::new(shape_for_egui(
                                                        &group.display_title,
                                                    ))
                                                    .size(14.5)
                                                    .strong()
                                                    .color(theme::TEXT_PRIMARY),
                                                );
                                                ui.add_space(4.0);
                                                ui.horizontal_wrapped(|ui| {
                                                    theme::pill_badge(
                                                        ui,
                                                        &group.season_badge,
                                                        theme::accent_hover(),
                                                        theme::accent_subtle(),
                                                    );
                                                    ui.label(
                                                        RichText::new(ui_text(lang, &count_lbl))
                                                            .size(12.0)
                                                            .color(theme::TEXT_SECONDARY),
                                                    );
                                                    ui.label(
                                                        RichText::new(format!("· {size_str}"))
                                                            .size(12.0)
                                                            .color(theme::TEXT_MUTED),
                                                    );
                                                    if app.settings.smart_rolling_downloads && !group.is_movie {
                                                        let bk = crate::downloads::rolling_show_key(
                                                            &group.anilist_id,
                                                            &group.display_title,
                                                        );
                                                        if let Some(buf) = app.rolling_buffers.get(&bk) {
                                                            let blbl = ui_text(
                                                                lang,
                                                                &format!(
                                                                    "{}: {} {}",
                                                                    t_raw(lang, "dl.smart_rolling_badge"),
                                                                    ltr_iso(&buf.target_buffer_size.to_string()),
                                                                    t_raw(lang, "dl.eps_short")
                                                                ),
                                                            );
                                                            theme::pill_badge(
                                                                ui,
                                                                &blbl,
                                                                theme::accent_hover(),
                                                                theme::accent_subtle(),
                                                            );
                                                        }
                                                    }
                                                });
                                            });
                                            ui.with_layout(
                                                egui::Layout::right_to_left(egui::Align::Center),
                                                |ui| {
                                                    if ui
                                                        .add(theme::destructive_button(
                                                            icons::TRASH.to_string(),
                                                        ))
                                                        .on_hover_text(t(lang, "dl.delete_folder"))
                                                        .clicked()
                                                    {
                                                        del_clicked = true;
                                                    }
                                                    if ui
                                                        .add(theme::primary_button(icon_label(
                                                            lang,
                                                            icons::FOLDER_OPEN,
                                                            t_raw(lang, "dl.open_folder"),
                                                        )))
                                                        .clicked()
                                                    {
                                                        open_clicked = true;
                                                    }
                                                },
                                            );
                                        });
                                    })
                                    .response
                                    .interact(Sense::click());

                                let hovered_now = row_resp.hovered();
                                ui.ctx()
                                    .data_mut(|d| d.insert_temp(row_hover_id, hovered_now));
                                if hovered_now {
                                    ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
                                }
                                if del_clicked {
                                    request_delete_download_folder(app, group);
                                } else if open_clicked || row_resp.clicked() {
                                    app.selected_download_folder = Some(group.key.clone());
                                    app.downloads_select_mode = false;
                                    app.selected_saved_downloads.clear();
                                }
                                ui.add_space(6.0);
                            }
                        }
                    }
                }
            }
            ui.add_space(18.0);
        });

    if let Some((folder_label, folder_opt, paths, total_bytes)) =
        app.pending_delete_download_folder.clone()
    {
        if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
            app.pending_delete_download_folder = None;
        } else {
            let screen_rect = ctx.input(|i| i.content_rect());
            let mut close_modal = false;
            let mut confirm_del = false;

            egui::Area::new(egui::Id::new("dl_folder_delete_backdrop"))
                .order(egui::Order::Foreground)
                .fixed_pos(screen_rect.min)
                .show(ctx, |ui| {
                    let (rect, resp) = ui.allocate_exact_size(screen_rect.size(), Sense::click());
                    ui.painter().rect_filled(
                        rect,
                        egui::CornerRadius::ZERO,
                        Color32::from_rgba_unmultiplied(6, 8, 12, 185),
                    );
                    if resp.clicked() {
                        close_modal = true;
                    }
                });

            let modal_w = (screen_rect.width() - 32.0).clamp(280.0, 420.0);
            let modal_resp = egui::Window::new(t(lang, "dl.delete_folder_title"))
                .id(egui::Id::new("dl_folder_delete_window"))
                .order(egui::Order::Tooltip)
                .collapsible(false)
                .resizable(false)
                .title_bar(false)
                .anchor(Align2::CENTER_CENTER, Vec2::ZERO)
                .min_width(modal_w)
                .max_width(modal_w)
                .frame(theme::modal_frame())
                .show(ctx, |ui| {
                    ui.set_width((modal_w - 36.0).max(240.0));
                    ui.label(
                        RichText::new(t(lang, "dl.delete_folder_title"))
                            .size(16.5)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    ui.add_space(4.0);
                    ui.label(
                        RichText::new(shape_for_egui(&folder_label))
                            .size(14.5)
                            .strong()
                            .color(theme::accent_hover()),
                    );
                    ui.label(
                        RichText::new(format!(
                            "{} · {}",
                            paths.len(),
                            format_file_size(total_bytes)
                        ))
                        .size(12.0)
                        .color(theme::TEXT_SECONDARY),
                    );
                    ui.add_space(6.0);
                    ui.label(
                        RichText::new(ui_wrapped(lang, t_raw(lang, "dl.delete_folder_body"), 52))
                            .size(13.0)
                            .color(theme::TEXT_PRIMARY),
                    );
                    ui.add_space(14.0);
                    ui.horizontal(|ui| {
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui
                                .add(theme::destructive_button(t(lang, "common.delete")))
                                .clicked()
                            {
                                confirm_del = true;
                                close_modal = true;
                            }
                            if ui
                                .add(theme::secondary_button(t(lang, "common.cancel")))
                                .clicked()
                            {
                                close_modal = true;
                            }
                        });
                    });
                });
            if let Some(resp) = modal_resp {
                theme::paint_glass_sheen(
                    &ctx.layer_painter(resp.response.layer_id),
                    resp.response.rect,
                    theme::RADIUS_LG as f32,
                    false,
                );
            }
            if confirm_del {
                app.delete_download_folder(folder_opt.as_deref(), &paths);
            }
            if close_modal {
                app.pending_delete_download_folder = None;
            }
        }
    }

    if let Some(id) = pause_id {
        app.pause_download(id);
    }
    if let Some(id) = resume_id {
        app.resume_download(id, ctx.clone());
    }
    if let Some(id) = cancel_id {
        app.cancel_download(id);
    }
    if let Some(old_id) = retry_id {
        app.resume_download(old_id, ctx.clone());
    }
}

pub fn render_schedule(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let rtl = app.is_rtl();
    theme::section_title_dir(ui, rtl, "ANIMESCHEDULE.NET", "Next Episode Release Countdown");
    ui.add_space(8.0);
    ui.horizontal_wrapped(|ui| {
        let resp = ui.add_sized(
            [300.0, 30.0],
            egui::TextEdit::singleline(&mut app.countdown_query)
                .hint_text("Enter anime name for release schedule..."),
        );
        let run = (resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)))
            || ui.add(theme::primary_button("Check Countdown")).clicked();
        if run && !app.countdown_query.trim().is_empty() {
            app.trigger_countdown_lookup(ctx.clone());
        }
    });
    ui.add_space(12.0);

    egui::ScrollArea::vertical().show(ui, |ui| {
        for item in &app.countdowns {
            theme::surface_card().show(ui, |ui| {
                ui.label(
                    RichText::new(&item.english_title)
                        .size(16.0)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                ui.label(
                    RichText::new(format!(
                        "Romaji: {} · Status: {}",
                        item.romaji_title, item.status
                    ))
                    .size(12.5)
                    .color(theme::TEXT_SECONDARY),
                );
                if item.status != "Finished" {
                    let sub_line = match (&item.next_sub_ep, &item.next_sub_countdown) {
                        (Some(ep), Some(cd)) => format!("Next Sub: Episode {ep} at {cd}"),
                        _ => "Next Sub: N/A".to_string(),
                    };
                    let dub_line = match (&item.next_dub_ep, &item.next_dub_countdown) {
                        (Some(ep), Some(cd)) => format!("Next Dub: Episode {ep} at {cd}"),
                        _ => "Next Dub: N/A".to_string(),
                    };
                    ui.label(RichText::new(sub_line).color(theme::BADGE_ARABIC));
                    ui.label(RichText::new(dub_line).color(theme::TEXT_PRIMARY));
                }
            });
            ui.add_space(8.0);
        }
    });
}

pub fn render_appearance_theme_rows(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let active_theme = app.settings.theme;

    for t_opt in theme::AppTheme::ALL {
        let selected = t_opt == active_theme;
        let row_id = ui.make_persistent_id(("appearance_theme_row", t_opt.id()));
        let hover_id = ui.make_persistent_id(("appearance_theme_row_hover", t_opt.id()));
        let was_hovered = ui
            .ctx()
            .data(|d| d.get_temp::<bool>(hover_id))
            .unwrap_or(false);

        let row_bg = if selected {
            t_opt.soft_tint()
        } else if was_hovered {
            theme::glass_elevated_fill()
        } else if theme::is_liquid_glass() {
            theme::glass_card_fill()
        } else {
            theme::elevated_bg()
        };
        let row_border = if selected {
            egui::Stroke::new(1.5, t_opt.primary_accent())
        } else if was_hovered {
            egui::Stroke::new(1.0, theme::glass_border_strong())
        } else {
            egui::Stroke::new(1.0, theme::glass_border_subtle())
        };

        let frame_resp = egui::Frame::NONE
            .fill(row_bg)
            .corner_radius(egui::CornerRadius::same(theme::RADIUS_MD))
            .inner_margin(egui::Margin::symmetric(12, 9))
            .stroke(row_border)
            .show(ui, |ui| {
                ui.set_width(ui.available_width());
                let draw_row = |ui: &mut egui::Ui| {
                    let (swatch_rect, _) =
                        ui.allocate_exact_size(Vec2::splat(28.0), Sense::hover());
                    if t_opt.is_oled_black() {
                        // Crisp OLED Black + Silver metallic swatch
                        ui.painter().circle_filled(
                            swatch_rect.center(),
                            14.0,
                            Color32::from_rgb(5, 5, 7),
                        );
                        ui.painter().circle_stroke(
                            swatch_rect.center(),
                            11.0,
                            egui::Stroke::new(
                                1.5,
                                Color32::from_rgba_unmultiplied(228, 228, 231, 165),
                            ),
                        );
                        let border_alpha = if selected { 245u8 } else { 145u8 };
                        ui.painter().circle_stroke(
                            swatch_rect.center(),
                            14.0,
                            egui::Stroke::new(
                                2.0,
                                Color32::from_rgba_unmultiplied(228, 228, 231, border_alpha),
                            ),
                        );
                        if selected {
                            ui.painter().text(
                                swatch_rect.center(),
                                egui::Align2::CENTER_CENTER,
                                icons::CHECK,
                                egui::FontId::proportional(14.0),
                                Color32::from_rgb(249, 250, 251),
                            );
                        }
                    } else {
                        ui.painter().circle_filled(
                            swatch_rect.center(),
                            14.0,
                            t_opt.primary_accent(),
                        );
                        let border_alpha = if selected { 230u8 } else { 64u8 };
                        ui.painter().circle_stroke(
                            swatch_rect.center(),
                            14.0,
                            egui::Stroke::new(
                                2.0,
                                Color32::from_rgba_unmultiplied(255, 255, 255, border_alpha),
                            ),
                        );
                        if selected {
                            ui.painter().text(
                                swatch_rect.center(),
                                egui::Align2::CENTER_CENTER,
                                icons::CHECK,
                                egui::FontId::proportional(14.0),
                                t_opt.on_accent(),
                            );
                        }
                    }

                    ui.add_space(4.0);
                    theme::draw_ema_brand_logo(ui, t_opt, 24.0);
                    ui.add_space(6.0);
                    ui.label(
                        RichText::new(t(lang, t_opt.i18n_key()))
                            .size(13.5)
                            .strong()
                            .color(if selected {
                                theme::TEXT_PRIMARY
                            } else {
                                theme::TEXT_SECONDARY
                            }),
                    );
                };

                let draw_active_pill = |ui: &mut egui::Ui| {
                    if selected {
                        egui::Frame::NONE
                            .fill(t_opt.primary_accent())
                            .corner_radius(egui::CornerRadius::same(theme::RADIUS_XS))
                            .inner_margin(egui::Margin::symmetric(8, 3))
                            .show(ui, |ui| {
                                ui.label(
                                    RichText::new(icons::CHECK)
                                        .size(10.0)
                                        .strong()
                                        .color(t_opt.on_accent()),
                                );
                            });
                    }
                };

                if rtl {
                    egui::Sides::new().show(ui, draw_active_pill, |ui| {
                        ui.horizontal(|ui| draw_row(ui));
                    });
                } else {
                    egui::Sides::new().show(ui, |ui| {
                        ui.horizontal(|ui| draw_row(ui));
                    }, draw_active_pill);
                }
            })
            .response;

        let resp = ui.interact(frame_resp.rect, row_id, Sense::click());
        ui.ctx().data_mut(|d| d.insert_temp(hover_id, resp.hovered()));
        if resp.hovered() {
            ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
        }
        if resp.clicked() {
            app.select_theme_action(t_opt, ctx);
        }
        ui.add_space(6.0);
    }
}

pub fn render_liquid_glass_toggle_row(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let mut enabled = app.settings.liquid_glass;
    let draw_text = |ui: &mut egui::Ui| {
        ui.vertical(|ui| {
            ui.label(
                RichText::new(t(lang, "theme.liquid_glass"))
                    .size(13.5)
                    .strong()
                    .color(theme::TEXT_PRIMARY),
            );
            ui.label(
                RichText::new(t(lang, "theme.liquid_glass_hint"))
                    .size(11.5)
                    .color(theme::TEXT_SECONDARY),
            );
        });
    };
    if rtl {
        egui::Sides::new().show(
            ui,
            |ui| {
                if theme::glass_toggle_switch(ui, &mut enabled).changed() {
                    app.set_liquid_glass_action(enabled, ctx);
                }
            },
            draw_text,
        );
    } else {
        egui::Sides::new().show(
            ui,
            draw_text,
            |ui| {
                if theme::glass_toggle_switch(ui, &mut enabled).changed() {
                    app.set_liquid_glass_action(enabled, ctx);
                }
            },
        );
    }
}

pub fn render_appearance_theme_card(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    theme::section_title_dir(ui, rtl, &t(lang, "theme.kicker"), &t(lang, "theme.title"));
    ui.add_space(6.0);
    theme::surface_card().show(ui, |ui| {
        let draw_header = |ui: &mut egui::Ui| {
            theme::draw_ema_brand_logo(ui, app.settings.theme, 34.0);
            ui.add_space(6.0);
            ui.vertical(|ui| {
                ui.horizontal(|ui| {
                    ui.label(
                        RichText::new(icons::PALETTE)
                            .size(17.0)
                            .color(theme::accent()),
                    );
                    ui.label(
                        RichText::new(t(lang, "theme.title"))
                            .size(15.5)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                });
                ui.label(
                    RichText::new(t(lang, "theme.desc"))
                        .size(12.0)
                        .color(theme::TEXT_SECONDARY),
                );
            });
        };
        if rtl {
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                draw_header(ui);
            });
        } else {
            ui.horizontal(|ui| draw_header(ui));
        }
        ui.add_space(10.0);
        render_appearance_theme_rows(app, ui, ctx);
        ui.add_space(6.0);
        ui.separator();
        ui.add_space(6.0);
        render_liquid_glass_toggle_row(app, ui, ctx);
    });
}

fn settings_group_label(ui: &mut egui::Ui, rtl: bool, label: String) {
    let rich = RichText::new(label.to_uppercase())
        .size(11.5)
        .strong()
        .color(theme::TEXT_MUTED);
    if rtl {
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Min), |ui| {
            ui.label(rich);
        });
    } else {
        ui.label(rich);
    }
}

fn settings_expandable_row(
    ui: &mut egui::Ui,
    id_salt: &str,
    rtl: bool,
    icon: &str,
    icon_color: Color32,
    title: String,
    subtitle: Option<String>,
    badge: Option<(String, Color32)>,
    add_body: impl FnOnce(&mut egui::Ui),
) {
    let state_id = egui::Id::new(("settings_expand", id_salt));
    let mut open = ui.ctx().data(|d| d.get_temp::<bool>(state_id)).unwrap_or(false);
    let row_w = ui.available_width();
    let has_sub = subtitle.as_deref().is_some_and(|s| !s.trim().is_empty());
    let row_h = if has_sub { 44.0 } else { 36.0 };

    let (rect, resp) = ui.allocate_exact_size(Vec2::new(row_w, row_h), Sense::click());
    if resp.hovered() {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }
    let hover_t = ui.ctx().animate_bool_with_time(
        ui.make_persistent_id(("settings_row_hover", id_salt)),
        resp.hovered(),
        0.14,
    );
    if hover_t > 0.01 {
        let fill = Color32::from_rgba_unmultiplied(255, 255, 255, (14.0 * hover_t).round() as u8);
        ui.painter().rect_filled(rect, CornerRadius::same(theme::RADIUS_SM), fill);
    }

    let painter = ui.painter_at(rect);
    let chevron = if open {
        icons::CARET_DOWN
    } else if rtl {
        icons::CARET_LEFT
    } else {
        icons::CARET_RIGHT
    };

    if rtl {
        painter.text(
            Pos2::new(rect.right() - 10.0, rect.center().y),
            Align2::RIGHT_CENTER,
            icon,
            egui::FontId::proportional(16.0),
            icon_color,
        );
        painter.text(
            Pos2::new(rect.left() + 12.0, rect.center().y),
            Align2::LEFT_CENTER,
            chevron,
            egui::FontId::proportional(13.0),
            theme::TEXT_SECONDARY,
        );
        let mut badge_pad = 30.0;
        if let Some((b_txt, b_col)) = &badge {
            let g = painter.layout_no_wrap(
                b_txt.clone(),
                egui::FontId::proportional(10.5),
                *b_col,
            );
            let bw = g.size().x + 14.0;
            let b_rect = Rect::from_min_size(
                Pos2::new(rect.left() + 30.0, rect.center().y - 10.0),
                Vec2::new(bw, 20.0),
            );
            painter.rect_filled(
                b_rect,
                CornerRadius::same(10),
                Color32::from_rgba_unmultiplied(b_col.r(), b_col.g(), b_col.b(), 36),
            );
            painter.galley(
                Pos2::new(b_rect.left() + 7.0, b_rect.center().y - g.size().y * 0.5),
                g,
                *b_col,
            );
            badge_pad += bw + 8.0;
        }
        let max_text_w = (rect.width() - 36.0 - badge_pad).max(60.0);
        let title_galley = egui::WidgetText::from(
            RichText::new(title).size(13.5).strong().color(theme::TEXT_PRIMARY),
        )
        .into_galley(
            ui,
            Some(egui::TextWrapMode::Truncate),
            max_text_w,
            egui::FontSelection::Default,
        );
        if let Some(sub) = subtitle.filter(|s| !s.trim().is_empty()) {
            let sub_galley = egui::WidgetText::from(
                RichText::new(sub).size(11.0).color(theme::TEXT_MUTED),
            )
            .into_galley(
                ui,
                Some(egui::TextWrapMode::Truncate),
                max_text_w,
                egui::FontSelection::Default,
            );
            let total_h = title_galley.size().y + 2.0 + sub_galley.size().y;
            let top_y = rect.center().y - total_h * 0.5;
            painter.galley(
                Pos2::new(rect.right() - 36.0 - title_galley.size().x, top_y),
                title_galley.clone(),
                theme::TEXT_PRIMARY,
            );
            painter.galley(
                Pos2::new(
                    rect.right() - 36.0 - sub_galley.size().x,
                    top_y + title_galley.size().y + 2.0,
                ),
                sub_galley,
                theme::TEXT_MUTED,
            );
        } else {
            let y = rect.center().y - title_galley.size().y * 0.5;
            painter.galley(
                Pos2::new(rect.right() - 36.0 - title_galley.size().x, y),
                title_galley,
                theme::TEXT_PRIMARY,
            );
        }
    } else {
        painter.text(
            Pos2::new(rect.left() + 10.0, rect.center().y),
            Align2::LEFT_CENTER,
            icon,
            egui::FontId::proportional(16.0),
            icon_color,
        );
        painter.text(
            Pos2::new(rect.right() - 12.0, rect.center().y),
            Align2::RIGHT_CENTER,
            chevron,
            egui::FontId::proportional(13.0),
            theme::TEXT_SECONDARY,
        );
        let mut badge_pad = 30.0;
        if let Some((b_txt, b_col)) = &badge {
            let g = painter.layout_no_wrap(
                b_txt.clone(),
                egui::FontId::proportional(10.5),
                *b_col,
            );
            let bw = g.size().x + 14.0;
            let b_rect = Rect::from_min_size(
                Pos2::new(rect.right() - 30.0 - bw, rect.center().y - 10.0),
                Vec2::new(bw, 20.0),
            );
            painter.rect_filled(
                b_rect,
                CornerRadius::same(10),
                Color32::from_rgba_unmultiplied(b_col.r(), b_col.g(), b_col.b(), 36),
            );
            painter.galley(
                Pos2::new(b_rect.left() + 7.0, b_rect.center().y - g.size().y * 0.5),
                g,
                *b_col,
            );
            badge_pad += bw + 8.0;
        }
        let max_text_w = (rect.width() - 36.0 - badge_pad).max(60.0);
        let title_galley = egui::WidgetText::from(
            RichText::new(title).size(13.5).strong().color(theme::TEXT_PRIMARY),
        )
        .into_galley(
            ui,
            Some(egui::TextWrapMode::Truncate),
            max_text_w,
            egui::FontSelection::Default,
        );
        if let Some(sub) = subtitle.filter(|s| !s.trim().is_empty()) {
            let sub_galley = egui::WidgetText::from(
                RichText::new(sub).size(11.0).color(theme::TEXT_MUTED),
            )
            .into_galley(
                ui,
                Some(egui::TextWrapMode::Truncate),
                max_text_w,
                egui::FontSelection::Default,
            );
            let total_h = title_galley.size().y + 2.0 + sub_galley.size().y;
            let top_y = rect.center().y - total_h * 0.5;
            painter.galley(
                Pos2::new(rect.left() + 36.0, top_y),
                title_galley.clone(),
                theme::TEXT_PRIMARY,
            );
            painter.galley(
                Pos2::new(rect.left() + 36.0, top_y + title_galley.size().y + 2.0),
                sub_galley,
                theme::TEXT_MUTED,
            );
        } else {
            let y = rect.center().y - title_galley.size().y * 0.5;
            painter.galley(
                Pos2::new(rect.left() + 36.0, y),
                title_galley,
                theme::TEXT_PRIMARY,
            );
        }
    }

    if resp.clicked() {
        open = !open;
        ui.ctx().data_mut(|d| d.insert_temp(state_id, open));
        ui.ctx().request_repaint();
    }

    if open {
        ui.add_space(8.0);
        ui.indent(("settings_expand_body", id_salt), |ui| {
            add_body(ui);
        });
        ui.add_space(4.0);
    }
}

fn render_compact_theme_swatches(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let active_theme = app.settings.theme;

    let draw_title = |ui: &mut egui::Ui| {
        ui.horizontal(|ui| {
            ui.label(RichText::new(icons::PALETTE).size(16.0).color(theme::accent()));
            ui.label(
                RichText::new(t(lang, "settings.theme_color"))
                    .size(13.5)
                    .strong()
                    .color(theme::TEXT_PRIMARY),
            );
        });
    };
    let draw_swatches = |ui: &mut egui::Ui| {
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 10.0;
            for t_opt in theme::AppTheme::ALL {
                let selected = t_opt == active_theme;
                let (s_rect, s_resp) = ui.allocate_exact_size(Vec2::splat(30.0), Sense::click());
                if s_resp.hovered() {
                    ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
                }
                let hover_t = ui.ctx().animate_bool_with_time(
                    ui.make_persistent_id(("compact_swatch_hover", t_opt.id())),
                    s_resp.hovered(),
                    0.12,
                );
                let r = 13.5 + hover_t * 1.5;
                if t_opt.is_oled_black() {
                    ui.painter()
                        .circle_filled(s_rect.center(), r, Color32::from_rgb(5, 5, 7));
                    ui.painter().circle_stroke(
                        s_rect.center(),
                        r - 2.6,
                        Stroke::new(1.2, Color32::from_rgba_unmultiplied(228, 228, 231, 155)),
                    );
                    let ring_col = if selected {
                        Color32::WHITE
                    } else {
                        Color32::from_rgba_unmultiplied(
                            228,
                            228,
                            231,
                            (120.0 + 110.0 * hover_t).round() as u8,
                        )
                    };
                    ui.painter().circle_stroke(
                        s_rect.center(),
                        r,
                        Stroke::new(if selected { 2.2 } else { 1.4 }, ring_col),
                    );
                    if selected {
                        ui.painter().text(
                            s_rect.center(),
                            Align2::CENTER_CENTER,
                            icons::CHECK,
                            egui::FontId::proportional(13.0),
                            Color32::from_rgb(249, 250, 251),
                        );
                    }
                } else {
                    ui.painter().circle_filled(s_rect.center(), r, t_opt.primary_accent());
                    let ring_col = if selected {
                        Color32::WHITE
                    } else {
                        Color32::from_rgba_unmultiplied(255, 255, 255, (60.0 + 130.0 * hover_t).round() as u8)
                    };
                    ui.painter().circle_stroke(
                        s_rect.center(),
                        r,
                        Stroke::new(if selected { 2.2 } else { 1.2 }, ring_col),
                    );
                    if selected {
                        ui.painter().text(
                            s_rect.center(),
                            Align2::CENTER_CENTER,
                            icons::CHECK,
                            egui::FontId::proportional(13.0),
                            t_opt.on_accent(),
                        );
                    }
                }
                if s_resp
                    .on_hover_text(t(lang, t_opt.i18n_key()))
                    .clicked()
                {
                    app.select_theme_action(t_opt, ctx);
                }
            }
            ui.add_space(6.0);
            ui.label(
                RichText::new(t(lang, active_theme.i18n_key()))
                    .size(12.0)
                    .strong()
                    .color(theme::accent_hover()),
            );
        });
    };

    if rtl {
        egui::Sides::new().show(ui, draw_swatches, draw_title);
    } else {
        egui::Sides::new().show(ui, draw_title, draw_swatches);
    }
}

fn render_privacy_toggle_row(
    ui: &mut egui::Ui,
    lang: AppLanguage,
    rtl: bool,
    display_name: &str,
    count: usize,
    visible: bool,
) -> Option<bool> {
    let mut checked = visible;
    let mut changed_to = None;
    let draw_label = |ui: &mut egui::Ui| {
        ui.horizontal(|ui| {
            ui.label(
                RichText::new(if visible { icons::EYE } else { icons::EYE_SLASH })
                    .size(15.0)
                    .color(if visible {
                        theme::accent_hover()
                    } else {
                        theme::TEXT_MUTED
                    }),
            );
            ui.label(
                RichText::new(ui_text(lang, &format!("{display_name} ({count})")))
                    .size(13.0)
                    .color(if visible {
                        theme::TEXT_PRIMARY
                    } else {
                        theme::TEXT_SECONDARY
                    }),
            );
        });
    };
    let draw_toggle = |ui: &mut egui::Ui| {
        ui.horizontal(|ui| {
            ui.label(
                RichText::new(if visible {
                    t(lang, "settings.privacy_visible")
                } else {
                    t(lang, "settings.privacy_hidden")
                })
                .size(11.0)
                .color(if visible {
                    theme::accent_hover()
                } else {
                    theme::TEXT_MUTED
                }),
            );
            if theme::glass_toggle_switch(ui, &mut checked).changed() {
                changed_to = Some(checked);
            }
        });
    };
    if rtl {
        egui::Sides::new().show(ui, draw_toggle, draw_label);
    } else {
        egui::Sides::new().show(ui, draw_label, draw_toggle);
    }
    changed_to
}

type PrivacyRows = (Vec<(String, String, usize, bool)>, Vec<(String, String, usize, bool)>);

fn collect_privacy_rows(app: &EmaApp) -> (PrivacyRows, usize, usize) {
    let list_rows: Vec<(String, String, usize, bool)> = app
        .library
        .status_lists
        .iter()
        .map(|l| (l.id.clone(), l.name.clone(), l.items.len(), l.visible_to_friends))
        .collect();
    let col_rows: Vec<(String, String, usize, bool)> = app
        .library
        .collections
        .iter()
        .map(|c| (c.id.clone(), c.name.clone(), c.items.len(), c.visible_to_friends))
        .collect();
    let total_entries = list_rows.len() + col_rows.len();
    let visible_entries = list_rows.iter().filter(|r| r.3).count()
        + col_rows.iter().filter(|r| r.3).count();
    ((list_rows, col_rows), total_entries, visible_entries)
}

fn render_privacy_settings_body(app: &mut EmaApp, ui: &mut egui::Ui) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let ((list_rows, col_rows), total_entries, visible_entries) = collect_privacy_rows(app);

    // Master Lock Profile toggle card at top
    let was_locked = app.library.profile_locked;
    let mut locked = was_locked;
    let lock_fill = if was_locked {
        Color32::from_rgba_unmultiplied(239, 68, 68, 22)
    } else {
        theme::BG_ELEVATED
    };
    let lock_stroke = if was_locked {
        Color32::from_rgb(239, 68, 68)
    } else {
        theme::BORDER_SUBTLE
    };
    egui::Frame::new()
        .fill(lock_fill)
        .stroke(egui::Stroke::new(1.0, lock_stroke))
        .corner_radius(CornerRadius::same(10))
        .inner_margin(Margin::symmetric(12, 10))
        .show(ui, |ui| {
            let mut lock_changed = false;
            let draw_info = |ui: &mut egui::Ui| {
                ui.vertical(|ui| {
                    ui.horizontal(|ui| {
                        ui.label(
                            RichText::new(icons::LOCK_KEY)
                                .size(15.0)
                                .color(if was_locked {
                                    Color32::from_rgb(252, 165, 165)
                                } else {
                                    theme::accent_hover()
                                }),
                        );
                        ui.label(
                            RichText::new(t(lang, "settings.privacy_lock_title"))
                                .size(13.5)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                    });
                    ui.label(
                        RichText::new(t(lang, "settings.privacy_lock_hint"))
                            .size(11.5)
                            .color(theme::TEXT_SECONDARY),
                    );
                });
            };
            let draw_switch = |ui: &mut egui::Ui| {
                if theme::glass_toggle_switch(ui, &mut locked).changed() {
                    lock_changed = true;
                }
            };
            if rtl {
                egui::Sides::new().show(ui, draw_switch, draw_info);
            } else {
                egui::Sides::new().show(ui, draw_info, draw_switch);
            }
            if lock_changed {
                app.set_profile_locked(locked);
            }
        });

    ui.add_space(8.0);
    ui.separator();
    ui.add_space(6.0);

    ui.label(
        RichText::new(t(lang, "settings.privacy_friends_hint"))
            .size(11.5)
            .color(theme::TEXT_SECONDARY),
    );
    ui.add_space(6.0);
    ui.horizontal_wrapped(|ui| {
        if ui
            .add_enabled(
                visible_entries < total_entries,
                theme::secondary_button(t(lang, "settings.privacy_show_all")),
            )
            .clicked()
        {
            app.set_all_library_visible_to_friends(true);
        }
        if ui
            .add_enabled(
                visible_entries > 0,
                theme::secondary_button(t(lang, "settings.privacy_hide_all")),
            )
            .clicked()
        {
            app.set_all_library_visible_to_friends(false);
        }
    });

    ui.add_space(8.0);
    ui.separator();
    ui.add_space(6.0);

    ui.label(
        RichText::new(t(lang, "nav.lists"))
            .size(11.5)
            .strong()
            .color(theme::TEXT_MUTED),
    );
    ui.add_space(4.0);
    for (idx, (id, name, count, visible)) in list_rows.into_iter().enumerate() {
        if idx > 0 {
            ui.add_space(4.0);
        }
        let display_name = localize_list_name(lang, &id, &name);
        if let Some(next_vis) =
            render_privacy_toggle_row(ui, lang, rtl, &display_name, count, visible)
        {
            app.set_status_list_visible_to_friends(&id, next_vis);
        }
    }

    ui.add_space(8.0);
    ui.separator();
    ui.add_space(6.0);

    ui.label(
        RichText::new(t(lang, "nav.collections"))
            .size(11.5)
            .strong()
            .color(theme::TEXT_MUTED),
    );
    ui.add_space(4.0);
    if col_rows.is_empty() {
        ui.label(
            RichText::new(t(lang, "friends.empty_collections"))
                .size(12.0)
                .color(theme::TEXT_MUTED),
        );
    } else {
        for (idx, (id, name, count, visible)) in col_rows.into_iter().enumerate() {
            if idx > 0 {
                ui.add_space(4.0);
            }
            let display_name = localize_collection_name(lang, &id, &name);
            if let Some(next_vis) =
                render_privacy_toggle_row(ui, lang, rtl, &display_name, count, visible)
            {
                app.set_collection_visible_to_friends(&id, next_vis);
            }
        }
    }
}

pub fn render_profile(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();

    egui::ScrollArea::vertical()
        .id_salt("profile_scroll")
        .show(ui, |ui| {
        let avail_w = ui.available_width();
        let col_w = avail_w.min(760.0);
        let pad_x = ((avail_w - col_w) * 0.5).max(0.0);

        ui.horizontal(|ui| {
            if pad_x > 0.0 {
                ui.add_space(pad_x);
            }
            ui.vertical(|ui| {
                ui.set_width(col_w);

                // Header
                let draw_title = |ui: &mut egui::Ui| {
                    ui.horizontal(|ui| {
                        ui.label(RichText::new(icons::USER_CIRCLE).size(20.0).color(theme::accent_hover()));
                        ui.label(
                            RichText::new(t(lang, "nav.profile"))
                                .size(22.0)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                    });
                };
                let draw_settings_jump = |ui: &mut egui::Ui| {
                    if ui
                        .add(theme::secondary_button(icon_label(
                            lang,
                            icons::GEAR,
                            t_raw(lang, "nav.settings"),
                        )))
                        .clicked()
                    {
                        app.tab = NavTab::Settings;
                    }
                };
                if rtl {
                    egui::Sides::new().show(ui, draw_settings_jump, draw_title);
                } else {
                    egui::Sides::new().show(ui, draw_title, draw_settings_jump);
                }
                ui.add_space(12.0);

                if let Some(active_user) = app.logged_in_user.clone() {
                    let sync_url = app.sync_config.normalized_url();
                    let avatar_expand_id = egui::Id::new(("settings_expand", "account_avatar"));

                    // 1. Profile Hero Card
                    theme::surface_card().show(ui, |ui| {
                        let mut draw_hero_left = |ui: &mut egui::Ui| {
                            crate::views::accounts::draw_profile_avatar(
                                ui,
                                &mut app.avatar_textures,
                                &active_user,
                                64.0,
                            );
                            if ui
                                .add(theme::secondary_button(icons::IMAGE))
                                .on_hover_text(t(lang, "settings.edit_avatar"))
                                .clicked()
                            {
                                ui.ctx().data_mut(|d| {
                                    let cur = d.get_temp::<bool>(avatar_expand_id).unwrap_or(false);
                                    d.insert_temp(avatar_expand_id, !cur);
                                });
                            }
                            ui.add_space(6.0);
                            ui.vertical(|ui| {
                                ui.horizontal_wrapped(|ui| {
                                    ui.label(
                                        RichText::new(shape_for_egui(&active_user.name))
                                            .size(18.0)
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
                                });
                                if let Some(ref url) = sync_url {
                                    ui.label(
                                        RichText::new(ltr_iso(url))
                                            .size(11.0)
                                            .color(theme::TEXT_MUTED),
                                    );
                                }
                            });
                        };
                        if rtl {
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                draw_hero_left(ui);
                            });
                        } else {
                            ui.horizontal_wrapped(|ui| draw_hero_left(ui));
                        }
                    });
                    ui.add_space(14.0);

                    // 2. Watch Stats Card
                    let own_stats = crate::stats::compute_watch_stats(
                        &app.library,
                        &app.history,
                        &app.cw_hidden,
                    );
                    crate::views::stats::render_watch_stats_card(app, ui, &own_stats, ctx);
                    ui.add_space(12.0);
                    crate::views::stats::render_monthly_recap_section(app, ui, ctx);
                    ui.add_space(14.0);

                    // 3. Saved Moments
                    crate::views::stats::render_bookmarks_showcase(app, ui, ctx);
                    ui.add_space(14.0);

                    // 4. Account & Privacy (Collapsible card, Friend Library Visibility collapsed by default)
                    let (_, total_entries, visible_entries) = collect_privacy_rows(app);
                    settings_group_label(ui, rtl, t(lang, "settings.account_privacy"));
                    ui.add_space(5.0);
                    theme::surface_card().show(ui, |ui| {
                        let privacy_badge = Some(if app.library.profile_locked {
                            (
                                t_raw(lang, "settings.privacy_locked_badge").to_string(),
                                Color32::from_rgb(252, 165, 165),
                            )
                        } else {
                            (
                                format!("{visible_entries}/{total_entries} {}", t_raw(lang, "settings.privacy_visible")),
                                theme::accent_hover(),
                            )
                        });
                        settings_expandable_row(
                            ui,
                            "account_privacy",
                            rtl,
                            icons::EYE,
                            theme::accent_hover(),
                            t(lang, "settings.privacy_friends_title"),
                            Some(t(lang, "settings.privacy_friends_hint")),
                            privacy_badge,
                            |ui| {
                                render_privacy_settings_body(app, ui);
                            },
                        );

                        ui.separator();

                        settings_expandable_row(
                            ui,
                            "account_avatar",
                            rtl,
                            icons::IMAGE,
                            theme::accent_hover(),
                            t(lang, "settings.edit_avatar"),
                            None,
                            None,
                            |ui| {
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
                                ui.add_space(8.0);
                                ui.label(
                                    RichText::new(t(lang, "accounts.builtin_avatars"))
                                        .size(12.0)
                                        .color(theme::TEXT_SECONDARY),
                                );
                                ui.add_space(6.0);
                                if let Some(chosen) = crate::views::accounts::draw_preset_avatar_picker(
                                    ui,
                                    &mut app.avatar_textures,
                                    active_user.avatar.as_deref(),
                                ) {
                                    app.set_profile_avatar_action(&active_user.id, chosen, ctx.clone());
                                }
                            },
                        );

                        ui.separator();

                        settings_expandable_row(
                            ui,
                            "account_pin",
                            rtl,
                            icons::LOCK_KEY,
                            theme::accent_hover(),
                            t(lang, "accounts.change_pin_title"),
                            None,
                            None,
                            |ui| {
                                let mut submit_own_pin = false;
                                ui.horizontal_wrapped(|ui| {
                                    ui.label(
                                        RichText::new(t(lang, "accounts.current_pin"))
                                            .size(12.5)
                                            .color(theme::TEXT_SECONDARY),
                                    );
                                    let cur_resp = ui.add_sized(
                                        [72.0, 28.0],
                                        egui::TextEdit::singleline(&mut app.profile_current_pin_input)
                                            .password(true)
                                            .horizontal_align(egui::Align::Center)
                                            .hint_text("••••"),
                                    );
                                    crate::views::accounts::filter_pin_digits(&mut app.profile_current_pin_input);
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
                                        [72.0, 28.0],
                                        egui::TextEdit::singleline(&mut app.profile_new_pin_input)
                                            .password(true)
                                            .horizontal_align(egui::Align::Center)
                                            .hint_text("••••"),
                                    );
                                    crate::views::accounts::filter_pin_digits(&mut app.profile_new_pin_input);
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
                                        [72.0, 28.0],
                                        egui::TextEdit::singleline(&mut app.profile_confirm_pin_input)
                                            .password(true)
                                            .horizontal_align(egui::Align::Center)
                                            .hint_text("••••"),
                                    );
                                    crate::views::accounts::filter_pin_digits(&mut app.profile_confirm_pin_input);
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
                            },
                        );
                    });

                    // 5. Log Out
                    ui.add_space(16.0);
                    let mut draw_logout = |ui: &mut egui::Ui| {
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
                    };
                    if rtl {
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Min), |ui| {
                            draw_logout(ui);
                        });
                    } else {
                        draw_logout(ui);
                    }
                } else {
                    theme::surface_card().show(ui, |ui| {
                        ui.label(
                            RichText::new(t(lang, "accounts.local_profiles"))
                                .size(14.0)
                                .color(theme::TEXT_SECONDARY),
                        );
                    });
                }

                ui.add_space(48.0);
            });
        });
    });
}

pub fn render_settings(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let is_admin = app.is_admin_logged_in();

    egui::ScrollArea::vertical()
        .id_salt("settings_scroll")
        .show(ui, |ui| {
        let avail_w = ui.available_width();
        let col_w = avail_w.min(760.0);
        let pad_x = ((avail_w - col_w) * 0.5).max(0.0);

        ui.horizontal(|ui| {
            if pad_x > 0.0 {
                ui.add_space(pad_x);
            }
            ui.vertical(|ui| {
                ui.set_width(col_w);

                // Header
                let draw_title = |ui: &mut egui::Ui| {
                    ui.horizontal(|ui| {
                        ui.label(RichText::new(icons::GEAR).size(20.0).color(theme::accent_hover()));
                        ui.label(
                            RichText::new(t(lang, "nav.settings"))
                                .size(22.0)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                    });
                };
                let draw_ver = |ui: &mut egui::Ui| {
                    theme::pill_badge(
                        ui,
                        &format!("v{}", crate::models::VERSION_NUMBER),
                        theme::TEXT_SECONDARY,
                        theme::BG_ELEVATED,
                    );
                };
                if rtl {
                    egui::Sides::new().show(ui, draw_ver, draw_title);
                } else {
                    egui::Sides::new().show(ui, draw_title, draw_ver);
                }
                ui.add_space(12.0);

                // 1. Appearance & Language (All users)
                settings_group_label(ui, rtl, t(lang, "settings.appearance_lang"));
                ui.add_space(5.0);
                theme::surface_card().show(ui, |ui| {
                    let draw_lang_label = |ui: &mut egui::Ui| {
                        ui.horizontal(|ui| {
                            ui.label(RichText::new(icons::TRANSLATE).size(16.0).color(theme::accent()));
                            ui.label(
                                RichText::new(t(lang, "settings.language"))
                                    .size(13.5)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                        });
                    };
                    let draw_lang_chips = |ui: &mut egui::Ui| {
                        ui.horizontal(|ui| {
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
                    };
                    if rtl {
                        egui::Sides::new().show(ui, draw_lang_chips, draw_lang_label);
                    } else {
                        egui::Sides::new().show(ui, draw_lang_label, draw_lang_chips);
                    }

                    ui.add_space(8.0);
                    ui.separator();
                    ui.add_space(8.0);
                    render_compact_theme_swatches(app, ui, ctx);

                    ui.add_space(8.0);
                    ui.separator();
                    ui.add_space(6.0);
                    render_liquid_glass_toggle_row(app, ui, ctx);
                });
                ui.add_space(14.0);

                // 2. Playback (All users)
                settings_group_label(ui, rtl, t(lang, "settings.playback"));
                ui.add_space(5.0);
                theme::surface_card().show(ui, |ui| {
                    egui::Grid::new("playback_settings_grid")
                        .num_columns(2)
                        .spacing([16.0, 10.0])
                        .show(ui, |ui| {
                            ui.label(t(lang, "settings.audio_mode"));
                            ui.horizontal(|ui| {
                                ui.selectable_value(
                                    &mut app.settings.mode,
                                    WatchMode::Sub,
                                    "SUB (Arabic)",
                                );
                                ui.selectable_value(&mut app.settings.mode, WatchMode::Dub, "DUB");
                            });
                            ui.end_row();

                            ui.label(t(lang, "settings.video_quality"));
                            egui::ComboBox::from_id_salt("settings_quality_combo")
                                .selected_text(&app.settings.quality)
                                .show_ui(ui, |ui| {
                                    for q in ["best", "1080p", "720p", "480p", "360p", "worst"] {
                                        ui.selectable_value(&mut app.settings.quality, q.to_string(), q);
                                    }
                                });
                            ui.end_row();

                            ui.label(t(lang, "settings.player_backend"));
                            egui::ComboBox::from_id_salt("player_kind_combo")
                                .selected_text(app.settings.player.label())
                                .show_ui(ui, |ui| {
                                    for &pk in PlayerKind::all() {
                                        ui.selectable_value(&mut app.settings.player, pk, pk.label());
                                    }
                                });
                            ui.end_row();

                            ui.label(t(lang, "settings.options"));
                            ui.horizontal_wrapped(|ui| {
                                ui.checkbox(&mut app.settings.exact_match, t(lang, "settings.exact_match"));
                                ui.checkbox(&mut app.settings.skip_intro, t(lang, "settings.ani_skip"));
                                #[cfg(not(windows))]
                                ui.checkbox(&mut app.settings.log_episode, t(lang, "settings.syslog"));
                                ui.checkbox(&mut app.settings.no_detach, t(lang, "settings.no_detach"));
                                let night_resp = ui
                                    .checkbox(
                                        &mut app.settings.night_audio_mode,
                                        t(lang, "settings.night_audio"),
                                    )
                                    .on_hover_text(t(lang, "settings.night_audio_hint"));
                                if night_resp.changed() {
                                    app.save_settings_action();
                                    if let Some(sess) = app.active_session.as_ref() {
                                        let _ = crate::player::set_mpv_night_audio_live(
                                            &sess.anime.anilist_id,
                                            app.settings.night_audio_mode,
                                        );
                                    }
                                }
                            });
                            ui.end_row();
                        });

                    ui.add_space(6.0);
                    ui.separator();
                    ui.add_space(2.0);

                    settings_expandable_row(
                        ui,
                        "playback_advanced",
                        rtl,
                        icons::SLIDERS,
                        theme::TEXT_SECONDARY,
                        t(lang, "settings.advanced"),
                        Some(ltr_iso(&app.settings.miruro_base)),
                        None,
                        |ui| {
                            egui::Grid::new("playback_advanced_grid")
                                .num_columns(2)
                                .spacing([16.0, 10.0])
                                .show(ui, |ui| {
                                    let field_w = ui.available_width().clamp(140.0, 340.0);
                                    ui.label(t(lang, "settings.extra_flags"));
                                    ui.add_sized(
                                        [field_w, 26.0],
                                        egui::TextEdit::singleline(&mut app.settings.player_extra_flags)
                                            .hint_text("e.g. --fs --sub-scale=1.15"),
                                    );
                                    ui.end_row();

                                    ui.label(t(lang, "settings.miruro_url"));
                                    ui.add_sized(
                                        [field_w, 26.0],
                                        egui::TextEdit::singleline(&mut app.settings.miruro_base),
                                    );
                                    ui.end_row();

                                    ui.label(t(lang, "settings.caption_timing"));
                                    ui.vertical(|ui| {
                                        ui.horizontal_wrapped(|ui| {
                                            ui.selectable_value(
                                                &mut app.settings.auto_sub_sync,
                                                true,
                                                t(lang, "settings.sub_mode_auto"),
                                            );
                                            ui.selectable_value(
                                                &mut app.settings.auto_sub_sync,
                                                false,
                                                t(lang, "settings.sub_mode_manual"),
                                            );
                                        });
                                        if !app.settings.auto_sub_sync {
                                            ui.add_space(4.0);
                                            ui.horizontal_wrapped(|ui| {
                                                ui.add(
                                                    egui::DragValue::new(&mut app.settings.default_sub_delay_secs)
                                                        .range(-30.0..=30.0)
                                                        .speed(0.05)
                                                        .fixed_decimals(2)
                                                        .suffix("s"),
                                                );
                                                for (lbl, delta) in [
                                                    (t(lang, "settings.sub_offset_earlier_1"), -1.0_f32),
                                                    ("-0.25s".to_string(), -0.25),
                                                    ("+0.25s".to_string(), 0.25),
                                                    (t(lang, "settings.sub_offset_later_1"), 1.0),
                                                ] {
                                                    if ui.add(theme::secondary_button(lbl)).clicked() {
                                                        app.settings.default_sub_delay_secs =
                                                            (app.settings.default_sub_delay_secs + delta)
                                                                .clamp(-30.0, 30.0);
                                                    }
                                                }
                                                if ui
                                                    .add(theme::secondary_button(t(
                                                        lang,
                                                        "settings.sub_offset_reset",
                                                    )))
                                                    .clicked()
                                                {
                                                    app.settings.default_sub_delay_secs = 0.0;
                                                }
                                            });
                                            ui.label(
                                                RichText::new(t(lang, "settings.sub_offset_hint"))
                                                    .size(11.5)
                                                    .color(theme::TEXT_MUTED),
                                            );
                                        }
                                    });
                                    ui.end_row();

                                    ui.label(t(lang, "settings.developer_debug_mode"));
                                    ui.vertical(|ui| {
                                        ui.checkbox(
                                            &mut app.settings.developer_debug_mode,
                                            t(lang, "settings.developer_debug_mode_hint"),
                                        );
                                    });
                                    ui.end_row();
                                });
                        },
                    );

                    ui.add_space(8.0);
                    if ui.add(theme::primary_button(t(lang, "settings.save_btn"))).clicked() {
                        app.save_settings_action();
                    }
                });
                ui.add_space(14.0);

                // 3. Storage & Downloads (All users)
                settings_group_label(ui, rtl, t(lang, "settings.storage_downloads"));
                ui.add_space(5.0);
                theme::surface_card().show(ui, |ui| {
                    let dl_count = app.saved_downloads.len();
                    let dl_bytes: u64 = app.saved_downloads.iter().map(|d| d.file_size_bytes).sum();
                    let draw_storage_info = |ui: &mut egui::Ui| {
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new(icons::DOWNLOAD_SIMPLE)
                                    .size(16.0)
                                    .color(theme::accent_hover()),
                            );
                            ui.vertical(|ui| {
                                ui.label(
                                    RichText::new(t(lang, "settings.storage_used"))
                                        .size(13.5)
                                        .strong()
                                        .color(theme::TEXT_PRIMARY),
                                );
                                ui.label(
                                    RichText::new(ltr_iso(&format_file_size(dl_bytes)))
                                        .size(11.5)
                                        .color(theme::TEXT_SECONDARY),
                                );
                            });
                        });
                    };
                    let draw_storage_badge = |ui: &mut egui::Ui| {
                        theme::pill_badge(
                            ui,
                            &dl_count.to_string(),
                            theme::accent_hover(),
                            theme::accent_subtle(),
                        );
                    };
                    if rtl {
                        egui::Sides::new().show(ui, draw_storage_badge, draw_storage_info);
                    } else {
                        egui::Sides::new().show(ui, draw_storage_info, draw_storage_badge);
                    }

                    ui.add_space(6.0);
                    ui.separator();
                    ui.add_space(6.0);

                    let mut auto_clean_set = app.settings.auto_clean_downloads;
                    let draw_ac_set_text = |ui: &mut egui::Ui| {
                        ui.vertical(|ui| {
                            ui.label(
                                RichText::new(t(lang, "dl.auto_clean_title"))
                                    .size(13.5)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                            ui.label(
                                RichText::new(t(lang, "dl.auto_clean_desc"))
                                    .size(11.0)
                                    .color(theme::TEXT_SECONDARY),
                            );
                        });
                    };
                    if rtl {
                        egui::Sides::new().show(
                            ui,
                            |ui| {
                                if theme::glass_toggle_switch(ui, &mut auto_clean_set).changed() {
                                    app.settings.auto_clean_downloads = auto_clean_set;
                                    app.save_settings_action();
                                }
                            },
                            draw_ac_set_text,
                        );
                    } else {
                        egui::Sides::new().show(
                            ui,
                            draw_ac_set_text,
                            |ui| {
                                if theme::glass_toggle_switch(ui, &mut auto_clean_set).changed() {
                                    app.settings.auto_clean_downloads = auto_clean_set;
                                    app.save_settings_action();
                                }
                            },
                        );
                    }

                    ui.add_space(6.0);
                    ui.separator();
                    ui.add_space(6.0);

                    let mut smart_roll_set = app.settings.smart_rolling_downloads;
                    let draw_sr_set_text = |ui: &mut egui::Ui| {
                        ui.vertical(|ui| {
                            ui.label(
                                RichText::new(t(lang, "dl.smart_rolling_title"))
                                    .size(13.5)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                            ui.label(
                                RichText::new(t(lang, "dl.smart_rolling_desc"))
                                    .size(11.0)
                                    .color(theme::TEXT_SECONDARY),
                            );
                        });
                    };
                    if rtl {
                        egui::Sides::new().show(
                            ui,
                            |ui| {
                                if theme::glass_toggle_switch(ui, &mut smart_roll_set).changed() {
                                    app.settings.smart_rolling_downloads = smart_roll_set;
                                    if smart_roll_set {
                                        let now = crate::history::unix_now() as i64;
                                        crate::downloads::seed_rolling_buffers_from_saved(
                                            &mut app.rolling_buffers,
                                            &app.saved_downloads,
                                            &app.library.catalog,
                                            &app.settings.quality,
                                            now,
                                        );
                                        crate::downloads::save_rolling_buffers(&app.rolling_buffers);
                                    }
                                    app.save_settings_action();
                                }
                            },
                            draw_sr_set_text,
                        );
                    } else {
                        egui::Sides::new().show(
                            ui,
                            draw_sr_set_text,
                            |ui| {
                                if theme::glass_toggle_switch(ui, &mut smart_roll_set).changed() {
                                    app.settings.smart_rolling_downloads = smart_roll_set;
                                    if smart_roll_set {
                                        let now = crate::history::unix_now() as i64;
                                        crate::downloads::seed_rolling_buffers_from_saved(
                                            &mut app.rolling_buffers,
                                            &app.saved_downloads,
                                            &app.library.catalog,
                                            &app.settings.quality,
                                            now,
                                        );
                                        crate::downloads::save_rolling_buffers(&app.rolling_buffers);
                                    }
                                    app.save_settings_action();
                                }
                            },
                        );
                    }

                    ui.add_space(6.0);
                    ui.separator();
                    ui.add_space(6.0);

                    settings_expandable_row(
                        ui,
                        "storage_dir",
                        rtl,
                        icons::FOLDER_OPEN,
                        theme::accent_hover(),
                        t(lang, "settings.download_dir"),
                        Some(ltr_iso(&app.settings.download_dir)),
                        None,
                        |ui| {
                            render_download_directory_editor(app, ui, ctx, false);
                        },
                    );
                });
                ui.add_space(14.0);

                // 4. Notifications (All users)
                settings_group_label(ui, rtl, t(lang, "settings.notifications"));
                ui.add_space(5.0);
                theme::surface_card().show(ui, |ui| {
                    let mut notify_social = app.settings.notify_social;
                    let draw_social_text = |ui: &mut egui::Ui| {
                        ui.vertical(|ui| {
                            ui.label(
                                RichText::new(t(lang, "settings.notify_social"))
                                    .size(13.5)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                            ui.label(
                                RichText::new(t(lang, "settings.notify_social_hint"))
                                    .size(11.5)
                                    .color(theme::TEXT_SECONDARY),
                            );
                        });
                    };
                    if rtl {
                        egui::Sides::new().show(
                            ui,
                            |ui| {
                                if theme::glass_toggle_switch(ui, &mut notify_social).changed() {
                                    app.settings.notify_social = notify_social;
                                    app.save_settings_action();
                                }
                            },
                            draw_social_text,
                        );
                    } else {
                        egui::Sides::new().show(
                            ui,
                            draw_social_text,
                            |ui| {
                                if theme::glass_toggle_switch(ui, &mut notify_social).changed() {
                                    app.settings.notify_social = notify_social;
                                    app.save_settings_action();
                                }
                            },
                        );
                    }
                });
                ui.add_space(14.0);

                // 5. Updates & About (All users)
                settings_group_label(ui, rtl, t(lang, "settings.updates_about"));
                ui.add_space(5.0);
                theme::surface_card().show(ui, |ui| {
                    let draw_update_info = |ui: &mut egui::Ui| {
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new(icons::ARROWS_CLOCKWISE)
                                    .size(16.0)
                                    .color(theme::accent_hover()),
                            );
                            ui.vertical(|ui| {
                                ui.label(
                                    RichText::new(t(lang, "settings.app_updates"))
                                        .size(13.5)
                                        .strong()
                                        .color(theme::TEXT_PRIMARY),
                                );
                                ui.label(
                                    RichText::new(format!("v{}", crate::models::VERSION_NUMBER))
                                        .size(11.0)
                                        .color(theme::TEXT_MUTED),
                                );
                            });
                        });
                    };
                    let draw_update_btn = |ui: &mut egui::Ui| {
                        let check_lbl = if app.update_checking {
                            t(lang, "update.checking")
                        } else {
                            icon_label(lang, icons::ARROWS_CLOCKWISE, t_raw(lang, "update.check_btn"))
                        };
                        if ui
                            .add_enabled(
                                !app.update_checking && !app.update_installing,
                                theme::secondary_button(check_lbl),
                            )
                            .clicked()
                        {
                            app.check_for_updates_async(true, ctx.clone());
                        }
                    };
                    if rtl {
                        egui::Sides::new().show(ui, draw_update_btn, draw_update_info);
                    } else {
                        egui::Sides::new().show(ui, draw_update_info, draw_update_btn);
                    }

                    #[cfg(not(windows))]
                    if is_admin {
                        ui.add_space(6.0);
                        ui.separator();
                        ui.add_space(6.0);
                        if ui
                            .add(theme::secondary_button(t(lang, "settings.install_desktop")))
                            .clicked()
                        {
                            app.install_desktop_action();
                        }
                    }
                });

                // 6. Admin Tools (Admin only, collapsed by default)
                if is_admin {
                    ui.add_space(14.0);
                    settings_group_label(ui, rtl, t(lang, "settings.admin_tools"));
                    ui.add_space(5.0);
                    theme::surface_card().show(ui, |ui| {
                        settings_expandable_row(
                            ui,
                            "admin_tools_root",
                            rtl,
                            icons::SLIDERS,
                            theme::BADGE_ARABIC,
                            t(lang, "settings.admin_tools"),
                            app.sync_config.normalized_url().map(|u| ltr_iso(&u)),
                            None,
                            |ui| {
                        settings_expandable_row(
                            ui,
                            "admin_sync",
                            rtl,
                            icons::ARROWS_CLOCKWISE,
                            theme::BADGE_ARABIC,
                            t(lang, "settings.sync_title"),
                            app.sync_config
                                .normalized_url()
                                .map(|u| ltr_iso(&u)),
                            None,
                            |ui| {
                                ui.label(
                                    RichText::new(ui_wrapped(lang, t_raw(lang, "settings.sync_desc"), 78))
                                        .size(12.0)
                                        .color(theme::TEXT_SECONDARY),
                                );
                                ui.add_space(6.0);
                                ui.horizontal_wrapped(|ui| {
                                    ui.label(t(lang, "settings.sync_url"));
                                    let sync_w = ui.available_width().clamp(140.0, 340.0);
                                    ui.add_sized(
                                        [sync_w, 28.0],
                                        egui::TextEdit::singleline(&mut app.sync_url_input)
                                            .hint_text("https://ani-gui-sync.anisuda.workers.dev"),
                                    );
                                    if ui
                                        .add(theme::primary_button(t(lang, "settings.save_connect")))
                                        .clicked()
                                    {
                                        app.save_sync_url_and_refresh(ctx.clone());
                                    }
                                    if app.sync_config.normalized_url().is_some() {
                                        if ui
                                            .add(theme::secondary_button(t(lang, "settings.sync_now_btn")))
                                            .clicked()
                                        {
                                            app.sync_active_profile_now(ctx.clone());
                                        }
                                        if ui
                                            .add(theme::secondary_button(t(lang, "settings.push_users_btn")))
                                            .clicked()
                                        {
                                            app.push_admin_accounts_to_server(ctx.clone(), None, Vec::new());
                                        }
                                    }
                                });
                                if let Some(ref msg) = app.last_sync_status {
                                    ui.add_space(6.0);
                                    ui.label(
                                        RichText::new(shape_for_egui(msg))
                                            .size(12.0)
                                            .color(theme::TEXT_SECONDARY),
                                    );
                                }
                            },
                        );

                        ui.separator();

                        let bc_badge = app
                            .active_broadcast
                            .as_ref()
                            .map(|ab| (format!("#{}", ab.id), theme::BADGE_ARABIC));
                        let bc_sub = app
                            .active_broadcast
                            .as_ref()
                            .map(|ab| shape_for_egui(&ab.title))
                            .unwrap_or_else(|| t(lang, "admin.broadcast_none"));
                        settings_expandable_row(
                            ui,
                            "admin_broadcast",
                            rtl,
                            icons::MEGAPHONE,
                            theme::accent_hover(),
                            t(lang, "admin.broadcast_title"),
                            Some(bc_sub),
                            bc_badge,
                            |ui| {
                                ui.label(
                                    RichText::new(ui_wrapped(lang, t_raw(lang, "admin.broadcast_desc"), 78))
                                        .size(12.0)
                                        .color(theme::TEXT_SECONDARY),
                                );
                                ui.add_space(6.0);
                                if let Some(ref ab) = app.active_broadcast {
                                    theme::active_card().show(ui, |ui| {
                                        ui.horizontal(|ui| {
                                            theme::pill_badge(
                                                ui,
                                                &format!("{} #{}", t(lang, "admin.broadcast_active"), ab.id),
                                                theme::BADGE_ARABIC,
                                                theme::BG_ELEVATED,
                                            );
                                            ui.label(
                                                RichText::new(shape_for_egui(&ab.title))
                                                    .strong()
                                                    .color(theme::TEXT_PRIMARY),
                                            );
                                        });
                                        ui.add_space(4.0);
                                        ui.label(
                                            RichText::new(shape_for_egui(&ab.body))
                                                .size(12.0)
                                                .color(theme::TEXT_SECONDARY),
                                        );
                                    });
                                    ui.add_space(8.0);
                                }
                                let fw = ui.available_width().clamp(200.0, 520.0);
                                ui.add_sized(
                                    [fw, 28.0],
                                    egui::TextEdit::singleline(&mut app.admin_broadcast_title)
                                        .char_limit(120)
                                        .hint_text(t(lang, "admin.broadcast_title_hint")),
                                );
                                ui.add_space(6.0);
                                ui.add_sized(
                                    [fw, 72.0],
                                    egui::TextEdit::multiline(&mut app.admin_broadcast_body)
                                        .char_limit(2000)
                                        .hint_text(t(lang, "admin.broadcast_body_hint")),
                                );
                                ui.add_space(6.0);
                                ui.horizontal_wrapped(|ui| {
                                    let half_w = (fw * 0.48).clamp(140.0, 250.0);
                                    ui.add_sized(
                                        [half_w, 28.0],
                                        egui::TextEdit::singleline(&mut app.admin_broadcast_action_label)
                                            .char_limit(40)
                                            .hint_text(t(lang, "admin.broadcast_label_hint")),
                                    );
                                    ui.add_sized(
                                        [half_w, 28.0],
                                        egui::TextEdit::singleline(&mut app.admin_broadcast_action_url)
                                            .char_limit(512)
                                            .hint_text(t(lang, "admin.broadcast_url_hint")),
                                    );
                                });
                                ui.add_space(8.0);
                                let can_pub = !app.admin_broadcast_busy
                                    && !app.admin_broadcast_title.trim().is_empty()
                                    && !app.admin_broadcast_body.trim().is_empty()
                                    && app.sync_config.normalized_url().is_some();
                                ui.horizontal_wrapped(|ui| {
                                    if ui
                                        .add_enabled(
                                            can_pub,
                                            theme::primary_button(icon_label(
                                                lang,
                                                icons::MEGAPHONE,
                                                t_raw(lang, "admin.broadcast_publish"),
                                            )),
                                        )
                                        .clicked()
                                    {
                                        app.admin_publish_broadcast_action(ctx.clone());
                                    }
                                    if app.active_broadcast.is_some()
                                        && ui
                                            .add_enabled(
                                                !app.admin_broadcast_busy,
                                                theme::destructive_button(t(lang, "admin.broadcast_clear")),
                                            )
                                            .clicked()
                                    {
                                        app.admin_clear_broadcast_action(ctx.clone());
                                    }
                                });
                            },
                        );

                        ui.separator();

                        settings_expandable_row(
                            ui,
                            "admin_sub_translator",
                            rtl,
                            icons::TRANSLATE,
                            theme::accent_hover(),
                            t(lang, "settings.offline_title"),
                            Some(t(lang, "settings.sub_title")),
                            None,
                            |ui| {
                                ui.label(
                                    RichText::new(ui_wrapped(lang, t_raw(lang, "settings.sub_desc"), 78))
                                        .size(12.0)
                                        .color(theme::TEXT_SECONDARY),
                                );
                                ui.label(
                                    RichText::new(format!("Cache: {}", subtitles_cache_dir().display()))
                                        .size(11.0)
                                        .color(theme::TEXT_MUTED),
                                );
                                ui.add_space(6.0);
                                let path_w = (ui.available_width() - 180.0).clamp(150.0, 380.0);
                                egui::Grid::new("manual_sub_translate_grid")
                                    .num_columns(2)
                                    .spacing([16.0, 10.0])
                                    .show(ui, |ui| {
                                        ui.label(t(lang, "settings.input_sub_path"));
                                        ui.add_sized(
                                            [path_w, 26.0],
                                            egui::TextEdit::singleline(&mut app.manual_sub_in)
                                                .hint_text("/path/to/episode.en.srt"),
                                        );
                                        ui.end_row();

                                        ui.label(t(lang, "settings.output_sub_path"));
                                        ui.add_sized(
                                            [path_w, 26.0],
                                            egui::TextEdit::singleline(&mut app.manual_sub_out)
                                                .hint_text("/path/to/episode.ar.srt"),
                                        );
                                        ui.end_row();
                                    });
                                ui.add_space(8.0);
                                if ui
                                    .add(theme::secondary_button(t(lang, "settings.translate_btn")))
                                    .clicked()
                                {
                                    let in_p = PathBuf::from(app.manual_sub_in.trim());
                                    let out_p = if app.manual_sub_out.trim().is_empty() {
                                        let ext = in_p
                                            .extension()
                                            .and_then(|e| e.to_str())
                                            .filter(|e| !e.is_empty())
                                            .unwrap_or("srt");
                                        in_p.with_extension(format!("ar.{ext}"))
                                    } else {
                                        PathBuf::from(app.manual_sub_out.trim())
                                    };
                                    app.translate_local_sub_action(in_p, out_p, ctx.clone());
                                }
                            },
                        );
                            },
                        );
                    });
                }

                ui.add_space(48.0);
            });
        });
    });
}
