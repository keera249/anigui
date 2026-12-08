use crate::arabic_text::shape_for_egui;
use crate::discovery::{genre_label_raw, normalize_genre_key};
use crate::i18n::{
    AppLanguage, icon_label, localize_collection_name, localize_list_name, ltr_iso, t, t_raw,
    ui_text,
};
use crate::models::{FranchiseEntry, HistoryEntry, PlayerKind};
use crate::posters::{cover_crop_uv, draw_poster_2_3};
use crate::theme;
use crate::ui::{AniGuiApp, NavTab};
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

fn format_franchise_entry_meta(entry: &FranchiseEntry) -> String {
    let mut parts = Vec::new();
    if let Some(ref fmt) = entry.format {
        parts.push(fmt.clone());
    }
    if let Some(yr) = entry.season_year {
        parts.push(yr.to_string());
    }
    if let Some(eps) = entry.total_episodes {
        if eps == 1 && entry.format.as_deref() == Some("MOVIE") {
            parts.push("Movie".to_string());
        } else {
            parts.push(format!("{eps} eps"));
        }
    }
    parts.join(" · ")
}

fn render_franchise_selector(
    app: &mut AniGuiApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    anime: &crate::models::AnimeSearchResult,
) {
    let lang = app.lang();
    let is_loading = app.franchise_loading_id.as_deref() == Some(anime.anilist_id.as_str());
    let mut entries = app
        .franchise_cache
        .get(&anime.anilist_id)
        .cloned()
        .unwrap_or_default();

    if !is_loading && entries.len() <= 1 {
        return;
    }

    sort_franchise_entries(&mut entries);
    let first_side_idx = entries.iter().position(is_side_content);

    ui.add_space(10.0);
    let open_id = ui.make_persistent_id(("det_franchise_open", &anime.anilist_id));
    let mut is_open = ui
        .ctx()
        .data(|d| d.get_temp::<bool>(open_id))
        .unwrap_or(false);

    if is_loading && entries.is_empty() {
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

    let cur_pos = entries
        .iter()
        .position(|e| e.anilist_id == anime.anilist_id);
    let cur_label = cur_pos
        .and_then(|i| entries.get(i))
        .map(|e| {
            let fmt = e.format.as_deref().unwrap_or("ANIME");
            let yr = e
                .season_year
                .map(|y| format!(" ({y})"))
                .unwrap_or_default();
            if lang == AppLanguage::Arabic {
                ui_text(
                    lang,
                    &format!(
                        "الحالي: {} [{}]  ·  {}/{}",
                        ltr_iso(&e.title),
                        ltr_iso(&format!("{fmt}{yr}")),
                        cur_pos.unwrap_or(0) + 1,
                        entries.len()
                    ),
                )
            } else {
                format!(
                    "Currently viewing: {} [{fmt}{yr}]  ·  {} of {}",
                    shape_for_egui(&e.title),
                    cur_pos.unwrap_or(0) + 1,
                    entries.len()
                )
            }
        })
        .unwrap_or_else(|| format!("Seasons & Movies ({})", entries.len()));

    let caret = if is_open { icons::CARET_UP } else { icons::CARET_DOWN };
    let btn_resp = ui.add(
        egui::Button::new(
            RichText::new(format!("{}  {cur_label}  {caret}", icons::STACK))
                .size(12.5)
                .strong()
                .color(Color32::WHITE),
        )
        .truncate()
        .fill(theme::glass_elevated_fill())
        .stroke(Stroke::new(
            1.0,
            if is_open {
                theme::accent()
            } else {
                theme::glass_border_strong()
            },
        ))
        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
        .min_size(Vec2::new(0.0, 32.0)),
    );

    if btn_resp.clicked() {
        is_open = !is_open;
        ui.ctx().data_mut(|d| d.insert_temp(open_id, is_open));
    }

    if is_open {
        if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
            ui.ctx().data_mut(|d| d.insert_temp(open_id, false));
            return;
        }

        let anchor = btn_resp.rect;
        let screen_rect = ctx.input(|i| i.content_rect());
        let max_screen_w = (screen_rect.width() - 30.0).max(200.0);
        let drop_w = anchor.width().max(420.0).min(520.0).min(max_screen_w);
        let min_x = screen_rect.left() + 8.0;
        let max_x = (screen_rect.right() - drop_w - 30.0).max(min_x);
        let drop_x = anchor.left().clamp(min_x, max_x);

        let space_below = (screen_rect.bottom() - anchor.bottom() - 16.0).max(0.0);
        let space_above = (anchor.top() - screen_rect.top() - 16.0).max(0.0);
        let open_above = space_below < 220.0 && space_above > space_below;
        let avail_h = if open_above { space_above } else { space_below };
        let scroll_max_h = (avail_h - 60.0).clamp(140.0, 360.0);
        let (drop_pos, drop_pivot) = if open_above {
            (Pos2::new(drop_x, (anchor.top() - 6.0).max(screen_rect.top() + 8.0)), Align2::LEFT_BOTTOM)
        } else {
            (Pos2::new(drop_x, (anchor.bottom() + 6.0).min(screen_rect.bottom() - 80.0)), Align2::LEFT_TOP)
        };

        let mut close_clicked = false;
        let area_resp = egui::Area::new(egui::Id::new(("det_franchise_dropdown", &anime.anilist_id)))
            .order(egui::Order::Foreground)
            .pivot(drop_pivot)
            .fixed_pos(drop_pos)
            .show(ctx, |ui| {
                theme::modal_frame()
                    .inner_margin(Margin::same(10))
                    .show(ui, |ui| {
                        ui.set_width(drop_w);
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new(t(lang, "details.franchise_header"))
                                    .size(10.5)
                                    .strong()
                                    .color(theme::accent()),
                            );
                            ui.with_layout(
                                egui::Layout::right_to_left(egui::Align::Center),
                                |ui| {
                                    if ui
                                        .add(
                                            egui::Button::new(
                                                RichText::new(icons::X.to_string())
                                                    .size(12.0)
                                                    .color(theme::TEXT_SECONDARY),
                                            )
                                            .frame(false),
                                        )
                                        .clicked()
                                    {
                                        close_clicked = true;
                                    }
                                    let count_lbl = if lang == AppLanguage::Arabic {
                                        ui_text(lang, &format!("{} أجزاء", ltr_iso(&entries.len().to_string())))
                                    } else {
                                        format!("{} entries", entries.len())
                                    };
                                    ui.label(
                                        RichText::new(count_lbl)
                                            .size(11.0)
                                            .color(theme::TEXT_MUTED),
                                    );
                                },
                            );
                        });
                        ui.add_space(6.0);

                        egui::ScrollArea::vertical()
                            .id_salt(("det_franchise_list_scroll", &anime.anilist_id))
                            .max_height(scroll_max_h)
                            .show(ui, |ui| {
                                for (idx, item) in entries.iter().enumerate() {
                                    if first_side_idx == Some(idx) && idx > 0 {
                                        ui.add_space(2.0);
                                        ui.horizontal(|ui| {
                                            ui.set_width((drop_w - 22.0).max(200.0));
                                            let avail = ui.available_width();
                                            let label_text = "OVA / ONA / SPECIAL / RECAP";
                                            let line_w = ((avail - 190.0) * 0.5).max(16.0);
                                            let (lrect, _) = ui.allocate_exact_size(
                                                Vec2::new(line_w, 12.0),
                                                Sense::hover(),
                                            );
                                            ui.painter().line_segment(
                                                [
                                                    Pos2::new(lrect.left(), lrect.center().y),
                                                    Pos2::new(lrect.right(), lrect.center().y),
                                                ],
                                                Stroke::new(1.0, theme::BORDER_SUBTLE),
                                            );
                                            ui.label(
                                                RichText::new(label_text)
                                                    .size(10.0)
                                                    .strong()
                                                    .color(theme::TEXT_MUTED),
                                            );
                                            let (rrect, _) = ui.allocate_exact_size(
                                                Vec2::new(line_w, 12.0),
                                                Sense::hover(),
                                            );
                                            ui.painter().line_segment(
                                                [
                                                    Pos2::new(rrect.left(), rrect.center().y),
                                                    Pos2::new(rrect.right(), rrect.center().y),
                                                ],
                                                Stroke::new(1.0, theme::BORDER_SUBTLE),
                                            );
                                        });
                                        ui.add_space(4.0);
                                    }
                                    let is_cur = item.anilist_id == anime.anilist_id;
                                    let row_id = ui.make_persistent_id((
                                        "det_fr_row",
                                        &anime.anilist_id,
                                        &item.anilist_id,
                                    ));
                                    let hover_id = ui.make_persistent_id((
                                        "det_fr_row_hover",
                                        &anime.anilist_id,
                                        &item.anilist_id,
                                    ));
                                    let was_hovered = ui
                                        .ctx()
                                        .data(|d| d.get_temp::<bool>(hover_id))
                                        .unwrap_or(false);

                                    let row_bg = if is_cur {
                                        theme::accent_subtle()
                                    } else if was_hovered {
                                        Color32::from_rgb(36, 39, 54)
                                    } else {
                                        Color32::from_rgb(24, 26, 35)
                                    };
                                    let row_stroke = if is_cur {
                                        Stroke::new(1.2, theme::accent())
                                    } else if was_hovered {
                                        Stroke::new(1.1, Color32::from_rgb(112, 118, 148))
                                    } else {
                                        Stroke::new(1.0, Color32::from_rgb(42, 44, 58))
                                    };
                                    let row_frame = egui::Frame::NONE
                                        .fill(row_bg)
                                        .corner_radius(CornerRadius::same(theme::RADIUS_MD))
                                        .inner_margin(Margin::same(8))
                                        .stroke(row_stroke);

                                    let frame_resp = row_frame
                                        .show(ui, |ui| {
                                            ui.set_width((drop_w - 22.0).max(200.0));
                                            ui.horizontal(|ui| {
                                                let _ = draw_poster_2_3(
                                                    ui,
                                                    &app.posters.textures,
                                                    &item.anilist_id,
                                                    &item.title,
                                                    38.0,
                                                    None,
                                                    Sense::hover(),
                                                );
                                                ui.add_space(8.0);
                                                ui.vertical(|ui| {
                                                    ui.horizontal(|ui| {
                                                        ui.label(
                                                            RichText::new(format!(
                                                                "{}. {}",
                                                                idx + 1,
                                                                shape_for_egui(&item.title)
                                                            ))
                                                            .size(13.0)
                                                            .strong()
                                                            .color(Color32::WHITE),
                                                        );
                                                    });
                                                    ui.add_space(2.0);
                                                    ui.horizontal_wrapped(|ui| {
                                                        ui.spacing_mut().item_spacing =
                                                            Vec2::new(6.0, 2.0);
                                                        if let Some(ref fmt) = item.format {
                                                            theme::pill_badge(
                                                                ui,
                                                                fmt,
                                                                Color32::WHITE,
                                                                Color32::from_rgb(40, 42, 56),
                                                            );
                                                        }
                                                        let meta_str =
                                                            format_franchise_entry_meta(item);
                                                        if !meta_str.is_empty() {
                                                            ui.label(
                                                                RichText::new(meta_str)
                                                                    .size(11.5)
                                                                    .color(theme::TEXT_SECONDARY),
                                                            );
                                                        }
                                                        if is_cur {
                                                            let viewing_lbl = if lang == AppLanguage::Arabic {
                                                                ui_text(lang, "الحالي")
                                                            } else {
                                                                "Viewing".to_string()
                                                            };
                                                            theme::pill_badge(
                                                                ui,
                                                                &viewing_lbl,
                                                                theme::on_accent(),
                                                                theme::accent(),
                                                            );
                                                        }
                                                    });
                                                });
                                            });
                                        })
                                        .response;

                                    let item_resp = ui.interact(frame_resp.rect, row_id, Sense::click());
                                    ui.ctx().data_mut(|d| d.insert_temp(hover_id, item_resp.hovered()));
                                    if item_resp.hovered() {
                                        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
                                    }
                                    if item_resp.clicked() {
                                        ui.ctx().data_mut(|d| d.insert_temp(open_id, false));
                                        if !is_cur {
                                            app.open_anime_details(
                                                item.to_anime_search_result(),
                                                None,
                                                ctx.clone(),
                                            );
                                        }
                                    }
                                    ui.add_space(5.0);
                                }
                            });
                    });
            });

        if close_clicked {
            ui.ctx().data_mut(|d| d.insert_temp(open_id, false));
        } else if ctx.input(|i| i.pointer.any_click()) {
            if let Some(pos) = ctx.input(|i| i.pointer.interact_pos()) {
                if !area_resp.response.rect.contains(pos) && !anchor.contains(pos) {
                    ui.ctx().data_mut(|d| d.insert_temp(open_id, false));
                }
            }
        }
    }
}

fn next_ep_after(episodes: &[String], current: &str) -> Option<String> {
    let pos = episodes.iter().position(|e| e == current)?;
    episodes.get(pos + 1).cloned()
}

fn draw_details_poster(
    app: &AniGuiApp,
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
    app: &mut AniGuiApp,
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
        ep,
        ep_idx,
        None,
        last_hist,
        watched_idx,
        tile_w,
        select_mode,
        selected_eps,
    )
}

#[allow(clippy::too_many_arguments)]
fn render_episode_tile_with_title(
    app: &mut AniGuiApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    anime: &crate::models::AnimeSearchResult,
    episodes: &[String],
    ep: &str,
    ep_idx: usize,
    ep_title: Option<&str>,
    last_hist: Option<&HistoryEntry>,
    watched_idx: Option<usize>,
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
    let resume_info = last_hist.filter(|h| h.ep_no == ep).and_then(|h| h.resume.as_ref());
    let is_watched = !is_current && watched_idx.is_some_and(|wi| ep_idx <= wi);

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
    } else if is_current {
        theme::accent_soft_tint()
    } else if glass {
        theme::glass_card_fill()
    } else {
        TILE_BG
    };
    let border = if is_selected {
        Stroke::new(1.6, Color32::WHITE)
    } else if was_hovered || is_current {
        Stroke::new(1.2, theme::accent())
    } else {
        Stroke::new(1.0, theme::glass_border_subtle())
    };

    let tile_corner = theme::RADIUS_MD;
    painter.rect_filled(rect, CornerRadius::same(tile_corner), bg);
    if glass && (was_hovered || is_current) {
        theme::paint_glass_sheen(&painter, rect, tile_corner as f32, true);
    }

    // Subtle leading-edge accent indicator bar for active, hovered, or offline-ready episodes
    if is_current || was_hovered || is_saved {
        let bar_x = if rtl {
            rect.right() - 7.0
        } else {
            rect.left() + 4.0
        };
        let bar_rect = Rect::from_min_max(
            Pos2::new(bar_x, rect.top() + 12.0),
            Pos2::new(bar_x + 3.0, rect.bottom() - 12.0),
        );
        let bar_col = if is_current || was_hovered {
            theme::accent()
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
    } else if is_current {
        (
            theme::accent_subtle(),
            Stroke::new(1.2, theme::accent()),
            theme::accent_hover(),
        )
    } else if is_watched {
        (
            Color32::from_rgb(24, 27, 36),
            Stroke::new(1.0, theme::glass_border_subtle()),
            Color32::from_rgb(132, 138, 156),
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

    let ep_color = if is_current || was_hovered || is_selected {
        Color32::WHITE
    } else if is_watched {
        Color32::from_rgb(185, 188, 198)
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
                        icons::CHECK_CIRCLE,
                        t_raw(lang, "dl.offline_ready"),
                        ltr_iso(&r.pos_str)
                    ),
                ),
                theme::BADGE_ARABIC,
            )
        } else {
            (
                format!("{} {}", icons::CHECK_CIRCLE, t(lang, "dl.offline_ready")),
                theme::BADGE_ARABIC,
            )
        }
    } else if let Some(r) = resume_info.filter(|r| !r.pos_str.trim().is_empty()) {
        (
            format!("{} {}", icons::PLAY, r.pos_str),
            theme::accent_hover(),
        )
    } else if is_current {
        (
            format!("{} {}", icons::PLAY, t(lang, "home.cw_title")),
            theme::accent_hover(),
        )
    } else if is_watched {
        (
            format!("{} {}", icons::CHECK, t(lang, "details.watched")),
            Color32::from_rgb(132, 138, 156),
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

    // Inset bottom progress bar strip on resumed/watched tiles
    let bar_inset = 10.0_f32;
    let bar_left = rect.left() + bar_inset;
    let bar_w = (rect.width() - bar_inset * 2.0).max(16.0);
    if let Some(r) = resume_info {
        let bar_rect = Rect::from_min_size(
            Pos2::new(bar_left, rect.bottom() - 5.0),
            Vec2::new(bar_w, 3.0),
        );
        painter.rect_filled(
            bar_rect,
            CornerRadius::same(2),
            Color32::from_rgba_unmultiplied(255, 255, 255, 22),
        );
        let fill_w = (bar_w * r.progress_fraction().clamp(0.05, 1.0)).max(6.0);
        painter.rect_filled(
            Rect::from_min_size(bar_rect.min, Vec2::new(fill_w, 3.0)),
            CornerRadius::same(2),
            theme::accent(),
        );
    } else if is_current || is_watched {
        let bar_rect = Rect::from_min_size(
            Pos2::new(bar_left, rect.bottom() - 5.0),
            Vec2::new(bar_w, 3.0),
        );
        let ac = theme::accent();
        painter.rect_filled(
            bar_rect,
            CornerRadius::same(2),
            Color32::from_rgba_unmultiplied(
                ac.r(),
                ac.g(),
                ac.b(),
                if is_current { 185 } else { 75 },
            ),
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
    });

    rect
}

pub fn render(app: &mut AniGuiApp, ui: &mut egui::Ui, ctx: &egui::Context) {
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

    // Determine primary CTA episode (Resume current, else Next after watched, else Ep 1)
    let primary_ep: Option<(String, bool)> = if let Some(ref h) = last_hist {
        if h.resume.is_some() {
            Some((h.ep_no.clone(), true))
        } else if let Some(next) = next_ep_after(&app.episodes, &h.ep_no) {
            Some((next, false))
        } else {
            app.episodes.first().cloned().map(|e| (e, false))
        }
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
                    let render_hero_contents = |ui: &mut egui::Ui, app: &mut AniGuiApp| {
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

                            // Chronological Seasons & Movies Selector (Anime franchise)
                            if !anime.is_cinema() {
                                render_franchise_selector(app, ui, ctx, &anime);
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

            egui::Frame::NONE
                .fill(if theme::is_liquid_glass() { theme::glass_card_fill() } else { SECTION_BG })
                .corner_radius(CornerRadius::same(theme::RADIUS_LG))
                .inner_margin(Margin::same(16))
                .stroke(Stroke::new(1.0, theme::glass_border_subtle()))
                .show(ui, |ui| {
                    // Clean Episodes Header
                    let ep_avail_w = ui.available_width().max(200.0);
                    let ep_len = app.episodes.len();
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
                    };
                    let draw_ep_controls =
                        |ui: &mut egui::Ui, app: &mut AniGuiApp, select_mode: &mut bool| {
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
                        let eps = if anime.is_series() && !active_season_eps.is_empty() {
                            active_season_eps
                        } else {
                            full_eps.clone()
                        };
                        let page_size = 100usize;
                        let page_id = ui.make_persistent_id(("det_ep_page", &anime.anilist_id));

                        // Pagination tabs for long-running shows (>100 episodes) when unfiltered
                        let (slice_start, slice_end) = if filter.is_empty() && eps.len() > page_size
                        {
                            let total_pages = eps.len().div_ceil(page_size);
                            let default_page = watched_idx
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
                                        render_episode_tile_with_title(
                                            app,
                                            ui,
                                            ctx,
                                            &anime,
                                            &full_eps,
                                            ep,
                                            ep_idx,
                                            ep_title,
                                            last_hist.as_ref(),
                                            watched_idx,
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
