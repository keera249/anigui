use crate::arabic_text::shape_for_egui;
use crate::i18n::{icon_label, localize_list_name, t, t_raw, ui_text};
use crate::posters::draw_poster_2_3;
use crate::theme;
use crate::ui::{AniGuiApp, NavTab};
use crate::views::accounts::draw_avatar_from_value;
use egui::{Color32, CornerRadius, Margin, RichText, Sense, Stroke, Vec2};
use egui_phosphor::regular as icons;

pub fn render(app: &mut AniGuiApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();

    egui::ScrollArea::vertical()
        .id_salt("friends_inbox_scroll")
        .show(ui, |ui| {
            theme::header_row_dir(
                ui,
                rtl,
                |ui| {
                    theme::section_title_dir(
                        ui,
                        rtl,
                        &t(lang, "friends.kicker"),
                        &t(lang, "nav.friends"),
                    );
                },
                |ui| {
                    if app.friends_subtab == 0 && app.unread_recommendations_count > 0 {
                        if ui
                            .add(theme::secondary_button(icon_label(
                                lang,
                                icons::CHECK,
                                t_raw(lang, "friends.mark_all_read"),
                            )))
                            .clicked()
                        {
                            app.mark_all_recommendations_read_action(ctx.clone());
                        }
                    }
                    if ui
                        .add_enabled(
                            !app.social_loading,
                            theme::secondary_button(icon_label(
                                lang,
                                icons::ARROWS_CLOCKWISE,
                                t_raw(lang, "home.refresh"),
                            )),
                        )
                        .clicked()
                    {
                        app.refresh_social_inbox_async(ctx.clone());
                    }
                    if app.social_loading {
                        ui.spinner();
                    }
                },
            );

            ui.add_space(10.0);

            // Segmented 2-Tab Bar (Inbox / Friends)
            theme::surface_card()
                .inner_margin(Margin::symmetric(6, 6))
                .show(ui, |ui| {
                    ui.horizontal(|ui| {
                        let inbox_lbl = if app.unread_recommendations_count > 0 {
                            ui_text(
                                lang,
                                &format!(
                                    "{} ({})",
                                    t_raw(lang, "friends.inbox_tab"),
                                    app.unread_recommendations_count
                                ),
                            )
                        } else {
                            t(lang, "friends.inbox_tab")
                        };
                        let friends_lbl = if app.pending_friend_requests_count > 0 {
                            ui_text(
                                lang,
                                &format!(
                                    "{} ({})",
                                    t_raw(lang, "friends.friends_tab"),
                                    app.pending_friend_requests_count
                                ),
                            )
                        } else {
                            t(lang, "friends.friends_tab")
                        };

                        let tab_w = ((ui.available_width() - 8.0) * 0.5).max(110.0);
                        let b0 = if app.friends_subtab == 0 {
                            theme::primary_button(format!("{}  {inbox_lbl}", icons::TRAY))
                        } else {
                            theme::secondary_button(format!("{}  {inbox_lbl}", icons::TRAY))
                        }
                        .min_size(Vec2::new(tab_w, 34.0));
                        if ui.add(b0).clicked() {
                            app.friends_subtab = 0;
                        }

                        let b1 = if app.friends_subtab == 1 {
                            theme::primary_button(format!("{}  {friends_lbl}", icons::USERS_THREE))
                        } else {
                            theme::secondary_button(format!("{}  {friends_lbl}", icons::USERS_THREE))
                        }
                        .min_size(Vec2::new(tab_w, 34.0));
                        if ui.add(b1).clicked() {
                            app.friends_subtab = 1;
                        }
                    });
                });

            ui.add_space(12.0);

            if app.friends_subtab == 0 {
                render_inbox_tab(app, ui, ctx);
            } else {
                render_friends_tab(app, ui, ctx);
            }
        });
}

fn render_inbox_tab(app: &mut AniGuiApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    if app.recommendations.is_empty() && !app.social_loading {
        theme::surface_card().show(ui, |ui| {
            ui.vertical_centered(|ui| {
                ui.add_space(16.0);
                ui.label(
                    RichText::new(icons::TRAY)
                        .size(28.0)
                        .color(theme::TEXT_MUTED),
                );
                ui.add_space(6.0);
                ui.label(
                    RichText::new(t(lang, "friends.empty_inbox"))
                        .size(13.5)
                        .color(theme::TEXT_SECONDARY),
                );
                ui.add_space(16.0);
            });
        });
        return;
    }

    let recs = app.recommendations.clone();
    let status_lists = app.library.status_lists.clone();
    for rec in recs {
        let card = if !rec.is_read {
            theme::active_card()
        } else {
            theme::surface_card()
        };
        card.show(ui, |ui| {
            ui.horizontal(|ui| {
                draw_avatar_from_value(
                    ui,
                    &mut app.avatar_textures,
                    rec.sender_avatar.as_deref(),
                    &rec.sender_id,
                    &rec.sender_name,
                    false,
                    26.0,
                );
                let sent_lbl = ui_text(
                    lang,
                    &format!("{} {}", rec.sender_name, t_raw(lang, "friends.sent_you")),
                );
                ui.label(
                    RichText::new(sent_lbl)
                        .size(12.5)
                        .strong()
                        .color(theme::TEXT_SECONDARY),
                );
                if !rec.is_read {
                    theme::pill_badge(
                        ui,
                        &t(lang, "home.new_badge"),
                        theme::on_accent(),
                        theme::accent(),
                    );
                }
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if ui
                        .add(theme::secondary_button(icons::TRASH.to_string()))
                        .on_hover_text(t(lang, "common.delete"))
                        .clicked()
                    {
                        app.delete_recommendation_action(rec.id, ctx.clone());
                    }
                });
            });

            ui.add_space(8.0);
            ui.horizontal_top(|ui| {
                let anime_item = rec.to_anime_search_result();
                let _ = draw_poster_2_3(
                    ui,
                    &app.posters.textures,
                    &anime_item.anilist_id,
                    &rec.title,
                    68.0,
                    None,
                    Sense::hover(),
                );
                ui.add_space(10.0);
                ui.vertical(|ui| {
                    ui.label(
                        RichText::new(shape_for_egui(&rec.title))
                            .size(15.0)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    ui.add_space(4.0);
                    theme::pill_badge(
                        ui,
                        &rec.media_type.to_ascii_uppercase(),
                        theme::accent_hover(),
                        theme::glass_elevated_fill(),
                    );
                    if !rec.note.trim().is_empty() {
                        ui.add_space(5.0);
                        ui.label(
                            RichText::new(shape_for_egui(rec.note.trim()))
                                .size(12.5)
                                .color(theme::TEXT_SECONDARY),
                        );
                    }
                    ui.add_space(8.0);
                    ui.horizontal_wrapped(|ui| {
                        if ui
                            .add(theme::primary_button(icon_label(
                                lang,
                                icons::INFO,
                                t_raw(lang, "common.details"),
                            )))
                            .clicked()
                        {
                            app.open_recommendation_details_action(&rec, ctx.clone());
                        }
                        let list_open = app.rec_add_list_open_id == Some(rec.id);
                        if ui
                            .add(theme::secondary_button(icon_label(
                                lang,
                                icons::PLUS,
                                t_raw(lang, "friends.add_to_list"),
                            )))
                            .clicked()
                        {
                            app.rec_add_list_open_id = if list_open { None } else { Some(rec.id) };
                        }
                    });
                    if app.rec_add_list_open_id == Some(rec.id) {
                        ui.add_space(6.0);
                        ui.horizontal_wrapped(|ui| {
                            for sl in &status_lists {
                                let lbl = localize_list_name(lang, &sl.id, &sl.name);
                                if ui.add(theme::secondary_button(lbl)).clicked() {
                                    app.add_recommendation_to_list_action(&rec, &sl.id, ctx.clone());
                                    app.rec_add_list_open_id = None;
                                }
                            }
                        });
                    }
                });
            });
        });
        ui.add_space(8.0);
    }
}

fn render_friends_tab(app: &mut AniGuiApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();

    // Add Friend Box
    theme::surface_card().show(ui, |ui| {
        ui.label(
            RichText::new(icon_label(
                lang,
                icons::USER_PLUS,
                t_raw(lang, "friends.send_request"),
            ))
            .size(15.0)
            .strong()
            .color(theme::TEXT_PRIMARY),
        );
        ui.add_space(8.0);
        ui.horizontal(|ui| {
            let input_w = (ui.available_width() - 140.0).max(160.0);
            let resp = ui.add_sized(
                [input_w, 30.0],
                egui::TextEdit::singleline(&mut app.add_friend_input)
                    .hint_text(t(lang, "friends.add_hint")),
            );
            let can_send = !app.social_action_busy && !app.add_friend_input.trim().is_empty();
            let enter = resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
            if ui
                .add_enabled(
                    can_send,
                    theme::primary_button(icon_label(
                        lang,
                        icons::PAPER_PLANE_TILT,
                        t_raw(lang, "friends.send_request"),
                    )),
                )
                .clicked()
                || (enter && can_send)
            {
                let target = app.add_friend_input.trim().to_string();
                app.send_friend_request_action(target, ctx.clone());
            }
        });
    });

    ui.add_space(10.0);

    // Incoming Requests
    if !app.incoming_friend_requests.is_empty() {
        let incoming = app.incoming_friend_requests.clone();
        theme::active_card().show(ui, |ui| {
            ui.horizontal(|ui| {
                ui.label(
                    RichText::new(t(lang, "friends.pending_requests"))
                        .size(15.0)
                        .strong()
                        .color(theme::TEXT_PRIMARY),
                );
                theme::pill_badge(
                    ui,
                    &incoming.len().to_string(),
                    theme::on_accent(),
                    theme::accent(),
                );
            });
            ui.add_space(8.0);
            for req in incoming {
                ui.horizontal(|ui| {
                    draw_avatar_from_value(
                        ui,
                        &mut app.avatar_textures,
                        req.avatar.as_deref(),
                        &req.user_id,
                        &req.name,
                        false,
                        34.0,
                    );
                    ui.vertical(|ui| {
                        ui.label(
                            RichText::new(shape_for_egui(&req.name))
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        ui.label(
                            RichText::new(format!("@{}", req.user_id))
                                .size(11.5)
                                .color(theme::TEXT_MUTED),
                        );
                    });
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui
                            .add_enabled(
                                !app.social_action_busy,
                                theme::destructive_button(t(lang, "friends.decline")),
                            )
                            .clicked()
                        {
                            app.respond_friend_request_action(req.friendship_id, false, ctx.clone());
                        }
                        if ui
                            .add_enabled(
                                !app.social_action_busy,
                                theme::primary_button(t(lang, "friends.accept")),
                            )
                            .clicked()
                        {
                            app.respond_friend_request_action(req.friendship_id, true, ctx.clone());
                        }
                    });
                });
                ui.add_space(6.0);
            }
        });
        ui.add_space(10.0);
    }

    // Outgoing Requests
    if !app.outgoing_friend_requests.is_empty() {
        let outgoing = app.outgoing_friend_requests.clone();
        theme::surface_card().show(ui, |ui| {
            ui.label(
                RichText::new(t(lang, "friends.outgoing_requests"))
                    .size(13.5)
                    .strong()
                    .color(theme::TEXT_SECONDARY),
            );
            ui.add_space(6.0);
            for req in outgoing {
                ui.horizontal(|ui| {
                    draw_avatar_from_value(
                        ui,
                        &mut app.avatar_textures,
                        req.avatar.as_deref(),
                        &req.user_id,
                        &req.name,
                        false,
                        28.0,
                    );
                    ui.label(
                        RichText::new(shape_for_egui(&req.name))
                            .color(theme::TEXT_PRIMARY),
                    );
                    theme::pill_badge(
                        ui,
                        &format!("@{}", req.user_id),
                        theme::BADGE_WARN,
                        theme::glass_elevated_fill(),
                    );
                });
                ui.add_space(4.0);
            }
        });
        ui.add_space(10.0);
    }

    // Accepted Friends
    let friends = app.friends.clone();
    theme::surface_card().show(ui, |ui| {
        ui.horizontal(|ui| {
            ui.label(
                RichText::new(t(lang, "friends.accepted_friends"))
                    .size(15.0)
                    .strong()
                    .color(theme::TEXT_PRIMARY),
            );
            theme::pill_badge(
                ui,
                &friends.len().to_string(),
                theme::BADGE_ARABIC,
                theme::glass_elevated_fill(),
            );
        });
        ui.add_space(8.0);
        if friends.is_empty() {
            ui.label(
                RichText::new(t(lang, "friends.no_friends"))
                    .size(12.5)
                    .color(theme::TEXT_MUTED),
            );
        } else {
            for f in friends {
                ui.horizontal(|ui| {
                    draw_avatar_from_value(
                        ui,
                        &mut app.avatar_textures,
                        f.avatar.as_deref(),
                        &f.id,
                        &f.name,
                        false,
                        36.0,
                    );
                    ui.vertical(|ui| {
                        ui.label(
                            RichText::new(shape_for_egui(&f.name))
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        ui.label(
                            RichText::new(format!("@{}", f.id))
                                .size(11.5)
                                .color(theme::TEXT_MUTED),
                        );
                    });
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if app.confirm_remove_friend_id.as_deref() == Some(&f.id) {
                            if ui
                                .add(theme::secondary_button(t(lang, "common.cancel")))
                                .clicked()
                            {
                                app.confirm_remove_friend_id = None;
                            }
                            if ui
                                .add(theme::destructive_button(t(lang, "friends.remove_confirm")))
                                .clicked()
                            {
                                app.confirm_remove_friend_id = None;
                                app.remove_friend_action(f.id.clone(), ctx.clone());
                            }
                        } else if ui
                            .add(theme::secondary_button(icon_label(
                                lang,
                                icons::USER_MINUS,
                                t_raw(lang, "friends.remove"),
                            )))
                            .clicked()
                        {
                            app.confirm_remove_friend_id = Some(f.id.clone());
                        }
                    });
                });
                ui.add_space(6.0);
            }
        }
    });
}

pub fn render_share_modal(app: &mut AniGuiApp, ctx: &egui::Context) {
    let Some(anime) = app.share_modal_anime.clone() else {
        return;
    };
    if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
        app.share_modal_anime = None;
        return;
    }

    let lang = app.lang();
    let glass_on = theme::is_liquid_glass();
    let screen_rect = ctx.input(|i| i.content_rect());
    let mut close_clicked = false;

    egui::Area::new(egui::Id::new("share_rec_scrim"))
        .order(egui::Order::Foreground)
        .fixed_pos(screen_rect.min)
        .show(ctx, |ui| {
            let (rect, resp) = ui.allocate_exact_size(screen_rect.size(), Sense::click());
            ui.painter().rect_filled(
                rect,
                CornerRadius::ZERO,
                Color32::from_rgba_unmultiplied(6, 8, 14, if glass_on { 165 } else { 145 }),
            );
            if resp.clicked() {
                close_clicked = true;
            }
        });

    let modal_w = 420.0_f32.min((screen_rect.width() - 32.0).max(260.0));
    let friends = app.friends.clone();
    let mut open_friends_tab = false;
    let mut do_send = false;

    let area_resp = egui::Area::new(egui::Id::new("share_rec_modal"))
        .order(egui::Order::Tooltip)
        .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
        .show(ctx, |ui| {
            let frame_resp = theme::modal_frame()
                .stroke(Stroke::new(
                    1.2,
                    if glass_on {
                        theme::accent_hover()
                    } else {
                        theme::BORDER_STRONG
                    },
                ))
                .show(ui, |ui| {
                    ui.set_width(modal_w);
                    ui.horizontal(|ui| {
                        ui.label(
                            RichText::new(icon_label(
                                lang,
                                icons::PAPER_PLANE_TILT,
                                t_raw(lang, "share.title"),
                            ))
                            .size(16.5)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                        );
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui
                                .add(theme::secondary_button(icons::X.to_string()))
                                .clicked()
                            {
                                close_clicked = true;
                            }
                        });
                    });
                    ui.add_space(4.0);
                    ui.label(
                        RichText::new(shape_for_egui(&anime.title))
                            .size(13.5)
                            .strong()
                            .color(theme::accent_hover()),
                    );
                    ui.add_space(8.0);
                    ui.separator();
                    ui.add_space(8.0);

                    if friends.is_empty() {
                        ui.label(
                            RichText::new(t(lang, "share.no_friends"))
                                .size(13.0)
                                .color(theme::TEXT_SECONDARY),
                        );
                        ui.add_space(10.0);
                        if ui
                            .add(theme::secondary_button(icon_label(
                                lang,
                                icons::USERS_THREE,
                                t_raw(lang, "nav.friends"),
                            )))
                            .clicked()
                        {
                            open_friends_tab = true;
                        }
                    } else {
                        ui.label(
                            RichText::new(t(lang, "share.select_friends"))
                                .size(12.0)
                                .color(theme::TEXT_SECONDARY),
                        );
                        ui.add_space(6.0);
                        egui::ScrollArea::vertical()
                            .id_salt("share_friends_list")
                            .max_height(190.0)
                            .show(ui, |ui| {
                                for f in &friends {
                                    let selected = app.share_selected_friend_ids.contains(&f.id);
                                    let btn = if selected {
                                        theme::active_card()
                                    } else {
                                        theme::surface_card()
                                    };
                                    let resp = btn
                                        .inner_margin(Margin::symmetric(10, 8))
                                        .show(ui, |ui| {
                                            ui.set_width((modal_w - 28.0).max(160.0));
                                            ui.horizontal(|ui| {
                                                draw_avatar_from_value(
                                                    ui,
                                                    &mut app.avatar_textures,
                                                    f.avatar.as_deref(),
                                                    &f.id,
                                                    &f.name,
                                                    false,
                                                    30.0,
                                                );
                                                ui.label(
                                                    RichText::new(shape_for_egui(&f.name))
                                                        .strong()
                                                        .color(theme::TEXT_PRIMARY),
                                                );
                                                ui.with_layout(
                                                    egui::Layout::right_to_left(egui::Align::Center),
                                                    |ui| {
                                                        if selected {
                                                            ui.label(
                                                                RichText::new(icons::CHECK)
                                                                    .color(theme::accent_hover()),
                                                            );
                                                        }
                                                    },
                                                );
                                            });
                                        })
                                        .response
                                        .interact(Sense::click());
                                    if resp.clicked() {
                                        if selected {
                                            app.share_selected_friend_ids.remove(&f.id);
                                        } else {
                                            app.share_selected_friend_ids.insert(f.id.clone());
                                        }
                                    }
                                    ui.add_space(4.0);
                                }
                            });

                        ui.add_space(8.0);
                        ui.add_sized(
                            [modal_w, 28.0],
                            egui::TextEdit::singleline(&mut app.share_note_input)
                                .char_limit(80)
                                .hint_text(t(lang, "share.note_hint")),
                        );
                        let note_len = app.share_note_input.chars().count();
                        ui.label(
                            RichText::new(format!("{note_len}/80"))
                                .size(11.0)
                                .color(theme::TEXT_MUTED),
                        );
                        ui.add_space(8.0);
                        let can_send = !app.share_sending && !app.share_selected_friend_ids.is_empty();
                        let send_lbl = ui_text(
                            lang,
                            &format!(
                                "{} {} ({})",
                                icons::PAPER_PLANE_TILT,
                                t_raw(lang, "share.send"),
                                app.share_selected_friend_ids.len()
                            ),
                        );
                        if ui
                            .add_enabled(
                                can_send,
                                theme::primary_button(send_lbl)
                                    .min_size(Vec2::new(modal_w, 38.0)),
                            )
                            .clicked()
                        {
                            do_send = true;
                        }
                    }
                });
            if glass_on {
                theme::paint_glass_sheen(ui.painter(), frame_resp.response.rect, 14.0, true);
            }
        });
    let _ = area_resp;

    if open_friends_tab {
        app.share_modal_anime = None;
        app.tab = NavTab::Friends;
        app.refresh_social_inbox_async(ctx.clone());
    } else if do_send {
        app.send_media_recommendation_action(ctx.clone());
    } else if close_clicked {
        app.share_modal_anime = None;
    }
}
