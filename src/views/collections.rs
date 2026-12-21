use crate::arabic_text::shape_for_egui;
use crate::i18n::{
    icon_label, localize_collection_name, localize_list_name, t, t_raw, ui_text, ui_wrapped,
};
use crate::models::{MediaFilter, resolve_media_kind_for_filter};
use crate::posters::draw_poster_2_3;
use crate::theme;
use crate::ui::EmaApp;
use egui::{RichText, Sense, Vec2};
use egui_phosphor::regular as icons;

pub fn render(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    theme::section_title_dir(ui, rtl, &t(lang, "col.kicker"), &t(lang, "col.title"));
    ui.with_layout(
        egui::Layout::top_down(if rtl { egui::Align::Max } else { egui::Align::Min }),
        |ui| {
            ui.label(
                RichText::new(ui_wrapped(lang, t_raw(lang, "col.subtitle"), 96))
                    .size(12.5)
                    .color(theme::TEXT_SECONDARY),
            );
        },
    );
    ui.add_space(10.0);

    theme::surface_card().show(ui, |ui| {
        ui.horizontal_wrapped(|ui| {
            let cols_list = app.library.collections.clone();
            let iter: Box<dyn Iterator<Item = _>> = if rtl {
                Box::new(cols_list.iter().rev())
            } else {
                Box::new(cols_list.iter())
            };
            for col in iter {
                let selected = app.selected_collection_id == col.id;
                let localized = localize_collection_name(lang, &col.id, &col.name);
                let text = ui_text(
                    lang,
                    &format!("{} {} ({})", icons::BOOKMARK_SIMPLE, localized, col.items.len()),
                );
                let btn = if selected {
                    theme::primary_button(text)
                } else {
                    theme::secondary_button(text)
                };
                if ui.add(btn).clicked() {
                    app.selected_collection_id = col.id.clone();
                    app.rename_collection_input = col.name.clone();
                }
            }
        });

        ui.add_space(8.0);
        ui.separator();
        ui.add_space(8.0);

        ui.horizontal_wrapped(|ui| {
            ui.label(RichText::new(t(lang, "col.new_label")).color(theme::TEXT_SECONDARY));
            ui.add_sized(
                [180.0, 26.0],
                egui::TextEdit::singleline(&mut app.new_collection_name)
                    .hint_text("e.g. Peak Sakuga, 90s Classics"),
            );
            if ui
                .add(theme::secondary_button(icon_label(
                    lang,
                    icons::PLUS,
                    t_raw(lang, "col.create_btn"),
                )))
                .clicked()
            {
                let name = app.new_collection_name.clone();
                if app.create_collection(&name) {
                    app.new_collection_name.clear();
                }
            }

            if let Some(active_col) = app
                .library
                .collections
                .iter()
                .find(|c| c.id == app.selected_collection_id)
                .cloned()
            {
                ui.separator();
                ui.add_sized(
                    [160.0, 26.0],
                    egui::TextEdit::singleline(&mut app.rename_collection_input)
                        .hint_text(t(lang, "common.rename")),
                );
                if ui
                    .add(theme::secondary_button(t(lang, "common.rename")))
                    .clicked()
                {
                    let new_name = app.rename_collection_input.clone();
                    app.rename_collection(&active_col.id, &new_name);
                }
                if ui
                    .add(theme::secondary_button(icon_label(
                        lang,
                        icons::TRASH,
                        t_raw(lang, "col.delete_btn"),
                    )))
                    .clicked()
                {
                    app.delete_collection(&active_col.id);
                }
            }
        });
    });

    ui.add_space(12.0);

    let Some(active_col) = app
        .library
        .collections
        .iter()
        .find(|c| c.id == app.selected_collection_id)
        .cloned()
    else {
        let msg = if rtl {
            ui_text(lang, "أنشئ مجموعة أعلاه لتنظيم الأنمي المفضل لديك.")
        } else {
            "Create a collection above to organize your anime.".to_string()
        };
        theme::surface_card().show(ui, |ui| {
            ui.label(RichText::new(msg).color(theme::TEXT_SECONDARY));
        });
        return;
    };

    let counts = crate::views::search::MediaFilterCounts::from_items(
        active_col.items.iter().map(|s| s.as_str()),
        |id| resolve_media_kind_for_filter(id, app.library.get_anime(id)),
    );
    crate::views::search::render_media_filter_pills(
        ui,
        lang,
        rtl,
        ctx,
        &mut app.collections_media_filter,
        Some(counts),
    );
    ui.add_space(8.0);

    let filtered_items: Vec<String> = if app.collections_media_filter == MediaFilter::All {
        active_col.items.clone()
    } else {
        active_col
            .items
            .iter()
            .filter(|id| {
                let cat = app.library.get_anime(id);
                app.collections_media_filter
                    .matches(resolve_media_kind_for_filter(id, cat))
            })
            .cloned()
            .collect()
    };

    if active_col.items.is_empty() {
        let col_name = localize_collection_name(lang, &active_col.id, &active_col.name);
        let msg = if rtl {
            ui_text(
                lang,
                &format!(
                    "لا يوجد أنمي في مجموعة '{}' بعد. افتح صفحة تفاصيل أي أنمي لإضافته هنا.",
                    active_col.name
                ),
            )
        } else {
            format!(
                "No anime in '{col_name}' yet. Open any anime's Details page to add it here."
            )
        };
        theme::surface_card().show(ui, |ui| {
            ui.label(RichText::new(msg).color(theme::TEXT_SECONDARY));
        });
        return;
    }

    if filtered_items.is_empty() {
        let key = match app.collections_media_filter {
            MediaFilter::Anime => "col.filter_empty_anime",
            MediaFilter::Movie => "col.filter_empty_movies",
            MediaFilter::Series => "col.filter_empty_series",
            MediaFilter::All => "friends.empty_list",
        };
        theme::surface_card().show(ui, |ui| {
            ui.label(RichText::new(t(lang, key)).color(theme::TEXT_SECONDARY));
        });
        return;
    }

    let avail_w = ui.available_width().max(200.0);
    let (cols, card_w) = theme::responsive_grid_metrics(avail_w, 136.0, 178.0, 22.0, 14.0);

    egui::ScrollArea::vertical()
        .id_salt("collection_grid_scroll")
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
                        let badge = app
                            .library
                            .status_list_for(anilist_id)
                            .map(|l| localize_list_name(lang, &l.id, &l.name));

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

                                    ui.add_space(6.0);
                                    ui.horizontal(|ui| {
                                        ui.spacing_mut().item_spacing = Vec2::new(6.0, 0.0);
                                        let det_w = (card_w - 36.0).max(56.0);
                                        if ui
                                            .add(
                                                theme::primary_button(t(lang, "common.details"))
                                                    .truncate()
                                                    .min_size(Vec2::new(det_w, 26.0)),
                                            )
                                            .clicked()
                                        {
                                            app.open_anime_details(
                                                anime.clone(),
                                                None,
                                                ctx.clone(),
                                            );
                                        }
                                        if ui
                                            .add(
                                                theme::secondary_button(icons::TRASH.to_string())
                                                    .min_size(Vec2::new(30.0, 26.0)),
                                            )
                                            .on_hover_text(t(lang, "common.remove"))
                                            .clicked()
                                        {
                                            app.toggle_anime_collection(&anime, &active_col.id, ctx);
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
