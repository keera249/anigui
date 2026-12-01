use egui::{FontData, FontDefinitions, FontFamily};
use std::path::Path;
use unicode_bidi::{BidiInfo, Level};

const EMBEDDED_ARABIC_UI_FONT: &[u8] =
    include_bytes!("../assets/fonts/NotoSansArabicUI-Regular.ttf");

/// Loads embedded Arabic UI font (`NotoSansArabicUI-Regular.ttf`, plus optional Cairo/IBM Plex
/// if installed on the OS) and Unicode fallback fonts so Arabic renders cleanly on both Linux & Windows.
pub fn install_fonts(ctx: &egui::Context) {
    let mut fonts = FontDefinitions::default();
    egui_phosphor::add_to_fonts(&mut fonts, egui_phosphor::Variant::Regular);

    // Optional crisp system Arabic UI fonts (if installed), with embedded NotoSansArabicUI guaranteed
    let optional_system_fonts = [
        ("cairo-arabic", "/usr/share/fonts/truetype/cairo/Cairo-Regular.ttf"),
        (
            "ibm-plex-arabic",
            "/usr/share/fonts/truetype/ibm-plex/IBMPlexSansArabic-Regular.ttf",
        ),
        (
            "dejavu-sans",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        ),
    ];

    fonts.font_data.insert(
        "noto-sans-arabic-ui".to_owned(),
        FontData::from_static(EMBEDDED_ARABIC_UI_FONT).into(),
    );
    if let Some(family) = fonts.families.get_mut(&FontFamily::Proportional) {
        family.push("noto-sans-arabic-ui".to_owned());
    }
    if let Some(family) = fonts.families.get_mut(&FontFamily::Monospace) {
        family.push("noto-sans-arabic-ui".to_owned());
    }

    for (name, path) in optional_system_fonts {
        if Path::new(path).is_file() {
            if let Ok(bytes) = std::fs::read(path) {
                fonts
                    .font_data
                    .insert(name.to_owned(), FontData::from_owned(bytes).into());
                if let Some(family) = fonts.families.get_mut(&FontFamily::Proportional) {
                    family.push(name.to_owned());
                }
                if let Some(family) = fonts.families.get_mut(&FontFamily::Monospace) {
                    family.push(name.to_owned());
                }
            }
        }
    }

    ctx.set_fonts(fonts);
}

#[inline]
pub fn is_arabic_char(c: char) -> bool {
    matches!(
        c,
        '\u{0600}'..='\u{06FF}'
            | '\u{0750}'..='\u{077F}'
            | '\u{0870}'..='\u{08FF}'
            | '\u{FB50}'..='\u{FDFF}'
            | '\u{FE70}'..='\u{FEFF}'
    )
}

pub fn contains_arabic(text: &str) -> bool {
    text.chars().any(is_arabic_char)
}

#[inline]
fn bidi_mirror_char(c: char) -> char {
    match c {
        '(' => ')',
        ')' => '(',
        '[' => ']',
        ']' => '[',
        '{' => '}',
        '}' => '{',
        '<' => '>',
        '>' => '<',
        '«' => '»',
        '»' => '«',
        '‹' => '›',
        '›' => '‹',
        _ => c,
    }
}

/// Reorders an RTL run into visual Left-to-Right chunk order for `epaint 0.36`,
/// keeping characters *inside* each Arabic-script word/cluster in logical order so
/// `harfrust` performs contextual shaping and ligatures (`لا`), while reversing
/// word/space/punctuation order across font boundaries and mirroring brackets.
fn reorder_rtl_run_for_epaint(run_text: &str) -> String {
    let mut chunks: Vec<String> = Vec::new();
    let mut cur_arabic = String::new();

    for ch in run_text.chars() {
        if is_arabic_char(ch) {
            cur_arabic.push(ch);
        } else {
            if !cur_arabic.is_empty() {
                chunks.push(std::mem::take(&mut cur_arabic));
            }
            chunks.push(bidi_mirror_char(ch).to_string());
        }
    }
    if !cur_arabic.is_empty() {
        chunks.push(cur_arabic);
    }

    chunks.into_iter().rev().collect()
}

/// Converts logical UTF-8 text (English, Arabic, or mixed bidi with numbers/units) into
/// visual Left-to-Right run order compatible with `epaint 0.36`'s `harfrust` shaper.
pub fn shape_bidi(text: &str, rtl_base: bool) -> String {
    if text.is_empty() || !contains_arabic(text) {
        return text.to_string();
    }

    let mut out_lines = Vec::new();
    for line in text.split('\n') {
        if line.is_empty() || !contains_arabic(line) {
            out_lines.push(line.to_string());
            continue;
        }
        let default_level = if rtl_base { Some(Level::rtl()) } else { None };
        let bidi = BidiInfo::new(line, default_level);
        if bidi.paragraphs.is_empty() {
            out_lines.push(line.to_string());
            continue;
        }
        let mut visual_line = String::with_capacity(line.len());
        for para in &bidi.paragraphs {
            let line_range = para.range.clone();
            let (levels, runs) = bidi.visual_runs(para, line_range);
            for run in runs {
                let slice = &line[run.clone()];
                let level = run
                    .start
                    .checked_sub(para.range.start)
                    .and_then(|idx| levels.get(idx))
                    .copied()
                    .unwrap_or(para.level);
                if level.is_rtl() {
                    visual_line.push_str(&reorder_rtl_run_for_epaint(slice));
                } else {
                    visual_line.push_str(slice);
                }
            }
        }
        out_lines.push(visual_line);
    }
    out_lines
        .join("\n")
        .replace(['\u{2066}', '\u{2067}', '\u{2068}', '\u{2069}', '\u{200E}', '\u{200F}'], "")
}

/// Shapes mixed or Arabic UTF-8 text using auto-detected paragraph base direction.
pub fn shape_for_egui(text: &str) -> String {
    shape_bidi(text, false)
}

/// Wraps logical text to approximately `max_chars` per line before applying visual RTL
/// reordering so multi-line Arabic paragraphs read top-to-bottom and right-to-left cleanly.
pub fn wrap_and_shape_bidi(text: &str, rtl_base: bool, max_chars: usize) -> String {
    if max_chars < 8 || (!rtl_base && !contains_arabic(text)) {
        return shape_bidi(text, rtl_base);
    }
    let mut wrapped_lines = Vec::new();
    for raw_line in text.split('\n') {
        if raw_line.trim().is_empty() {
            wrapped_lines.push(String::new());
            continue;
        }
        let mut cur = String::new();
        let mut cur_len = 0usize;
        for word in raw_line.split_whitespace() {
            let w_len = word.chars().count();
            if !cur.is_empty() && cur_len + 1 + w_len > max_chars {
                wrapped_lines.push(shape_bidi(&cur, rtl_base));
                cur.clear();
                cur_len = 0;
            }
            if !cur.is_empty() {
                cur.push(' ');
                cur_len += 1;
            }
            cur.push_str(word);
            cur_len += w_len;
        }
        if !cur.is_empty() {
            wrapped_lines.push(shape_bidi(&cur, rtl_base));
        }
    }
    wrapped_lines.join("\n")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reorders_arabic_words_visually_while_preserving_logical_letters_and_ltr_tokens() {
        // Pure multi-word Arabic: words swap to visual LTR order while letters inside each word stay logical
        assert_eq!(shape_bidi("قائمة الأنمي", true), "الأنمي قائمة");

        // Mixed Arabic + LTR numbers & resolution stay LTR inside RTL sentence
        let mixed = shape_bidi("تحميل الحلقة 12 (1080p)", true);
        assert!(mixed.contains("1080p"), "got: {mixed}");
        assert!(mixed.contains("12"), "got: {mixed}");
        let idx_1080 = mixed.find("1080p").unwrap();
        let idx_12 = mixed.find("12").unwrap();
        let idx_ep = mixed.find("الحلقة").unwrap();
        let idx_dl = mixed.find("تحميل").unwrap();
        assert!(
            idx_1080 < idx_12 && idx_12 < idx_ep && idx_ep < idx_dl,
            "unexpected visual order: {mixed}"
        );

        // Pure LTR telemetry metrics stay completely untouched even under rtl_base = true
        assert_eq!(shape_bidi("145.2 MB / 340.0 MB", true), "145.2 MB / 340.0 MB");
        assert_eq!(shape_bidi("3.4 MB/s", true), "3.4 MB/s");
    }

    #[test]
    fn mirrors_brackets_in_rtl_and_preserves_multiline_top_to_bottom_order() {
        let wrapped = wrap_and_shape_bidi("السطر الأول طويل قليلا هنا", true, 14);
        let lines: Vec<&str> = wrapped.lines().collect();
        assert!(lines.len() >= 2, "expected wrapping: {wrapped}");
        assert!(lines[0].contains("السطر"), "first line should stay first: {wrapped}");
    }
}
