use crate::arabic_text::shape_for_egui;
use crate::i18n::{
    icon_label, localize_collection_name, localize_list_name, ltr_iso, t, t_raw, ui_text,
};
use crate::posters::draw_poster_2_3;
use crate::theme;
use crate::ui::{EmaApp, NavTab};
use crate::views::accounts::draw_avatar_from_value;
use egui::{Color32, CornerRadius, Margin, RichText, Sense, Stroke, Vec2};
use egui_phosphor::regular as icons;

pub fn render(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    if app.viewing_friend.is_some() {
        render_friend_library_view(app, ui, ctx);
        return;
    }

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
                        let inbox_badge =
                            app.unread_recommendations_count + app.pending_watch_invites_count;
                        let inbox_lbl = if inbox_badge > 0 {
                            ui_text(
                                lang,
                                &format!(
                                    "{} ({})",
                                    t_raw(lang, "friends.inbox_tab"),
                                    inbox_badge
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

fn render_inbox_tab(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let lang = app.lang();
    let rtl = app.is_rtl();

    // Quick Watch Party Room Code Join Bar (fallback for copyable short room code)
    theme::surface_card().show(ui, |ui| {
        ui.horizontal(|ui| {
            ui.label(
                RichText::new(icon_label(
                    lang,
                    icons::TELEVISION,
                    t_raw(lang, "wp.title"),
                ))
                .size(14.0)
                .strong()
                .color(theme::TEXT_PRIMARY),
            );
            let input_w = (ui.available_width() - 150.0).max(120.0);
            let resp = ui.add_sized(
                [input_w, 28.0],
                egui::TextEdit::singleline(&mut app.watch_party_join_code_input)
                    .hint_text(t(lang, "wp.join_by_code_hint")),
            );
            let can_join =
                !app.watch_party_busy && !app.watch_party_join_code_input.trim().is_empty();
            let enter = resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter));
            if ui
                .add_enabled(
                    can_join,
                    theme::primary_button(icon_label(
                        lang,
                        icons::PLAY,
                        t_raw(lang, "wp.join_by_code_btn"),
                    )),
                )
                .clicked()
                || (enter && can_join)
            {
                let code = app.watch_party_join_code_input.trim().to_string();
                app.join_watch_party_by_code_action(code, ctx.clone());
            }
        });
    });
    ui.add_space(10.0);

    // Active Watch Party Invitations
    let watch_invites = app.watch_invites.clone();
    if !watch_invites.is_empty() {
        ui.label(
            RichText::new(t(lang, "wp.invites_section"))
                .size(12.0)
                .strong()
                .color(theme::accent_hover()),
        );
        ui.add_space(6.0);
        for inv in watch_invites {
            theme::active_card().show(ui, |ui| {
                ui.horizontal(|ui| {
                    let av_resp = ui.allocate_ui(Vec2::new(30.0, 30.0), |ui| {
                        draw_avatar_from_value(
                            ui,
                            &mut app.avatar_textures,
                            inv.sender_avatar.as_deref(),
                            &inv.sender_id,
                            &inv.sender_name,
                            false,
                            30.0,
                        );
                    });
                    if av_resp
                        .response
                        .interact(Sense::click())
                        .on_hover_cursor(egui::CursorIcon::PointingHand)
                        .clicked()
                    {
                        if let Some(f) = app
                            .friends
                            .iter()
                            .find(|f| f.id.eq_ignore_ascii_case(&inv.sender_id))
                            .cloned()
                        {
                            app.open_friend_library_action(f, ctx.clone());
                        } else {
                            app.set_status(t_raw(lang, "friends.accept_first").to_string(), false);
                        }
                    }
                    let card_headline = if rtl {
                        ui_text(
                            lang,
                            &format!("«{} يدعوك لمشاهدة {}»", inv.sender_name, inv.title),
                        )
                    } else {
                        format!(
                            "«{} {} {}»",
                            inv.sender_name,
                            t_raw(lang, "wp.invites_you"),
                            inv.title
                        )
                    };
                    ui.vertical(|ui| {
                        ui.label(
                            RichText::new(card_headline)
                                .size(14.0)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        ui.horizontal_wrapped(|ui| {
                            theme::pill_badge(
                                ui,
                                &inv.media_type.to_ascii_uppercase(),
                                theme::accent_hover(),
                                theme::glass_elevated_fill(),
                            );
                            if let Some(ref ep_lbl) = inv.episode_label {
                                if !inv.media_type.eq_ignore_ascii_case("movie")
                                    && !ep_lbl.trim().is_empty()
                                {
                                    let ep_tag = if inv.media_type.eq_ignore_ascii_case("series") {
                                        ep_lbl.clone()
                                    } else if rtl {
                                        ui_text(lang, &format!("الحلقة {ep_lbl}"))
                                    } else {
                                        format!("Ep {ep_lbl}")
                                    };
                                    theme::pill_badge(
                                        ui,
                                        &ep_tag,
                                        theme::TEXT_PRIMARY,
                                        theme::BG_ELEVATED,
                                    );
                                }
                            }
                            theme::pill_badge(
                                ui,
                                &inv.room_id,
                                theme::TEXT_SECONDARY,
                                theme::BG_ELEVATED,
                            );
                        });
                    });
                });
                ui.add_space(8.0);
                ui.horizontal_wrapped(|ui| {
                    if ui
                        .add_enabled(
                            !app.watch_party_busy,
                            theme::primary_button(icon_label(
                                lang,
                                icons::PLAY,
                                t_raw(lang, "wp.join_now"),
                            )),
                        )
                        .clicked()
                    {
                        app.join_watch_party_from_invite_action(&inv, ctx.clone());
                    }
                    if ui
                        .add(theme::secondary_button(t(lang, "wp.ignore")))
                        .clicked()
                    {
                        app.dismiss_watch_party_invite_action(
                            Some(inv.id),
                            Some(inv.room_id.clone()),
                            ctx.clone(),
                        );
                    }
                });
            });
            ui.add_space(8.0);
        }
    }

    if app.recommendations.is_empty() && app.watch_invites.is_empty() && !app.social_loading {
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
                let sender_id_clone = rec.sender_id.clone();
                let av_resp = ui.horizontal(|ui| {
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
                });
                if av_resp
                    .response
                    .interact(Sense::click())
                    .on_hover_cursor(egui::CursorIcon::PointingHand)
                    .clicked()
                {
                    if let Some(f) = app
                        .friends
                        .iter()
                        .find(|f| f.id.eq_ignore_ascii_case(&sender_id_clone))
                        .cloned()
                    {
                        app.open_friend_library_action(f, ctx.clone());
                    } else {
                        app.set_status(t_raw(lang, "friends.accept_first").to_string(), false);
                    }
                }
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

fn render_friends_tab(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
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
                    let row_resp = ui.horizontal(|ui| {
                        draw_avatar_from_value(
                            ui,
                            &mut app.avatar_textures,
                            f.avatar.as_deref(),
                            &f.id,
                            &f.name,
                            false,
                            38.0,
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
                    });
                    if row_resp
                        .response
                        .interact(Sense::click())
                        .on_hover_cursor(egui::CursorIcon::PointingHand)
                        .clicked()
                    {
                        app.open_friend_library_action(f.clone(), ctx.clone());
                    }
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
                        } else {
                            if ui
                                .add(theme::secondary_button(icon_label(
                                    lang,
                                    icons::USER_MINUS,
                                    t_raw(lang, "friends.remove"),
                                )))
                                .clicked()
                            {
                                app.confirm_remove_friend_id = Some(f.id.clone());
                            }
                            if ui
                                .add(theme::primary_button(icon_label(
                                    lang,
                                    icons::USER,
                                    t_raw(lang, "friends.view_profile"),
                                )))
                                .clicked()
                            {
                                app.open_friend_library_action(f.clone(), ctx.clone());
                            }
                        }
                    });
                });
                ui.add_space(6.0);
            }
        }
    });
}

fn render_friend_library_view(app: &mut EmaApp, ui: &mut egui::Ui, ctx: &egui::Context) {
    let Some(friend) = app.viewing_friend.clone() else {
        return;
    };
    let lang = app.lang();
    let rtl = app.is_rtl();

    egui::ScrollArea::vertical()
        .id_salt(format!("friend_profile_scroll_{}", friend.id))
        .show(ui, |ui| {
            // 1. Profile Header Card
            theme::surface_card().show(ui, |ui| {
                ui.horizontal(|ui| {
                    if ui
                        .add(theme::secondary_button(icon_label(
                            lang,
                            icons::ARROW_LEFT,
                            t_raw(lang, "friends.back_to_friends"),
                        )))
                        .clicked()
                    {
                        app.close_friend_library_action();
                        return;
                    }
                    ui.add_space(6.0);
                    ui.label(
                        RichText::new(t(lang, "friends.profile_title"))
                            .size(13.0)
                            .strong()
                            .color(theme::TEXT_SECONDARY),
                    );
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        if ui
                            .add_enabled(
                                !app.friend_library_loading,
                                theme::secondary_button(icon_label(
                                    lang,
                                    icons::ARROWS_CLOCKWISE,
                                    t_raw(lang, "home.refresh"),
                                )),
                            )
                            .clicked()
                        {
                            app.refresh_viewing_friend_library_action(ctx.clone());
                        }
                        if app.friend_library_loading {
                            ui.spinner();
                        }
                    });
                });

                ui.add_space(10.0);
                ui.horizontal(|ui| {
                    draw_avatar_from_value(
                        ui,
                        &mut app.avatar_textures,
                        friend.avatar.as_deref(),
                        &friend.id,
                        &friend.name,
                        false,
                        58.0,
                    );
                    ui.add_space(8.0);
                    ui.vertical(|ui| {
                        ui.label(
                            RichText::new(shape_for_egui(&friend.name))
                                .size(19.0)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        ui.label(
                            RichText::new(format!("@{}", friend.id))
                                .size(12.5)
                                .color(theme::TEXT_MUTED),
                        );
                    });
                    if !app.viewing_friend_locked {
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            if ui
                                .add(theme::primary_button(icon_label(
                                    lang,
                                    icons::PAPER_PLANE_TILT,
                                    t_raw(lang, "friends.quick_recommend"),
                                )))
                                .clicked()
                            {
                                app.quick_recommend_friend = Some(friend.clone());
                                app.quick_recommend_filter.clear();
                                app.quick_recommend_note.clear();
                            }
                        });
                    }
                });
            });

            ui.add_space(10.0);

            if app.friend_library_loading && app.viewing_friend_library.is_none() && !app.viewing_friend_locked {
                theme::surface_card().show(ui, |ui| {
                    ui.vertical_centered(|ui| {
                        ui.add_space(18.0);
                        ui.spinner();
                        ui.add_space(8.0);
                        ui.label(
                            RichText::new(t(lang, "friends.loading_library"))
                                .size(13.0)
                                .color(theme::TEXT_SECONDARY),
                        );
                        ui.add_space(18.0);
                    });
                });
                return;
            }

            if let Some(err) = app.friend_library_error.clone() {
                if app.viewing_friend_library.is_none() && !app.viewing_friend_locked {
                    theme::surface_card().show(ui, |ui| {
                        ui.vertical_centered(|ui| {
                            ui.add_space(14.0);
                            ui.label(
                                RichText::new(err)
                                    .size(13.0)
                                    .color(Color32::from_rgb(252, 165, 165)),
                            );
                            ui.add_space(8.0);
                            if ui
                                .add(theme::primary_button(icon_label(
                                    lang,
                                    icons::ARROWS_CLOCKWISE,
                                    t_raw(lang, "friends.retry"),
                                )))
                                .clicked()
                            {
                                app.refresh_viewing_friend_library_action(ctx.clone());
                            }
                            ui.add_space(14.0);
                        });
                    });
                    return;
                }
            }

            if app.viewing_friend_locked {
                theme::surface_card().show(ui, |ui| {
                    ui.vertical_centered(|ui| {
                        ui.add_space(24.0);
                        ui.label(
                            RichText::new(icons::LOCK_KEY)
                                .size(34.0)
                                .color(theme::accent_hover()),
                        );
                        ui.add_space(8.0);
                        ui.label(
                            RichText::new(t(lang, "friends.profile_locked_title"))
                                .size(16.0)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        ui.add_space(4.0);
                        ui.label(
                            RichText::new(t(lang, "friends.profile_locked_subtitle"))
                                .size(13.0)
                                .color(theme::TEXT_SECONDARY),
                        );
                        ui.add_space(24.0);
                    });
                });
                return;
            }

            let Some(friend_lib) = app.viewing_friend_library.clone() else {
                return;
            };

            // 2. Taste Match Banner
            let taste = crate::stats::compute_taste_match(
                &app.library,
                &app.history,
                &friend_lib,
                &app.viewing_friend_history,
            );
            theme::active_card().show(ui, |ui| {
                ui.horizontal(|ui| {
                    ui.label(RichText::new(icons::HEART).size(17.0).color(theme::accent_hover()));
                    ui.vertical(|ui| {
                        ui.label(
                            RichText::new(t(lang, "friends.taste_match"))
                                .size(14.5)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        let summary = if taste.shared_titles.is_empty() {
                            t(lang, "friends.taste_empty")
                        } else {
                            ui_text(
                                lang,
                                &format!(
                                    "{}% • {} {}",
                                    ltr_iso(&taste.percent.to_string()),
                                    ltr_iso(&taste.shared_titles.len().to_string()),
                                    t_raw(lang, "friends.taste_shared")
                                ),
                            )
                        };
                        ui.label(
                            RichText::new(summary)
                                .size(12.5)
                                .strong()
                                .color(theme::accent_hover()),
                        );
                    });
                    if !taste.shared_titles.is_empty() {
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            let icon = if app.friend_shared_expanded {
                                icons::CARET_UP
                            } else {
                                icons::CARET_DOWN
                            };
                            if ui
                                .add(theme::secondary_button(icon_label(
                                    lang,
                                    icon,
                                    t_raw(lang, "friends.taste_preview"),
                                )))
                                .clicked()
                            {
                                app.friend_shared_expanded = !app.friend_shared_expanded;
                            }
                        });
                    }
                });
                ui.add_space(6.0);
                let desired = Vec2::new(ui.available_width().max(80.0), 6.0);
                let (bar_rect, _) = ui.allocate_exact_size(desired, Sense::hover());
                ui.painter().rect_filled(
                    bar_rect,
                    CornerRadius::same(3),
                    Color32::from_rgb(44, 48, 62),
                );
                let fill_w = (bar_rect.width() * (taste.percent as f32 / 100.0).clamp(0.04, 1.0)).max(6.0);
                let fill_rect = if rtl {
                    egui::Rect::from_min_max(
                        egui::Pos2::new(bar_rect.right() - fill_w, bar_rect.top()),
                        bar_rect.max,
                    )
                } else {
                    egui::Rect::from_min_size(bar_rect.min, Vec2::new(fill_w, bar_rect.height()))
                };
                ui.painter()
                    .rect_filled(fill_rect, CornerRadius::same(3), theme::accent());

                if app.friend_shared_expanded && !taste.shared_titles.is_empty() {
                    ui.add_space(8.0);
                    let mut clicked_shared: Option<crate::models::AnimeSearchResult> = None;
                    crate::scroll_physics::horizontal_momentum_scroll(
                        ui,
                        ctx,
                        ("friend_shared", friend.id.as_str()),
                        None,
                        |ui| {
                            ui.horizontal(|ui| {
                                ui.spacing_mut().item_spacing = Vec2::new(10.0, 0.0);
                                for item in taste.shared_titles.iter().take(15) {
                                    let cid = crate::miruro::extract_anilist_id(&item.anilist_id).trim();
                                    ui.vertical(|ui| {
                                        ui.set_width(96.0);
                                        let resp = draw_poster_2_3(
                                            ui,
                                            &app.posters.textures,
                                            cid,
                                            &item.title,
                                            96.0,
                                            None,
                                            Sense::click(),
                                        );
                                        if resp.clicked()
                                            && !crate::scroll_physics::is_carousel_click_suppressed(ctx)
                                        {
                                            clicked_shared = Some(item.clone());
                                        }
                                        ui.add_space(3.0);
                                        ui.add(
                                            egui::Label::new(
                                                RichText::new(shape_for_egui(&item.title))
                                                    .size(11.0)
                                                    .color(theme::TEXT_PRIMARY),
                                            )
                                            .truncate(),
                                        );
                                    });
                                }
                            });
                        },
                    );
                    if let Some(item) = clicked_shared {
                        app.open_anime_details(item, None, ctx.clone());
                    }
                }
            });

            ui.add_space(10.0);

            // 3. Reused Watch Stats Card
            let friend_stats = crate::stats::compute_watch_stats_for_friend(
                &friend_lib,
                &app.viewing_friend_history,
            );
            crate::views::stats::render_watch_stats_card(app, ui, &friend_stats, ctx);

            ui.add_space(10.0);

            // 4. Lists & Collections Tabs
            let total_list_items: usize =
                friend_lib.status_lists.iter().map(|l| l.items.len()).sum();
            let total_col_items: usize =
                friend_lib.collections.iter().map(|c| c.items.len()).sum();

            let lists_lbl = ui_text(
                lang,
                &format!(
                    "{}  {} ({total_list_items})",
                    icons::LIST_BULLETS,
                    t_raw(lang, "friends.lists_tab")
                ),
            );
            let cols_lbl = ui_text(
                lang,
                &format!(
                    "{}  {} ({total_col_items})",
                    icons::BOOKMARK_SIMPLE,
                    t_raw(lang, "friends.collections_tab")
                ),
            );
            if let Some(next_mode) = crate::liquid_glass::liquid_glass_segmented_control(
                ui,
                ui.make_persistent_id("friend_lib_mode_seg"),
                &[lists_lbl, cols_lbl],
                app.friend_library_mode.min(1),
            ) {
                app.friend_library_mode = next_mode;
                app.friend_selected_collection_detail = None;
            }

            ui.add_space(10.0);

            if app.friend_library_mode == 0 {
                if friend_lib.status_lists.is_empty() {
                    theme::surface_card().show(ui, |ui| {
                        ui.vertical_centered(|ui| {
                            ui.add_space(16.0);
                            ui.label(
                                RichText::new(t(lang, "friends.empty_lists"))
                                    .size(13.0)
                                    .color(theme::TEXT_SECONDARY),
                            );
                            ui.add_space(16.0);
                        });
                    });
                    return;
                }
                if !friend_lib
                    .status_lists
                    .iter()
                    .any(|l| l.id == app.friend_selected_list_id)
                {
                    if let Some(first) = friend_lib
                        .status_lists
                        .iter()
                        .find(|l| !l.items.is_empty())
                        .or_else(|| friend_lib.status_lists.first())
                    {
                        app.friend_selected_list_id = first.id.clone();
                    }
                }
                theme::surface_card().show(ui, |ui| {
                    ui.horizontal_wrapped(|ui| {
                        let iter: Box<dyn Iterator<Item = _>> = if rtl {
                            Box::new(friend_lib.status_lists.iter().rev())
                        } else {
                            Box::new(friend_lib.status_lists.iter())
                        };
                        for list in iter {
                            let selected = app.friend_selected_list_id == list.id;
                            let localized = localize_list_name(lang, &list.id, &list.name);
                            let text = ui_text(lang, &format!("{localized} ({})", list.items.len()));
                            let btn = if selected {
                                theme::primary_button(text)
                            } else {
                                theme::secondary_button(text)
                            };
                            if ui.add(btn).clicked() {
                                app.friend_selected_list_id = list.id.clone();
                            }
                        }
                    });
                });
                ui.add_space(10.0);

                let selected_list = friend_lib
                    .status_lists
                    .iter()
                    .find(|l| l.id == app.friend_selected_list_id)
                    .or_else(|| friend_lib.status_lists.first());
                let active_items = selected_list.map(|l| l.items.clone()).unwrap_or_default();
                let list_counts = crate::views::search::MediaFilterCounts::from_items(
                    active_items.iter().map(|s| s.as_str()),
                    |id| {
                        let cat = friend_lib
                            .get_anime(id)
                            .or_else(|| app.library.get_anime(id));
                        crate::models::resolve_media_kind_for_filter(id, cat)
                    },
                );
                crate::views::search::render_media_filter_pills(
                    ui,
                    lang,
                    rtl,
                    ctx,
                    &mut app.friend_lists_media_filter,
                    Some(list_counts),
                );
                ui.add_space(8.0);
                let filtered_items: Vec<String> =
                    if app.friend_lists_media_filter == crate::models::MediaFilter::All {
                        active_items.clone()
                    } else {
                        active_items
                            .iter()
                            .filter(|id| {
                                let cat = friend_lib
                                    .get_anime(id)
                                    .or_else(|| app.library.get_anime(id));
                                app.friend_lists_media_filter
                                    .matches(crate::models::resolve_media_kind_for_filter(id, cat))
                            })
                            .cloned()
                            .collect()
                    };
                if !active_items.is_empty() && filtered_items.is_empty() {
                    let key = match app.friend_lists_media_filter {
                        crate::models::MediaFilter::Anime => "lists.filter_empty_anime",
                        crate::models::MediaFilter::Movie => "lists.filter_empty_movies",
                        crate::models::MediaFilter::Series => "lists.filter_empty_series",
                        crate::models::MediaFilter::All => "friends.empty_list",
                    };
                    theme::surface_card().show(ui, |ui| {
                        ui.vertical_centered(|ui| {
                            ui.add_space(16.0);
                            ui.label(
                                RichText::new(t(lang, key))
                                    .size(13.0)
                                    .color(theme::TEXT_SECONDARY),
                            );
                            ui.add_space(16.0);
                        });
                    });
                } else {
                    let active_salt = format!(
                        "friend_list_{}_{}",
                        friend.id,
                        selected_list.map(|l| l.id.as_str()).unwrap_or("")
                    );
                    render_friend_items_grid(
                        app,
                        ui,
                        ctx,
                        &friend_lib,
                        &filtered_items,
                        &active_salt,
                        true,
                    );
                }
            } else {
                if friend_lib.collections.is_empty() {
                    theme::surface_card().show(ui, |ui| {
                        ui.vertical_centered(|ui| {
                            ui.add_space(16.0);
                            ui.label(
                                RichText::new(t(lang, "friends.empty_collections"))
                                    .size(13.0)
                                    .color(theme::TEXT_SECONDARY),
                            );
                            ui.add_space(16.0);
                        });
                    });
                    return;
                }

                let detail_col = app
                    .friend_selected_collection_detail
                    .as_deref()
                    .and_then(|cid| friend_lib.collections.iter().find(|c| c.id == cid).cloned());

                if let Some(col) = detail_col {
                    ui.horizontal(|ui| {
                        if ui
                            .add(theme::secondary_button(icon_label(
                                lang,
                                icons::ARROW_LEFT,
                                t_raw(lang, "friends.back_to_collections"),
                            )))
                            .clicked()
                        {
                            app.friend_selected_collection_detail = None;
                        }
                        ui.add_space(8.0);
                        ui.label(
                            RichText::new(localize_collection_name(lang, &col.id, &col.name))
                                .size(16.0)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        theme::pill_badge(
                            ui,
                            &col.items.len().to_string(),
                            theme::BADGE_ARABIC,
                            theme::glass_elevated_fill(),
                        );
                    });
                    ui.add_space(8.0);
                    let col_counts = crate::views::search::MediaFilterCounts::from_items(
                        col.items.iter().map(|s| s.as_str()),
                        |id| {
                            let cat = friend_lib
                                .get_anime(id)
                                .or_else(|| app.library.get_anime(id));
                            crate::models::resolve_media_kind_for_filter(id, cat)
                        },
                    );
                    crate::views::search::render_media_filter_pills(
                        ui,
                        lang,
                        rtl,
                        ctx,
                        &mut app.friend_collections_media_filter,
                        Some(col_counts),
                    );
                    ui.add_space(10.0);
                    let filtered_col_items: Vec<String> =
                        if app.friend_collections_media_filter == crate::models::MediaFilter::All {
                            col.items.clone()
                        } else {
                            col.items
                                .iter()
                                .filter(|id| {
                                    let cat = friend_lib
                                        .get_anime(id)
                                        .or_else(|| app.library.get_anime(id));
                                    app.friend_collections_media_filter.matches(
                                        crate::models::resolve_media_kind_for_filter(id, cat),
                                    )
                                })
                                .cloned()
                                .collect()
                        };
                    if !col.items.is_empty() && filtered_col_items.is_empty() {
                        let key = match app.friend_collections_media_filter {
                            crate::models::MediaFilter::Anime => "col.filter_empty_anime",
                            crate::models::MediaFilter::Movie => "col.filter_empty_movies",
                            crate::models::MediaFilter::Series => "col.filter_empty_series",
                            crate::models::MediaFilter::All => "friends.empty_list",
                        };
                        theme::surface_card().show(ui, |ui| {
                            ui.vertical_centered(|ui| {
                                ui.add_space(16.0);
                                ui.label(
                                    RichText::new(t(lang, key))
                                        .size(13.0)
                                        .color(theme::TEXT_SECONDARY),
                                );
                                ui.add_space(16.0);
                            });
                        });
                    } else {
                        let salt = format!("friend_col_{}_{}", friend.id, col.id);
                        render_friend_items_grid(
                            app,
                            ui,
                            ctx,
                            &friend_lib,
                            &filtered_col_items,
                            &salt,
                            false,
                        );
                    }
                } else {
                    let mut overview_counts = crate::views::search::MediaFilterCounts {
                        all: friend_lib.collections.len(),
                        anime: 0,
                        movie: 0,
                        series: 0,
                    };
                    for col_item in &friend_lib.collections {
                        let (mut has_anime, mut has_movie, mut has_series) = (false, false, false);
                        for id in &col_item.items {
                            let cat = friend_lib
                                .get_anime(id)
                                .or_else(|| app.library.get_anime(id));
                            match crate::models::resolve_media_kind_for_filter(id, cat) {
                                crate::models::MediaKind::Anime => has_anime = true,
                                crate::models::MediaKind::Movie => has_movie = true,
                                crate::models::MediaKind::Series => has_series = true,
                            }
                        }
                        if has_anime {
                            overview_counts.anime += 1;
                        }
                        if has_movie {
                            overview_counts.movie += 1;
                        }
                        if has_series {
                            overview_counts.series += 1;
                        }
                    }
                    crate::views::search::render_media_filter_pills(
                        ui,
                        lang,
                        rtl,
                        ctx,
                        &mut app.friend_collections_media_filter,
                        Some(overview_counts),
                    );
                    ui.add_space(10.0);
                    let filtered_cols: Vec<_> =
                        if app.friend_collections_media_filter == crate::models::MediaFilter::All {
                            friend_lib.collections.clone()
                        } else {
                            friend_lib
                                .collections
                                .iter()
                                .filter(|col| {
                                    col.items.iter().any(|id| {
                                        let cat = friend_lib
                                            .get_anime(id)
                                            .or_else(|| app.library.get_anime(id));
                                        app.friend_collections_media_filter.matches(
                                            crate::models::resolve_media_kind_for_filter(id, cat),
                                        )
                                    })
                                })
                                .cloned()
                                .collect()
                        };
                    if filtered_cols.is_empty() {
                        let key = match app.friend_collections_media_filter {
                            crate::models::MediaFilter::Anime => "col.overview_filter_empty_anime",
                            crate::models::MediaFilter::Movie => "col.overview_filter_empty_movies",
                            crate::models::MediaFilter::Series => "col.overview_filter_empty_series",
                            crate::models::MediaFilter::All => "friends.empty_collections",
                        };
                        theme::surface_card().show(ui, |ui| {
                            ui.vertical_centered(|ui| {
                                ui.add_space(16.0);
                                ui.label(
                                    RichText::new(t(lang, key))
                                        .size(13.0)
                                        .color(theme::TEXT_SECONDARY),
                                );
                                ui.add_space(16.0);
                            });
                        });
                    } else {
                    let avail_w = ui.available_width().max(240.0);
                    let (col_cols, col_w) =
                        theme::responsive_grid_metrics(avail_w, 190.0, 260.0, 22.0, 14.0);
                    for row in filtered_cols.chunks(col_cols) {
                        ui.horizontal(|ui| {
                            ui.spacing_mut().item_spacing = Vec2::new(14.0, 14.0);
                            for col in row {
                                let preview_ids: Vec<String> = col.items.iter().take(4).cloned().collect();
                                let count_label = ui_text(
                                    lang,
                                    &format!(
                                        "{} {}",
                                        ltr_iso(&col.items.len().to_string()),
                                        t_raw(lang, "friends.items_count")
                                    ),
                                );
                                theme::surface_card()
                                    .inner_margin(Margin::same(10))
                                    .show(ui, |ui| {
                                        ui.vertical(|ui| {
                                            ui.set_width(col_w);
                                            let thumb_w = ((col_w - 6.0) * 0.5).max(60.0);
                                            let mut clicked_card = false;
                                            for pair_idx in 0..2 {
                                                ui.horizontal(|ui| {
                                                    ui.spacing_mut().item_spacing = Vec2::new(6.0, 6.0);
                                                    for slot in 0..2 {
                                                        let idx = pair_idx * 2 + slot;
                                                        if let Some(pid) = preview_ids.get(idx) {
                                                            let clean = crate::miruro::extract_anilist_id(pid);
                                                            let title = friend_lib
                                                                .get_anime(pid)
                                                                .map(|a| a.title.as_str())
                                                                .unwrap_or("");
                                                            if draw_poster_2_3(
                                                                ui,
                                                                &app.posters.textures,
                                                                clean,
                                                                title,
                                                                thumb_w,
                                                                None,
                                                                Sense::click(),
                                                            )
                                                            .clicked()
                                                            {
                                                                clicked_card = true;
                                                            }
                                                        } else {
                                                            let (rect, resp) = ui.allocate_exact_size(
                                                                Vec2::new(thumb_w, thumb_w * 1.5),
                                                                Sense::click(),
                                                            );
                                                            ui.painter().rect_filled(
                                                                rect,
                                                                CornerRadius::same(6),
                                                                theme::BG_ELEVATED,
                                                            );
                                                            if resp.clicked() {
                                                                clicked_card = true;
                                                            }
                                                        }
                                                    }
                                                });
                                                if pair_idx == 0 {
                                                    ui.add_space(6.0);
                                                }
                                            }
                                            ui.add_space(8.0);
                                            let title_resp = ui.add(
                                                egui::Label::new(
                                                    RichText::new(localize_collection_name(
                                                        lang,
                                                        &col.id,
                                                        &col.name,
                                                    ))
                                                    .size(14.0)
                                                    .strong()
                                                    .color(theme::TEXT_PRIMARY),
                                                )
                                                .truncate()
                                                .sense(Sense::click()),
                                            );
                                            if title_resp.clicked() {
                                                clicked_card = true;
                                            }
                                            ui.label(
                                                RichText::new(count_label)
                                                    .size(11.5)
                                                    .color(theme::accent_hover()),
                                            );
                                            if clicked_card {
                                                app.friend_selected_collection_id = col.id.clone();
                                                app.friend_selected_collection_detail = Some(col.id.clone());
                                            }
                                        });
                                    });
                            }
                        });
                        ui.add_space(12.0);
                    }
                    }
                }
            }
            ui.add_space(18.0);
        });
}

fn render_friend_items_grid(
    app: &mut EmaApp,
    ui: &mut egui::Ui,
    ctx: &egui::Context,
    friend_lib: &crate::library::LibraryState,
    active_items: &[String],
    active_salt: &str,
    is_list_mode: bool,
) {
    let lang = app.lang();
    let rtl = app.is_rtl();
    if active_items.is_empty() {
        theme::surface_card().show(ui, |ui| {
            ui.vertical_centered(|ui| {
                ui.add_space(16.0);
                ui.label(
                    RichText::new(t(lang, "friends.empty_list"))
                        .size(13.0)
                        .color(theme::TEXT_SECONDARY),
                );
                ui.add_space(16.0);
            });
        });
        return;
    }

    let my_lists = app.library.status_lists.clone();
    let avail_w = ui.available_width().max(200.0);
    let (cols, card_w) = theme::responsive_grid_metrics(avail_w, 136.0, 178.0, 22.0, 14.0);

    for row in active_items.chunks(cols) {
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing = Vec2::new(14.0, 14.0);
            let row_iter: Box<dyn Iterator<Item = _>> = if rtl {
                Box::new(row.iter().rev())
            } else {
                Box::new(row.iter())
            };
            for anilist_id in row_iter {
                let anime = app.resolve_friend_anime(anilist_id);
                let badge = if is_list_mode {
                    anime.score.map(|s| format!("{} {s}%", icons::STAR))
                } else {
                    friend_lib
                        .status_list_for(anilist_id)
                        .map(|l| localize_list_name(lang, &l.id, &l.name))
                };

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
                            let my_current_list = app.library.status_list_for(anilist_id).cloned();
                            let combo_label = match my_current_list {
                                Some(ref cur) => localize_list_name(lang, &cur.id, &cur.name),
                                None => t(lang, "friends.add_to_list"),
                            };
                            let combo_id = format!("friend_add_{active_salt}_{anilist_id}");
                            egui::ComboBox::from_id_salt(combo_id)
                                .selected_text(combo_label)
                                .width(card_w - 8.0)
                                .show_ui(ui, |ui| {
                                    for target in &my_lists {
                                        let is_cur = my_current_list
                                            .as_ref()
                                            .is_some_and(|c| c.id == target.id);
                                        if !is_cur
                                            && ui
                                                .button(localize_list_name(
                                                    lang,
                                                    &target.id,
                                                    &target.name,
                                                ))
                                                .clicked()
                                        {
                                            app.assign_anime_status(&anime, &target.id, ctx);
                                        }
                                    }
                                    if my_current_list.is_some()
                                        && ui.button(t(lang, "lists.remove_from_lists")).clicked()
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
}

pub fn render_quick_recommend_modal(app: &mut EmaApp, ctx: &egui::Context) {
    let Some(friend) = app.quick_recommend_friend.clone() else {
        return;
    };
    if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
        app.quick_recommend_friend = None;
        return;
    }

    let lang = app.lang();
    let glass_on = theme::is_liquid_glass();
    let screen_rect = ctx.input(|i| i.content_rect());
    let mut close_clicked = false;

    egui::Area::new(egui::Id::new("quick_rec_scrim"))
        .order(egui::Order::Foreground)
        .fixed_pos(screen_rect.min)
        .show(ctx, |ui| {
            let resp = ui.allocate_response(screen_rect.size(), Sense::click());
            ui.painter().rect_filled(
                screen_rect,
                0.0,
                Color32::from_rgba_unmultiplied(0, 0, 0, if glass_on { 150 } else { 180 }),
            );
            if resp.clicked() {
                close_clicked = true;
            }
        });

    let mut chosen: Option<crate::models::AnimeSearchResult> = None;
    let mut candidates: Vec<crate::models::AnimeSearchResult> = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for sl in &app.library.status_lists {
        for raw in &sl.items {
            let cid = crate::miruro::extract_anilist_id(raw).to_string();
            if seen.insert(cid.clone()) {
                if let Some(a) = app.library.get_anime(&cid) {
                    candidates.push(a.clone());
                }
            }
        }
    }
    for col in &app.library.collections {
        for raw in &col.items {
            let cid = crate::miruro::extract_anilist_id(raw).to_string();
            if seen.insert(cid.clone()) {
                if let Some(a) = app.library.get_anime(&cid) {
                    candidates.push(a.clone());
                }
            }
        }
    }
    for h in &app.history {
        let cid = crate::miruro::extract_anilist_id(&h.anilist_id).to_string();
        if seen.insert(cid.clone()) {
            if let Some(a) = app.library.get_anime(&cid) {
                candidates.push(a.clone());
            }
        }
    }
    let filter_low = app.quick_recommend_filter.trim().to_lowercase();
    let filtered: Vec<_> = candidates
        .into_iter()
        .filter(|a| {
            filter_low.is_empty()
                || a.title.to_lowercase().contains(&filter_low)
                || a.romaji_title
                    .as_deref()
                    .unwrap_or("")
                    .to_lowercase()
                    .contains(&filter_low)
        })
        .take(30)
        .collect();

    let modal_w = (screen_rect.width() - 48.0).clamp(320.0, 480.0);
    egui::Window::new("quick_recommend_dialog")
        .title_bar(false)
        .resizable(false)
        .collapsible(false)
        .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
        .fixed_size(Vec2::new(modal_w, 420.0))
        .order(egui::Order::Tooltip)
        .frame(theme::modal_frame())
        .show(ctx, |ui| {
            ui.horizontal(|ui| {
                ui.label(
                    RichText::new(ui_text(
                        lang,
                        &format!("{}: {}", t_raw(lang, "friends.quick_recommend_title"), friend.name),
                    ))
                    .size(16.0)
                    .strong()
                    .color(theme::TEXT_PRIMARY),
                );
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if ui.add(theme::secondary_button(icons::X.to_string())).clicked() {
                        close_clicked = true;
                    }
                });
            });
            ui.add_space(8.0);
            ui.add_sized(
                [ui.available_width(), 28.0],
                egui::TextEdit::singleline(&mut app.quick_recommend_filter)
                    .hint_text(t(lang, "search.title")),
            );
            ui.add_space(6.0);
            ui.add_sized(
                [ui.available_width(), 28.0],
                egui::TextEdit::singleline(&mut app.quick_recommend_note)
                    .char_limit(80)
                    .hint_text(t(lang, "share.note_hint")),
            );
            ui.add_space(8.0);
            if filtered.is_empty() {
                ui.label(
                    RichText::new(t(lang, "friends.quick_recommend_empty"))
                        .size(13.0)
                        .color(theme::TEXT_SECONDARY),
                );
            } else {
                egui::ScrollArea::vertical()
                    .id_salt("quick_rec_items_scroll")
                    .max_height(260.0)
                    .show(ui, |ui| {
                        for item in &filtered {
                            ui.horizontal(|ui| {
                                ui.label(
                                    RichText::new(shape_for_egui(&item.title))
                                        .size(13.0)
                                        .color(theme::TEXT_PRIMARY),
                                );
                                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                    if ui
                                        .add_enabled(
                                            !app.share_sending,
                                            theme::primary_button(icons::PAPER_PLANE_TILT.to_string()),
                                        )
                                        .clicked()
                                    {
                                        chosen = Some(item.clone());
                                    }
                                });
                            });
                            ui.add_space(4.0);
                        }
                    });
            }
        });

    if let Some(item) = chosen {
        let note = app.quick_recommend_note.clone();
        app.send_quick_recommendation_action(friend.id, item, note, ctx.clone());
    } else if close_clicked {
        app.quick_recommend_friend = None;
    }
}

pub fn render_share_modal(app: &mut EmaApp, ctx: &egui::Context) {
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
                crate::liquid_glass::paint_liquid_glass_modal_chrome(
                    ui,
                    ctx,
                    egui::Id::new("share_rec_modal_chrome"),
                    frame_resp.response.rect,
                    theme::RADIUS_LG as f32,
                );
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

pub fn render_watch_party_modal(app: &mut EmaApp, ctx: &egui::Context) {
    if !app.watch_party_modal_open {
        return;
    }
    if ctx.input(|i| i.key_pressed(egui::Key::Escape)) {
        app.watch_party_modal_open = false;
        app.watch_party_launch_target = None;
        return;
    }

    let lang = app.lang();
    let glass_on = theme::is_liquid_glass();
    let screen_rect = ctx.input(|i| i.content_rect());
    let mut close_clicked = false;
    let mut copy_code: Option<String> = None;
    let mut do_confirm_launch = false;
    let mut do_join_by_code = false;
    let mut do_send_invites = false;
    let mut do_toggle_control = false;
    let mut do_ping_wait = false;
    let mut do_leave = false;
    let mut open_friends_tab = false;

    egui::Area::new(egui::Id::new("watch_party_scrim"))
        .order(egui::Order::Tooltip)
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

    let modal_w = 450.0_f32.min((screen_rect.width() - 32.0).max(280.0));
    let max_body_h = (screen_rect.height() * 0.68).max(180.0);
    let launch_target = app.watch_party_launch_target.clone();
    let room_opt = app.watch_party_room.clone();
    let is_host = app.is_watch_party_host();
    let friends = app.friends.clone();

    egui::Area::new(egui::Id::new("watch_party_modal"))
        .order(egui::Order::Tooltip)
        .anchor(egui::Align2::CENTER_CENTER, Vec2::ZERO)
        .show(ctx, |ui| {
            let frame_resp = theme::modal_frame()
                .stroke(Stroke::new(
                    1.0,
                    if glass_on {
                        theme::glass_border_strong()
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
                                icons::TELEVISION,
                                t_raw(lang, "wp.title"),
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
                    ui.add_space(6.0);
                    ui.separator();
                    ui.add_space(8.0);
                    egui::ScrollArea::vertical()
                        .id_salt("watch_party_modal_body_scroll")
                        .max_height(max_body_h)
                        .show(ui, |ui| {

                    if let Some(target) = launch_target {
                        let target_sub = if target.anime.is_movie_display() {
                            target.anime.title.clone()
                        } else if target.anime.is_series() {
                            format!("{} · {}", target.anime.title, target.episode)
                        } else {
                            format!("{} · Ep {}", target.anime.title, target.episode)
                        };
                        ui.label(
                            RichText::new(shape_for_egui(&target_sub))
                                .size(14.0)
                                .strong()
                                .color(theme::accent_hover()),
                        );
                        ui.add_space(6.0);
                        theme::surface_card()
                            .inner_margin(Margin::symmetric(10, 8))
                            .show(ui, |ui| {
                                ui.label(
                                    RichText::new(t(lang, "wp.code_auto_hint"))
                                        .size(12.0)
                                        .color(theme::TEXT_SECONDARY),
                                );
                            });
                        ui.add_space(10.0);

                        ui.label(
                            RichText::new(t(lang, "wp.invite_friends"))
                                .size(13.5)
                                .strong()
                                .color(theme::TEXT_PRIMARY),
                        );
                        ui.add_space(4.0);
                        if friends.is_empty() {
                            ui.label(
                                RichText::new(t(lang, "share.no_friends"))
                                    .size(12.5)
                                    .color(theme::TEXT_SECONDARY),
                            );
                            ui.add_space(6.0);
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
                                RichText::new(t(lang, "wp.select_up_to_10"))
                                    .size(11.5)
                                    .color(theme::TEXT_MUTED),
                            );
                            ui.add_space(6.0);
                            egui::ScrollArea::vertical()
                                .id_salt("wp_launch_friends_list")
                                .max_height(165.0)
                                .show(ui, |ui| {
                                    for f in &friends {
                                        let selected =
                                            app.watch_party_selected_friend_ids.contains(&f.id);
                                        let card = if selected {
                                            theme::active_card()
                                        } else {
                                            theme::surface_card()
                                        };
                                        let resp = card
                                            .inner_margin(Margin::symmetric(10, 7))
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
                                                        28.0,
                                                    );
                                                    ui.label(
                                                        RichText::new(shape_for_egui(&f.name))
                                                            .strong()
                                                            .color(theme::TEXT_PRIMARY),
                                                    );
                                                    ui.with_layout(
                                                        egui::Layout::right_to_left(
                                                            egui::Align::Center,
                                                        ),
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
                                                app.watch_party_selected_friend_ids.remove(&f.id);
                                            } else if app.watch_party_selected_friend_ids.len() < 10 {
                                                app.watch_party_selected_friend_ids
                                                    .insert(f.id.clone());
                                            }
                                        }
                                        ui.add_space(4.0);
                                    }
                                });
                        }

                        ui.add_space(10.0);
                        let sel_count = app.watch_party_selected_friend_ids.len();
                        let launch_lbl = if sel_count == 0 {
                            icon_label(lang, icons::PLAY, t_raw(lang, "wp.start_now"))
                        } else {
                            ui_text(
                                lang,
                                &format!(
                                    "{} {} ({})",
                                    icons::PAPER_PLANE_TILT,
                                    t_raw(lang, "wp.start_and_invite"),
                                    sel_count
                                ),
                            )
                        };
                        if ui
                            .add_enabled(
                                !app.watch_party_busy,
                                theme::primary_button(launch_lbl).min_size(Vec2::new(modal_w, 38.0)),
                            )
                            .clicked()
                        {
                            do_confirm_launch = true;
                        }

                        ui.add_space(10.0);
                        ui.separator();
                        ui.add_space(8.0);
                        ui.label(
                            RichText::new(t(lang, "wp.or_join_code"))
                                .size(12.0)
                                .color(theme::TEXT_SECONDARY),
                        );
                        ui.add_space(4.0);
                        ui.horizontal(|ui| {
                            ui.add(
                                egui::TextEdit::singleline(&mut app.watch_party_join_code_input)
                                    .hint_text(t_raw(lang, "wp.join_by_code_hint"))
                                    .desired_width((modal_w - 135.0).max(120.0)),
                            );
                            let can_join = !app.watch_party_busy
                                && app.watch_party_join_code_input.trim().len() >= 4;
                            if ui
                                .add_enabled(
                                    can_join,
                                    theme::secondary_button(t(lang, "wp.join_by_code_btn")),
                                )
                                .clicked()
                            {
                                do_join_by_code = true;
                            }
                        });
                        return;
                    }

                    let Some(room) = room_opt else {
                        ui.horizontal(|ui| {
                            ui.spinner();
                            ui.label(
                                RichText::new(t(lang, "wp.creating"))
                                    .size(13.5)
                                    .color(theme::TEXT_SECONDARY),
                            );
                        });
                        return;
                    };

                    // Room Header: Media Title + Copyable Short Room Code
                    ui.label(
                        RichText::new(shape_for_egui(&room.media.title))
                            .size(14.0)
                            .strong()
                            .color(theme::accent_hover()),
                    );
                    ui.add_space(6.0);
                    theme::surface_card()
                        .inner_margin(Margin::symmetric(10, 8))
                        .show(ui, |ui| {
                            ui.horizontal(|ui| {
                                ui.label(
                                    RichText::new(t(lang, "wp.room_code"))
                                        .size(12.5)
                                        .color(theme::TEXT_SECONDARY),
                                );
                                theme::pill_badge(
                                    ui,
                                    &room.room_id,
                                    theme::on_accent(),
                                    theme::accent(),
                                );
                                ui.with_layout(
                                    egui::Layout::right_to_left(egui::Align::Center),
                                    |ui| {
                                        if ui
                                            .add(theme::secondary_button(icon_label(
                                                lang,
                                                icons::COPY,
                                                t_raw(lang, "wp.copy_code"),
                                            )))
                                            .clicked()
                                        {
                                            copy_code = Some(room.room_id.clone());
                                        }
                                    },
                                );
                            });
                        });

                    ui.add_space(8.0);

                    // Host Control Toggle OR Guest "انتظروني" Button
                    if is_host {
                        let mut allow = room.allow_guests_control;
                        if ui
                            .checkbox(
                                &mut allow,
                                RichText::new(t(lang, "wp.allow_guests_control"))
                                    .size(13.0)
                                    .strong()
                                    .color(theme::TEXT_PRIMARY),
                            )
                            .changed()
                        {
                            do_toggle_control = true;
                        }
                    } else if !room.allow_guests_control {
                        if ui
                            .add(
                                theme::primary_button(icon_label(
                                    lang,
                                    icons::HAND_PALM,
                                    t_raw(lang, "wp.wait_for_me"),
                                ))
                                .min_size(Vec2::new(modal_w, 34.0)),
                            )
                            .clicked()
                        {
                            do_ping_wait = true;
                        }
                    }

                    ui.add_space(8.0);

                    // Connected Room Members
                    ui.label(
                        RichText::new(ui_text(
                            lang,
                            &format!("{} ({})", t_raw(lang, "wp.members"), room.members.len()),
                        ))
                        .size(12.0)
                        .strong()
                        .color(theme::TEXT_SECONDARY),
                    );
                    ui.add_space(4.0);
                    ui.horizontal_wrapped(|ui| {
                        for m in &room.members {
                            let badge = if m.uid == room.host_uid {
                                ui_text(lang, &format!("{} ({})", m.name, t_raw(lang, "wp.host_badge")))
                            } else {
                                shape_for_egui(&m.name)
                            };
                            theme::pill_badge(
                                ui,
                                &badge,
                                if m.uid == room.host_uid {
                                    theme::accent_hover()
                                } else {
                                    theme::TEXT_PRIMARY
                                },
                                theme::BG_ELEVATED,
                            );
                        }
                    });

                    ui.add_space(10.0);
                    ui.separator();
                    ui.add_space(8.0);

                    // Friend Picker for Sending Invites via POST /watchparty/invite
                    ui.label(
                        RichText::new(t(lang, "wp.invite_friends"))
                            .size(13.5)
                            .strong()
                            .color(theme::TEXT_PRIMARY),
                    );
                    ui.add_space(4.0);
                    if friends.is_empty() {
                        ui.label(
                            RichText::new(t(lang, "share.no_friends"))
                                .size(12.5)
                                .color(theme::TEXT_SECONDARY),
                        );
                        ui.add_space(6.0);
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
                            RichText::new(t(lang, "wp.select_up_to_10"))
                                .size(11.5)
                                .color(theme::TEXT_MUTED),
                        );
                        ui.add_space(6.0);
                        egui::ScrollArea::vertical()
                            .id_salt("wp_invite_friends_list")
                            .max_height(165.0)
                            .show(ui, |ui| {
                                for f in &friends {
                                    let selected =
                                        app.watch_party_selected_friend_ids.contains(&f.id);
                                    let card = if selected {
                                        theme::active_card()
                                    } else {
                                        theme::surface_card()
                                    };
                                    let resp = card
                                        .inner_margin(Margin::symmetric(10, 7))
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
                                                    28.0,
                                                );
                                                ui.label(
                                                    RichText::new(shape_for_egui(&f.name))
                                                        .strong()
                                                        .color(theme::TEXT_PRIMARY),
                                                );
                                                ui.with_layout(
                                                    egui::Layout::right_to_left(
                                                        egui::Align::Center,
                                                    ),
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
                                            app.watch_party_selected_friend_ids.remove(&f.id);
                                        } else if app.watch_party_selected_friend_ids.len() < 10 {
                                            app.watch_party_selected_friend_ids
                                                .insert(f.id.clone());
                                        }
                                    }
                                    ui.add_space(4.0);
                                }
                            });

                        ui.add_space(8.0);
                        let can_send = !app.watch_party_sending_invites
                            && !app.watch_party_selected_friend_ids.is_empty();
                        let send_lbl = ui_text(
                            lang,
                            &format!(
                                "{} {} ({})",
                                icons::PAPER_PLANE_TILT,
                                t_raw(lang, "wp.send_invites"),
                                app.watch_party_selected_friend_ids.len()
                            ),
                        );
                        if ui
                            .add_enabled(
                                can_send,
                                theme::primary_button(send_lbl).min_size(Vec2::new(modal_w, 36.0)),
                            )
                            .clicked()
                        {
                            do_send_invites = true;
                        }
                    }

                    ui.add_space(10.0);
                    let leave_key = if is_host {
                        "wp.end_room"
                    } else {
                        "wp.leave_room"
                    };
                    if ui
                        .add(
                            theme::destructive_button(t(lang, leave_key))
                                .min_size(Vec2::new(modal_w, 34.0)),
                        )
                        .clicked()
                    {
                        do_leave = true;
                    }
                    });
                });
            if glass_on {
                crate::liquid_glass::paint_liquid_glass_modal_chrome(
                    ui,
                    ctx,
                    egui::Id::new("share_rec_modal_chrome"),
                    frame_resp.response.rect,
                    theme::RADIUS_LG as f32,
                );
            }
        });

    if let Some(code) = copy_code {
        ctx.copy_text(code);
        app.set_status(t_raw(lang, "wp.code_copied").to_string(), false);
    }
    if open_friends_tab {
        app.watch_party_modal_open = false;
        app.watch_party_launch_target = None;
        app.tab = NavTab::Friends;
        app.refresh_social_inbox_async(ctx.clone());
    } else if do_confirm_launch {
        app.confirm_launch_watch_party_action(ctx.clone());
    } else if do_join_by_code {
        let code = app.watch_party_join_code_input.trim().to_string();
        app.watch_party_modal_open = false;
        app.watch_party_launch_target = None;
        app.join_watch_party_by_code_action(code, ctx.clone());
    } else if do_send_invites {
        app.send_watch_party_invites_action(ctx.clone());
    } else if do_toggle_control {
        app.toggle_watch_party_guests_control_action(ctx.clone());
    } else if do_ping_wait {
        app.send_watch_party_wait_ping_action(ctx.clone());
    } else if do_leave {
        app.leave_watch_party_action();
    } else if close_clicked {
        app.watch_party_modal_open = false;
        app.watch_party_launch_target = None;
    }
}
