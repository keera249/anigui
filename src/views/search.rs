use crate::arabic_text::shape_for_egui;
use crate::i18n::{
    AppLanguage, icon_label, localize_list_name, ltr_iso, t, t_raw, ui_text,
};
use crate::models::{AnimeSearchResult, DiscoveryCategory, MediaFilter, MediaKind};
use crate::posters::{draw_poster_2_3, draw_poster_2_3_in_rect};
use crate::theme;
use crate::ui::AniGuiApp;
use crate::views::deck::{self, DeckCardParams, lerp_color};
use egui::{Color32, CornerRadius, Margin, Pos2, Rect, RichText, Sense, Stroke, UiBuilder, Vec2};
use egui_phosphor::regular as icons;

fn media_kind_label(lang: AppLanguage, kind: MediaKind) -> String {
    match kind {
        MediaKind::Anime => t(lang, "media.anime"),
        MediaKind::Movie => t(lang, "media.movies"),
        MediaKind::Series => t(lang, "media.series"),
    }
}

fn media_filter_label(lang: AppLanguage, filter: MediaFilter) -> String {
    match filter {
        MediaFilter::All => t(lang, "media.all"),
        MediaFilter::Anime => t(lang, "media.anime"),
        MediaFilter::Movie => t(lang, "media.movies"),
        MediaFilter::Series => t(lang, "media.series"),
    }
}

fn category_kicker_title(lang: AppLanguage, category: DiscoveryCategory) -> (String, String) {
    match category {
        DiscoveryCategory::LatestReleases => (
            t(lang, "search.cat_latest_kicker"),
            t(lang, "search.cat_latest_title"),
        ),
        DiscoveryCategory::Trending => (
            t(lang, "search.cat_trending_kicker"),
            t(lang, "search.cat_trending_title"),
        ),
        DiscoveryCategory::TopRated => (
            t(lang, "search.cat_top_kicker"),
            t(lang, "search.cat_top_title"),
        ),
    }
}

fn render_discovery_card(
    app: &mut AniGuiApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    item: &AnimeSearchResult,
    card_w: f32,
) {
    let lang = app.lang();
    let score_badge = item.score.map(|s| format!("{} {s}%", icons::STAR));
    let status_name = app
        .library
        .status_list_for(&item.anilist_id)
        .map(|l| localize_list_name(lang, &l.id, &l.name));

    let hover_id = ui.make_persistent_id(("disc_card_hover", &item.anilist_id));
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
                    &item.anilist_id,
                    &item.title,
                    card_w,
                    score_badge.as_deref(),
                    Sense::hover(),
                );

                ui.add_space(6.0);
                ui.add(
                    egui::Label::new(
                        RichText::new(shape_for_egui(&item.title))
                            .size(13.5)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    )
                    .truncate(),
                );

                let mut meta_parts = Vec::new();
                if let Some(ref fmt) = item.format {
                    meta_parts.push(fmt.clone());
                }
                if let Some(yr) = item.season_year {
                    meta_parts.push(yr.to_string());
                }
                if !item.is_movie_display() {
                    if let Some(eps) = item.total_episodes {
                        meta_parts.push(format!("{eps} ep{}", if eps == 1 { "" } else { "s" }));
                    }
                }
                if meta_parts.is_empty() {
                    if let Some(ref imdb) = item.imdb_id {
                        meta_parts.push(imdb.clone());
                    } else {
                        meta_parts.push(format!("AL #{}", item.anilist_id));
                    }
                }
                ui.add(
                    egui::Label::new(
                        RichText::new(meta_parts.join(" · "))
                            .size(11.5)
                            .color(theme::TEXT_SECONDARY),
                    )
                    .truncate(),
                );

                ui.add_space(4.0);
                ui.allocate_ui_with_layout(
                    Vec2::new(card_w, 22.0),
                    egui::Layout::left_to_right(egui::Align::Center),
                    |ui| {
                        if let Some(ref st) = status_name {
                            theme::pill_badge(
                                ui,
                                st,
                                theme::accent_hover(),
                                theme::accent_subtle(),
                            );
                        }
                    },
                );
            });
        })
        .response
        .interact(Sense::click());

    let hovered_now = card_resp.hovered();
    ui.ctx().data_mut(|d| d.insert_temp(hover_id, hovered_now));
    if hovered_now {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }
    if card_resp
        .on_hover_text(format!("Open {}", item.title))
        .clicked()
    {
        app.open_anime_details(item.clone(), None, ctx.clone());
    }
}

fn render_discovery_card_in_rect(
    app: &mut AniGuiApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    item: &AnimeSearchResult,
    card_rect: Rect,
    params: DeckCardParams,
) {
    let lang = app.lang();
    let glass = theme::is_liquid_glass();
    let corner_val: u8 = if glass { 12 } else { 8 };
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

    let card_id = ui.make_persistent_id(("disc_deck_card", &item.anilist_id));
    let card_resp = ui.interact(card_rect, card_id, Sense::click());

    let painter = ui.painter_at(card_rect);
    let card_bg = if glass {
        lerp_color(theme::glass_card_fill(), theme::glass_elevated_fill(), focus)
    } else {
        lerp_color(theme::BG_SURFACE, theme::BG_ELEVATED, focus)
    };
    painter.rect_filled(card_rect, card_radius, card_bg);

    let pad = (9.0 * (card_rect.width() / 160.0).clamp(0.84, 1.15)).round();
    let inner_w = (card_rect.width() - pad * 2.0).max(50.0);
    let poster_h = (inner_w * 1.5).round().min((card_rect.height() - 68.0).max(40.0));
    let poster_rect = Rect::from_min_size(
        Pos2::new(card_rect.left() + pad, card_rect.top() + pad),
        Vec2::new(inner_w, poster_h),
    );

    let score_badge = item.score.map(|s| format!("{} {s}%", icons::STAR));
    draw_poster_2_3_in_rect(
        &painter,
        &app.posters.textures,
        &item.anilist_id,
        &item.title,
        poster_rect,
        score_badge.as_deref(),
        was_hovered,
        true,
    );

    let scale_ratio = (card_rect.width() / 160.0).clamp(0.84, 1.15);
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
            RichText::new(shape_for_egui(&item.title))
                .size((13.0 * scale_ratio).clamp(11.5, 14.0))
                .strong()
                .color(theme::TEXT_PRIMARY),
        )
        .truncate(),
    );
    text_y += 19.0;

    let mut meta_parts = Vec::new();
    if let Some(ref fmt) = item.format {
        meta_parts.push(fmt.clone());
    }
    if let Some(yr) = item.season_year {
        meta_parts.push(yr.to_string());
    }
    if !item.is_movie_display() {
        if let Some(eps) = item.total_episodes {
            meta_parts.push(format!("{eps} ep{}", if eps == 1 { "" } else { "s" }));
        }
    }
    if meta_parts.is_empty() {
        if let Some(ref imdb) = item.imdb_id {
            meta_parts.push(imdb.clone());
        } else {
            meta_parts.push(format!("AL #{}", item.anilist_id));
        }
    }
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
            RichText::new(meta_parts.join(" · "))
                .size((11.2 * scale_ratio).clamp(10.0, 12.0))
                .color(theme::TEXT_SECONDARY),
        )
        .truncate(),
    );

    if let Some(st) = app
        .library
        .status_list_for(&item.anilist_id)
        .map(|l| localize_list_name(lang, &l.id, &l.name))
    {
        let pill_rect = Rect::from_min_size(
            Pos2::new(card_rect.left() + pad, text_y + 18.0),
            Vec2::new(inner_w, 20.0),
        );
        let mut pill_ui = ui.new_child(
            UiBuilder::new()
                .max_rect(pill_rect)
                .layout(egui::Layout::left_to_right(egui::Align::Center)),
        );
        theme::pill_badge(&mut pill_ui, &st, theme::accent_hover(), theme::accent_subtle());
    }

    deck::paint_deck_card_overlay(&painter, card_rect, corner_val, focus, params.dim, glass);

    if card_resp.hovered() || was_hovered {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }
    if card_resp
        .on_hover_text(format!("Open {}", item.title))
        .clicked()
    {
        app.open_anime_details(item.clone(), None, ctx.clone());
    }
}

fn render_discovery_row(
    app: &mut AniGuiApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    category: DiscoveryCategory,
    row_id: &str,
    items: &[AnimeSearchResult],
) {
    if items.is_empty() {
        return;
    }

    let lang = app.lang();
    let rtl = app.is_rtl();
    let (kicker, title) = category_kicker_title(lang, category);
    let last_x_id = ui.make_persistent_id(("disc_last_x", row_id));
    let pending_x_id = ui.make_persistent_id(("disc_pending_x", row_id));

    let avail_w = ui.available_width().max(200.0);
    let mut open_all = false;
    let mut draw_scroll_btns = |ui: &mut egui::Ui| {
        let show_all_lbl = if rtl {
            ui_text(lang, &format!("{} {}", icons::CARET_LEFT, t_raw(lang, "search.show_all")))
        } else {
            format!("{} {}", t_raw(lang, "search.show_all"), icons::CARET_RIGHT)
        };
        if ui
            .add(theme::secondary_button(show_all_lbl).min_size(Vec2::new(0.0, 26.0)))
            .clicked()
        {
            open_all = true;
        }
        let cur_x = ui
            .ctx()
            .data(|d| d.get_temp::<f32>(last_x_id))
            .unwrap_or(0.0);
        let mut target_x = None;
        if ui
            .add(
                theme::secondary_button(icons::CARET_RIGHT.to_string())
                    .min_size(Vec2::new(28.0, 26.0)),
            )
            .clicked()
        {
            target_x = Some(cur_x + 360.0);
        }
        if ui
            .add(
                theme::secondary_button(icons::CARET_LEFT.to_string())
                    .min_size(Vec2::new(28.0, 26.0)),
            )
            .clicked()
        {
            target_x = Some((cur_x - 360.0).max(0.0));
        }
        if let Some(nx) = target_x {
            ui.ctx().data_mut(|d| d.insert_temp(pending_x_id, nx));
        }
    };

    if avail_w < 460.0 {
        theme::section_title_dir(ui, rtl, &kicker, &title);
        ui.horizontal(|ui| {
            ui.with_layout(
                if rtl {
                    egui::Layout::left_to_right(egui::Align::Center)
                } else {
                    egui::Layout::right_to_left(egui::Align::Center)
                },
                &mut draw_scroll_btns,
            );
        });
    } else {
        theme::header_row_dir(
            ui,
            rtl,
            |ui| {
                theme::section_title_dir(ui, rtl, &kicker, &title);
            },
            &mut draw_scroll_btns,
        );
    }
    if open_all {
        app.open_discovery_category(category, ctx.clone());
    }
    ui.add_space(8.0);

    let pending_x = ui.ctx().data_mut(|d| {
        let v = d.get_temp::<f32>(pending_x_id);
        if v.is_some() {
            d.remove::<f32>(pending_x_id);
        }
        v
    });
    let mut scroll = egui::ScrollArea::horizontal().id_salt(("disc_hscroll", row_id));
    if let Some(x) = pending_x {
        scroll = scroll.horizontal_scroll_offset(x);
    }
    let card_w = (avail_w * 0.16).clamp(134.0, 174.0).floor();
    let out = scroll.show(ui, |ui| {
        if deck::uses_stacked_deck(items.len()) {
            let deck_w = (card_w + 18.0).clamp(150.0, 184.0);
            let deck_h = (deck_w * 1.5).round() + 72.0;
            deck::render_stacked_deck(
                ui,
                ctx,
                ("disc_deck", row_id, app.discover_kind),
                items.len(),
                deck_w,
                deck_h,
                |ui, i, card_rect, params| {
                    render_discovery_card_in_rect(app, ui, ctx, &items[i], card_rect, params);
                },
            );
        } else {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing = Vec2::new(14.0, 0.0);
                for item in items {
                    render_discovery_card(app, ui, ctx, item, card_w);
                }
            });
        }
    });
    ui.ctx()
        .data_mut(|d| d.insert_temp(last_x_id, out.state.offset.x));
    ui.add_space(18.0);
}

fn render_expanded_category(
    app: &mut AniGuiApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    category: DiscoveryCategory,
    items: &[AnimeSearchResult],
) {
    if !ctx.egui_wants_keyboard_input() && ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
        app.discovery_expanded_category = None;
        return;
    }

    let lang = app.lang();
    let rtl = app.is_rtl();
    let (cat_kicker, cat_title) = category_kicker_title(lang, category);
    let avail_w = ui.available_width().max(200.0);
    let mut go_back = false;
    let mut draw_title = |ui: &mut egui::Ui| {
        if ui
            .add(theme::secondary_button(icon_label(
                lang,
                if rtl { icons::ARROW_RIGHT } else { icons::ARROW_LEFT },
                t_raw(lang, "common.back"),
            )))
            .on_hover_text(t(lang, "search.back_discover"))
            .clicked()
        {
            go_back = true;
        }
        theme::section_title_dir(
            ui,
            rtl,
            &cat_kicker,
            &ui_text(lang, &format!("{cat_title} ({})", items.len())),
        );
    };
    let draw_refresh = |ui: &mut egui::Ui, app: &mut AniGuiApp| {
        if ui
            .add(theme::secondary_button(icon_label(
                lang,
                icons::ARROWS_CLOCKWISE,
                t_raw(lang, "home.refresh"),
            )))
            .clicked()
        {
            app.refresh_discovery_category(category, ctx.clone());
        }
    };

    if avail_w < 520.0 {
        ui.horizontal_wrapped(|ui| draw_title(ui));
        ui.horizontal(|ui| {
            ui.with_layout(
                if rtl {
                    egui::Layout::left_to_right(egui::Align::Center)
                } else {
                    egui::Layout::right_to_left(egui::Align::Center)
                },
                |ui| draw_refresh(ui, app),
            );
        });
    } else {
        theme::header_row_dir(
            ui,
            rtl,
            |ui| draw_title(ui),
            |ui| draw_refresh(ui, app),
        );
    }
    if go_back {
        app.discovery_expanded_category = None;
        return;
    }
    ui.add_space(12.0);

    let kind = app.discover_kind;
    let is_loading = app.discovery_category_loading == Some((kind, category));
    let has_more = app
        .discovery_category_has_more
        .get(&(kind, category))
        .copied()
        .unwrap_or(false);
    let cat_err = app.discovery_category_error.clone();

    if items.is_empty() && is_loading {
        theme::surface_card().show(ui, |ui| {
            ui.horizontal(|ui| {
                ui.spinner();
                ui.label(
                    RichText::new(t(lang, "common.loading"))
                        .color(theme::TEXT_SECONDARY),
                );
            });
        });
        return;
    }

    let (cols, card_w) = theme::responsive_grid_metrics(avail_w, 136.0, 178.0, 22.0, 14.0);
    egui::ScrollArea::vertical()
        .id_salt(("search_discovery_cat_grid", category))
        .show(ui, |ui| {
            for row in items.chunks(cols) {
                ui.horizontal(|ui| {
                    ui.spacing_mut().item_spacing = Vec2::new(14.0, 14.0);
                    let iter: Box<dyn Iterator<Item = _>> = if rtl {
                        Box::new(row.iter().rev())
                    } else {
                        Box::new(row.iter())
                    };
                    for item in iter {
                        render_discovery_card(app, ui, ctx, item, card_w);
                    }
                });
                ui.add_space(12.0);
            }

            ui.add_space(6.0);
            if is_loading {
                ui.horizontal(|ui| {
                    ui.spinner();
                    ui.label(
                        RichText::new(t(lang, "common.loading"))
                            .size(12.5)
                            .color(theme::TEXT_SECONDARY),
                    );
                });
            } else if let Some(err) = cat_err {
                theme::surface_card().show(ui, |ui| {
                    ui.horizontal_wrapped(|ui| {
                        ui.label(
                            RichText::new(err)
                                .color(Color32::from_rgb(252, 165, 165)),
                        );
                        if ui.add(theme::primary_button(t(lang, "dl.retry"))).clicked() {
                            app.load_more_discovery_category(category, ctx.clone());
                        }
                    });
                });
            } else if has_more {
                ui.horizontal(|ui| {
                    if ui
                        .add(theme::primary_button(icon_label(
                            lang,
                            icons::PLUS,
                            t_raw(lang, "search.load_more"),
                        )))
                        .clicked()
                    {
                        app.load_more_discovery_category(category, ctx.clone());
                    }
                });
            }
            ui.add_space(12.0);
        });
}

pub fn render(app: &mut AniGuiApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let query_trimmed = app.search_query.trim().to_string();
    let show_discovery = query_trimmed.is_empty() && app.search_results.is_empty();

    if show_discovery {
        let kind = app.discover_kind;
        let has_feed = app.discovery_feeds.contains_key(&kind);
        let is_loading = app.discovery_loading_kinds.contains(&kind);
        let feed_err = app.discovery_errors.get(&kind).cloned();

        if !has_feed && !is_loading && feed_err.is_none() {
            app.ensure_discovery_loaded(ctx.clone(), false);
        }

        if let Some(cat) = app.discovery_expanded_category {
            let items = app
                .discovery_feeds
                .get(&kind)
                .map(|f| f.items(cat).to_vec())
                .unwrap_or_default();
            render_expanded_category(app, ui, ctx, cat, &items);
            return;
        }

        theme::header_row_dir(
            ui,
            rtl,
            |ui| {
                theme::section_title_dir(ui, rtl, &t(lang, "search.kicker"), &t(lang, "search.title"));
            },
            |ui| {
                if ui
                    .add(theme::secondary_button(icon_label(
                        lang,
                        icons::ARROWS_CLOCKWISE,
                        t_raw(lang, "home.refresh"),
                    )))
                    .clicked()
                {
                    app.ensure_discovery_loaded(ctx.clone(), true);
                }
            },
        );
        ui.add_space(8.0);
        ui.horizontal_wrapped(|ui| {
            for k in [MediaKind::Anime, MediaKind::Movie, MediaKind::Series] {
                let selected = app.discover_kind == k;
                let btn = egui::Button::new(
                    RichText::new(media_kind_label(lang, k))
                        .size(13.0)
                        .strong()
                        .color(if selected { theme::on_accent() } else { theme::TEXT_SECONDARY }),
                )
                .fill(if selected { theme::accent() } else { theme::glass_card_fill() })
                .stroke(Stroke::new(
                    1.0,
                    if selected { theme::accent_hover() } else { theme::glass_border_subtle() },
                ))
                .corner_radius(CornerRadius::same(16))
                .min_size(Vec2::new(82.0, 30.0));
                if ui.add(btn).clicked() && !selected {
                    app.discover_kind = k;
                    app.media_filter = match k {
                        MediaKind::Anime => MediaFilter::Anime,
                        MediaKind::Movie => MediaFilter::Movie,
                        MediaKind::Series => MediaFilter::Series,
                    };
                    app.discovery_expanded_category = None;
                    app.ensure_discovery_loaded(ctx.clone(), false);
                }
            }
        });
        ui.add_space(12.0);

        if is_loading && !has_feed {
            theme::surface_card().show(ui, |ui| {
                ui.horizontal(|ui| {
                    ui.spinner();
                    ui.label(
                        RichText::new(t(lang, "search.loading_feed"))
                            .color(theme::TEXT_SECONDARY),
                    );
                });
            });
            return;
        }

        if let Some(err) = feed_err {
            if !has_feed {
                egui::Frame::NONE
                    .fill(theme::BG_SURFACE)
                    .corner_radius(CornerRadius::same(8))
                    .inner_margin(Margin::same(14))
                    .stroke(Stroke::new(1.0, theme::BORDER_SUBTLE))
                    .show(ui, |ui| {
                        ui.horizontal_wrapped(|ui| {
                            ui.label(
                                RichText::new(err)
                                    .color(Color32::from_rgb(252, 165, 165)),
                            );
                            if ui.add(theme::primary_button(t(lang, "dl.retry"))).clicked() {
                                app.ensure_discovery_loaded(ctx.clone(), true);
                            }
                        });
                    });
                return;
            }
        }

        if let Some(feed) = app.discovery_feeds.get(&kind).cloned() {
            egui::ScrollArea::vertical()
                .id_salt(("search_discovery_vscroll", kind))
                .show(ui, |ui| {
                    render_discovery_row(
                        app,
                        ui,
                        ctx,
                        DiscoveryCategory::LatestReleases,
                        "latest",
                        &feed.latest_releases,
                    );
                    render_discovery_row(
                        app,
                        ui,
                        ctx,
                        DiscoveryCategory::Trending,
                        "trending",
                        &feed.trending,
                    );
                    render_discovery_row(
                        app,
                        ui,
                        ctx,
                        DiscoveryCategory::TopRated,
                        "top_rated",
                        &feed.top_rated,
                    );
                    ui.add_space(18.0);
                });
        }
        return;
    }

    let filtered_results: Vec<AnimeSearchResult> = app
        .search_results
        .iter()
        .filter(|item| app.media_filter.matches(item.inferred_media_kind()))
        .cloned()
        .collect();

    let is_debouncing = app
        .last_autocomplete_edit
        .as_ref()
        .is_some_and(|(q, _)| q.trim() == query_trimmed && query_trimmed != app.search_completed_query);
    let is_searching = !query_trimmed.is_empty()
        && (app.search_in_flight
            || is_debouncing
            || (app.search_completed_query != query_trimmed && app.search_results.is_empty()));

    let header_title = if is_searching {
        t(lang, "search.searching")
    } else {
        ui_text(
            lang,
            &format!("{} ({})", t_raw(lang, "search.results_matching"), filtered_results.len()),
        )
    };

    theme::header_row_dir(
        ui,
        rtl,
        |ui| {
            theme::section_title_dir(
                ui,
                rtl,
                &t(lang, "search.results_kicker"),
                &header_title,
            );
        },
        |ui| {
            if !query_trimmed.is_empty() {
                ui.label(
                    RichText::new(format!("\"{}\"", ltr_iso(&query_trimmed)))
                        .size(12.5)
                        .color(theme::TEXT_SECONDARY),
                );
            }
        },
    );
    ui.add_space(6.0);
    ui.horizontal_wrapped(|ui| {
        for f in MediaFilter::all() {
            let selected = app.media_filter == *f;
            let btn = egui::Button::new(
                RichText::new(media_filter_label(lang, *f))
                    .size(12.5)
                    .strong()
                    .color(if selected { theme::on_accent() } else { theme::TEXT_SECONDARY }),
            )
            .fill(if selected { theme::accent() } else { theme::glass_card_fill() })
            .stroke(Stroke::new(
                1.0,
                if selected { theme::accent_hover() } else { theme::glass_border_subtle() },
            ))
            .corner_radius(CornerRadius::same(16))
            .min_size(Vec2::new(72.0, 28.0));
            if ui.add(btn).clicked() && !selected {
                app.media_filter = *f;
                if !query_trimmed.is_empty() {
                    app.trigger_search(ctx.clone());
                }
            }
        }
    });
    ui.add_space(10.0);

    if is_searching {
        ctx.request_repaint();
        let time_s = ctx.input(|i| i.time) as f32;
        theme::surface_card().show(ui, |ui| {
            ui.horizontal(|ui| {
                ui.label(
                    RichText::new(icons::MAGNIFYING_GLASS)
                        .size(16.0)
                        .color(theme::accent_hover()),
                );
                ui.label(
                    RichText::new(t(lang, "search.searching"))
                        .size(14.5)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                ui.add_space(6.0);
                for dot_i in 0..3 {
                    let phase = (time_s * 5.0 - dot_i as f32 * 0.65).sin() * 0.5 + 0.5;
                    let (dot_rect, _) = ui.allocate_exact_size(Vec2::splat(10.0), Sense::hover());
                    let ac = theme::accent_hover();
                    let alpha = (70.0 + 185.0 * phase).round() as u8;
                    ui.painter().circle_filled(
                        dot_rect.center(),
                        2.5 + 1.5 * phase,
                        Color32::from_rgba_unmultiplied(ac.r(), ac.g(), ac.b(), alpha),
                    );
                }
            });
            ui.add_space(2.0);
            ui.label(
                RichText::new(t(lang, "search.searching_hint"))
                    .size(12.0)
                    .color(theme::TEXT_SECONDARY),
            );
        });
        ui.add_space(12.0);

        let avail_w = ui.available_width().max(200.0);
        let (cols, card_w) = theme::responsive_grid_metrics(avail_w, 136.0, 178.0, 22.0, 14.0);
        let skeleton_count = (cols * 2).max(4).min(8);
        let pulse = (time_s * 2.6).sin() * 0.5 + 0.5;
        let sk_bg = lerp_color(
            theme::glass_card_fill(),
            theme::glass_elevated_fill(),
            0.35 + 0.55 * pulse,
        );
        let sk_bar = lerp_color(theme::BG_ELEVATED, theme::accent_subtle(), 0.25 + 0.45 * pulse);

        for row_idx in 0..skeleton_count.div_ceil(cols) {
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing = Vec2::new(14.0, 14.0);
                let in_row = (skeleton_count - row_idx * cols).min(cols);
                for _ in 0..in_row {
                    theme::surface_card()
                        .inner_margin(Margin::same(10))
                        .show(ui, |ui| {
                            ui.vertical(|ui| {
                                ui.set_width(card_w);
                                let poster_h = (card_w * 1.5).round();
                                let (p_rect, _) = ui.allocate_exact_size(
                                    Vec2::new(card_w, poster_h),
                                    Sense::hover(),
                                );
                                ui.painter()
                                    .rect_filled(p_rect, CornerRadius::same(8), sk_bg);
                                ui.add_space(8.0);
                                let (t_rect, _) = ui.allocate_exact_size(
                                    Vec2::new(card_w * 0.85, 13.0),
                                    Sense::hover(),
                                );
                                ui.painter()
                                    .rect_filled(t_rect, CornerRadius::same(4), sk_bar);
                                ui.add_space(5.0);
                                let (m_rect, _) = ui.allocate_exact_size(
                                    Vec2::new(card_w * 0.55, 10.0),
                                    Sense::hover(),
                                );
                                ui.painter()
                                    .rect_filled(m_rect, CornerRadius::same(4), sk_bg);
                            });
                        });
                }
            });
            ui.add_space(12.0);
        }
        return;
    }

    if filtered_results.is_empty() {
        theme::surface_card().show(ui, |ui| {
            ui.label(
                RichText::new(t(lang, "search.no_results"))
                    .color(theme::TEXT_SECONDARY),
            );
        });
        return;
    }

    let results = filtered_results;
    let avail_w = ui.available_width().max(200.0);
    let (cols, card_w) = theme::responsive_grid_metrics(avail_w, 136.0, 178.0, 22.0, 14.0);

    egui::ScrollArea::vertical()
        .id_salt("search_grid_scroll")
        .show(ui, |ui| {
            for row in results.chunks(cols) {
                ui.horizontal(|ui| {
                    ui.spacing_mut().item_spacing = Vec2::new(14.0, 14.0);
                    let row_iter: Box<dyn Iterator<Item = _>> = if rtl {
                        Box::new(row.iter().rev())
                    } else {
                        Box::new(row.iter())
                    };
                    for item in row_iter {
                        let score_badge = item.score.map(|s| format!("{} {s}%", icons::STAR));
                        let status_name = app
                            .library
                            .status_list_for(&item.anilist_id)
                            .map(|l| localize_list_name(lang, &l.id, &l.name));
                        let col_count = app.library.collections_for(&item.anilist_id).len();

                        theme::surface_card()
                            .inner_margin(Margin::same(10))
                            .show(ui, |ui| {
                                ui.vertical(|ui| {
                                    ui.set_width(card_w);
                                    let resp = draw_poster_2_3(
                                        ui,
                                        &app.posters.textures,
                                        &item.anilist_id,
                                        &item.title,
                                        card_w,
                                        score_badge.as_deref(),
                                        Sense::click(),
                                    );
                                    if resp.clicked() {
                                        app.open_anime_details(item.clone(), None, ctx.clone());
                                    }

                                    ui.add_space(6.0);
                                    ui.add(
                                        egui::Label::new(
                                            RichText::new(shape_for_egui(&item.title))
                                                .size(13.5)
                                                .strong()
                                                .color(theme::TEXT_PRIMARY),
                                        )
                                        .truncate(),
                                    );
                                    let mut meta_parts = Vec::new();
                                    if let Some(ref fmt) = item.format {
                                        meta_parts.push(fmt.clone());
                                    }
                                    if let Some(yr) = item.season_year {
                                        meta_parts.push(yr.to_string());
                                    }
                                    if meta_parts.is_empty() {
                                        meta_parts.push(format!("AL #{}", item.anilist_id));
                                    }
                                    ui.add(
                                        egui::Label::new(
                                            RichText::new(meta_parts.join(" · "))
                                                .size(11.5)
                                                .color(theme::TEXT_SECONDARY),
                                        )
                                        .truncate(),
                                    );

                                    ui.add_space(4.0);
                                    ui.allocate_ui_with_layout(
                                        Vec2::new(card_w, 22.0),
                                        egui::Layout::left_to_right(egui::Align::Center),
                                        |ui| {
                                            if let Some(ref st) = status_name {
                                                theme::pill_badge(
                                                    ui,
                                                    st,
                                                    theme::accent_hover(),
                                                    theme::accent_subtle(),
                                                );
                                            } else if col_count > 0 {
                                                let col_badge = if rtl {
                                                    ui_text(lang, &format!("{col_count} مجموعة"))
                                                } else {
                                                    format!("{col_count} Collection(s)")
                                                };
                                                theme::pill_badge(
                                                    ui,
                                                    &col_badge,
                                                    theme::TEXT_PRIMARY,
                                                    theme::BG_ELEVATED,
                                                );
                                            }
                                        },
                                    );

                                    ui.add_space(6.0);
                                    if ui
                                        .add(
                                            theme::primary_button(icon_label(
                                                lang,
                                                icons::PLAY,
                                                t_raw(lang, "search.open_details"),
                                            ))
                                            .truncate()
                                            .min_size(Vec2::new(card_w, 28.0)),
                                        )
                                        .clicked()
                                    {
                                        app.open_anime_details(item.clone(), None, ctx.clone());
                                    }
                                });
                            });
                    }
                });
                ui.add_space(12.0);
            }
            ui.add_space(18.0);
        });
}
