use crate::arabic_text::shape_for_egui;
use crate::i18n::{AppLanguage, ltr_iso, t, t_raw, ui_text};
use crate::models::AnimeSearchResult;
use crate::posters::draw_poster_2_3;
use crate::stats::WatchStats;
use crate::theme;
use crate::ui::EmaApp;
use egui::{Color32, CornerRadius, Margin, RichText, Sense, Vec2};
use egui_phosphor::regular as icons;

pub fn render_watch_stats_card(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    stats: &WatchStats,
    ctx: &egui::Context,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let mut clicked_title: Option<AnimeSearchResult> = None;

    theme::surface_card().show(ui, |ui| {
        // Header + Viewer Badge
        ui.horizontal(|ui| {
            let draw_title = |ui: &mut egui::Ui| {
                ui.horizontal(|ui| {
                    if !rtl {
                        ui.label(RichText::new(icons::CHART_BAR).size(17.0).color(theme::accent_hover()));
                    }
                    ui.label(
                        RichText::new(t(lang, "stats.title"))
                            .size(16.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    if rtl {
                        ui.label(RichText::new(icons::CHART_BAR).size(17.0).color(theme::accent_hover()));
                    }
                });
            };
            let draw_badge = |ui: &mut egui::Ui| {
                if !stats.is_empty() {
                    let badge_raw = if lang == AppLanguage::Arabic {
                        stats.badge.label_ar
                    } else {
                        stats.badge.label_en
                    };
                    theme::pill_badge(
                        ui,
                        &ui_text(lang, badge_raw),
                        theme::on_accent(),
                        theme::accent(),
                    );
                }
            };
            if rtl {
                draw_badge(ui);
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), draw_title);
            } else {
                draw_title(ui);
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), draw_badge);
            }
        });

        if stats.is_empty() {
            ui.add_space(6.0);
            ui.label(
                RichText::new(t(lang, "stats.no_data"))
                    .size(12.5)
                    .color(theme::TEXT_SECONDARY),
            );
            return;
        }

        ui.add_space(10.0);

        // KPI row: Total Hours, Episodes Watched, Completion Rate
        let hours_str = if stats.total_hours >= 10.0 {
            format!("{:.0}", stats.total_hours)
        } else {
            format!("{:.1}", stats.total_hours)
        };
        let hours_val = if lang == AppLanguage::Arabic {
            ui_text(
                lang,
                &format!("{} {}", ltr_iso(&hours_str), t_raw(lang, "stats.hours_unit")),
            )
        } else {
            format!("{hours_str} {}", t_raw(lang, "stats.hours_unit"))
        };
        let eps_val = ltr_iso(&stats.total_episodes_watched.to_string());
        let comp_val = ltr_iso(&format!("{}%", stats.completion_rate_percent));

        ui.columns(3, |cols| {
            render_kpi_tile(
                &mut cols[0],
                icons::CLOCK,
                &hours_val,
                &t(lang, "stats.total_hours"),
                theme::accent_hover(),
            );
            render_kpi_tile(
                &mut cols[1],
                icons::PLAY_CIRCLE,
                &ui_text(lang, &eps_val),
                &t(lang, "stats.total_episodes"),
                theme::BADGE_ARABIC,
            );
            render_kpi_tile(
                &mut cols[2],
                icons::CHECK_CIRCLE,
                &ui_text(lang, &comp_val),
                &t(lang, "stats.completion_rate"),
                Color32::from_rgb(34, 197, 94),
            );
        });

        ui.add_space(10.0);

        // Media Breakdown: Anime / Series / Movies
        ui.with_layout(
            egui::Layout::top_down(if rtl { egui::Align::Max } else { egui::Align::Min }),
            |ui| {
                ui.label(
                    RichText::new(t(lang, "stats.media_breakdown"))
                        .size(12.0)
                        .strong()
                        .color(theme::TEXT_SECONDARY),
                );
            },
        );
        ui.add_space(4.0);
        ui.columns(3, |cols| {
            render_media_tile(
                &mut cols[0],
                icons::TELEVISION,
                &t(lang, "search.media_anime"),
                stats.anime_count,
            );
            render_media_tile(
                &mut cols[1],
                icons::MONITOR_PLAY,
                &t(lang, "search.media_series"),
                stats.series_count,
            );
            render_media_tile(
                &mut cols[2],
                icons::FILM_STRIP,
                &t(lang, "search.media_movies"),
                stats.movies_count,
            );
        });

        // Top 3 Genres
        if !stats.top_genres.is_empty() {
            ui.add_space(10.0);
            ui.with_layout(
                egui::Layout::top_down(if rtl { egui::Align::Max } else { egui::Align::Min }),
                |ui| {
                    ui.label(
                        RichText::new(t(lang, "stats.top_genres"))
                            .size(12.0)
                            .strong()
                            .color(theme::TEXT_SECONDARY),
                    );
                },
            );
            ui.add_space(5.0);
            for (idx, g) in stats.top_genres.iter().enumerate() {
                let g_name = if lang == AppLanguage::Arabic {
                    &g.label_ar
                } else {
                    &g.label_en
                };
                let bar_color = match idx {
                    0 => theme::accent(),
                    1 => theme::accent_hover(),
                    _ => theme::BADGE_ARABIC,
                };
                let left_txt = ui_text(lang, &format!("{}. {g_name}", ltr_iso(&(idx + 1).to_string())));
                let right_txt = ui_text(
                    lang,
                    &ltr_iso(&format!("{} ({}%)", g.count, g.percent)),
                );
                ui.horizontal(|ui| {
                    if rtl {
                        ui.label(RichText::new(right_txt).size(11.5).color(theme::TEXT_SECONDARY));
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            ui.label(RichText::new(left_txt).size(12.5).strong().color(theme::TEXT_PRIMARY));
                        });
                    } else {
                        ui.label(RichText::new(left_txt).size(12.5).strong().color(theme::TEXT_PRIMARY));
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            ui.label(RichText::new(right_txt).size(11.5).color(theme::TEXT_SECONDARY));
                        });
                    }
                });
                let desired = Vec2::new(ui.available_width().max(80.0), 6.0);
                let (bar_rect, _) = ui.allocate_exact_size(desired, Sense::hover());
                ui.painter()
                    .rect_filled(bar_rect, CornerRadius::same(3), Color32::from_rgb(44, 48, 62));
                let fill_w = (bar_rect.width() * (g.percent as f32 / 100.0).clamp(0.06, 1.0)).max(6.0);
                let fill_rect = if rtl {
                    egui::Rect::from_min_max(
                        egui::Pos2::new(bar_rect.right() - fill_w, bar_rect.top()),
                        bar_rect.max,
                    )
                } else {
                    egui::Rect::from_min_size(bar_rect.min, Vec2::new(fill_w, bar_rect.height()))
                };
                ui.painter()
                    .rect_filled(fill_rect, CornerRadius::same(3), bar_color);
                ui.add_space(4.0);
            }
        }

        // Currently Watching 3-poster preview
        if !stats.currently_watching.is_empty() {
            ui.add_space(6.0);
            ui.with_layout(
                egui::Layout::top_down(if rtl { egui::Align::Max } else { egui::Align::Min }),
                |ui| {
                    ui.label(
                        RichText::new(t(lang, "stats.currently_watching"))
                            .size(12.0)
                            .strong()
                            .color(theme::TEXT_SECONDARY),
                    );
                },
            );
            ui.add_space(6.0);
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing = Vec2::new(10.0, 0.0);
                let avail_w = ui.available_width().max(200.0);
                let card_w = ((avail_w - 20.0) / 3.0).clamp(74.0, 118.0).floor();
                for item in stats.currently_watching.iter().take(3) {
                    let cid = crate::miruro::extract_anilist_id(&item.anilist_id).trim();
                    ui.vertical(|ui| {
                        ui.set_width(card_w);
                        let resp = draw_poster_2_3(
                            ui,
                            &app.posters.textures,
                            cid,
                            &item.title,
                            card_w,
                            None,
                            Sense::click(),
                        );
                        if resp.clicked() {
                            clicked_title = Some(item.clone());
                        }
                        ui.add_space(3.0);
                        let lbl = ui.add(
                            egui::Label::new(
                                RichText::new(shape_for_egui(&item.title))
                                    .size(11.0)
                                    .color(theme::TEXT_PRIMARY),
                            )
                            .truncate()
                            .sense(Sense::click()),
                        );
                        if lbl.clicked() {
                            clicked_title = Some(item.clone());
                        }
                    });
                }
            });
        }
    });

    if let Some(item) = clicked_title {
        app.open_anime_details(item, None, ctx.clone());
    }
}

fn render_kpi_tile(
    ui: &mut egui::Ui,
    icon: &str,
    value: &str,
    label: &str,
    icon_color: Color32,
) {
    egui::Frame::new()
        .fill(theme::BG_ELEVATED)
        .stroke(egui::Stroke::new(1.0, theme::BORDER_SUBTLE))
        .corner_radius(CornerRadius::same(8))
        .inner_margin(Margin::symmetric(10, 8))
        .show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.label(RichText::new(icon).size(15.0).color(icon_color));
            ui.label(
                RichText::new(value)
                    .size(15.0)
                    .strong()
                    .color(theme::TEXT_PRIMARY),
            );
            ui.add(
                egui::Label::new(RichText::new(label).size(11.0).color(theme::TEXT_SECONDARY))
                    .truncate(),
            );
        });
}

fn render_media_tile(ui: &mut egui::Ui, icon: &str, label: &str, count: usize) {
    egui::Frame::new()
        .fill(theme::BG_ELEVATED)
        .stroke(egui::Stroke::new(1.0, theme::BORDER_SUBTLE))
        .corner_radius(CornerRadius::same(8))
        .inner_margin(Margin::symmetric(10, 7))
        .show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.horizontal(|ui| {
                ui.label(RichText::new(icon).size(14.0).color(theme::accent_hover()));
                ui.label(
                    RichText::new(count.to_string())
                        .size(13.5)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
            });
            ui.add(
                egui::Label::new(RichText::new(label).size(11.0).color(theme::TEXT_SECONDARY))
                    .truncate(),
            );
        });
}

fn format_bookmark_ts(secs: u64) -> String {
    let h = secs / 3600;
    let m = (secs % 3600) / 60;
    let s = secs % 60;
    if h > 0 {
        format!("{h}:{m:02}:{s:02}")
    } else {
        format!("{m:02}:{s:02}")
    }
}

fn format_relative_bookmark_time(created_at: u64, now: u64, lang: AppLanguage) -> String {
    if created_at == 0 {
        return t(lang, "bm.just_now");
    }
    let diff = now.saturating_sub(created_at);
    if diff < 60 {
        t(lang, "bm.just_now")
    } else if diff < 3600 {
        let m = (diff / 60).max(1);
        match lang {
            AppLanguage::Arabic => ui_text(lang, &format!("منذ {} دقيقة", ltr_iso(&m.to_string()))),
            AppLanguage::English => format!("{m}m ago"),
        }
    } else if diff < 86_400 {
        let h = (diff / 3600).max(1);
        match lang {
            AppLanguage::Arabic => ui_text(lang, &format!("منذ {} ساعة", ltr_iso(&h.to_string()))),
            AppLanguage::English => format!("{h}h ago"),
        }
    } else {
        let d = (diff / 86_400).max(1);
        match lang {
            AppLanguage::Arabic => ui_text(lang, &format!("منذ {} يوم", ltr_iso(&d.to_string()))),
            AppLanguage::English => format!("{d}d ago"),
        }
    }
}

pub fn render_bookmarks_showcase(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let now = crate::history::unix_now();

    let mut unique_titles: Vec<(String, String)> = Vec::new();
    for bm in &app.bookmarks {
        if !unique_titles.iter().any(|(id, _)| id == &bm.media_id) {
            unique_titles.push((bm.media_id.clone(), bm.title.clone()));
        }
    }
    if let Some(ref f) = app.bookmark_filter_media {
        if !unique_titles.iter().any(|(id, _)| id == f) {
            app.bookmark_filter_media = None;
        }
    }

    let filtered: Vec<_> = app
        .bookmarks
        .iter()
        .filter(|bm| {
            app.bookmark_filter_media
                .as_ref()
                .is_none_or(|f| &bm.media_id == f)
        })
        .cloned()
        .collect();

    let mut jump_bookmark = None;
    let mut edit_bookmark = None;
    let mut delete_bookmark_id: Option<String> = None;

    theme::surface_card().show(ui, |ui| {
        ui.horizontal(|ui| {
            let draw_title = |ui: &mut egui::Ui| {
                ui.horizontal(|ui| {
                    if !rtl {
                        ui.label(
                            RichText::new(icons::BOOKMARK_SIMPLE)
                                .size(17.0)
                                .color(theme::accent_hover()),
                        );
                    }
                    ui.label(
                        RichText::new(t(lang, "bm.saved_moments"))
                            .size(16.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    if rtl {
                        ui.label(
                            RichText::new(icons::BOOKMARK_SIMPLE)
                                .size(17.0)
                                .color(theme::accent_hover()),
                        );
                    }
                    if !app.bookmarks.is_empty() {
                        theme::pill_badge(
                            ui,
                            &app.bookmarks.len().to_string(),
                            theme::on_accent(),
                            theme::accent(),
                        );
                    }
                });
            };
            let mut draw_expand = |ui: &mut egui::Ui| {
                if filtered.len() > 3 {
                    let lbl = if app.bookmarks_show_all {
                        t(lang, "bm.show_less")
                    } else {
                        t(lang, "bm.view_all")
                    };
                    if ui
                        .add(theme::secondary_button(lbl).min_size(Vec2::new(0.0, 26.0)))
                        .clicked()
                    {
                        app.bookmarks_show_all = !app.bookmarks_show_all;
                    }
                }
            };
            if rtl {
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    draw_title(ui);
                    ui.with_layout(egui::Layout::left_to_right(egui::Align::Center), |ui| {
                        draw_expand(ui);
                    });
                });
            } else {
                draw_title(ui);
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    draw_expand(ui);
                });
            }
        });

        ui.add_space(6.0);

        if app.bookmarks.is_empty() {
            ui.label(
                RichText::new(t(lang, "bm.empty"))
                    .size(12.5)
                    .color(theme::TEXT_SECONDARY),
            );
            return;
        }

        if unique_titles.len() > 1 {
            ui.horizontal_wrapped(|ui| {
                ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                let all_sel = app.bookmark_filter_media.is_none();
                let all_btn = if all_sel {
                    theme::primary_button(t(lang, "bm.all_titles"))
                } else {
                    theme::secondary_button(t(lang, "bm.all_titles"))
                };
                if ui.add(all_btn.min_size(Vec2::new(0.0, 26.0))).clicked() {
                    app.bookmark_filter_media = None;
                }
                for (mid, mtitle) in &unique_titles {
                    let selected = app.bookmark_filter_media.as_ref() == Some(mid);
                    let lbl = shape_for_egui(mtitle);
                    let btn = if selected {
                        theme::primary_button(lbl)
                    } else {
                        theme::secondary_button(lbl)
                    };
                    if ui.add(btn.min_size(Vec2::new(0.0, 26.0))).clicked() {
                        app.bookmark_filter_media = if selected { None } else { Some(mid.clone()) };
                    }
                }
            });
            ui.add_space(8.0);
        }

        let display_slice: Vec<_> = if app.bookmarks_show_all {
            filtered.clone()
        } else {
            filtered.iter().take(6).cloned().collect()
        };

        let avail = ui.available_width().max(260.0);
        let cols = ((avail + 12.0) / 252.0).floor().clamp(1.0, 3.0) as usize;
        let card_w = ((avail - (cols.saturating_sub(1) as f32) * 10.0) / (cols as f32)).max(210.0);

        egui::Grid::new("profile_bookmarks_grid")
            .num_columns(cols)
            .spacing(Vec2::new(10.0, 10.0))
            .show(ui, |ui| {
                for (idx, bm) in display_slice.iter().enumerate() {
                    egui::Frame::new()
                        .fill(theme::BG_ELEVATED)
                        .stroke(egui::Stroke::new(1.0, theme::BORDER_SUBTLE))
                        .corner_radius(CornerRadius::same(10))
                        .inner_margin(Margin::same(10))
                        .show(ui, |ui| {
                            ui.set_width(card_w - 22.0);
                            let ts_txt = format_bookmark_ts(bm.timestamp_sec);
                            let rel_txt = format_relative_bookmark_time(bm.created_at, now, lang);
                            let poster_key = if !bm.anime_id.is_empty() {
                                bm.anime_id.clone()
                            } else {
                                bm.media_id.trim_start_matches("al:").to_string()
                            };

                            // Local captured frame thumbnail (loaded on demand) or poster
                            let thumb_file = crate::accounts::bookmark_thumb_path(&bm.id);
                            let local_tex_id = if thumb_file.is_file() {
                                if !app.bookmark_thumb_textures.contains_key(&bm.id) {
                                    if let Ok(bytes) = std::fs::read(&thumb_file) {
                                        if let Some(img) = crate::posters::decode_poster_color_image(&bytes) {
                                            let h = ctx.load_texture(
                                                format!("bm_thumb_{}", bm.id),
                                                img,
                                                egui::TextureOptions::LINEAR,
                                            );
                                            app.bookmark_thumb_textures.insert(bm.id.clone(), h);
                                        }
                                    }
                                }
                                app.bookmark_thumb_textures.get(&bm.id).map(|h| h.id())
                            } else {
                                None
                            };

                            let card_inner_w = ui.available_width().max(180.0);
                            if let Some(tid) = local_tex_id {
                                let img_h = (card_inner_w * 9.0 / 16.0).clamp(90.0, 128.0);
                                let resp = ui.add(
                                    egui::Image::from_texture(egui::load::SizedTexture::new(
                                        tid,
                                        Vec2::new(card_inner_w, img_h),
                                    ))
                                    .corner_radius(CornerRadius::same(7))
                                    .sense(Sense::click()),
                                );
                                if resp.clicked() {
                                    jump_bookmark = Some(bm.clone());
                                }
                            } else {
                                ui.horizontal(|ui| {
                                    let _ = draw_poster_2_3(
                                        ui,
                                        &app.posters.textures,
                                        &poster_key,
                                        &bm.title,
                                        44.0,
                                        None,
                                        Sense::click(),
                                    );
                                    ui.vertical(|ui| {
                                        theme::pill_badge(ui, &ts_txt, theme::on_accent(), theme::accent());
                                        if !bm.episode_label.is_empty() {
                                            ui.label(
                                                RichText::new(shape_for_egui(&bm.episode_label))
                                                    .size(11.5)
                                                    .color(theme::TEXT_SECONDARY),
                                            );
                                        }
                                    });
                                });
                            }

                            ui.add_space(5.0);
                            ui.horizontal(|ui| {
                                if local_tex_id.is_some() {
                                    theme::pill_badge(ui, &ts_txt, theme::on_accent(), theme::accent());
                                }
                                let title_lbl = ui.add(
                                    egui::Label::new(
                                        RichText::new(shape_for_egui(&bm.title))
                                            .size(13.0)
                                            .strong()
                                            .color(theme::TEXT_PRIMARY),
                                    )
                                    .truncate()
                                    .sense(Sense::click()),
                                );
                                if title_lbl.clicked() {
                                    jump_bookmark = Some(bm.clone());
                                }
                            });

                            if local_tex_id.is_some() && !bm.episode_label.is_empty() {
                                ui.label(
                                    RichText::new(shape_for_egui(&bm.episode_label))
                                        .size(11.0)
                                        .color(theme::TEXT_SECONDARY),
                                );
                            }

                            if !bm.note.trim().is_empty() {
                                ui.label(
                                    RichText::new(format!("“{}”", shape_for_egui(&bm.note)))
                                        .size(11.5)
                                        .italics()
                                        .color(theme::accent_hover()),
                                );
                            }

                            ui.add_space(4.0);
                            ui.horizontal(|ui| {
                                ui.label(
                                    RichText::new(rel_txt)
                                        .size(10.5)
                                        .color(theme::TEXT_MUTED),
                                );
                                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                    if ui
                                        .add(
                                            theme::secondary_button(icons::TRASH.to_string())
                                                .min_size(Vec2::new(26.0, 24.0)),
                                        )
                                        .clicked()
                                    {
                                        delete_bookmark_id = Some(bm.id.clone());
                                    }
                                    if ui
                                        .add(
                                            theme::secondary_button("✎")
                                                .min_size(Vec2::new(26.0, 24.0)),
                                        )
                                        .clicked()
                                    {
                                        edit_bookmark = Some(bm.clone());
                                    }
                                    if ui
                                        .add(
                                            theme::primary_button(icons::PLAY.to_string())
                                                .min_size(Vec2::new(28.0, 24.0)),
                                        )
                                        .clicked()
                                    {
                                        jump_bookmark = Some(bm.clone());
                                    }
                                });
                            });
                        });

                    if (idx + 1) % cols == 0 {
                        ui.end_row();
                    }
                }
            });
    });

    if let Some(bm) = jump_bookmark {
        app.play_bookmark(bm, ctx.clone());
    }
    if let Some(bm) = edit_bookmark {
        app.open_edit_bookmark_modal(bm);
    }
    if let Some(id) = delete_bookmark_id {
        app.delete_bookmark(&id);
    }
}
