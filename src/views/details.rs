use crate::arabic_text::shape_for_egui;
use crate::discovery::{genre_label_raw, normalize_genre_key};
use crate::i18n::{
    AppLanguage, icon_label, localize_collection_name, localize_list_name, ltr_iso, t, t_raw,
    ui_text,
};
use crate::models::{
    FranchiseEntry, HistoryEntry, MediaKind, PlayerKind, ResumeInfo, WatchOrderMode,
    compute_next_up_episode, preceding_episodes_in_season,
};
use crate::posters::{cover_crop_uv, draw_poster_2_3};
use crate::theme;
use crate::ui::{EmaApp, NavTab};
use egui::{
    Align2, Color32, CornerRadius, FontId, Margin, Pos2, Rect, RichText, Sense, Stroke, StrokeKind,
    UiBuilder, Vec2,
};
use egui_phosphor::regular as icons;
use regex::Regex;
use std::collections::HashSet;
use std::sync::OnceLock;

const NETFLIX_GREEN: Color32 = Color32::from_rgb(70, 211, 105);
const HERO_BG: Color32 = Color32::from_rgb(16, 17, 23);
const SECTION_BG: Color32 = Color32::from_rgb(15, 16, 22);
const TILE_BG: Color32 = Color32::from_rgb(20, 22, 30);
const TILE_HOVER_BG: Color32 = Color32::from_rgb(31, 35, 48);
const TRACK_BG: Color32 = Color32::from_rgb(56, 58, 68);

fn recap_title_regex() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(r"(?i)\b(recaps?|summar(y|ies)|digest|compilation|soushuuhen|soshuhen|omnibus)\b")
            .expect("valid recap regex")
    })
}

fn is_side_content(entry: &FranchiseEntry) -> bool {
    if let Some(ref fmt) = entry.format {
        let fmt_up = fmt.trim().to_ascii_uppercase();
        if matches!(
            fmt_up.as_str(),
            "OVA" | "ONA" | "SPECIAL" | "TV_SPECIAL" | "MUSIC" | "RECAP"
        ) {
            return true;
        }
    }

    let rel_up = entry
        .relation_type
        .trim()
        .to_ascii_uppercase()
        .replace([' ', '-'], "_");
    if matches!(
        rel_up.as_str(),
        "SUMMARY" | "SIDE_STORY" | "SPIN_OFF" | "OTHER" | "COMPILATION" | "RECAP"
    ) {
        return true;
    }

    let re = recap_title_regex();
    re.is_match(&entry.title)
        || entry.english_title.as_deref().is_some_and(|t| re.is_match(t))
        || entry.romaji_title.as_deref().is_some_and(|t| re.is_match(t))
}

fn sort_franchise_entries(entries: &mut [FranchiseEntry]) {
    let format_rank = |fmt: Option<&str>| -> u8 {
        match fmt.unwrap_or("") {
            "TV" => 0,
            "TV_SHORT" => 1,
            "MOVIE" => 2,
            "OVA" => 3,
            "ONA" => 4,
            "SPECIAL" => 5,
            _ => 6,
        }
    };
    entries.sort_by_key(|e| {
        let (y, m, d) = e.start_date;
        let id_num = e.anilist_id.parse::<u64>().unwrap_or(u64::MAX);
        (
            is_side_content(e),
            y.is_none(),
            y.unwrap_or(9999),
            m.unwrap_or(13),
            d.unwrap_or(32),
            format_rank(e.format.as_deref()),
            id_num,
        )
    });
}

fn localize_wo_format(lang: AppLanguage, fmt: Option<&str>) -> String {
    match fmt.unwrap_or("").trim().to_ascii_uppercase().as_str() {
        "TV" | "TV_SHORT" | "SERIES" => t(lang, "wo.fmt_series"),
        "MOVIE" => t(lang, "wo.fmt_movie"),
        "OVA" | "ONA" => fmt.unwrap_or("OVA").to_ascii_uppercase(),
        "SPECIAL" | "TV_SPECIAL" => t(lang, "wo.fmt_special"),
        "" => String::new(),
        other => other.to_string(),
    }
}

fn localize_wo_relation(lang: AppLanguage, rel: &str) -> String {
    match rel
        .trim()
        .to_ascii_uppercase()
        .replace([' ', '-'], "_")
        .as_str()
    {
        "SIDE_STORY" => t(lang, "wo.rel_side_story"),
        "SPIN_OFF" => t(lang, "wo.rel_spin_off"),
        "SUMMARY" | "RECAP" => t(lang, "wo.rel_summary"),
        "ALTERNATIVE" => t(lang, "wo.rel_alternative"),
        "COMPILATION" => t(lang, "wo.rel_compilation"),
        _ => t(lang, "wo.rel_related"),
    }
}

fn format_franchise_entry_meta(lang: AppLanguage, entry: &FranchiseEntry) -> String {
    let mut parts = Vec::new();
    let fmt_lbl = localize_wo_format(lang, entry.format.as_deref());
    if !fmt_lbl.is_empty() {
        parts.push(fmt_lbl);
    }
    if let Some(yr) = entry.season_year {
        parts.push(yr.to_string());
    }
    if !entry.is_movie_display() {
        if let Some(eps) = entry.total_episodes {
            let unit = t_raw(lang, "details.episodes_unit");
            parts.push(ui_text(lang, &format!("{eps} {unit}")));
        }
    }
    parts.join(" · ")
}

#[allow(clippy::too_many_arguments)]
fn render_watch_order_card(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    current_id: &str,
    entry: &FranchiseEntry,
    order_badge: Option<String>,
    relation_badge: Option<String>,
    is_watched: bool,
    step_num_timeline: Option<(usize, bool, bool)>,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let is_cur = entry.anilist_id == current_id;
    let glass = theme::is_liquid_glass();
    let row_id = ui.make_persistent_id(("det_wo_card", current_id, &entry.anilist_id, order_badge.as_deref()));
    let hover_id = ui.make_persistent_id(("det_wo_card_hover", current_id, &entry.anilist_id, order_badge.as_deref()));
    let was_hovered = ui.ctx().data(|d| d.get_temp::<bool>(hover_id)).unwrap_or(false);

    let bg = if is_cur {
        theme::accent_subtle()
    } else if was_hovered {
        if glass {
            theme::glass_elevated_fill()
        } else {
            Color32::from_rgb(36, 39, 54)
        }
    } else if glass {
        theme::glass_card_fill()
    } else {
        Color32::from_rgb(24, 26, 35)
    };
    let stroke = if is_cur {
        Stroke::new(1.3, theme::accent())
    } else if was_hovered {
        Stroke::new(1.1, theme::glass_border_strong())
    } else {
        Stroke::new(1.0, theme::glass_border_subtle())
    };

    let draw_card_inner = |ui: &mut egui::Ui, app: &mut EmaApp| {
        let frame_resp = egui::Frame::NONE
            .fill(bg)
            .corner_radius(CornerRadius::same(theme::RADIUS_MD))
            .inner_margin(Margin::symmetric(10, 8))
            .stroke(stroke)
            .show(ui, |ui| {
                ui.horizontal(|ui| {
                    if let Some(ref ob) = order_badge {
                        ui.label(
                            RichText::new(format!("{ob}."))
                                .size(12.5)
                                .strong()
                                .color(if is_cur {
                                    theme::accent_hover()
                                } else {
                                    theme::TEXT_MUTED
                                }),
                        );
                        ui.add_space(4.0);
                    }
                    let _ = draw_poster_2_3(
                        ui,
                        &app.posters.textures,
                        &entry.anilist_id,
                        &entry.title,
                        38.0,
                        None,
                        Sense::hover(),
                    );
                    ui.add_space(10.0);
                    ui.vertical(|ui| {
                        ui.label(
                            RichText::new(shape_for_egui(&entry.title))
                                .size(13.5)
                                .strong()
                                .color(Color32::WHITE),
                        );
                        ui.add_space(3.0);
                        ui.horizontal_wrapped(|ui| {
                            ui.spacing_mut().item_spacing = Vec2::new(6.0, 4.0);
                            if let Some(ref rel_b) = relation_badge {
                                theme::pill_badge(
                                    ui,
                                    rel_b,
                                    Color32::from_rgb(216, 180, 254),
                                    Color32::from_rgba_unmultiplied(168, 85, 247, 46),
                                );
                            }
                            let meta_str = format_franchise_entry_meta(lang, entry);
                            if !meta_str.is_empty() {
                                ui.label(
                                    RichText::new(meta_str)
                                        .size(11.5)
                                        .color(theme::TEXT_SECONDARY),
                                );
                            }
                            if is_cur {
                                theme::pill_badge(
                                    ui,
                                    &t(lang, "wo.watching_now"),
                                    theme::on_accent(),
                                    theme::accent(),
                                );
                            }
                            if is_watched {
                                theme::pill_badge(
                                    ui,
                                    &format!("{} {}", icons::CHECK, t_raw(lang, "details.watched")),
                                    Color32::from_rgb(74, 222, 128),
                                    Color32::from_rgba_unmultiplied(34, 197, 94, 34),
                                );
                            }
                        });
                    });
                });
            })
            .response;

        let click_resp = ui.interact(frame_resp.rect, row_id, Sense::click());
        ui.ctx().data_mut(|d| d.insert_temp(hover_id, click_resp.hovered()));
        if click_resp.hovered() {
            ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
        }
        if click_resp.clicked() && !is_cur {
            app.open_anime_details(entry.to_anime_search_result(), None, ctx.clone());
        }
    };

    if let Some((num, conn_top, conn_bot)) = step_num_timeline {
        let mut clicked = false;
        let card_rect_w = (ui.available_width() - 36.0).max(160.0);
        ui.horizontal(|ui| {
            let gutter_w = 28.0_f32;
            let (gutter_rect, _) =
                ui.allocate_exact_size(Vec2::new(gutter_w, 68.0), Sense::hover());
            let cx = gutter_rect.center().x;
            let cy = gutter_rect.center().y;
            let painter = ui.painter();
            let line_col = Color32::from_rgba_unmultiplied(
                theme::accent().r(),
                theme::accent().g(),
                theme::accent().b(),
                110,
            );
            if conn_top {
                painter.line_segment(
                    [Pos2::new(cx, gutter_rect.top() - 4.0), Pos2::new(cx, cy - 12.0)],
                    Stroke::new(2.0, line_col),
                );
            }
            if conn_bot {
                painter.line_segment(
                    [Pos2::new(cx, cy + 12.0), Pos2::new(cx, gutter_rect.bottom() + 4.0)],
                    Stroke::new(2.0, line_col),
                );
            }
            let c_fill = if is_cur {
                theme::accent()
            } else if is_watched {
                Color32::from_rgba_unmultiplied(34, 197, 94, 48)
            } else {
                Color32::from_rgb(26, 29, 40)
            };
            let c_stroke = if is_cur {
                Stroke::new(1.5, theme::accent_hover())
            } else if is_watched {
                Stroke::new(1.3, theme::BADGE_ARABIC)
            } else {
                Stroke::new(1.2, theme::glass_border_strong())
            };
            painter.circle(Pos2::new(cx, cy), 12.0, c_fill, c_stroke);
            painter.text(
                Pos2::new(cx, cy),
                Align2::CENTER_CENTER,
                num.to_string(),
                FontId::proportional(11.5),
                if is_cur {
                    theme::on_accent()
                } else {
                    theme::TEXT_PRIMARY
                },
            );
            ui.vertical(|ui| {
                ui.set_width(card_rect_w);
                draw_card_inner(ui, app);
                let _ = (rtl, &mut clicked);
            });
        });
    } else {
        draw_card_inner(ui, app);
    }
}

fn render_franchise_selector(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    anime: &crate::models::AnimeSearchResult,
) {
    let lang = app.lang();
    let is_loading = app.franchise_loading_id.as_deref() == Some(anime.anilist_id.as_str());
    let graph = app.franchise_cache.get(&anime.anilist_id).cloned();

    if is_loading && graph.as_ref().is_none_or(|g| g.entries.is_empty()) {
        ui.add_space(10.0);
        ui.horizontal(|ui| {
            ui.spinner();
            ui.label(
                RichText::new(t(lang, "details.loading_franchise"))
                    .size(12.0)
                    .color(theme::TEXT_SECONDARY),
            );
        });
        return;
    }

    let Some(graph) = graph else { return };
    if graph.entries.len() <= 1 {
        return;
    }

    let watch_order = crate::posters::build_watch_order(&graph, &anime.anilist_id);
    let completed_ids: HashSet<String> = app
        .library
        .status_lists
        .iter()
        .find(|l| l.id == "completed")
        .map(|l| l.items.iter().cloned().collect())
        .unwrap_or_default();

    let mode_id = ui.make_persistent_id(("det_wo_mode", &anime.anilist_id));
    let side_id = ui.make_persistent_id(("det_wo_side_open", &anime.anilist_id));
    let ova_filter_id = ui.make_persistent_id(("det_wo_ova_filter", &anime.anilist_id));
    let mut order_mode = ui
        .ctx()
        .data(|d| d.get_temp::<WatchOrderMode>(mode_id))
        .unwrap_or(WatchOrderMode::WatchOrder);
    let mut side_open = ui
        .ctx()
        .data(|d| d.get_temp::<bool>(side_id))
        .unwrap_or(false);
    let mut ova_filter_mode = ui
        .ctx()
        .data(|d| d.get_temp::<u8>(ova_filter_id))
        .unwrap_or(0);
    let is_ova_or_special = |e: &crate::models::FranchiseEntry| -> bool {
        let nf = crate::discovery::normalize_anime_format(e.format.as_deref());
        matches!(nf.as_str(), "OVA" | "ONA" | "SPECIAL" | "RECAP" | "MUSIC")
            || crate::posters::is_heuristic_side_entry(e)
    };
    let has_ova_or_side = !watch_order.side_stories.is_empty()
        || watch_order.release_order.iter().any(is_ova_or_special);

    ui.add_space(14.0);
    egui::Frame::NONE
        .fill(if theme::is_liquid_glass() { theme::glass_card_fill() } else { SECTION_BG })
        .corner_radius(CornerRadius::same(theme::RADIUS_LG))
        .inner_margin(Margin::same(16))
        .stroke(Stroke::new(1.0, theme::glass_border_subtle()))
        .show(ui, |ui| {
            theme::header_row_dir(
                ui,
                app.is_rtl(),
                |ui| {
                    ui.label(
                        RichText::new(t(lang, "details.franchise"))
                            .size(18.0)
                            .strong()
                            .color(Color32::WHITE),
                    );
                    theme::pill_badge(
                        ui,
                        &graph.entries.len().to_string(),
                        Color32::WHITE,
                        Color32::from_rgb(38, 40, 50),
                    );
                },
                |ui| {
                    let labels = vec![t(lang, "wo.watch_order"), t(lang, "wo.release_order")];
                    let sel_idx = if order_mode == WatchOrderMode::WatchOrder { 0 } else { 1 };
                    ui.allocate_ui_with_layout(
                        Vec2::new(260.0, 34.0),
                        egui::Layout::left_to_right(egui::Align::Center),
                        |ui| {
                            if let Some(next_idx) = crate::liquid_glass::liquid_glass_segmented_control(
                                ui,
                                mode_id.with("lg_seg"),
                                &labels,
                                sel_idx,
                            ) {
                                order_mode = if next_idx == 0 {
                                    WatchOrderMode::WatchOrder
                                } else {
                                    WatchOrderMode::ReleaseOrder
                                };
                                ui.ctx().data_mut(|d| d.insert_temp(mode_id, order_mode));
                            }
                        },
                    );
                },
            );

            ui.add_space(10.0);
            if has_ova_or_side {
                ui.horizontal_wrapped(|ui| {
                    ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                    for (mode_val, key) in [
                        (0u8, "wo.filter_all"),
                        (1u8, "wo.filter_main"),
                        (2u8, "wo.filter_ovas"),
                    ] {
                        let selected = ova_filter_mode == mode_val;
                        let btn = egui::Button::new(
                            RichText::new(t(lang, key))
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
                        .min_size(Vec2::new(0.0, 26.0));
                        if ui.add(btn).clicked() {
                            ova_filter_mode = mode_val;
                            ui.ctx().data_mut(|d| d.insert_temp(ova_filter_id, mode_val));
                        }
                    }
                });
                ui.add_space(8.0);
            }
            if ova_filter_mode == 2 {
                let mut seen_ova = HashSet::new();
                let mut ova_nodes: Vec<(crate::models::FranchiseEntry, String)> = Vec::new();
                for node in &watch_order.side_stories {
                    if seen_ova.insert(node.entry.anilist_id.clone()) {
                        ova_nodes.push((node.entry.clone(), node.relation_tag.clone()));
                    }
                }
                for entry in &watch_order.release_order {
                    if is_ova_or_special(entry) && seen_ova.insert(entry.anilist_id.clone()) {
                        let tag = if !entry.relation_type.is_empty() {
                            entry.relation_type.clone()
                        } else {
                            entry.format.clone().unwrap_or_default()
                        };
                        ova_nodes.push((entry.clone(), tag));
                    }
                }
                for (entry, rel_tag) in &ova_nodes {
                    let is_watched = entry.anilist_id != anime.anilist_id
                        && completed_ids.contains(&entry.anilist_id);
                    render_watch_order_card(
                        app,
                        ui,
                        ctx,
                        &anime.anilist_id,
                        entry,
                        None,
                        Some(localize_wo_relation(lang, rel_tag)),
                        is_watched,
                        None,
                    );
                    ui.add_space(6.0);
                }
            } else if order_mode == WatchOrderMode::WatchOrder {
                if !watch_order.main_story.is_empty() {
                    ui.horizontal(|ui| {
                        ui.label(
                            RichText::new(t(lang, "wo.main_story"))
                                .size(13.5)
                                .strong()
                                .color(theme::accent_hover()),
                        );
                    });
                    ui.add_space(6.0);
                    let last_i = watch_order.main_story.len().saturating_sub(1);
                    for (idx, node) in watch_order.main_story.iter().enumerate() {
                        let is_watched = node.entry.anilist_id != anime.anilist_id
                            && completed_ids.contains(&node.entry.anilist_id);
                        render_watch_order_card(
                            app,
                            ui,
                            ctx,
                            &anime.anilist_id,
                            &node.entry,
                            None,
                            None,
                            is_watched,
                            Some((node.order_number, idx > 0, idx < last_i)),
                        );
                        if idx < last_i {
                            ui.add_space(4.0);
                        }
                    }
                }

                if ova_filter_mode == 0 && !watch_order.side_stories.is_empty() {
                    ui.add_space(10.0);
                    let caret = if side_open {
                        icons::CARET_UP
                    } else {
                        icons::CARET_DOWN
                    };
                    let side_lbl = ui_text(
                        lang,
                        &format!(
                            "{}  {} ({})",
                            caret,
                            t_raw(lang, "wo.side_stories"),
                            watch_order.side_stories.len()
                        ),
                    );
                    if ui.add(theme::secondary_button(side_lbl)).clicked() {
                        side_open = !side_open;
                        ui.ctx().data_mut(|d| d.insert_temp(side_id, side_open));
                    }
                    if side_open {
                        ui.add_space(8.0);
                        for node in &watch_order.side_stories {
                            let is_watched = node.entry.anilist_id != anime.anilist_id
                                && completed_ids.contains(&node.entry.anilist_id);
                            render_watch_order_card(
                                app,
                                ui,
                                ctx,
                                &anime.anilist_id,
                                &node.entry,
                                None,
                                Some(localize_wo_relation(lang, &node.relation_tag)),
                                is_watched,
                                None,
                            );
                            ui.add_space(6.0);
                        }
                    }
                }
            } else {
                let filtered_release: Vec<&crate::models::FranchiseEntry> = if ova_filter_mode == 1 {
                    watch_order
                        .release_order
                        .iter()
                        .filter(|e| !is_ova_or_special(e))
                        .collect()
                } else {
                    watch_order.release_order.iter().collect()
                };
                for (idx, entry) in filtered_release.into_iter().enumerate() {
                    let is_watched = entry.anilist_id != anime.anilist_id
                        && completed_ids.contains(&entry.anilist_id);
                    let rel_tag = if !entry.relation_type.is_empty()
                        && !entry.relation_type.eq_ignore_ascii_case("CURRENT")
                        && !entry.relation_type.eq_ignore_ascii_case("ROOT")
                        && !entry.relation_type.eq_ignore_ascii_case("PREQUEL")
                        && !entry.relation_type.eq_ignore_ascii_case("SEQUEL")
                    {
                        let r = localize_wo_relation(lang, &entry.relation_type);
                        (r != t(lang, "wo.rel_related")).then_some(r)
                    } else {
                        None
                    };
                    render_watch_order_card(
                        app,
                        ui,
                        ctx,
                        &anime.anilist_id,
                        entry,
                        Some((idx + 1).to_string()),
                        rel_tag,
                        is_watched,
                        None,
                    );
                    ui.add_space(6.0);
                }
            }
        });
}

fn next_ep_after(episodes: &[String], current: &str) -> Option<String> {
    let pos = episodes.iter().position(|e| e == current)?;
    episodes.get(pos + 1).cloned()
}

fn draw_details_poster(
    app: &EmaApp,
    ui: &mut egui::Ui,
    anilist_id: &str,
    title: &str,
    width: f32,
    progress: Option<f32>,
) {
    let height = (width * 1.5).round();
    let size = Vec2::new(width, height);
    let (rect, _) = ui.allocate_exact_size(size, Sense::hover());
    let painter = ui.painter_at(rect);
    let radius = CornerRadius::same(theme::RADIUS_MD);

    if let Some(tex) = app.posters.textures.get(anilist_id) {
        let uv = cover_crop_uv(tex.size(), size);
        theme::draw_rounded_image(&painter, tex.id(), rect, uv, radius);
    } else {
        painter.rect_filled(rect, radius, theme::glass_elevated_fill());
        painter.rect_filled(
            Rect::from_min_size(rect.min, Vec2::new(rect.width(), 3.0)),
            CornerRadius {
                nw: theme::RADIUS_MD,
                ne: theme::RADIUS_MD,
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
                rect.center(),
                Align2::CENTER_CENTER,
                initials,
                FontId::proportional(28.0),
                theme::TEXT_MUTED,
            );
        }
    }

    if let Some(frac) = progress {
        let bar_h = 4.0_f32;
        let bar_rect = Rect::from_min_max(
            Pos2::new(rect.left(), rect.bottom() - bar_h),
            rect.max,
        );
        painter.rect_filled(bar_rect, CornerRadius::same(2), TRACK_BG);
        let fill_w = (bar_rect.width() * frac.clamp(0.03, 1.0)).max(6.0);
        painter.rect_filled(
            Rect::from_min_size(bar_rect.min, Vec2::new(fill_w, bar_h)),
            CornerRadius::same(2),
            theme::accent(),
        );
    }

    painter.rect_stroke(
        rect,
        radius,
        Stroke::new(1.0, Color32::from_rgb(48, 50, 64)),
        StrokeKind::Inside,
    );
}

pub(crate) fn format_episode_badge(ep: &str) -> String {
    let trimmed = ep.trim();
    if let Ok(n) = trimmed.parse::<u32>() {
        return format!("{n:02}");
    }
    if let Some(pos) = trimmed.rfind(['E', 'e']) {
        let after = &trimmed[pos + 1..];
        if !after.is_empty() && after.chars().all(|c| c.is_ascii_digit()) {
            if let Ok(n) = after.parse::<u32>() {
                return format!("{n:02}");
            }
        }
    }
    trimmed.to_string()
}

#[allow(clippy::too_many_arguments)]
pub fn render_episode_tile(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    anime: &crate::models::AnimeSearchResult,
    episodes: &[String],
    ep: &str,
    ep_idx: usize,
    last_hist: Option<&HistoryEntry>,
    watched_idx: Option<usize>,
    tile_w: f32,
    select_mode: bool,
    selected_eps: &mut HashSet<String>,
) -> Rect {
    render_episode_tile_with_title(
        app,
        ui,
        ctx,
        anime,
        episodes,
        episodes,
        ep,
        ep_idx,
        None,
        None,
        last_hist,
        watched_idx,
        false,
        None,
        false,
        tile_w,
        select_mode,
        selected_eps,
    )
}

#[allow(clippy::too_many_arguments)]
fn render_episode_tile_with_title(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    anime: &crate::models::AnimeSearchResult,
    episodes: &[String],
    season_eps: &[String],
    ep: &str,
    _ep_idx: usize,
    ep_title: Option<&str>,
    filler_kind: Option<crate::filler::EpisodeFillerKind>,
    last_hist: Option<&HistoryEntry>,
    _watched_idx: Option<usize>,
    is_watched: bool,
    ep_resume: Option<&ResumeInfo>,
    is_next_up: bool,
    tile_w: f32,
    select_mode: bool,
    selected_eps: &mut HashSet<String>,
) -> Rect {
    let tile_h = 68.0_f32;
    let size = Vec2::new(tile_w, tile_h);
    let hover_id = ui.make_persistent_id(("det_ep_hover", &anime.anilist_id, ep));
    let was_hovered = ui
        .ctx()
        .data(|d| d.get_temp::<bool>(hover_id))
        .unwrap_or(false);

    let lang = app.lang();
    let rtl = app.is_rtl();
    let glass = theme::is_liquid_glass();
    let is_selected = select_mode && selected_eps.contains(ep);
    let is_active_dl = app.is_episode_actively_downloading(&anime.anilist_id, &anime.title, ep);
    let is_saved = !is_active_dl
        && app
            .saved_episode_for(&anime.anilist_id, &anime.title, ep)
            .is_some();
    let is_current = last_hist.is_some_and(|h| h.ep_no == ep);
    let resume_info = if is_watched {
        None
    } else {
        ep_resume.filter(|r| r.pos_secs > 0.0 && r.progress_fraction() < 0.90)
    };
    let is_in_progress = resume_info.is_some();
    let watched_dim = if is_watched && !was_hovered && !is_selected {
        0.80_f32
    } else {
        1.0_f32
    };

    let (rect, resp) = ui.allocate_exact_size(size, Sense::click());
    let painter = ui.painter_at(rect);

    let bg = if is_selected {
        theme::accent_subtle()
    } else if was_hovered {
        if glass {
            theme::glass_elevated_fill()
        } else {
            TILE_HOVER_BG
        }
    } else if is_watched {
        // Base card fill plus theme-adaptive watched translucent tint
        let base = if glass {
            theme::glass_card_fill()
        } else {
            TILE_BG
        };
        let _ = base;
        base
    } else if is_in_progress || is_current {
        theme::accent_soft_tint()
    } else if glass {
        theme::glass_card_fill()
    } else {
        TILE_BG
    };
    let border = if is_selected {
        Stroke::new(1.6, Color32::WHITE)
    } else if was_hovered {
        Stroke::new(1.2, theme::accent())
    } else if is_next_up {
        Stroke::new(1.5, theme::ep_next_border())
    } else if is_watched {
        Stroke::new(1.0, theme::ep_watched_border())
    } else if is_in_progress {
        Stroke::new(1.1, theme::accent())
    } else {
        Stroke::new(1.0, theme::glass_border_subtle())
    };

    let tile_corner = theme::RADIUS_MD;
    painter.rect_filled(rect, CornerRadius::same(tile_corner), bg);
    if is_watched && !is_selected && !was_hovered {
        painter.rect_filled(rect, CornerRadius::same(tile_corner), theme::ep_watched_bg());
    }
    if glass && (was_hovered || is_in_progress || is_next_up) {
        theme::paint_glass_sheen(&painter, rect, tile_corner as f32, was_hovered || is_in_progress);
    }

    // Subtle leading-edge accent indicator bar for Next Up, in-progress, hovered, or offline-ready episodes
    if is_next_up || is_in_progress || was_hovered || is_saved {
        let bar_x = if rtl {
            rect.right() - 7.0
        } else {
            rect.left() + 4.0
        };
        let bar_rect = Rect::from_min_max(
            Pos2::new(bar_x, rect.top() + 12.0),
            Pos2::new(bar_x + 3.0, rect.bottom() - 12.0),
        );
        let bar_col = if was_hovered || is_in_progress {
            theme::accent()
        } else if is_next_up {
            theme::ep_next_border()
        } else {
            Color32::from_rgba_unmultiplied(
                theme::BADGE_ARABIC.r(),
                theme::BADGE_ARABIC.g(),
                theme::BADGE_ARABIC.b(),
                185,
            )
        };
        painter.rect_filled(bar_rect, CornerRadius::same(2), bar_col);
    }

    // Leading numbered accent badge (morphs to Play icon on card hover)
    let badge_sz = 38.0_f32;
    let badge_x = if rtl {
        rect.right() - 12.0 - badge_sz
    } else {
        rect.left() + 12.0
    };
    let badge_rect = Rect::from_min_size(
        Pos2::new(badge_x, rect.center().y - badge_sz * 0.5),
        Vec2::splat(badge_sz),
    );
    let badge_radius = CornerRadius::same(theme::RADIUS_SM);
    let (badge_fill, badge_stroke, badge_fg) = if is_selected {
        (theme::accent(), Stroke::new(1.0, Color32::WHITE), theme::on_accent())
    } else if was_hovered && !select_mode {
        (theme::accent(), Stroke::new(1.0, theme::accent_hover()), theme::on_accent())
    } else if is_next_up {
        (
            theme::accent_subtle(),
            Stroke::new(1.2, theme::ep_next_border()),
            Color32::WHITE,
        )
    } else if is_in_progress {
        (
            theme::accent_subtle(),
            Stroke::new(1.2, theme::ep_progress_bar()),
            theme::ep_progress_bar(),
        )
    } else if is_watched {
        (
            theme::ep_watched_bg(),
            Stroke::new(1.0, theme::ep_watched_border()),
            theme::ep_watched_accent().gamma_multiply(watched_dim),
        )
    } else {
        (
            if glass {
                theme::glass_elevated_fill()
            } else {
                Color32::from_rgb(28, 32, 44)
            },
            Stroke::new(1.0, theme::glass_border_subtle()),
            theme::TEXT_PRIMARY,
        )
    };
    painter.rect_filled(badge_rect, badge_radius, badge_fill);
    painter.rect_stroke(badge_rect, badge_radius, badge_stroke, StrokeKind::Inside);

    if is_selected {
        painter.text(
            badge_rect.center(),
            Align2::CENTER_CENTER,
            icons::CHECK,
            FontId::proportional(16.0),
            badge_fg,
        );
    } else if was_hovered && !select_mode {
        painter.text(
            badge_rect.center() + Vec2::new(1.0, 0.0),
            Align2::CENTER_CENTER,
            icons::PLAY,
            FontId::proportional(15.0),
            badge_fg,
        );
    } else {
        let badge_txt = format_episode_badge(ep);
        let badge_font_sz = match badge_txt.len() {
            0..=2 => 13.5,
            3 => 12.0,
            _ => 10.5,
        };
        painter.text(
            badge_rect.center(),
            Align2::CENTER_CENTER,
            badge_txt,
            FontId::proportional(badge_font_sz),
            badge_fg,
        );
    }

    // Trailing custom-painted action buttons (or checkbox in Select Mode)
    let mut dl_resp: Option<egui::Response> = None;
    let mut wp_resp: Option<egui::Response> = None;
    let trailing_edge_x = if select_mode {
        let box_sz = Vec2::splat(22.0);
        let box_x = if rtl {
            rect.left() + 12.0
        } else {
            rect.right() - 12.0 - box_sz.x
        };
        let box_rect = Rect::from_min_size(
            Pos2::new(box_x, rect.center().y - box_sz.y * 0.5),
            box_sz,
        );
        let box_fill = if is_selected {
            theme::accent()
        } else {
            Color32::from_rgb(28, 30, 40)
        };
        let box_stroke = if is_selected {
            Stroke::new(1.2, Color32::WHITE)
        } else {
            Stroke::new(1.2, Color32::from_rgb(96, 102, 124))
        };
        painter.rect_filled(box_rect, CornerRadius::same(theme::RADIUS_XS), box_fill);
        painter.rect_stroke(
            box_rect,
            CornerRadius::same(theme::RADIUS_XS),
            box_stroke,
            StrokeKind::Inside,
        );
        if is_selected {
            painter.text(
                box_rect.center(),
                Align2::CENTER_CENTER,
                icons::CHECK,
                FontId::proportional(13.5),
                theme::on_accent(),
            );
        }
        if rtl {
            box_rect.right()
        } else {
            box_rect.left()
        }
    } else {
        let btn_sz = Vec2::splat(28.0);
        let btn_y = rect.center().y - btn_sz.y * 0.5;
        let (dl_rect, wp_rect) = if rtl {
            let dl_r = Rect::from_min_size(Pos2::new(rect.left() + 10.0, btn_y), btn_sz);
            let wp_r = Rect::from_min_size(Pos2::new(dl_r.right() + 6.0, btn_y), btn_sz);
            (dl_r, wp_r)
        } else {
            let dl_r =
                Rect::from_min_size(Pos2::new(rect.right() - 10.0 - btn_sz.x, btn_y), btn_sz);
            let wp_r =
                Rect::from_min_size(Pos2::new(dl_r.left() - 6.0 - btn_sz.x, btn_y), btn_sz);
            (dl_r, wp_r)
        };

        let wp_tooltip = ui_text(
            lang,
            &format!("{} · {}", t_raw(lang, "wp.button"), ltr_iso(ep)),
        );
        let wp_id = ui.make_persistent_id(("det_ep_wp_btn", &anime.anilist_id, ep));
        let wr = ui
            .interact(wp_rect, wp_id, Sense::click())
            .on_hover_text(wp_tooltip);
        let wp_hovered_now = wr.hovered();
        let (wp_fill, wp_stroke, wp_fg) = if wp_hovered_now {
            (
                theme::accent(),
                Stroke::new(1.0, theme::accent_hover()),
                theme::on_accent(),
            )
        } else if was_hovered {
            (
                Color32::from_rgba_unmultiplied(40, 46, 64, 210),
                Stroke::new(1.0, theme::glass_border_strong()),
                theme::accent_hover(),
            )
        } else {
            (
                Color32::from_rgba_unmultiplied(30, 34, 48, 130),
                Stroke::new(1.0, theme::glass_border_subtle()),
                theme::TEXT_SECONDARY,
            )
        };
        painter.rect_filled(wp_rect, CornerRadius::same(theme::RADIUS_SM), wp_fill);
        painter.rect_stroke(
            wp_rect,
            CornerRadius::same(theme::RADIUS_SM),
            wp_stroke,
            StrokeKind::Inside,
        );
        painter.text(
            wp_rect.center(),
            Align2::CENTER_CENTER,
            icons::TELEVISION,
            FontId::proportional(14.0),
            wp_fg,
        );
        wp_resp = Some(wr);

        let dl_tooltip = if is_active_dl {
            t(lang, "dl.downloading")
        } else if is_saved {
            format!("Ep {ep} · {}", t(lang, "dl.offline_ready"))
        } else {
            ui_text(
                lang,
                &format!("{} {}", t_raw(lang, "np.download"), ltr_iso(&format!("Ep {ep}"))),
            )
        };
        let dl_id = ui.make_persistent_id(("det_ep_dl_btn", &anime.anilist_id, ep));
        let dr = ui
            .interact(dl_rect, dl_id, Sense::click())
            .on_hover_text(dl_tooltip);
        let dl_hovered_now = dr.hovered();
        let dl_icon = if is_saved {
            icons::CHECK_CIRCLE
        } else {
            icons::DOWNLOAD_SIMPLE
        };
        let (dl_fill, dl_stroke, dl_fg) = if dl_hovered_now {
            (
                if is_saved {
                    theme::BADGE_ARABIC
                } else {
                    theme::accent()
                },
                Stroke::new(1.0, Color32::WHITE),
                theme::on_accent(),
            )
        } else if is_saved {
            (
                Color32::from_rgba_unmultiplied(34, 197, 94, 34),
                Stroke::new(1.0, theme::BADGE_ARABIC),
                theme::BADGE_ARABIC,
            )
        } else if was_hovered {
            (
                Color32::from_rgba_unmultiplied(40, 46, 64, 210),
                Stroke::new(1.0, theme::glass_border_strong()),
                theme::TEXT_PRIMARY,
            )
        } else {
            (
                Color32::from_rgba_unmultiplied(30, 34, 48, 130),
                Stroke::new(1.0, theme::glass_border_subtle()),
                theme::TEXT_SECONDARY,
            )
        };
        painter.rect_filled(dl_rect, CornerRadius::same(theme::RADIUS_SM), dl_fill);
        painter.rect_stroke(
            dl_rect,
            CornerRadius::same(theme::RADIUS_SM),
            dl_stroke,
            StrokeKind::Inside,
        );
        painter.text(
            dl_rect.center(),
            Align2::CENTER_CENTER,
            dl_icon,
            FontId::proportional(14.0),
            dl_fg,
        );
        dl_resp = Some(dr);

        if rtl {
            wp_rect.right()
        } else {
            wp_rect.left()
        }
    };

    // Center text block strictly bounded between the badge and trailing actions
    let (text_left, text_right) = if rtl {
        (trailing_edge_x + 8.0, badge_rect.left() - 10.0)
    } else {
        (badge_rect.right() + 10.0, trailing_edge_x - 8.0)
    };
    let text_w = (text_right - text_left).max(40.0);
    let text_layout = if rtl {
        egui::Layout::right_to_left(egui::Align::Center)
    } else {
        egui::Layout::left_to_right(egui::Align::Center)
    };

    let ep_color = if is_next_up || is_in_progress || was_hovered || is_selected {
        Color32::WHITE
    } else if is_watched {
        theme::TEXT_PRIMARY.gamma_multiply(watched_dim)
    } else {
        theme::TEXT_PRIMARY
    };
    let ep_heading = if anime.is_series() {
        ep.to_string()
    } else if lang == AppLanguage::Arabic {
        ui_text(lang, &format!("الحلقة {}", ltr_iso(ep)))
    } else {
        format!("Episode {ep}")
    };
    let heading_rect = Rect::from_min_size(
        Pos2::new(text_left, rect.top() + 13.0),
        Vec2::new(text_w, 20.0),
    );
    let mut heading_ui = ui.new_child(UiBuilder::new().max_rect(heading_rect).layout(text_layout));
    heading_ui.add(
        egui::Label::new(
            RichText::new(ep_heading)
                .size(13.5)
                .strong()
                .color(ep_color),
        )
        .truncate(),
    );
    if let Some(fk) = filler_kind {
        let (f_key, f_fg, f_bg) = match fk {
            crate::filler::EpisodeFillerKind::Filler => (
                "filler.filler",
                Color32::from_rgb(251, 191, 36),
                Color32::from_rgba_unmultiplied(245, 158, 11, 38),
            ),
            crate::filler::EpisodeFillerKind::Recap => (
                "filler.recap",
                Color32::from_rgb(192, 132, 252),
                Color32::from_rgba_unmultiplied(168, 85, 247, 38),
            ),
            crate::filler::EpisodeFillerKind::Canon => (
                "filler.canon",
                Color32::from_rgb(74, 222, 128),
                Color32::from_rgba_unmultiplied(34, 197, 94, 34),
            ),
        };
        heading_ui.add_space(5.0);
        theme::pill_badge(&mut heading_ui, &t(lang, f_key), f_fg, f_bg);
    }

    // Status / subtitle line
    let (sub_label, sub_color) = if is_selected {
        (t(lang, "details.download_selected"), Color32::WHITE)
    } else if is_active_dl {
        (
            format!("{} {}", icons::ARROW_LINE_DOWN, t(lang, "dl.downloading")),
            theme::accent_hover(),
        )
    } else if is_saved {
        if let Some(r) = resume_info.filter(|r| !r.pos_str.trim().is_empty()) {
            (
                ui_text(
                    lang,
                    &format!(
                        "{} {} · {}",
                        icons::PLAY,
                        t_raw(lang, "details.ep_resume"),
                        ltr_iso(&r.pos_str)
                    ),
                ),
                theme::ep_progress_bar(),
            )
        } else if is_watched {
            (
                ui_text(
                    lang,
                    &format!("{} {}", icons::CHECK, t_raw(lang, "details.watched")),
                ),
                theme::ep_watched_accent().gamma_multiply(watched_dim),
            )
        } else {
            (
                format!("{} {}", icons::CHECK_CIRCLE, t(lang, "dl.offline_ready")),
                theme::BADGE_ARABIC,
            )
        }
    } else if let Some(r) = resume_info {
        let label = if !r.pos_str.trim().is_empty() {
            ui_text(
                lang,
                &format!(
                    "{} {} · {}",
                    icons::PLAY,
                    t_raw(lang, "details.ep_resume"),
                    ltr_iso(&r.pos_str)
                ),
            )
        } else {
            ui_text(
                lang,
                &format!("{} {}", icons::PLAY, t_raw(lang, "details.ep_resume")),
            )
        };
        (label, theme::ep_progress_bar())
    } else if is_watched {
        (
            ui_text(
                lang,
                &format!("{} {}", icons::CHECK, t_raw(lang, "details.watched")),
            ),
            theme::ep_watched_accent().gamma_multiply(watched_dim),
        )
    } else if is_next_up {
        (
            ui_text(
                lang,
                &format!("{} {}", icons::PLAY, t_raw(lang, "details.next_up")),
            ),
            Color32::WHITE,
        )
    } else if let Some(title) = ep_title {
        (shape_for_egui(title), theme::TEXT_SECONDARY)
    } else {
        (
            format!("{} {}", icons::PLAY, t(lang, "common.play")),
            if was_hovered {
                theme::TEXT_SECONDARY
            } else {
                theme::TEXT_MUTED
            },
        )
    };
    let sub_rect = Rect::from_min_size(
        Pos2::new(text_left, rect.top() + 35.0),
        Vec2::new(text_w, 18.0),
    );
    let mut sub_ui = ui.new_child(UiBuilder::new().max_rect(sub_rect).layout(text_layout));
    sub_ui.add(
        egui::Label::new(
            RichText::new(sub_label)
                .size(11.2)
                .color(sub_color),
        )
        .truncate(),
    );

    // Thin bottom-edge progress bar strictly for in-progress episodes (< 90%)
    if let Some(r) = resume_info {
        let bar_inset = 6.0_f32;
        let bar_left = rect.left() + bar_inset;
        let bar_w = (rect.width() - bar_inset * 2.0).max(16.0);
        let bar_rect = Rect::from_min_size(
            Pos2::new(bar_left, rect.bottom() - 4.0),
            Vec2::new(bar_w, 3.0),
        );
        painter.rect_filled(
            bar_rect,
            CornerRadius::same(2),
            Color32::from_rgba_unmultiplied(255, 255, 255, 24),
        );
        let fill_w = (bar_w * r.progress_fraction().clamp(0.03, 1.0)).max(6.0);
        painter.rect_filled(
            Rect::from_min_size(bar_rect.min, Vec2::new(fill_w, 3.0)),
            CornerRadius::same(2),
            theme::ep_progress_bar(),
        );
    }

    painter.rect_stroke(rect, CornerRadius::same(tile_corner), border, StrokeKind::Inside);

    let dl_hovered = dl_resp.as_ref().is_some_and(|r| r.hovered());
    let wp_hovered = wp_resp.as_ref().is_some_and(|r| r.hovered());
    let hovered_now = resp.hovered() || dl_hovered || wp_hovered;
    ui.ctx().data_mut(|d| d.insert_temp(hover_id, hovered_now));
    if hovered_now {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }

    if let Some(wpr) = wp_resp {
        if wpr.clicked() {
            app.open_watch_party_launch_modal(
                anime.clone(),
                ep.to_string(),
                episodes.to_vec(),
                ctx.clone(),
            );
            return rect;
        }
    }

    if let Some(dlr) = dl_resp {
        if dlr.clicked() {
            app.open_download_quality_prompt(anime.clone(), vec![ep.to_string()], ctx.clone());
            return rect;
        }
    }

    if resp.clicked() && !dl_hovered && !wp_hovered {
        if select_mode {
            if selected_eps.contains(ep) {
                selected_eps.remove(ep);
            } else {
                selected_eps.insert(ep.to_string());
            }
        } else {
            app.range_spec = ep.to_string();
            app.trigger_play_episode(
                anime.clone(),
                ep.to_string(),
                episodes.to_vec(),
                app.settings.player == PlayerKind::Download,
                ctx.clone(),
            );
        }
    }

    resp.context_menu(|ui| {
        let play_ctx = ui_text(
            lang,
            &format!("{} {} {}", icons::PLAY, t_raw(lang, "common.play"), ltr_iso(&format!("Ep {ep}"))),
        );
        if ui.button(play_ctx).clicked() {
            app.trigger_play_episode(
                anime.clone(),
                ep.to_string(),
                episodes.to_vec(),
                false,
                ctx.clone(),
            );
            ui.close();
        }
        if ui
            .button(icon_label(lang, icons::TELEVISION, t_raw(lang, "wp.button")))
            .clicked()
        {
            app.open_watch_party_launch_modal(
                anime.clone(),
                ep.to_string(),
                episodes.to_vec(),
                ctx.clone(),
            );
            ui.close();
        }
        if ui
            .button(icon_label(lang, icons::DOWNLOAD_SIMPLE, t_raw(lang, "np.download")))
            .clicked()
        {
            app.open_download_quality_prompt(anime.clone(), vec![ep.to_string()], ctx.clone());
            ui.close();
        }
        ui.separator();
        let toggle_key = if is_watched {
            "details.mark_unwatched"
        } else {
            "details.mark_watched"
        };
        let toggle_icon = if is_watched {
            icons::CIRCLE
        } else {
            icons::CHECK_CIRCLE
        };
        if ui
            .button(icon_label(lang, toggle_icon, t_raw(lang, toggle_key)))
            .clicked()
        {
            app.set_episodes_watched_manual(
                &anime.anilist_id,
                &[ep.to_string()],
                !is_watched,
                ctx,
            );
            ui.close();
        }
        if !preceding_episodes_in_season(season_eps, ep).is_empty() {
            if ui
                .button(icon_label(
                    lang,
                    icons::CHECKS,
                    t_raw(lang, "details.mark_prev_watched"),
                ))
                .clicked()
            {
                app.mark_all_previous_watched(&anime.anilist_id, ep, season_eps, ctx);
                ui.close();
            }
        }
    });

    rect
}

pub fn render(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    let Some(anime) = app.selected_anime.clone() else {
        theme::surface_card().show(ui, |ui| {
            ui.label(
                RichText::new(t(lang, "details.empty"))
                    .color(theme::TEXT_SECONDARY),
            );
        });
        return;
    };

    let last_hist = app
        .history
        .iter()
        .find(|h| h.anilist_id == anime.anilist_id)
        .cloned();
    let watched_idx = last_hist
        .as_ref()
        .and_then(|h| app.episodes.iter().position(|e| e == &h.ep_no));
    let watched_set = app.watched_episodes_set_for(&anime.anilist_id);
    let resume_map = app.resume_map_for(&anime.anilist_id);
    let in_progress_set: HashSet<String> = resume_map
        .iter()
        .filter(|(ep, r)| {
            !watched_set.contains(*ep) && r.pos_secs > 0.0 && r.progress_fraction() < 0.90
        })
        .map(|(ep, _)| ep.clone())
        .collect();
    let hero_next_up = compute_next_up_episode(&app.episodes, &watched_set, &in_progress_set);

    // Determine primary CTA episode (Resume current, else Next Up, else Next after watched, else Ep 1)
    let primary_ep: Option<(String, bool)> = if let Some(ref h) = last_hist {
        if h.resume.is_some() {
            Some((h.ep_no.clone(), true))
        } else if let Some(next_up) = hero_next_up.clone() {
            Some((next_up, false))
        } else if let Some(next) = next_ep_after(&app.episodes, &h.ep_no) {
            Some((next, false))
        } else {
            app.episodes.first().cloned().map(|e| (e, false))
        }
    } else if let Some(next_up) = hero_next_up.clone() {
        Some((next_up, false))
    } else {
        app.episodes.first().cloned().map(|e| (e, false))
    };

    egui::ScrollArea::vertical()
        .id_salt("details_scroll")
        .show(ui, |ui| {
            // Top bar
            theme::header_row_dir(
                ui,
                rtl,
                |ui| {
                    let (back_key, back_tab) = match app.nav_stack.last() {
                        Some(crate::ui::DesktopNavEntry::Search(_)) => ("details.back_search", NavTab::Search),
                        Some(crate::ui::DesktopNavEntry::Tab(NavTab::Home)) => ("details.back_home", NavTab::Home),
                        Some(crate::ui::DesktopNavEntry::Tab(t_tab)) => ("common.back", *t_tab),
                        _ if app.search_results.is_empty() => ("details.back_home", NavTab::Home),
                        _ => ("details.back_search", NavTab::Search),
                    };
                    let back_lbl = icon_label(
                        lang,
                        if rtl { icons::ARROW_RIGHT } else { icons::ARROW_LEFT },
                        t_raw(lang, back_key),
                    );
                    if ui.add(theme::secondary_button(back_lbl)).clicked() {
                        if !app.navigate_back(ctx.clone()) {
                            app.tab = back_tab;
                        }
                    }
                },
                |ui| {
                    if let Some(ref fmt) = anime.format {
                        ui.label(
                            RichText::new(fmt)
                                .size(11.5)
                                .color(theme::TEXT_MUTED),
                        );
                    }
                },
            );
            ui.add_space(10.0);

            // Cinematic Hero Details Panel
            egui::Frame::NONE
                .fill(if theme::is_liquid_glass() { theme::glass_card_fill() } else { HERO_BG })
                .corner_radius(CornerRadius::same(theme::RADIUS_LG))
                .inner_margin(Margin::same(18))
                .stroke(Stroke::new(1.0, theme::glass_border_subtle()))
                .show(ui, |ui| {
                    let hero_avail_w = ui.available_width().max(200.0);
                    let stack_hero = hero_avail_w < 580.0;
                    let poster_w = if stack_hero {
                        hero_avail_w.clamp(128.0, 170.0)
                    } else {
                        (hero_avail_w * 0.22).clamp(136.0, 188.0)
                    };
                    let render_hero_contents = |ui: &mut egui::Ui, app: &mut EmaApp| {
                        let poster_progress = last_hist
                            .as_ref()
                            .and_then(|h| h.resume.as_ref())
                            .map(|r| r.progress_fraction());
                        draw_details_poster(
                            app,
                            ui,
                            &anime.anilist_id,
                            &anime.title,
                            poster_w,
                            poster_progress,
                        );
                        ui.add_space(if stack_hero { 14.0 } else { 20.0 });

                        ui.vertical(|ui| {
                            // Title & Romaji subtitle
                            ui.label(
                                RichText::new(shape_for_egui(&anime.title))
                                    .size(26.0)
                                    .strong()
                                    .color(Color32::WHITE),
                            );
                            if let Some(ref rom) = anime.romaji_title {
                                if rom != &anime.title {
                                    ui.label(
                                        RichText::new(rom)
                                            .size(13.5)
                                            .color(theme::TEXT_SECONDARY),
                                    );
                                }
                            }
                            ui.add_space(6.0);

                            // Netflix-style inline metadata row
                            ui.horizontal_wrapped(|ui| {
                                ui.spacing_mut().item_spacing = Vec2::new(10.0, 4.0);
                                if let Some(score) = anime.score {
                                    let score_lbl = if rtl {
                                        ui_text(lang, &format!("{score}% {}", t_raw(lang, "details.match_suffix")))
                                    } else {
                                        format!("{score}% {}", t_raw(lang, "details.match_suffix"))
                                    };
                                    ui.label(
                                        RichText::new(score_lbl)
                                            .size(13.0)
                                            .strong()
                                            .color(NETFLIX_GREEN),
                                    );
                                }
                                let mut meta_parts = Vec::new();
                                if let Some(yr) = anime.season_year {
                                    meta_parts.push(yr.to_string());
                                }
                                if let Some(ref fmt) = anime.format {
                                    meta_parts.push(fmt.clone());
                                }
                                if !anime.is_movie_display() {
                                    let ep_count = if !app.episodes.is_empty() {
                                        Some(app.episodes.len() as u32)
                                    } else {
                                        anime.total_episodes
                                    };
                                    if let Some(eps) = ep_count {
                                        let unit = t_raw(lang, "details.episodes_unit");
                                        meta_parts.push(ui_text(lang, &format!("{eps} {unit}")));
                                    }
                                }
                                if !meta_parts.is_empty() {
                                    ui.label(
                                        RichText::new(meta_parts.join("  •  "))
                                            .size(13.0)
                                            .color(Color32::from_rgb(196, 198, 208)),
                                    );
                                }
                            });

                            if !anime.genres.is_empty() {
                                ui.add_space(6.0);
                                let mut clicked_genre: Option<String> = None;
                                ui.horizontal_wrapped(|ui| {
                                    ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                    for g in anime.genres.iter().take(5) {
                                        let norm_key = normalize_genre_key(g);
                                        let disp = ui_text(lang, &genre_label_raw(lang, &norm_key));
                                        let hover_id = ui.make_persistent_id((
                                            "det_genre_hover",
                                            &anime.anilist_id,
                                            g,
                                        ));
                                        let was_hovered = ui
                                            .ctx()
                                            .data(|d| d.get_temp::<bool>(hover_id))
                                            .unwrap_or(false);
                                        let btn = egui::Button::new(
                                            RichText::new(disp)
                                                .size(11.5)
                                                .strong()
                                                .color(if was_hovered {
                                                    theme::accent_hover()
                                                } else {
                                                    Color32::from_rgb(210, 212, 222)
                                                }),
                                        )
                                        .fill(if was_hovered {
                                            theme::accent_subtle()
                                        } else {
                                            Color32::from_rgb(26, 28, 38)
                                        })
                                        .stroke(Stroke::new(
                                            1.0,
                                            if was_hovered {
                                                theme::accent()
                                            } else {
                                                Color32::from_rgb(48, 50, 64)
                                            },
                                        ))
                                        .corner_radius(CornerRadius::same(theme::RADIUS_XS))
                                        .min_size(Vec2::new(0.0, 24.0));
                                        let resp = ui
                                            .add(btn)
                                            .on_hover_text(t(lang, "filter.browse_genre"));
                                        ui.ctx().data_mut(|d| {
                                            d.insert_temp(hover_id, resp.hovered())
                                        });
                                        if resp.hovered() {
                                            ui.ctx()
                                                .set_cursor_icon(egui::CursorIcon::PointingHand);
                                        }
                                        if resp.clicked() {
                                            clicked_genre = Some(g.clone());
                                        }
                                    }
                                });
                                if let Some(g) = clicked_genre {
                                    app.open_genre_discover(
                                        anime.inferred_media_kind(),
                                        &g,
                                        ctx.clone(),
                                    );
                                    return;
                                }
                            }

                            // Primary Netflix Play / Resume CTA Bar
                            if anime.is_movie_display() {
                                ui.add_space(12.0);
                                ui.horizontal_wrapped(|ui| {
                                    ui.spacing_mut().item_spacing = Vec2::new(10.0, 8.0);
                                    let resume_pos = last_hist
                                        .as_ref()
                                        .and_then(|h| h.resume.as_ref())
                                        .map(|r| r.pos_str.clone());
                                    let cta_label = if let Some(ref pos) = resume_pos {
                                        ui_text(
                                            lang,
                                            &format!(
                                                "{} {} ({})",
                                                icons::PLAY,
                                                t_raw(lang, "details.resume_movie"),
                                                ltr_iso(pos)
                                            ),
                                        )
                                    } else {
                                        ui_text(
                                            lang,
                                            &format!("{}  {}", icons::PLAY, t_raw(lang, "details.play_movie")),
                                        )
                                    };
                                    let play_cta = egui::Button::new(
                                        RichText::new(cta_label)
                                            .size(14.0)
                                            .strong()
                                            .color(Color32::from_rgb(14, 14, 18)),
                                    )
                                    .fill(Color32::WHITE)
                                    .stroke(Stroke::NONE)
                                    .corner_radius(CornerRadius::same(6))
                                    .min_size(Vec2::new(156.0, 36.0));
                                    if ui.add(play_cta).clicked() {
                                        app.range_spec = "1".to_string();
                                        app.trigger_play_episode(
                                            anime.clone(),
                                            "1".to_string(),
                                            vec!["1".to_string()],
                                            false,
                                            ctx.clone(),
                                        );
                                    }

                                    let dl_lbl = ui_text(
                                        lang,
                                        &format!(
                                            "{}  {}",
                                            icons::DOWNLOAD_SIMPLE,
                                            t_raw(lang, "details.download_movie")
                                        ),
                                    );
                                    let dl_btn = egui::Button::new(
                                        RichText::new(dl_lbl)
                                            .size(12.5)
                                            .color(Color32::from_rgb(220, 222, 232)),
                                    )
                                    .fill(Color32::from_rgb(28, 30, 40))
                                    .stroke(Stroke::new(1.0, Color32::from_rgb(54, 56, 70)))
                                    .corner_radius(CornerRadius::same(6))
                                    .min_size(Vec2::new(0.0, 36.0));
                                    if ui.add(dl_btn).clicked() {
                                        app.open_download_quality_prompt(
                                            anime.clone(),
                                            vec!["1".to_string()],
                                            ctx.clone(),
                                        );
                                    }

                                    let wp_lbl = icon_label(
                                        lang,
                                        icons::TELEVISION,
                                        t_raw(lang, "wp.button"),
                                    );
                                    let wp_btn = egui::Button::new(
                                        RichText::new(wp_lbl)
                                            .size(12.5)
                                            .strong()
                                            .color(theme::accent_hover()),
                                    )
                                    .fill(Color32::from_rgb(28, 30, 40))
                                    .stroke(Stroke::new(1.0, theme::accent().linear_multiply(0.75)))
                                    .corner_radius(CornerRadius::same(6))
                                    .min_size(Vec2::new(0.0, 36.0));
                                    if ui.add(wp_btn).clicked() {
                                        app.open_watch_party_launch_modal(
                                            anime.clone(),
                                            "1".to_string(),
                                            vec!["1".to_string()],
                                            ctx.clone(),
                                        );
                                    }

                                    if app.sync_config.normalized_url().is_some() {
                                        let share_btn = egui::Button::new(
                                            RichText::new(icons::PAPER_PLANE_TILT.to_string())
                                                .size(14.0)
                                                .color(theme::accent_hover()),
                                        )
                                        .fill(Color32::from_rgb(28, 30, 40))
                                        .stroke(Stroke::new(1.0, Color32::from_rgb(54, 56, 70)))
                                        .corner_radius(CornerRadius::same(6))
                                        .min_size(Vec2::new(38.0, 36.0));
                                        if ui
                                            .add(share_btn)
                                            .on_hover_text(t(lang, "share.title"))
                                            .clicked()
                                        {
                                            app.open_share_modal(anime.clone(), ctx.clone());
                                        }
                                    }
                                });
                            } else if !app.episodes.is_empty() {
                                ui.add_space(12.0);
                                ui.horizontal_wrapped(|ui| {
                                    ui.spacing_mut().item_spacing = Vec2::new(10.0, 8.0);
                                    if let Some((ref pep, is_res)) = primary_ep {
                                        let ep_tok = if anime.is_series() {
                                            pep.clone()
                                        } else {
                                            format!("Ep {pep}")
                                        };
                                        let cta_label = if rtl {
                                            if is_res {
                                                let pos = last_hist
                                                    .as_ref()
                                                    .and_then(|h| h.resume.as_ref())
                                                    .map(|r| format!(" ({})", r.pos_str))
                                                    .unwrap_or_default();
                                                ui_text(
                                                    lang,
                                                    &format!(
                                                        "{} استئناف {}",
                                                        icons::PLAY,
                                                        ltr_iso(&format!("{ep_tok}{pos}"))
                                                    ),
                                                )
                                            } else if last_hist.is_some()
                                                && app.episodes.first().is_some_and(|first| first != pep)
                                            {
                                                ui_text(
                                                    lang,
                                                    &format!(
                                                        "{} تشغيل التالية {}",
                                                        icons::PLAY,
                                                        ltr_iso(&ep_tok)
                                                    ),
                                                )
                                            } else {
                                                ui_text(
                                                    lang,
                                                    &format!(
                                                        "{} تشغيل {}",
                                                        icons::PLAY,
                                                        ltr_iso(&ep_tok)
                                                    ),
                                                )
                                            }
                                        } else if is_res {
                                            let pos = last_hist
                                                .as_ref()
                                                .and_then(|h| h.resume.as_ref())
                                                .map(|r| format!(" ({})", r.pos_str))
                                                .unwrap_or_default();
                                            format!("{}  Resume {ep_tok}{pos}", icons::PLAY)
                                        } else if last_hist.is_some()
                                            && app.episodes.first().is_some_and(|first| first != pep)
                                        {
                                            format!("{}  Play Next {ep_tok}", icons::PLAY)
                                        } else {
                                            format!("{}  Play {ep_tok}", icons::PLAY)
                                        };
                                        let play_cta = egui::Button::new(
                                            RichText::new(cta_label)
                                                .size(14.0)
                                                .strong()
                                                .color(Color32::from_rgb(14, 14, 18)),
                                        )
                                        .fill(Color32::WHITE)
                                        .stroke(Stroke::NONE)
                                        .corner_radius(CornerRadius::same(6))
                                        .min_size(Vec2::new(148.0, 36.0));
                                        if ui.add(play_cta).clicked() {
                                            app.range_spec = pep.clone();
                                            app.trigger_play_episode(
                                                anime.clone(),
                                                pep.clone(),
                                                app.episodes.clone(),
                                                false,
                                                ctx.clone(),
                                            );
                                        }
                                    }

                                    if let Some(last_ep) = app.episodes.last().cloned() {
                                        let show_latest = primary_ep
                                            .as_ref()
                                            .is_none_or(|(p, _)| p != &last_ep);
                                        if show_latest {
                                            let latest_tok = if anime.is_series() {
                                                last_ep.clone()
                                            } else {
                                                format!("Ep {last_ep}")
                                            };
                                            let latest_lbl = if rtl {
                                                ui_text(
                                                    lang,
                                                    &format!(
                                                        "{} الأحدث ({})",
                                                        icons::SKIP_FORWARD,
                                                        ltr_iso(&latest_tok)
                                                    ),
                                                )
                                            } else {
                                                format!(
                                                    "{}  Latest ({latest_tok})",
                                                    icons::SKIP_FORWARD
                                                )
                                            };
                                            let latest_btn = egui::Button::new(
                                                RichText::new(latest_lbl)
                                                .size(13.0)
                                                .strong()
                                                .color(Color32::WHITE),
                                            )
                                            .fill(Color32::from_rgb(38, 40, 52))
                                            .stroke(Stroke::new(
                                                1.0,
                                                Color32::from_rgb(66, 68, 84),
                                            ))
                                            .corner_radius(CornerRadius::same(6))
                                            .min_size(Vec2::new(124.0, 36.0));
                                            if ui.add(latest_btn).clicked() {
                                                app.trigger_play_episode(
                                                    anime.clone(),
                                                    last_ep,
                                                    app.episodes.clone(),
                                                    false,
                                                    ctx.clone(),
                                                );
                                            }
                                        }
                                    }

                                    if let Some((ref pep, _)) = primary_ep {
                                        let dl_lbl = if rtl {
                                            ui_text(
                                                lang,
                                                &format!(
                                                    "{} {} {}",
                                                    icons::DOWNLOAD_SIMPLE,
                                                    t_raw(lang, "np.download"),
                                                    ltr_iso(&format!("Ep {pep}"))
                                                ),
                                            )
                                        } else {
                                            format!("{}  Download Ep {pep}", icons::DOWNLOAD_SIMPLE)
                                        };
                                        let dl_btn = egui::Button::new(
                                            RichText::new(dl_lbl)
                                            .size(12.5)
                                            .color(Color32::from_rgb(220, 222, 232)),
                                        )
                                        .fill(Color32::from_rgb(28, 30, 40))
                                        .stroke(Stroke::new(1.0, Color32::from_rgb(54, 56, 70)))
                                        .corner_radius(CornerRadius::same(6))
                                        .min_size(Vec2::new(0.0, 36.0));
                                        if ui.add(dl_btn).clicked() {
                                            app.open_download_quality_prompt(
                                                anime.clone(),
                                                vec![pep.clone()],
                                                ctx.clone(),
                                            );
                                        }
                                    }

                                    let target_wp_ep = primary_ep
                                        .as_ref()
                                        .map(|(pep, _)| pep.clone())
                                        .or_else(|| app.episodes.first().cloned())
                                        .unwrap_or_else(|| "1".to_string());
                                    let wp_lbl = icon_label(
                                        lang,
                                        icons::TELEVISION,
                                        t_raw(lang, "wp.button"),
                                    );
                                    let wp_tip = ui_text(
                                        lang,
                                        &format!(
                                            "{} · {}",
                                            t_raw(lang, "wp.button"),
                                            ltr_iso(&target_wp_ep)
                                        ),
                                    );
                                    let wp_btn = egui::Button::new(
                                        RichText::new(wp_lbl)
                                            .size(12.5)
                                            .strong()
                                            .color(theme::accent_hover()),
                                    )
                                    .fill(Color32::from_rgb(28, 30, 40))
                                    .stroke(Stroke::new(1.0, theme::accent().linear_multiply(0.75)))
                                    .corner_radius(CornerRadius::same(6))
                                    .min_size(Vec2::new(0.0, 36.0));
                                    if ui.add(wp_btn).on_hover_text(wp_tip).clicked() {
                                        app.open_watch_party_launch_modal(
                                            anime.clone(),
                                            target_wp_ep,
                                            app.episodes.clone(),
                                            ctx.clone(),
                                        );
                                    }

                                    if app.sync_config.normalized_url().is_some() {
                                        let share_btn = egui::Button::new(
                                            RichText::new(icons::PAPER_PLANE_TILT.to_string())
                                                .size(14.0)
                                                .color(theme::accent_hover()),
                                        )
                                        .fill(Color32::from_rgb(28, 30, 40))
                                        .stroke(Stroke::new(1.0, Color32::from_rgb(54, 56, 70)))
                                        .corner_radius(CornerRadius::same(6))
                                        .min_size(Vec2::new(38.0, 36.0));
                                        if ui
                                            .add(share_btn)
                                            .on_hover_text(t(lang, "share.title"))
                                            .clicked()
                                        {
                                            app.open_share_modal(anime.clone(), ctx.clone());
                                        }
                                    }
                                });
                            }

                            // Expandable Synopsis
                            if let Some(ref desc) = anime.description {
                                ui.add_space(12.0);
                                let expand_id =
                                    ui.make_persistent_id(("det_desc_expand", &anime.anilist_id));
                                let expanded = ui
                                    .ctx()
                                    .data(|d| d.get_temp::<bool>(expand_id))
                                    .unwrap_or(false);
                                let char_count = desc.chars().count();
                                let needs_toggle = char_count > 260;
                                let shown_desc = if !expanded && needs_toggle {
                                    let short: String = desc.chars().take(260).collect();
                                    format!("{short}…")
                                } else {
                                    desc.clone()
                                };
                                ui.label(
                                    RichText::new(shown_desc)
                                        .size(13.2)
                                        .color(Color32::from_rgb(184, 188, 200)),
                                );
                                if needs_toggle {
                                    let toggle_txt = if expanded {
                                        t(lang, "details.show_less")
                                    } else {
                                        t(lang, "details.read_more")
                                    };
                                    if ui
                                        .add(
                                            egui::Button::new(
                                                RichText::new(toggle_txt)
                                                    .size(12.0)
                                                    .strong()
                                                    .color(Color32::from_rgb(235, 236, 244)),
                                            )
                                            .frame(false),
                                        )
                                        .clicked()
                                    {
                                        ui.ctx()
                                            .data_mut(|d| d.insert_temp(expand_id, !expanded));
                                    }
                                }
                            }

                            ui.add_space(12.0);
                            // Clean Watch Status + Collections shelf
                            let current_status = app
                                .library
                                .status_list_for(&anime.anilist_id)
                                .map(|l| l.id.clone());

                            ui.horizontal_wrapped(|ui| {
                                ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                ui.label(
                                    RichText::new(t(lang, "details.status"))
                                        .size(12.0)
                                        .strong()
                                        .color(theme::TEXT_MUTED),
                                );
                                let status_lists = app.library.status_lists.clone();
                                for list in status_lists {
                                    let active = current_status.as_deref() == Some(list.id.as_str());
                                    let lbl = localize_list_name(lang, &list.id, &list.name);
                                    let btn = if active {
                                        egui::Button::new(
                                            RichText::new(ui_text(
                                                lang,
                                                &format!("{} {lbl}", icons::CHECK),
                                            ))
                                            .size(12.0)
                                            .strong()
                                            .color(theme::on_accent()),
                                        )
                                        .fill(theme::accent())
                                        .stroke(Stroke::NONE)
                                        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                    } else {
                                        egui::Button::new(
                                            RichText::new(lbl)
                                                .size(12.0)
                                                .color(theme::TEXT_SECONDARY),
                                        )
                                        .fill(Color32::from_rgb(26, 28, 36))
                                        .stroke(Stroke::new(1.0, Color32::from_rgb(48, 50, 64)))
                                        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                    };
                                    if ui.add(btn).clicked() {
                                        if active {
                                            app.clear_anime_status(&anime);
                                        } else {
                                            app.assign_anime_status(&anime, &list.id, ctx);
                                        }
                                    }
                                }
                            });

                            ui.add_space(6.0);
                            ui.horizontal_wrapped(|ui| {
                                ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                ui.label(
                                    RichText::new(t(lang, "details.my_lists"))
                                        .size(12.0)
                                        .strong()
                                        .color(theme::TEXT_MUTED),
                                );
                                let collections = app.library.collections.clone();
                                for col in collections {
                                    let member = app
                                        .library
                                        .is_in_collection(&anime.anilist_id, &col.id);
                                    let lbl = localize_collection_name(lang, &col.id, &col.name);
                                    let btn = if member {
                                        egui::Button::new(
                                            RichText::new(ui_text(
                                                lang,
                                                &format!("{} {lbl}", icons::BOOKMARK_SIMPLE),
                                            ))
                                            .size(12.0)
                                            .strong()
                                            .color(Color32::WHITE),
                                        )
                                        .fill(Color32::from_rgb(32, 86, 56))
                                        .stroke(Stroke::new(1.0, theme::BADGE_ARABIC))
                                        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                    } else {
                                        egui::Button::new(
                                            RichText::new(ui_text(lang, &format!("+ {lbl}")))
                                                .size(12.0)
                                                .color(theme::TEXT_SECONDARY),
                                        )
                                        .fill(Color32::from_rgb(26, 28, 36))
                                        .stroke(Stroke::new(1.0, Color32::from_rgb(48, 50, 64)))
                                        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                    };
                                    if ui.add(btn).clicked() {
                                        app.toggle_anime_collection(&anime, &col.id, ctx);
                                    }
                                }
                            });
                        });
                    };
                    if stack_hero {
                        ui.vertical(|ui| render_hero_contents(ui, app));
                    } else {
                        ui.horizontal_top(|ui| render_hero_contents(ui, app));
                    }
                });

            // Upgraded Watch Order & Franchise Tree (for Anime & Movie collections)
            if !anime.is_cinema() || anime.is_movie_display() {
                render_franchise_selector(app, ui, ctx, &anime);
            }

            if anime.is_movie_display() {
                return;
            }

            ui.add_space(16.0);

            // Series Season Switcher (when multiple seasons exist)
            let series_meta = app
                .series_episodes_cache
                .get(&anime.anilist_id)
                .cloned()
                .unwrap_or_default();
            let mut seasons: Vec<u32> = Vec::new();
            for ep_tok in &app.episodes {
                if let Some((s, _)) = crate::cinema::parse_season_episode_token(ep_tok) {
                    if !seasons.contains(&s) {
                        seasons.push(s);
                    }
                }
            }
            seasons.sort_unstable();
            if anime.is_series() && !seasons.is_empty() && !seasons.contains(&app.selected_series_season) {
                app.selected_series_season = seasons[0];
            }
            let active_season_eps: Vec<String> = if anime.is_series() && !seasons.is_empty() {
                app.episodes
                    .iter()
                    .filter(|e| {
                        crate::cinema::parse_season_episode_token(e)
                            .is_some_and(|(s, _)| s == app.selected_series_season)
                    })
                    .cloned()
                    .collect()
            } else {
                app.episodes.clone()
            };

            // Episodes Section
            let batch_open_id = ui.make_persistent_id(("det_batch_open", &anime.anilist_id));
            let batch_open = ui
                .ctx()
                .data(|d| d.get_temp::<bool>(batch_open_id))
                .unwrap_or(false);
            let select_mode_id = ui.make_persistent_id(("det_select_mode", &anime.anilist_id));
            let select_set_id = ui.make_persistent_id(("det_selected_eps", &anime.anilist_id));
            let mut select_mode = ui
                .ctx()
                .data(|d| d.get_temp::<bool>(select_mode_id))
                .unwrap_or(false);
            let mut selected_eps = ui
                .ctx()
                .data(|d| d.get_temp::<HashSet<String>>(select_set_id))
                .unwrap_or_default();

            let clean_al = crate::miruro::extract_anilist_id(&anime.anilist_id).trim();
            let filler_map = if !anime.is_cinema() && !clean_al.is_empty() {
                app.filler_cache.get(clean_al).cloned()
            } else {
                None
            };
            let filler_count = filler_map
                .as_ref()
                .map(|m| m.filler_or_recap_count())
                .unwrap_or(0);
            let has_filler = filler_count > 0;
            let hide_filler = has_filler && app.hide_filler_ids.contains(clean_al);

            // Live Next Episode Countdown Banner (ongoing Anime & TV Series only)
            if !anime.is_movie_display() {
                if let Some(ref next_info) = app.details_next_episode {
                    if next_info.anilist_id == clean_al {
                        let now_unix = crate::next_episode::now_unix_secs();
                        if let Some(display) = crate::next_episode::format_details_countdown(next_info, now_unix, lang) {
                            let icon_glyph = if display.just_aired {
                                icons::CHECK_CIRCLE
                            } else if display.is_series {
                                icons::CALENDAR
                            } else {
                                icons::CLOCK
                            };
                            let icon_color = if display.just_aired {
                                Color32::from_rgb(16, 185, 129)
                            } else {
                                theme::accent_hover()
                            };
                            let card_fill = if theme::is_liquid_glass() {
                                theme::glass_card_fill()
                            } else {
                                theme::BG_SURFACE
                            };
                            egui::Frame::NONE
                                .fill(card_fill)
                                .stroke(Stroke::new(1.0, Color32::from_rgba_unmultiplied(255, 255, 255, 26)))
                                .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                .inner_margin(Margin::symmetric(14, 10))
                                .show(ui, |ui| {
                                    ui.set_width(ui.available_width());
                                    let render_body = |ui: &mut egui::Ui| {
                                        if !rtl {
                                            ui.label(RichText::new(icon_glyph).size(18.0).color(icon_color));
                                        }
                                        ui.vertical(|ui| {
                                            ui.spacing_mut().item_spacing.y = 2.0;
                                            ui.label(
                                                RichText::new(&display.primary)
                                                    .size(13.5)
                                                    .strong()
                                                    .color(theme::TEXT_PRIMARY),
                                            );
                                            if let Some(ref sub) = display.subtext {
                                                ui.label(
                                                    RichText::new(sub)
                                                        .size(11.5)
                                                        .color(theme::TEXT_SECONDARY),
                                                );
                                            }
                                        });
                                        if rtl {
                                            ui.label(RichText::new(icon_glyph).size(18.0).color(icon_color));
                                        }
                                    };
                                    if rtl {
                                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), render_body);
                                    } else {
                                        ui.horizontal(render_body);
                                    }
                                });
                            ui.add_space(10.0);
                            ctx.request_repaint_after(std::time::Duration::from_secs(if display.tick_seconds {
                                1
                            } else {
                                30
                            }));
                        }
                    }
                }
            }

            egui::Frame::NONE
                .fill(if theme::is_liquid_glass() { theme::glass_card_fill() } else { SECTION_BG })
                .corner_radius(CornerRadius::same(theme::RADIUS_LG))
                .inner_margin(Margin::same(16))
                .stroke(Stroke::new(1.0, theme::glass_border_subtle()))
                .show(ui, |ui| {
                    // Clean Episodes Header
                    let ep_avail_w = ui.available_width().max(200.0);
                    let active_visible_eps: Vec<String> = {
                        let base = if anime.is_series() && !active_season_eps.is_empty() {
                            active_season_eps.clone()
                        } else {
                            app.episodes.clone()
                        };
                        if hide_filler {
                            if let Some(ref fm) = filler_map {
                                base.into_iter()
                                    .filter(|ep| {
                                        crate::filler::parse_episode_int(ep)
                                            .map(|n| !fm.is_filler_or_recap(n))
                                            .unwrap_or(true)
                                    })
                                    .collect()
                            } else {
                                base
                            }
                        } else {
                            base
                        }
                    };
                    let ep_len = active_visible_eps.len();
                    let season_watched_count = active_visible_eps
                        .iter()
                        .filter(|e| watched_set.contains(*e))
                        .count();
                    let season_next_up = compute_next_up_episode(
                        &active_visible_eps,
                        &watched_set,
                        &in_progress_set,
                    );
                    let draw_ep_title = |ui: &mut egui::Ui, ep_len: usize| {
                        ui.label(
                            RichText::new(t(lang, "details.episodes"))
                                .size(19.0)
                                .strong()
                                .color(Color32::WHITE),
                        );
                        theme::pill_badge(
                            ui,
                            &ep_len.to_string(),
                            Color32::WHITE,
                            Color32::from_rgb(38, 40, 50),
                        );
                        if ep_len > 0 {
                            let counter_raw = format!("{season_watched_count} / {ep_len}");
                            let counter_txt = if rtl {
                                ui_text(
                                    lang,
                                    &format!("{} {}", icons::CHECK, ltr_iso(&counter_raw)),
                                )
                            } else {
                                format!("{} {counter_raw}", icons::CHECK)
                            };
                            let frac = (season_watched_count as f32 / ep_len as f32).clamp(0.0, 1.0);
                            let resp = egui::Frame::NONE
                                .fill(theme::ep_watched_bg())
                                .corner_radius(CornerRadius::same(theme::RADIUS_SM))
                                .inner_margin(Margin::symmetric(8, 3))
                                .stroke(Stroke::new(1.0, theme::ep_watched_border()))
                                .show(ui, |ui| {
                                    ui.label(
                                        RichText::new(counter_txt)
                                            .size(11.5)
                                            .strong()
                                            .color(theme::ep_watched_accent()),
                                    );
                                })
                                .response;
                            if frac > 0.0 {
                                let bar_r = Rect::from_min_size(
                                    Pos2::new(resp.rect.left() + 4.0, resp.rect.bottom() - 2.5),
                                    Vec2::new(((resp.rect.width() - 8.0) * frac).max(4.0), 2.0),
                                );
                                ui.painter().rect_filled(
                                    bar_r,
                                    CornerRadius::same(1),
                                    theme::ep_watched_accent(),
                                );
                            }
                        }
                    };
                    let draw_ep_controls =
                        |ui: &mut egui::Ui, app: &mut EmaApp, select_mode: &mut bool| {
                            if has_filler {
                                let hf_lbl = ui_text(
                                    lang,
                                    &format!(
                                        "{} ({})",
                                        t_raw(lang, "details.hide_filler"),
                                        ltr_iso(&filler_count.to_string())
                                    ),
                                );
                                let hf_btn = if hide_filler {
                                    egui::Button::new(
                                        RichText::new(hf_lbl)
                                            .size(12.0)
                                            .strong()
                                            .color(Color32::from_rgb(254, 243, 199)),
                                    )
                                    .fill(Color32::from_rgba_unmultiplied(245, 158, 11, 56))
                                    .stroke(Stroke::new(1.0, Color32::from_rgb(245, 158, 11)))
                                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                    .min_size(Vec2::new(0.0, 28.0))
                                } else {
                                    theme::secondary_button(hf_lbl)
                                };
                                if ui.add(hf_btn).clicked() {
                                    app.toggle_hide_filler(&anime.anilist_id);
                                }
                            }
                            let batch_lbl = icon_label(
                                lang,
                                if batch_open {
                                    icons::CARET_UP
                                } else {
                                    icons::CARET_DOWN
                                },
                                t_raw(lang, "details.batch_range"),
                            );
                            if ui.add(theme::secondary_button(batch_lbl)).clicked() {
                                ui.ctx()
                                    .data_mut(|d| d.insert_temp(batch_open_id, !batch_open));
                            }

                            if !app.episodes.is_empty() {
                                if ui
                                    .add(theme::secondary_button(icon_label(
                                        lang,
                                        icons::DOWNLOAD_SIMPLE,
                                        t_raw(lang, "details.download_season"),
                                    )))
                                    .clicked()
                                {
                                    let all_eps = if anime.is_series() && !active_season_eps.is_empty() {
                                        active_season_eps.clone()
                                    } else if hide_filler {
                                        if let Some(ref fm) = filler_map {
                                            app.episodes
                                                .iter()
                                                .filter(|ep| {
                                                    crate::filler::parse_episode_int(ep)
                                                        .map(|n| !fm.is_filler_or_recap(n))
                                                        .unwrap_or(true)
                                                })
                                                .cloned()
                                                .collect()
                                        } else {
                                            app.episodes.clone()
                                        }
                                    } else {
                                        app.episodes.clone()
                                    };
                                    app.open_download_quality_prompt(
                                        anime.clone(),
                                        all_eps,
                                        ctx.clone(),
                                    );
                                }

                                let sel_btn = if *select_mode {
                                    theme::primary_button(icon_label(
                                        lang,
                                        icons::CHECK,
                                        t_raw(lang, "details.done_selecting"),
                                    ))
                                } else {
                                    theme::secondary_button(icon_label(
                                        lang,
                                        icons::CHECK_SQUARE,
                                        t_raw(lang, "details.select_multiple"),
                                    ))
                                };
                                if ui.add(sel_btn).clicked() {
                                    *select_mode = !*select_mode;
                                    ui.ctx()
                                        .data_mut(|d| d.insert_temp(select_mode_id, *select_mode));
                                }
                            }

                            ui.add_sized(
                                [125.0_f32.min(ui.available_width().max(80.0)), 28.0],
                                egui::TextEdit::singleline(&mut app.episode_filter)
                                    .hint_text(t(lang, "details.filter_ep")),
                            );
                        };

                    if ep_avail_w < 760.0 {
                        ui.horizontal_wrapped(|ui| draw_ep_title(ui, ep_len));
                        ui.add_space(6.0);
                        ui.horizontal_wrapped(|ui| draw_ep_controls(ui, app, &mut select_mode));
                    } else {
                        theme::header_row_dir(
                            ui,
                            rtl,
                            |ui| draw_ep_title(ui, ep_len),
                            |ui| draw_ep_controls(ui, app, &mut select_mode),
                        );
                    }

                    // Multi-select download bar (when Select Multiple is active)
                    if select_mode && !app.episodes.is_empty() {
                        ui.add_space(10.0);
                        egui::Frame::NONE
                            .fill(theme::accent_subtle())
                            .corner_radius(CornerRadius::same(8))
                            .inner_margin(Margin::symmetric(12, 8))
                            .stroke(Stroke::new(1.0, theme::accent()))
                            .show(ui, |ui| {
                                ui.horizontal_wrapped(|ui| {
                                    let sel_msg = if rtl {
                                        ui_text(lang, &format!("المحدد: {}", selected_eps.len()))
                                    } else {
                                        format!(
                                            "Click episodes below to select ({} selected)",
                                            selected_eps.len()
                                        )
                                    };
                                    ui.label(
                                        RichText::new(sel_msg)
                                            .size(12.5)
                                            .strong()
                                            .color(Color32::WHITE),
                                    );
                                    if ui
                                        .add(theme::secondary_button(t(lang, "details.select_all")))
                                        .clicked()
                                    {
                                        for ep in &app.episodes {
                                            selected_eps.insert(ep.clone());
                                        }
                                    }
                                    if ui
                                        .add(theme::secondary_button(t(lang, "details.clear")))
                                        .clicked()
                                    {
                                        selected_eps.clear();
                                    }
                                    let dl_btn_layout = if rtl {
                                        egui::Layout::left_to_right(egui::Align::Center)
                                    } else {
                                        egui::Layout::right_to_left(egui::Align::Center)
                                    };
                                    ui.with_layout(dl_btn_layout, |ui| {
                                        let dl_count = selected_eps.len();
                                        let btn = theme::primary_button(ui_text(
                                            lang,
                                            &format!(
                                                "{} {} ({dl_count})",
                                                icons::DOWNLOAD_SIMPLE,
                                                t_raw(lang, "details.download_selected")
                                            ),
                                        ));
                                        if ui.add_enabled(dl_count > 0, btn).clicked() {
                                            let ordered: Vec<String> = app
                                                .episodes
                                                .iter()
                                                .filter(|e| selected_eps.contains(*e))
                                                .cloned()
                                                .collect();
                                            selected_eps.clear();
                                            select_mode = false;
                                            ui.ctx().data_mut(|d| {
                                                d.insert_temp(select_mode_id, false);
                                            });
                                            app.open_download_quality_prompt(
                                                anime.clone(),
                                                ordered,
                                                ctx.clone(),
                                            );
                                        }
                                    });
                                });
                                if !selected_eps.is_empty() {
                                    ui.add_space(6.0);
                                    ui.horizontal_wrapped(|ui| {
                                        ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                        let sel_ordered: Vec<String> = active_visible_eps
                                            .iter()
                                            .filter(|e| selected_eps.contains(*e))
                                            .cloned()
                                            .collect();
                                        let mw_btn = egui::Button::new(
                                            RichText::new(icon_label(
                                                lang,
                                                icons::CHECK_CIRCLE,
                                                t_raw(lang, "details.mark_watched"),
                                            ))
                                            .size(11.5)
                                            .strong()
                                            .color(theme::ep_watched_accent()),
                                        )
                                        .fill(theme::ep_watched_bg())
                                        .stroke(Stroke::new(1.0, theme::ep_watched_border()))
                                        .corner_radius(CornerRadius::same(theme::RADIUS_SM));
                                        if ui.add(mw_btn).clicked() {
                                            app.set_episodes_watched_manual(
                                                &anime.anilist_id,
                                                &sel_ordered,
                                                true,
                                                ctx,
                                            );
                                            selected_eps.clear();
                                            select_mode = false;
                                            ui.ctx().data_mut(|d| {
                                                d.insert_temp(select_mode_id, false);
                                            });
                                        }
                                        if ui
                                            .add(theme::secondary_button(icon_label(
                                                lang,
                                                icons::CIRCLE,
                                                t_raw(lang, "details.mark_unwatched"),
                                            )))
                                            .clicked()
                                        {
                                            app.set_episodes_watched_manual(
                                                &anime.anilist_id,
                                                &sel_ordered,
                                                false,
                                                ctx,
                                            );
                                            selected_eps.clear();
                                            select_mode = false;
                                            ui.ctx().data_mut(|d| {
                                                d.insert_temp(select_mode_id, false);
                                            });
                                        }
                                        if sel_ordered.len() == 1 {
                                            let target = sel_ordered[0].clone();
                                            if !preceding_episodes_in_season(
                                                &active_visible_eps,
                                                &target,
                                            )
                                            .is_empty()
                                            {
                                                if ui
                                                    .add(theme::secondary_button(icon_label(
                                                        lang,
                                                        icons::CHECKS,
                                                        t_raw(lang, "details.mark_prev_watched"),
                                                    )))
                                                    .clicked()
                                                {
                                                    app.mark_all_previous_watched(
                                                        &anime.anilist_id,
                                                        &target,
                                                        &active_visible_eps,
                                                        ctx,
                                                    );
                                                    selected_eps.clear();
                                                    select_mode = false;
                                                    ui.ctx().data_mut(|d| {
                                                        d.insert_temp(select_mode_id, false);
                                                    });
                                                }
                                            }
                                        }
                                    });
                                }
                            });
                    }

                    // Collapsible Batch / Range Drawer
                    if batch_open {
                        ui.add_space(10.0);
                        egui::Frame::NONE
                            .fill(Color32::from_rgb(22, 24, 33))
                            .corner_radius(CornerRadius::same(8))
                            .inner_margin(Margin::symmetric(12, 10))
                            .stroke(Stroke::new(1.0, Color32::from_rgb(44, 46, 60)))
                            .show(ui, |ui| {
                                ui.horizontal_wrapped(|ui| {
                                    ui.label(
                                        RichText::new(t(lang, "details.range_label"))
                                            .size(12.5)
                                            .color(theme::TEXT_SECONDARY),
                                    );
                                    ui.add_sized(
                                        [140.0, 28.0],
                                        egui::TextEdit::singleline(&mut app.range_spec)
                                            .hint_text("e.g. 1-5 or -1"),
                                    );
                                    if ui
                                        .add(theme::primary_button(icon_label(
                                            lang,
                                            icons::PLAY,
                                            t_raw(lang, "details.play_range"),
                                        )))
                                        .clicked()
                                    {
                                        app.trigger_play_range(false, ctx.clone());
                                    }
                                    if ui
                                        .add(theme::secondary_button(icon_label(
                                            lang,
                                            icons::DOWNLOAD_SIMPLE,
                                            t_raw(lang, "details.download_range"),
                                        )))
                                        .clicked()
                                    {
                                        app.trigger_play_range(true, ctx.clone());
                                    }
                                });
                            });
                    }

                    if anime.is_series() && seasons.len() > 1 {
                        ui.add_space(10.0);
                        ui.horizontal_wrapped(|ui| {
                            ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                            for s in &seasons {
                                let selected = app.selected_series_season == *s;
                                let lbl = ui_text(
                                    lang,
                                    &format!("{} {}", t_raw(lang, "details.season"), s),
                                );
                                let btn = if selected {
                                    egui::Button::new(
                                        RichText::new(lbl)
                                            .size(12.5)
                                            .strong()
                                            .color(theme::on_accent()),
                                    )
                                    .fill(theme::accent())
                                    .stroke(Stroke::NONE)
                                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                } else {
                                    egui::Button::new(
                                        RichText::new(lbl)
                                            .size(12.5)
                                            .color(theme::TEXT_SECONDARY),
                                    )
                                    .fill(Color32::from_rgb(26, 28, 36))
                                    .stroke(Stroke::new(1.0, Color32::from_rgb(48, 50, 64)))
                                    .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                };
                                if ui.add(btn).clicked() {
                                    app.selected_series_season = *s;
                                }
                            }
                        });
                    }

                    ui.add_space(12.0);

                    if app.episodes.is_empty() {
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new(t(lang, "details.no_episodes"))
                                    .color(theme::TEXT_SECONDARY),
                            );
                            if ui
                                .add(theme::secondary_button(icon_label(
                                    lang,
                                    icons::ARROWS_CLOCKWISE,
                                    t_raw(lang, "details.reload_episodes"),
                                )))
                                .clicked()
                            {
                                app.trigger_load_episodes(anime.clone(), ctx.clone());
                            }
                        });
                    } else {
                        let filter = app.episode_filter.trim().to_ascii_lowercase();
                        let full_eps = app.episodes.clone();
                        let raw_eps = if anime.is_series() && !active_season_eps.is_empty() {
                            active_season_eps
                        } else {
                            full_eps.clone()
                        };
                        let eps: Vec<String> = if hide_filler {
                            if let Some(ref fm) = filler_map {
                                raw_eps
                                    .into_iter()
                                    .filter(|ep| {
                                        crate::filler::parse_episode_int(ep)
                                            .map(|n| !fm.is_filler_or_recap(n))
                                            .unwrap_or(true)
                                    })
                                    .collect()
                            } else {
                                raw_eps
                            }
                        } else {
                            raw_eps
                        };
                        let page_size = 100usize;
                        let page_id = ui.make_persistent_id(("det_ep_page", &anime.anilist_id));

                        // Pagination tabs for long-running shows (>100 episodes) when unfiltered
                        let (slice_start, slice_end) = if filter.is_empty() && eps.len() > page_size
                        {
                            let total_pages = eps.len().div_ceil(page_size);
                            let default_page = watched_idx
                                .and_then(|wi| full_eps.get(wi))
                                .and_then(|wep| eps.iter().position(|e| e == wep))
                                .map(|wi| wi / page_size)
                                .unwrap_or(0)
                                .min(total_pages - 1);
                            let mut cur_page = ui
                                .ctx()
                                .data(|d| d.get_temp::<usize>(page_id))
                                .unwrap_or(default_page)
                                .min(total_pages - 1);

                            ui.horizontal_wrapped(|ui| {
                                ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                for p in 0..total_pages {
                                    let s_i = p * page_size;
                                    let e_i = ((p + 1) * page_size).min(eps.len());
                                    let lbl = format!("{}–{}", eps[s_i], eps[e_i - 1]);
                                    let btn = if p == cur_page {
                                        egui::Button::new(
                                            RichText::new(lbl)
                                                .size(12.0)
                                                .strong()
                                                .color(theme::on_accent()),
                                        )
                                        .fill(theme::accent())
                                        .stroke(Stroke::NONE)
                                        .corner_radius(CornerRadius::same(theme::RADIUS_XS))
                                    } else {
                                        theme::secondary_button(lbl)
                                    };
                                    if ui.add(btn).clicked() {
                                        cur_page = p;
                                    }
                                }
                            });
                            ui.ctx().data_mut(|d| d.insert_temp(page_id, cur_page));
                            ui.add_space(10.0);

                            let s_i = cur_page * page_size;
                            let e_i = ((cur_page + 1) * page_size).min(eps.len());
                            (s_i, e_i)
                        } else {
                            (0, eps.len())
                        };

                        let visible_eps: Vec<(usize, &String)> = eps[slice_start..slice_end]
                            .iter()
                            .enumerate()
                            .map(|(offset, ep)| (slice_start + offset, ep))
                            .filter(|(_, ep)| {
                                if filter.is_empty() {
                                    return true;
                                }
                                if ep.to_ascii_lowercase().contains(&filter) {
                                    return true;
                                }
                                series_meta
                                    .iter()
                                    .find(|m| m.token == **ep)
                                    .is_some_and(|m| m.title.to_ascii_lowercase().contains(&filter))
                            })
                            .collect();

                        if visible_eps.is_empty() {
                            ui.label(
                                RichText::new(format!("No episodes matching '{filter}'."))
                                    .color(theme::TEXT_SECONDARY),
                            );
                        } else {
                            let avail_w = (ui.available_width() - 2.0).max(160.0);
                            let gap = 10.0_f32;
                            let min_tile_w = 228.0_f32.min(avail_w);
                            let cols = ((avail_w + gap) / (min_tile_w + gap))
                                .floor()
                                .clamp(1.0, 6.0) as usize;
                            let tile_w = ((avail_w - gap * (cols.saturating_sub(1) as f32))
                                / cols as f32)
                                .floor()
                                .max(min_tile_w);

                            for row in visible_eps.chunks(cols) {
                                ui.horizontal(|ui| {
                                    ui.spacing_mut().item_spacing = Vec2::new(gap, gap);
                                    for &(ep_idx, ep) in row {
                                        let ep_title = series_meta
                                            .iter()
                                            .find(|m| m.token == *ep)
                                            .map(|m| m.title.trim())
                                            .filter(|t| !t.is_empty());
                                        let orig_idx = full_eps
                                            .iter()
                                            .position(|e| e == ep)
                                            .unwrap_or(ep_idx);
                                        let fk = if has_filler {
                                            filler_map.as_ref().and_then(|fm| {
                                                crate::filler::parse_episode_int(ep)
                                                    .map(|n| fm.kind_for(n))
                                            })
                                        } else {
                                            None
                                        };
                                        let ep_is_watched = watched_set.contains(ep);
                                        let ep_res = resume_map.get(ep);
                                        let ep_is_next =
                                            season_next_up.as_deref() == Some(ep.as_str());
                                        render_episode_tile_with_title(
                                            app,
                                            ui,
                                            ctx,
                                            &anime,
                                            &full_eps,
                                            &active_visible_eps,
                                            ep,
                                            orig_idx,
                                            ep_title,
                                            fk,
                                            last_hist.as_ref(),
                                            watched_idx,
                                            ep_is_watched,
                                            ep_res,
                                            ep_is_next,
                                            tile_w,
                                            select_mode,
                                            &mut selected_eps,
                                        );
                                    }
                                });
                                ui.add_space(10.0);
                            }
                        }
                    }

                    ui.ctx()
                        .data_mut(|d| d.insert_temp(select_set_id, selected_eps));
                });
            ui.add_space(18.0);
        });
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk_entry(
        id: &str,
        title: &str,
        format: Option<&str>,
        relation_type: &str,
        year: u32,
        month: u32,
        day: u32,
    ) -> FranchiseEntry {
        FranchiseEntry {
            anilist_id: id.to_string(),
            title: title.to_string(),
            english_title: Some(title.to_string()),
            romaji_title: None,
            format: format.map(str::to_string),
            relation_type: relation_type.to_string(),
            season_year: Some(year),
            start_date: (Some(year), Some(month), Some(day)),
            total_episodes: Some(12),
            score: Some(85),
            cover_url: None,
            genres: Vec::new(),
            description: None,
            mal_id: String::new(),
            media_kind: MediaKind::Anime,
            imdb_id: None,
            tmdb_id: None,
        }
    }

    #[test]
    fn sorts_main_story_chronologically_and_pushes_side_content_to_bottom() {
        let mut entries = vec![
            mk_entry("10", "Show OVA", Some("OVA"), "SIDE_STORY", 2020, 6, 1),
            mk_entry("20", "Show Season 3", Some("TV"), "SEQUEL", 2024, 1, 10),
            mk_entry("30", "Show Recap Movie", Some("MOVIE"), "SUMMARY", 2022, 8, 1),
            mk_entry("40", "Show Canon Movie", Some("MOVIE"), "SEQUEL", 2022, 11, 5),
            mk_entry("50", "Show ONA", Some("ONA"), "SIDE_STORY", 2021, 3, 15),
            mk_entry("60", "Show Season 1", Some("TV"), "PREQUEL", 2020, 4, 1),
            mk_entry("70", "Show Special", Some("SPECIAL"), "SIDE_STORY", 2021, 9, 2),
            mk_entry("80", "Show Digest Recap", Some("MOVIE"), "RELATED", 2023, 2, 1),
            mk_entry("90", "Show Season 2", Some("TV"), "CURRENT", 2022, 4, 3),
            mk_entry("100", "Show Spin-Off", Some("TV"), "Spin-Off", 2021, 12, 1),
        ];

        sort_franchise_entries(&mut entries);
        let ordered: Vec<&str> = entries.iter().map(|e| e.title.as_str()).collect();
        assert_eq!(
            ordered,
            vec![
                "Show Season 1",
                "Show Season 2",
                "Show Canon Movie",
                "Show Season 3",
                "Show OVA",
                "Show ONA",
                "Show Special",
                "Show Spin-Off",
                "Show Recap Movie",
                "Show Digest Recap",
            ]
        );
    }
}
