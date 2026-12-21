use crate::arabic_text::shape_for_egui;
use crate::i18n::{icon_label, localize_list_name, t, t_raw, ui_text, ui_wrapped};
use crate::models::{MediaFilter, resolve_media_kind_for_filter};
use crate::posters::draw_poster_2_3;
use crate::theme;
use crate::ui::EmaApp;
use egui::{RichText, Sense, Vec2};
use egui_phosphor::regular as icons;

pub fn render(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    theme::section_title_dir(ui, rtl, &t(lang, "lists.kicker"), &t(lang, "lists.title"));
    ui.with_layout(
        egui::Layout::top_down(if rtl { egui::Align::Max } else { egui::Align::Min }),
        |ui| {
            ui.label(
                RichText::new(ui_wrapped(lang, t_raw(lang, "lists.subtitle"), 96))
                    .size(12.5)
                    .color(theme::TEXT_SECONDARY),
            );
        },
    );
    ui.add_space(10.0);

    // Status list tabs + Custom list creation
    theme::surface_card().show(ui, |ui| {
        ui.horizontal_wrapped(|ui| {
            let lists = app.library.status_lists.clone();
            let iter: Box<dyn Iterator<Item = _>> = if rtl {
                Box::new(lists.iter().rev())
            } else {
                Box::new(lists.iter())
            };
            for list in iter {
                let selected = app.selected_status_list_id == list.id;
                let localized = localize_list_name(lang, &list.id, &list.name);
                let text = ui_text(lang, &format!("{localized} ({})", list.items.len()));
                let btn = if selected {
                    theme::primary_button(text)
                } else {
                    theme::secondary_button(text)
                };
                if ui.add(btn).clicked() {
                    app.selected_status_list_id = list.id.clone();
                    app.rename_list_input = list.name.clone();
                }
            }
        });

        ui.add_space(8.0);
        ui.separator();
        ui.add_space(8.0);

        ui.horizontal_wrapped(|ui| {
            ui.label(RichText::new(t(lang, "lists.new_label")).color(theme::TEXT_SECONDARY));
            ui.add_sized(
                [180.0, 26.0],
                egui::TextEdit::singleline(&mut app.new_list_name)
                    .hint_text("e.g. On Hold, Dropped, Rewatching"),
            );
            if ui
                .add(theme::secondary_button(icon_label(
                    lang,
                    icons::PLUS,
                    t_raw(lang, "lists.create_btn"),
                )))
                .clicked()
            {
                let name = app.new_list_name.clone();
                if app.create_custom_status_list(&name) {
                    app.new_list_name.clear();
                }
            }

            if let Some(active_list) = app
                .library
                .status_lists
                .iter()
                .find(|l| l.id == app.selected_status_list_id)
                .cloned()
            {
                if !active_list.is_default {
                    ui.separator();
                    ui.add_sized(
                        [160.0, 26.0],
                        egui::TextEdit::singleline(&mut app.rename_list_input)
                            .hint_text(t(lang, "common.rename")),
                    );
                    if ui
                        .add(theme::secondary_button(t(lang, "common.rename")))
                        .clicked()
                    {
                        let new_name = app.rename_list_input.clone();
                        app.rename_custom_status_list(&active_list.id, &new_name);
                    }
                    if ui
                        .add(theme::secondary_button(icon_label(
                            lang,
                            icons::TRASH,
                            t_raw(lang, "lists.delete_btn"),
                        )))
                        .clicked()
                    {
                        app.delete_custom_status_list(&active_list.id);
                    }
                }
            }
        });
    });

    ui.add_space(12.0);

    let Some(active_list) = app
        .library
        .status_lists
        .iter()
        .find(|l| l.id == app.selected_status_list_id)
        .cloned()
    else {
        return;
    };

    if active_list.id == "watching" || active_list.id == "plan_to_watch" {
        crate::views::home::render_upcoming_watchlist_strip(app, ui, ctx, None);
    }

    let counts = crate::views::search::MediaFilterCounts::from_items(
        active_list.items.iter().map(|s| s.as_str()),
        |id| resolve_media_kind_for_filter(id, app.library.get_anime(id)),
    );
    crate::views::search::render_media_filter_pills(
        ui,
        lang,
        rtl,
        ctx,
        &mut app.lists_media_filter,
        Some(counts),
    );
    ui.add_space(8.0);

    let filtered_items: Vec<String> = if app.lists_media_filter == MediaFilter::All {
        active_list.items.clone()
    } else {
        active_list
            .items
            .iter()
            .filter(|id| {
                let cat = app.library.get_anime(id);
                app.lists_media_filter
                    .matches(resolve_media_kind_for_filter(id, cat))
            })
            .cloned()
            .collect()
    };

    if active_list.items.is_empty() {
        let active_name = localize_list_name(lang, &active_list.id, &active_list.name);
        let msg = if rtl {
            ui_text(
                lang,
                &format!(
                    "لا يوجد أنمي في قائمة '{}' بعد. افتح صفحة تفاصيل أي أنمي لإضافته هنا.",
                    active_list.name
                ),
            )
        } else {
            format!(
                "No anime in '{active_name}' yet. Open any anime's Details page to assign it here."
            )
        };
        theme::surface_card().show(ui, |ui| {
            ui.label(RichText::new(msg).color(theme::TEXT_SECONDARY));
        });
        return;
    }

    if filtered_items.is_empty() {
        let key = match app.lists_media_filter {
            MediaFilter::Anime => "lists.filter_empty_anime",
            MediaFilter::Movie => "lists.filter_empty_movies",
            MediaFilter::Series => "lists.filter_empty_series",
            MediaFilter::All => "friends.empty_list",
        };
        theme::surface_card().show(ui, |ui| {
            ui.label(RichText::new(t(lang, key)).color(theme::TEXT_SECONDARY));
        });
        return;
    }

    let all_lists = app.library.status_lists.clone();
    let avail_w = ui.available_width().max(200.0);
    let (cols, card_w) = theme::responsive_grid_metrics(avail_w, 136.0, 178.0, 22.0, 14.0);

    egui::ScrollArea::vertical()
        .id_salt("status_list_grid_scroll")
        .show(ui, |ui| {
            for row in filtered_items.chunks(cols) {
                ui.horizontal(|ui| {
                    ui.spacing_mut().item_spacing = Vec2::new(14.0, 14.0);
                    let row_iter: Box<dyn Iterator<Item = _>> = if rtl {
                        Box::new(row.iter().rev())
                    } else {
                        Box::new(row.iter())
                    };
                    for anilist_id in row_iter {
                        let anime = app.resolve_or_placeholder_anime(anilist_id);
                        let badge = anime.score.map(|s| format!("{} {s}%", icons::STAR));

                        theme::surface_card()
                            .inner_margin(egui::Margin::same(10))
                            .show(ui, |ui| {
                                ui.vertical(|ui| {
                                    ui.set_width(card_w);
                                    let resp = draw_poster_2_3(
                                        ui,
                                        &app.posters.textures,
                                        anilist_id,
                                        &anime.title,
                                        card_w,
                                        badge.as_deref(),
                                        Sense::click(),
                                    );
                                    if resp.clicked() {
                                        app.open_anime_details(anime.clone(), None, ctx.clone());
                                    }

                                    ui.add_space(6.0);
                                    ui.add(
                                        egui::Label::new(
                                            RichText::new(shape_for_egui(&anime.title))
                                                .size(13.5)
                                                .strong()
                                                .color(theme::TEXT_PRIMARY),
                                        )
                                        .truncate(),
                                    );

                                    ui.add_space(4.0);
                                    let combo_id =
                                        format!("move_list_{}_{}", active_list.id, anilist_id);
                                    egui::ComboBox::from_id_salt(combo_id)
                                        .selected_text(t(lang, "lists.move_to"))
                                        .width(card_w - 8.0)
                                        .show_ui(ui, |ui| {
                                            for target in &all_lists {
                                                if target.id != active_list.id
                                                    && ui
                                                        .button(localize_list_name(
                                                            lang,
                                                            &target.id,
                                                            &target.name,
                                                        ))
                                                        .clicked()
                                                {
                                                    app.assign_anime_status(
                                                        &anime,
                                                        &target.id,
                                                        ctx,
                                                    );
                                                }
                                            }
                                            if ui
                                                .button(t(lang, "lists.remove_from_lists"))
                                                .clicked()
                                            {
                                                app.clear_anime_status(&anime);
                                            }
                                        });
                                });
                            });
                    }
                });
                ui.add_space(12.0);
            }
            ui.add_space(18.0);
        });
}
