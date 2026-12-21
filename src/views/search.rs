use crate::arabic_text::shape_for_egui;
use crate::discovery::{
    AnimeFormatFilter, MediaStatusFilter, MinRatingFilter, SearchSort, YearFilter,
    genre_label_raw, genres_for_media_filter, normalize_genre_key,
};
use crate::i18n::{
    AppLanguage, icon_label, localize_list_name, ltr_iso, t, t_raw, ui_text,
};
use crate::models::{AnimeSearchResult, DiscoveryCategory, DiscoveryFeed, MediaFilter, MediaKind};
use crate::posters::{draw_poster_2_3, draw_poster_2_3_in_rect};
use crate::theme;
use crate::ui::EmaApp;
use crate::views::deck::{self, DeckCardParams, lerp_color};
use egui::{
    Align2, Color32, CornerRadius, FontId, Margin, Pos2, Rect, RichText, Sense, Stroke,
    StrokeKind, UiBuilder, Vec2,
};
use egui_phosphor::regular as icons;
use std::collections::HashSet;

// unused helper removed

fn media_filter_raw_label(lang: AppLanguage, filter: MediaFilter) -> &'static str {
    match filter {
        MediaFilter::All => t_raw(lang, "media.all"),
        MediaFilter::Anime => t_raw(lang, "media.anime"),
        MediaFilter::Movie => t_raw(lang, "media.movies"),
        MediaFilter::Series => t_raw(lang, "media.series"),
    }
}

fn media_filter_label(lang: AppLanguage, filter: MediaFilter) -> String {
    ui_text(lang, media_filter_raw_label(lang, filter))
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct MediaFilterCounts {
    pub all: usize,
    pub anime: usize,
    pub movie: usize,
    pub series: usize,
}

impl MediaFilterCounts {
    pub fn from_items<'a, F>(ids: impl IntoIterator<Item = &'a str>, mut resolve: F) -> Self
    where
        F: FnMut(&str) -> MediaKind,
    {
        let mut counts = Self::default();
        for id in ids {
            counts.all += 1;
            match resolve(id) {
                MediaKind::Anime => counts.anime += 1,
                MediaKind::Movie => counts.movie += 1,
                MediaKind::Series => counts.series += 1,
            }
        }
        counts
    }

    pub fn for_filter(&self, filter: MediaFilter) -> usize {
        match filter {
            MediaFilter::All => self.all,
            MediaFilter::Anime => self.anime,
            MediaFilter::Movie => self.movie,
            MediaFilter::Series => self.series,
        }
    }
}

pub fn render_media_filter_pills(
    ui: &mut egui::Ui,
    lang: AppLanguage,
    rtl: bool,
    ctx: &egui::Context,
    selected: &mut MediaFilter,
    counts: Option<MediaFilterCounts>,
) {
    let filters_ordered: Vec<MediaFilter> = if rtl {
        MediaFilter::all().iter().copied().rev().collect()
    } else {
        MediaFilter::all().to_vec()
    };
    ui.horizontal_wrapped(|ui| {
        ui.spacing_mut().item_spacing = Vec2::new(8.0, 6.0);
        for f in filters_ordered {
            let is_selected = *selected == f;
            let text = match counts {
                Some(c) => {
                    let count_val = c.for_filter(f);
                    if rtl {
                        ui_text(
                            lang,
                            &format!(
                                "{} ({})",
                                media_filter_raw_label(lang, f),
                                ltr_iso(&count_val.to_string())
                            ),
                        )
                    } else {
                        format!("{} ({count_val})", media_filter_raw_label(lang, f))
                    }
                }
                None => media_filter_label(lang, f),
            };
            let btn = egui::Button::new(
                RichText::new(text)
                    .size(12.5)
                    .strong()
                    .color(if is_selected {
                        theme::on_accent()
                    } else {
                        theme::TEXT_SECONDARY
                    }),
            )
            .fill(if is_selected {
                theme::accent()
            } else {
                theme::glass_card_fill()
            })
            .stroke(Stroke::new(
                1.0,
                if is_selected {
                    theme::accent_hover()
                } else {
                    theme::glass_border_subtle()
                },
            ))
            .corner_radius(CornerRadius::same(theme::RADIUS_MD))
            .min_size(Vec2::new(66.0, 28.0));
            let resp = ui.add(btn);
            if resp.hovered() {
                ctx.set_cursor_icon(egui::CursorIcon::PointingHand);
            }
            if resp.clicked() && !is_selected {
                *selected = f;
            }
        }
    });
}

fn sort_label(lang: AppLanguage, sort: SearchSort) -> String {
    match sort {
        SearchSort::MostPopular => t(lang, "filter.sort_popular"),
        SearchSort::TopRated => t(lang, "filter.sort_top_rated"),
        SearchSort::Newest => t(lang, "filter.sort_newest"),
        SearchSort::Relevance => t(lang, "filter.sort_relevance"),
    }
}

fn status_filter_label(lang: AppLanguage, st: MediaStatusFilter) -> String {
    match st {
        MediaStatusFilter::Any => t(lang, "filter.year_any"),
        MediaStatusFilter::Ongoing => t(lang, "filter.status_ongoing"),
        MediaStatusFilter::Completed => t(lang, "filter.status_completed"),
    }
}

fn anime_format_label(lang: AppLanguage, fmt: AnimeFormatFilter) -> String {
    match fmt {
        AnimeFormatFilter::Any => t(lang, "filter.year_any"),
        AnimeFormatFilter::Tv => t(lang, "filter.fmt_tv"),
        AnimeFormatFilter::Ova => t(lang, "filter.fmt_ova"),
        AnimeFormatFilter::Ona => t(lang, "filter.fmt_ona"),
        AnimeFormatFilter::Special => t(lang, "filter.fmt_special"),
        AnimeFormatFilter::ExcludeOva => t(lang, "filter.fmt_exclude_ova"),
    }
}

fn combined_all_discovery_feed(app: &EmaApp) -> DiscoveryFeed {
    let feeds: Vec<&DiscoveryFeed> = [MediaKind::Anime, MediaKind::Movie, MediaKind::Series]
        .iter()
        .filter_map(|k| app.discovery_feeds.get(k))
        .collect();
    let interleave = |pick: fn(&DiscoveryFeed) -> &[AnimeSearchResult]| -> Vec<AnimeSearchResult> {
        let mut out = Vec::new();
        let mut seen = HashSet::new();
        let max_len = feeds.iter().map(|f| pick(f).len()).max().unwrap_or(0);
        for i in 0..max_len {
            for f in &feeds {
                if let Some(item) = pick(f).get(i) {
                    if seen.insert(item.anilist_id.clone()) {
                        out.push(item.clone());
                    }
                }
            }
        }
        out
    };
    DiscoveryFeed {
        latest_releases: interleave(|f| &f.latest_releases),
        trending: interleave(|f| &f.trending),
        top_rated: interleave(|f| &f.top_rated),
    }
}

fn render_removable_chip(ui: &mut egui::Ui, label: &str, accent: bool) -> bool {
    let fill = if accent {
        theme::accent_subtle()
    } else {
        theme::glass_elevated_fill()
    };
    let stroke = Stroke::new(
        1.0,
        if accent {
            theme::accent()
        } else {
            theme::glass_border_strong()
        },
    );
    let btn = egui::Button::new(
        RichText::new(format!("{label}  {}", icons::X))
            .size(11.5)
            .strong()
            .color(theme::TEXT_PRIMARY),
    )
    .fill(fill)
    .stroke(stroke)
    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
    .min_size(Vec2::new(0.0, 26.0));
    let resp = ui.add(btn);
    if resp.hovered() {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }
    resp.clicked()
}

fn render_filter_toolbar(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let has_query = !app.search_query.trim().is_empty();
    let active_count = app.search_filters.active_filter_count();

    ui.horizontal_wrapped(|ui| {
        ui.spacing_mut().item_spacing = Vec2::new(8.0, 6.0);
        for f in MediaFilter::all() {
            let selected = app.search_filters.media_type == *f;
            let btn = egui::Button::new(
                RichText::new(media_filter_label(lang, *f))
                    .size(12.5)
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
                theme::glass_card_fill()
            })
            .stroke(Stroke::new(
                1.0,
                if selected {
                    theme::accent_hover()
                } else {
                    theme::glass_border_subtle()
                },
            ))
            .corner_radius(CornerRadius::same(theme::RADIUS_MD))
            .min_size(Vec2::new(66.0, 28.0));
            let resp = ui.add(btn);
            if resp.hovered() {
                ctx.set_cursor_icon(egui::CursorIcon::PointingHand);
            }
            if resp.clicked() && !selected {
                app.search_filters.set_media_type(*f);
                app.media_filter = *f;
                match *f {
                    MediaFilter::Anime => app.discover_kind = MediaKind::Anime,
                    MediaFilter::Movie => app.discover_kind = MediaKind::Movie,
                    MediaFilter::Series => app.discover_kind = MediaKind::Series,
                    MediaFilter::All => {}
                }
                if !has_query && !app.search_filters.has_active_discover_mode() {
                    app.ensure_discovery_loaded(ctx.clone(), false);
                } else {
                    app.schedule_search_or_filter_refresh(ctx.clone());
                }
            }
        }

        ui.add_space(4.0);

        let cur_sort = app.search_filters.effective_sort(has_query);
        let sort_options: &[SearchSort] = if has_query {
            &[
                SearchSort::Relevance,
                SearchSort::MostPopular,
                SearchSort::TopRated,
                SearchSort::Newest,
            ]
        } else {
            &[
                SearchSort::MostPopular,
                SearchSort::TopRated,
                SearchSort::Newest,
            ]
        };
        let sort_display = ui_text(
            lang,
            &format!(
                "{}: {}",
                t_raw(lang, "filter.sort"),
                match cur_sort {
                    SearchSort::MostPopular => t_raw(lang, "filter.sort_popular"),
                    SearchSort::TopRated => t_raw(lang, "filter.sort_top_rated"),
                    SearchSort::Newest => t_raw(lang, "filter.sort_newest"),
                    SearchSort::Relevance => t_raw(lang, "filter.sort_relevance"),
                }
            ),
        );
        egui::ComboBox::from_id_salt("search_filter_sort_combo")
            .selected_text(RichText::new(sort_display).size(12.2).color(theme::TEXT_PRIMARY))
            .show_ui(ui, |ui| {
                for &opt in sort_options {
                    let lbl = sort_label(lang, opt);
                    if ui.selectable_label(cur_sort == opt, lbl).clicked() && cur_sort != opt {
                        app.search_filters.sort = opt;
                        app.schedule_search_or_filter_refresh(ctx.clone());
                    }
                }
            });

        let filter_lbl = if active_count > 0 {
            if rtl {
                ui_text(
                    lang,
                    &format!(
                        "{} {} ({})",
                        icons::SLIDERS_HORIZONTAL,
                        t_raw(lang, "filter.button"),
                        ltr_iso(&active_count.to_string())
                    ),
                )
            } else {
                format!(
                    "{} {} ({active_count})",
                    icons::SLIDERS_HORIZONTAL,
                    t_raw(lang, "filter.button")
                )
            }
        } else {
            icon_label(lang, icons::SLIDERS_HORIZONTAL, t_raw(lang, "filter.button"))
        };
        let filter_btn = egui::Button::new(
            RichText::new(filter_lbl)
                .size(12.5)
                .strong()
                .color(if active_count > 0 || app.search_filter_modal_open {
                    theme::on_accent()
                } else {
                    theme::TEXT_PRIMARY
                }),
        )
        .fill(if active_count > 0 || app.search_filter_modal_open {
            theme::accent()
        } else {
            theme::glass_elevated_fill()
        })
        .stroke(Stroke::new(
            1.0,
            if active_count > 0 || app.search_filter_modal_open {
                theme::accent_hover()
            } else {
                theme::glass_border_strong()
            },
        ))
        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
        .min_size(Vec2::new(76.0, 28.0));
        let filter_resp = ui.add(filter_btn);
        if filter_resp.hovered() {
            ctx.set_cursor_icon(egui::CursorIcon::PointingHand);
        }
        if filter_resp.clicked() {
            app.search_filter_modal_open = !app.search_filter_modal_open;
        }
    });

    if app.search_filters.has_narrowing_filters() {
        ui.add_space(6.0);
        ui.horizontal_wrapped(|ui| {
            ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
            let genres_copy = app.search_filters.genres.clone();
            for g_key in genres_copy {
                let g_lbl = ui_text(lang, &genre_label_raw(lang, &g_key));
                if render_removable_chip(ui, &g_lbl, true) {
                    app.search_filters.remove_genre(&g_key);
                    app.schedule_search_or_filter_refresh(ctx.clone());
                }
            }
            if let Some(yr_tok) = app.search_filters.year.display_token(lang) {
                let yr_lbl = ui_text(
                    lang,
                    &format!("{}: {}", t_raw(lang, "filter.year"), ltr_iso(&yr_tok)),
                );
                if render_removable_chip(ui, &yr_lbl, false) {
                    app.search_filters.year = YearFilter::Any;
                    app.custom_year_input.clear();
                    app.schedule_search_or_filter_refresh(ctx.clone());
                }
            }
            if app.search_filters.supports_status()
                && app.search_filters.status != MediaStatusFilter::Any
            {
                let st_lbl = status_filter_label(lang, app.search_filters.status);
                if render_removable_chip(ui, &st_lbl, false) {
                    app.search_filters.status = MediaStatusFilter::Any;
                    app.schedule_search_or_filter_refresh(ctx.clone());
                }
            }
            if app.search_filters.min_rating != MinRatingFilter::Any {
                let r_lbl = ui_text(
                    lang,
                    &format!(
                        "{} {}",
                        t_raw(lang, "filter.rating"),
                        ltr_iso(app.search_filters.min_rating.chip_label())
                    ),
                );
                if render_removable_chip(ui, &r_lbl, false) {
                    app.search_filters.min_rating = MinRatingFilter::Any;
                    app.schedule_search_or_filter_refresh(ctx.clone());
                }
            }
            if app.search_filters.supports_anime_format()
                && app.search_filters.anime_format != AnimeFormatFilter::Any
            {
                let f_lbl = anime_format_label(lang, app.search_filters.anime_format);
                if render_removable_chip(ui, &f_lbl, true) {
                    app.search_filters.anime_format = AnimeFormatFilter::Any;
                    app.schedule_search_or_filter_refresh(ctx.clone());
                }
            }

            let reset_btn = egui::Button::new(
                RichText::new(icon_label(
                    lang,
                    icons::ARROW_COUNTER_CLOCKWISE,
                    t_raw(lang, "filter.reset_all"),
                ))
                .size(11.5)
                .color(theme::accent_hover()),
            )
            .fill(Color32::TRANSPARENT)
            .stroke(Stroke::new(1.0, theme::accent().linear_multiply(0.6)))
            .corner_radius(CornerRadius::same(theme::RADIUS_MD))
            .min_size(Vec2::new(0.0, 26.0));
            if ui.add(reset_btn).clicked() {
                app.reset_all_search_filters(ctx.clone());
            }
        });
    }
}

fn render_filter_dialog(app: &mut EmaApp, ctx: &egui::Context) {
    if !app.search_filter_modal_open {
        return;
    }
    let lang = app.lang();
    let rtl = app.is_rtl();

    if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
        app.search_filter_modal_open = false;
        return;
    }

    let screen = ctx.input(|i| i.content_rect());
    egui::Area::new(egui::Id::new("search_filter_backdrop"))
        .order(egui::Order::Foreground)
        .fixed_pos(screen.min)
        .show(ctx, |ui| {
            let (rect, resp) = ui.allocate_exact_size(screen.size(), Sense::click());
            ui.painter()
                .rect_filled(rect, CornerRadius::ZERO, Color32::from_rgba_unmultiplied(6, 8, 14, 175));
            if resp.clicked() {
                app.search_filter_modal_open = false;
            }
        });

    let modal_w = (screen.width() - 36.0).clamp(300.0, 560.0);
    let max_scroll_h = (screen.height() - 180.0).clamp(220.0, 480.0);
    let mut close_now = false;
    let mut apply_now = false;

    egui::Area::new(egui::Id::new("search_filter_dialog"))
        .order(egui::Order::Foreground)
        .anchor(Align2::CENTER_CENTER, Vec2::ZERO)
        .show(ctx, |ui| {
            let filter_frame = theme::modal_frame()
                .inner_margin(Margin::same(18))
                .show(ui, |ui| {
                    ui.set_width(modal_w);
                    theme::header_row_dir(
                        ui,
                        rtl,
                        |ui| {
                            ui.label(
                                RichText::new(t(lang, "filter.title"))
                                    .size(17.0)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            );
                        },
                        |ui| {
                            if ui
                                .add(
                                    egui::Button::new(
                                        RichText::new(icons::X).size(14.0).color(theme::TEXT_SECONDARY),
                                    )
                                    .frame(false),
                                )
                                .clicked()
                            {
                                close_now = true;
                            }
                        },
                    );
                    ui.add_space(10.0);

                    egui::ScrollArea::vertical()
                        .id_salt("search_filter_modal_scroll")
                        .max_height(max_scroll_h)
                        .show(ui, |ui| {
                            // 1. Genres
                            ui.label(
                                RichText::new(t(lang, "filter.genres"))
                                    .size(13.0)
                                    .strong()
                                    .color(theme::TEXT_SECONDARY),
                            );
                            ui.add_space(6.0);
                            let avail_genres = genres_for_media_filter(app.search_filters.media_type);
                            ui.horizontal_wrapped(|ui| {
                                ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                for g in avail_genres {
                                    let norm = normalize_genre_key(g.key);
                                    let selected = app.search_filters.genres.contains(&norm);
                                    let lbl = ui_text(
                                        lang,
                                        match lang {
                                            AppLanguage::Arabic => g.label_ar,
                                            AppLanguage::English => g.label_en,
                                        },
                                    );
                                    let btn = egui::Button::new(
                                        RichText::new(lbl)
                                            .size(12.0)
                                            .strong()
                                            .color(if selected {
                                                theme::on_accent()
                                            } else {
                                                theme::TEXT_PRIMARY
                                            }),
                                    )
                                    .fill(if selected {
                                        theme::accent()
                                    } else {
                                        theme::glass_card_fill()
                                    })
                                    .stroke(Stroke::new(
                                        1.0,
                                        if selected {
                                            theme::accent_hover()
                                        } else {
                                            theme::glass_border_subtle()
                                        },
                                    ))
                                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                    .min_size(Vec2::new(0.0, 28.0));
                                    if ui.add(btn).clicked() {
                                        app.search_filters.toggle_genre(&norm);
                                        app.schedule_search_or_filter_refresh(ctx.clone());
                                    }
                                }
                            });

                            ui.add_space(14.0);

                            // 2. Release Year
                            ui.label(
                                RichText::new(t(lang, "filter.year"))
                                    .size(13.0)
                                    .strong()
                                    .color(theme::TEXT_SECONDARY),
                            );
                            ui.add_space(6.0);
                            ui.horizontal_wrapped(|ui| {
                                ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                let presets = [
                                    (YearFilter::Any, t(lang, "filter.year_any")),
                                    (YearFilter::Exact(2026), "2026".to_string()),
                                    (YearFilter::Exact(2025), "2025".to_string()),
                                    (YearFilter::Range(2020, 2024), "2020–2024".to_string()),
                                    (YearFilter::Before(2010), t(lang, "filter.year_before_2010")),
                                ];
                                for (yr_val, lbl) in presets {
                                    let selected = app.search_filters.year == yr_val;
                                    let btn = egui::Button::new(
                                        RichText::new(lbl)
                                            .size(12.0)
                                            .strong()
                                            .color(if selected {
                                                theme::on_accent()
                                            } else {
                                                theme::TEXT_PRIMARY
                                            }),
                                    )
                                    .fill(if selected {
                                        theme::accent()
                                    } else {
                                        theme::glass_card_fill()
                                    })
                                    .stroke(Stroke::new(
                                        1.0,
                                        if selected {
                                            theme::accent_hover()
                                        } else {
                                            theme::glass_border_subtle()
                                        },
                                    ))
                                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                    .min_size(Vec2::new(0.0, 28.0));
                                    if ui.add(btn).clicked() {
                                        app.search_filters.year = yr_val;
                                        if let YearFilter::Exact(y) = yr_val {
                                            app.custom_year_input = y.to_string();
                                        } else {
                                            app.custom_year_input.clear();
                                        }
                                        app.schedule_search_or_filter_refresh(ctx.clone());
                                    }
                                }
                            });
                            ui.add_space(6.0);
                            ui.horizontal(|ui| {
                                let te = ui.add_sized(
                                    [150.0, 28.0],
                                    egui::TextEdit::singleline(&mut app.custom_year_input)
                                        .hint_text(t(lang, "filter.year_custom_hint")),
                                );
                                if te.changed() {
                                    app.custom_year_input
                                        .retain(|c| c.is_ascii_digit());
                                    if app.custom_year_input.len() > 4 {
                                        app.custom_year_input.truncate(4);
                                    }
                                    if app.custom_year_input.is_empty() {
                                        app.search_filters.year = YearFilter::Any;
                                        app.schedule_search_or_filter_refresh(ctx.clone());
                                    } else if app.custom_year_input.len() == 4 {
                                        if let Ok(y) = app.custom_year_input.parse::<u32>() {
                                            if (1950..=2030).contains(&y) {
                                                app.search_filters.year = YearFilter::Exact(y);
                                                app.schedule_search_or_filter_refresh(ctx.clone());
                                            }
                                        }
                                    }
                                }
                            });

                            // 3. Status (Anime & Series only)
                            if app.search_filters.supports_status() {
                                ui.add_space(14.0);
                                ui.label(
                                    RichText::new(t(lang, "filter.status"))
                                        .size(13.0)
                                        .strong()
                                        .color(theme::TEXT_SECONDARY),
                                );
                                ui.add_space(6.0);
                                ui.horizontal_wrapped(|ui| {
                                    ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                    for st in [
                                        MediaStatusFilter::Any,
                                        MediaStatusFilter::Ongoing,
                                        MediaStatusFilter::Completed,
                                    ] {
                                        let selected = app.search_filters.status == st;
                                        let btn = egui::Button::new(
                                            RichText::new(status_filter_label(lang, st))
                                                .size(12.0)
                                                .strong()
                                                .color(if selected {
                                                    theme::on_accent()
                                                } else {
                                                    theme::TEXT_PRIMARY
                                                }),
                                        )
                                        .fill(if selected {
                                            theme::accent()
                                        } else {
                                            theme::glass_card_fill()
                                        })
                                        .stroke(Stroke::new(
                                            1.0,
                                            if selected {
                                                theme::accent_hover()
                                            } else {
                                                theme::glass_border_subtle()
                                            },
                                        ))
                                        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                        .min_size(Vec2::new(0.0, 28.0));
                                        if ui.add(btn).clicked() {
                                            app.search_filters.status = st;
                                            app.schedule_search_or_filter_refresh(ctx.clone());
                                        }
                                    }
                                });
                            }

                            ui.add_space(14.0);

                            // 4. Minimum Rating
                            ui.label(
                                RichText::new(t(lang, "filter.rating"))
                                    .size(13.0)
                                    .strong()
                                    .color(theme::TEXT_SECONDARY),
                            );
                            ui.add_space(6.0);
                            ui.horizontal_wrapped(|ui| {
                                ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                for r in [
                                    MinRatingFilter::Any,
                                    MinRatingFilter::SevenPlus,
                                    MinRatingFilter::EightPlus,
                                ] {
                                    let selected = app.search_filters.min_rating == r;
                                    let lbl = match r {
                                        MinRatingFilter::Any => t(lang, "filter.year_any"),
                                        _ => r.chip_label().to_string(),
                                    };
                                    let btn = egui::Button::new(
                                        RichText::new(lbl)
                                            .size(12.0)
                                            .strong()
                                            .color(if selected {
                                                theme::on_accent()
                                            } else {
                                                theme::TEXT_PRIMARY
                                            }),
                                    )
                                    .fill(if selected {
                                        theme::accent()
                                    } else {
                                        theme::glass_card_fill()
                                    })
                                    .stroke(Stroke::new(
                                        1.0,
                                        if selected {
                                            theme::accent_hover()
                                        } else {
                                            theme::glass_border_subtle()
                                        },
                                    ))
                                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                    .min_size(Vec2::new(56.0, 28.0));
                                    if ui.add(btn).clicked() {
                                        app.search_filters.min_rating = r;
                                        app.schedule_search_or_filter_refresh(ctx.clone());
                                    }
                                }
                            });

                            if app.search_filters.supports_anime_format() {
                                ui.add_space(14.0);
                                ui.label(
                                    RichText::new(t(lang, "filter.format"))
                                        .size(13.0)
                                        .strong()
                                        .color(theme::TEXT_SECONDARY),
                                );
                                ui.add_space(6.0);
                                ui.horizontal_wrapped(|ui| {
                                    ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                    for fmt in [
                                        AnimeFormatFilter::Any,
                                        AnimeFormatFilter::Tv,
                                        AnimeFormatFilter::Ova,
                                        AnimeFormatFilter::Ona,
                                        AnimeFormatFilter::Special,
                                        AnimeFormatFilter::ExcludeOva,
                                    ] {
                                        let selected = app.search_filters.anime_format == fmt;
                                        let lbl = anime_format_label(lang, fmt);
                                        let btn = egui::Button::new(
                                            RichText::new(lbl)
                                                .size(12.0)
                                                .strong()
                                                .color(if selected {
                                                    theme::on_accent()
                                                } else {
                                                    theme::TEXT_PRIMARY
                                                }),
                                        )
                                        .fill(if selected {
                                            theme::accent()
                                        } else {
                                            theme::glass_card_fill()
                                        })
                                        .stroke(Stroke::new(
                                            1.0,
                                            if selected {
                                                theme::accent_hover()
                                            } else {
                                                theme::glass_border_subtle()
                                            },
                                        ))
                                        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                        .min_size(Vec2::new(56.0, 28.0));
                                        if ui.add(btn).clicked() {
                                            app.search_filters.anime_format = fmt;
                                            app.schedule_search_or_filter_refresh(ctx.clone());
                                        }
                                    }
                                });
                            }
                        });

                    ui.add_space(14.0);
                    ui.separator();
                    ui.add_space(10.0);

                    theme::header_row_dir(
                        ui,
                        rtl,
                        |ui| {
                            if ui
                                .add(theme::secondary_button(t(lang, "filter.reset_all")))
                                .clicked()
                            {
                                app.reset_all_search_filters(ctx.clone());
                            }
                        },
                        |ui| {
                            if ui
                                .add(theme::primary_button(t(lang, "filter.apply")))
                                .clicked()
                            {
                                apply_now = true;
                            }
                        },
                    );
                });
            crate::liquid_glass::paint_liquid_glass_modal_chrome(
                ui,
                ctx,
                egui::Id::new("search_filter_dialog_chrome"),
                filter_frame.response.rect,
                theme::RADIUS_LG as f32,
            );
        });

    if close_now {
        app.search_filter_modal_open = false;
    } else if apply_now {
        app.search_filter_modal_open = false;
        app.run_search_or_discover_now(ctx.clone(), false);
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
    app: &mut EmaApp,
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
        && !crate::scroll_physics::is_carousel_click_suppressed(ctx)
    {
        app.open_anime_details(item.clone(), None, ctx.clone());
    }
}

fn render_discovery_card_in_rect(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    item: &AnimeSearchResult,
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
        && !crate::scroll_physics::is_carousel_click_suppressed(ctx)
    {
        app.open_anime_details(item.clone(), None, ctx.clone());
    }
}

fn render_discovery_row(
    app: &mut EmaApp,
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
    let card_w = (avail_w * 0.16).clamp(134.0, 174.0).floor();
    let out = crate::scroll_physics::horizontal_momentum_scroll(
        ui,
        ctx,
        ("disc_hscroll", row_id),
        pending_x,
        |ui| {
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
        },
    );
    ui.ctx()
        .data_mut(|d| d.insert_temp(last_x_id, out.state.offset.x));
    ui.add_space(18.0);
}

fn render_prominent_load_more(
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    lang: AppLanguage,
    rtl: bool,
    id_salt: impl std::hash::Hash + std::fmt::Debug,
    loaded_count: usize,
    is_loading: bool,
) -> bool {
    ui.add_space(10.0);
    let avail_w = ui.available_width().max(220.0);
    let btn_w = (avail_w * 0.54)
        .clamp(280.0, 460.0)
        .min((avail_w - 16.0).max(200.0));
    let btn_h = 50.0_f32;
    let mut clicked = false;

    ui.vertical_centered(|ui| {
        let count_caption = if rtl {
            ui_text(
                lang,
                &format!(
                    "{} {} {}",
                    t_raw(lang, "search.showing_items"),
                    ltr_iso(&loaded_count.to_string()),
                    t_raw(lang, "search.items_unit")
                ),
            )
        } else {
            format!(
                "{} {loaded_count} {}",
                t_raw(lang, "search.showing_items"),
                t_raw(lang, "search.items_unit")
            )
        };
        ui.label(
            RichText::new(count_caption)
                .size(12.0)
                .color(theme::TEXT_SECONDARY),
        );
        ui.add_space(8.0);

        let sense = if is_loading {
            Sense::hover()
        } else {
            Sense::click()
        };
        let (rect, resp) = ui.allocate_exact_size(Vec2::new(btn_w, btn_h), sense);
        if !is_loading && resp.hovered() {
            ctx.set_cursor_icon(egui::CursorIcon::PointingHand);
        }

        let btn_id = ui.make_persistent_id(("prominent_load_more", id_salt));
        let hov_t = crate::liquid_glass::spring_animate(
            ctx,
            btn_id.with("hov"),
            if !is_loading && resp.hovered() { 1.0 } else { 0.0 },
            360.0,
            0.78,
        );
        let press_s = crate::liquid_glass::spring_animate(
            ctx,
            btn_id.with("press"),
            if !is_loading && resp.is_pointer_button_down_on() {
                0.975
            } else {
                1.0
            },
            460.0,
            0.72,
        );

        let lift_y = if is_loading { 0.0 } else { -2.5 * hov_t };
        let draw_rect = Rect::from_center_size(
            rect.center() + Vec2::new(0.0, lift_y),
            rect.size() * press_s,
        );
        let radius = theme::RADIUS_LG;
        let corner = CornerRadius::same(radius);
        let glass = theme::is_liquid_glass();

        let glow_base = theme::accent_hover();
        let glow_alpha = if is_loading {
            let pulse = (ctx.input(|i| i.time) as f32 * 3.0).sin() * 0.5 + 0.5;
            (22.0 + 18.0 * pulse).round() as u8
        } else {
            (26.0 + 46.0 * hov_t).round() as u8
        };
        ui.painter().rect_filled(
            draw_rect.expand(3.0 + 3.0 * hov_t),
            CornerRadius::same(radius + 2),
            Color32::from_rgba_unmultiplied(
                glow_base.r(),
                glow_base.g(),
                glow_base.b(),
                glow_alpha,
            ),
        );

        if is_loading {
            let fill = if glass {
                theme::glass_elevated_fill()
            } else {
                theme::BG_ELEVATED
            };
            ui.painter().rect_filled(draw_rect, corner, fill);
            if glass {
                theme::paint_glass_sheen_alpha(
                    ui.painter(),
                    draw_rect,
                    radius as f32,
                    true,
                    0.55,
                );
            }
            ui.painter().rect_stroke(
                draw_rect,
                corner,
                Stroke::new(1.4, theme::accent()),
                StrokeKind::Inside,
            );

            let label = if rtl {
                ui_text(
                    lang,
                    &format!(
                        "{} ({} {})",
                        t_raw(lang, "search.loading_more_batch"),
                        ltr_iso(&loaded_count.to_string()),
                        t_raw(lang, "search.items_unit")
                    ),
                )
            } else {
                format!(
                    "{} ({loaded_count} {})",
                    t_raw(lang, "search.loading_more_batch"),
                    t_raw(lang, "search.loaded_unit")
                )
            };
            let galley = ui.painter().layout_no_wrap(
                label,
                FontId::proportional(14.5),
                theme::TEXT_PRIMARY,
            );
            let spinner_r = 8.0_f32;
            let gap = 10.0_f32;
            let total_w = spinner_r * 2.0 + gap + galley.size().x;
            let start_x = draw_rect.center().x - total_w * 0.5;
            let spinner_center = Pos2::new(start_x + spinner_r, draw_rect.center().y);
            ui.painter().circle_stroke(
                spinner_center,
                spinner_r,
                Stroke::new(2.0, theme::glass_border_subtle()),
            );
            let time_s = ctx.input(|i| i.time) as f32;
            let base_angle = time_s * 6.5;
            let arc_steps = 14;
            let arc_span = std::f32::consts::TAU * 0.68;
            let pts: Vec<Pos2> = (0..=arc_steps)
                .map(|s| {
                    let a = base_angle + (s as f32 / arc_steps as f32) * arc_span;
                    Pos2::new(
                        spinner_center.x + a.cos() * spinner_r,
                        spinner_center.y + a.sin() * spinner_r,
                    )
                })
                .collect();
            ui.painter()
                .line(pts, Stroke::new(2.2, theme::accent_hover()));
            let text_pos = Pos2::new(
                start_x + spinner_r * 2.0 + gap,
                draw_rect.center().y - galley.size().y * 0.5,
            );
            ui.painter()
                .galley(text_pos, galley, theme::TEXT_PRIMARY);
            ctx.request_repaint();
        } else {
            let base_fill = lerp_color(theme::accent(), theme::accent_hover(), hov_t);
            let fill = if glass {
                Color32::from_rgba_unmultiplied(
                    base_fill.r(),
                    base_fill.g(),
                    base_fill.b(),
                    235,
                )
            } else {
                base_fill
            };
            ui.painter().rect_filled(draw_rect, corner, fill);
            if glass {
                theme::paint_glass_sheen_alpha(
                    ui.painter(),
                    draw_rect,
                    radius as f32,
                    true,
                    0.75 + 0.20 * hov_t,
                );
            }
            ui.painter().rect_stroke(
                draw_rect,
                corner,
                Stroke::new(1.5, theme::accent_hover()),
                StrokeKind::Inside,
            );
            let label = icon_label(
                lang,
                icons::PLUS_CIRCLE,
                t_raw(lang, "search.load_more_batch"),
            );
            let galley = ui.painter().layout_no_wrap(
                label,
                FontId::proportional(15.0),
                theme::on_accent(),
            );
            let text_pos = Pos2::new(
                draw_rect.center().x - galley.size().x * 0.5,
                draw_rect.center().y - galley.size().y * 0.5,
            );
            ui.painter().galley(text_pos, galley, theme::on_accent());
            if resp.clicked() {
                clicked = true;
            }
        }
    });

    clicked
}

fn render_expanded_category(
    app: &mut EmaApp,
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
    let draw_refresh = |ui: &mut egui::Ui, app: &mut EmaApp| {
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
            if !is_loading {
                if let Some(err) = cat_err {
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
                } else if has_more
                    && render_prominent_load_more(
                        ui,
                        ctx,
                        lang,
                        rtl,
                        ("cat_load_more", category),
                        items.len(),
                        false,
                    )
                {
                    app.load_more_discovery_category(category, ctx.clone());
                }
            } else if render_prominent_load_more(
                ui,
                ctx,
                lang,
                rtl,
                ("cat_load_more", category),
                items.len(),
                true,
            ) {
                app.load_more_discovery_category(category, ctx.clone());
            }
            ui.add_space(12.0);
        });
}

pub fn render(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let query_trimmed = app.search_query.trim().to_string();
    let use_filtered_grid =
        !query_trimmed.is_empty() || app.search_filters.has_active_discover_mode();

    if !use_filtered_grid {
        let kind = match app.search_filters.media_type {
            MediaFilter::All => app.discover_kind,
            MediaFilter::Anime => MediaKind::Anime,
            MediaFilter::Movie => MediaKind::Movie,
            MediaFilter::Series => MediaKind::Series,
        };
        let is_all_mode = app.search_filters.media_type == MediaFilter::All;
        let has_feed = if is_all_mode {
            app.discovery_feeds.contains_key(&MediaKind::Anime)
                || app.discovery_feeds.contains_key(&MediaKind::Movie)
                || app.discovery_feeds.contains_key(&MediaKind::Series)
        } else {
            app.discovery_feeds.contains_key(&kind)
        };
        let is_loading = if is_all_mode {
            !app.discovery_loading_kinds.is_empty()
        } else {
            app.discovery_loading_kinds.contains(&kind)
        };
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
        render_filter_toolbar(app, ui, ctx);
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
            render_filter_dialog(app, ctx);
            return;
        }

        if let Some(err) = feed_err {
            if !has_feed {
                egui::Frame::NONE
                    .fill(theme::BG_SURFACE)
                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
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
                render_filter_dialog(app, ctx);
                return;
            }
        }

        let feed_opt = if is_all_mode {
            let combined = combined_all_discovery_feed(app);
            if combined.latest_releases.is_empty()
                && combined.trending.is_empty()
                && combined.top_rated.is_empty()
            {
                None
            } else {
                Some(combined)
            }
        } else {
            app.discovery_feeds.get(&kind).cloned()
        };

        if let Some(feed) = feed_opt {
            egui::ScrollArea::vertical()
                .id_salt(("search_discovery_vscroll", app.search_filters.media_type))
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
        render_filter_dialog(app, ctx);
        return;
    }

    if app.search_opened_from_details
        && !app.search_filter_modal_open
        && !ctx.egui_wants_keyboard_input()
        && ctx.input(|i| i.key_pressed(egui::Key::Escape))
    {
        if app.navigate_back(ctx.clone()) {
            return;
        }
    }

    let filtered_results = app.search_results.clone();

    let is_debouncing = app.pending_filter_debounce.is_some()
        || app
            .last_autocomplete_edit
            .as_ref()
            .is_some_and(|(q, _)| q.trim() == query_trimmed && query_trimmed != app.search_completed_query);
    let is_searching = app.search_in_flight
        || is_debouncing
        || (!query_trimmed.is_empty()
            && app.search_completed_query != query_trimmed
            && app.raw_search_results.is_empty());

    let base_title_raw = if query_trimmed.is_empty() {
        t_raw(lang, "filter.discover_results")
    } else {
        t_raw(lang, "search.results_matching")
    };
    let header_title = if is_searching {
        t(lang, "search.searching")
    } else {
        ui_text(
            lang,
            &format!("{base_title_raw} ({})", filtered_results.len()),
        )
    };

    let mut back_clicked = false;
    theme::header_row_dir(
        ui,
        rtl,
        |ui| {
            if app.search_opened_from_details {
                if ui
                    .add(theme::secondary_button(icon_label(
                        lang,
                        if rtl { icons::ARROW_RIGHT } else { icons::ARROW_LEFT },
                        t_raw(lang, "common.back"),
                    )))
                    .clicked()
                {
                    back_clicked = true;
                }
            }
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
    if back_clicked {
        app.navigate_back(ctx.clone());
        return;
    }
    ui.add_space(6.0);
    render_filter_toolbar(app, ui, ctx);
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
                                    .rect_filled(p_rect, CornerRadius::same(theme::RADIUS_MD), sk_bg);
                                ui.add_space(8.0);
                                let (t_rect, _) = ui.allocate_exact_size(
                                    Vec2::new(card_w * 0.85, 13.0),
                                    Sense::hover(),
                                );
                                ui.painter()
                                    .rect_filled(t_rect, CornerRadius::same(theme::RADIUS_XS), sk_bar);
                                ui.add_space(5.0);
                                let (m_rect, _) = ui.allocate_exact_size(
                                    Vec2::new(card_w * 0.55, 10.0),
                                    Sense::hover(),
                                );
                                ui.painter()
                                    .rect_filled(m_rect, CornerRadius::same(theme::RADIUS_XS), sk_bg);
                            });
                        });
                }
            });
            ui.add_space(12.0);
        }
        render_filter_dialog(app, ctx);
        return;
    }

    if filtered_results.is_empty() {
        theme::surface_card()
            .inner_margin(Margin::same(18))
            .show(ui, |ui| {
                ui.vertical(|ui| {
                    ui.label(
                        RichText::new(t(lang, "filter.no_results"))
                            .size(15.5)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    ui.add_space(4.0);
                    ui.label(
                        RichText::new(t(lang, "search.no_results"))
                            .size(12.5)
                            .color(theme::TEXT_SECONDARY),
                    );
                    if !query_trimmed.is_empty() && app.search_filters.has_narrowing_filters() {
                        ui.add_space(10.0);
                        if ui
                            .add(theme::primary_button(t(
                                lang,
                                "filter.clear_search_title_only",
                            )))
                            .clicked()
                        {
                            app.clear_filters_search_title_only(ctx.clone());
                        }
                    } else if app.search_filters.has_active_discover_mode() {
                        ui.add_space(10.0);
                        if ui
                            .add(theme::secondary_button(t(lang, "filter.reset_all")))
                            .clicked()
                        {
                            app.reset_all_search_filters(ctx.clone());
                        }
                    }
                });
            });
        render_filter_dialog(app, ctx);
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

            if query_trimmed.is_empty() && (app.search_has_more || app.search_loading_more) {
                if render_prominent_load_more(
                    ui,
                    ctx,
                    lang,
                    rtl,
                    "filtered_load_more",
                    results.len(),
                    app.search_loading_more,
                ) {
                    app.load_more_filtered_discover(ctx.clone());
                }
            }
            ui.add_space(18.0);
        });
    render_filter_dialog(app, ctx);
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::resolve_media_kind_for_filter;

    #[test]
    fn media_filter_counts_buckets_accurately() {
        let ids = ["1", "21", "mv_550", "tv_1399", "16498"];
        let counts = MediaFilterCounts::from_items(ids, |id| resolve_media_kind_for_filter(id, None));
        assert_eq!(counts.all, 5);
        assert_eq!(counts.anime, 3);
        assert_eq!(counts.movie, 1);
        assert_eq!(counts.series, 1);
        assert_eq!(counts.for_filter(MediaFilter::All), 5);
        assert_eq!(counts.for_filter(MediaFilter::Anime), 3);
        assert_eq!(counts.for_filter(MediaFilter::Movie), 1);
        assert_eq!(counts.for_filter(MediaFilter::Series), 1);
    }
}
