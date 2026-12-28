-- ani_controls.lua
-- VLC-for-Windows-inspired Player UI/UX + In-player Next/Previous episode switching
-- + Auto "Skip Intro" / "Skip Recap" / "Skip Outro" / "Next Episode" for E-MA.

local mp = require("mp")
local utils = require("mp.utils")
local assdraw = require("mp.assdraw")
local msg = require("mp.msg")

local BAR_HIDE_DELAY = 2.8
local NEAR_END_SECONDS = 20

local overlay = mp.create_osd_overlay("ass-events")

-- Session & episode state
local session = nil
local episodes = {}
local ep_idx = nil
local is_loading = false
local loading_label = ""
local load_gen = 0

-- Detected skip segments for current file:
-- segments[kind] = { kind = "op"|"ed"|"recap", label = "Skip Intro", start = num, stop = num, source = str }
local segments = {}
local active_seg = nil
local skipped_segs = {} -- prevent button from flickering back briefly right after seek

-- Playback & VLC UI state
local cur_pos = 0
local cur_dur = 0
local cur_cache_time = 0
local is_paused = false
local cur_speed = 1.0
local cur_vol = 100
local is_muted = false
local is_fullscreen = false
local sub_visible = true
local has_sub_tracks = false
local sub_track_label = "Default"
local sub_delay = 0.0
local audio_delay = 0.0
local sub_sync_manual = false
local cc_menu_open = false
local wp_menu_open = false
local ep_menu_open = false
local bm_menu_open = false
local bm_pending_pos = 0
local bm_pending_thumb = ""
local bm_was_playing = false
local bm_trigger_file = ""
local bm_thumb_dir = ""
local bm_keys_bound = false
local ep_menu_off = 0
local dl_set = {}
local filler_set = {}
local skip_filler = false
local OFFLINE_MSG = "الحلقة التالية غير منزّلة، يرجى الاتصال بالإنترنت لتشغيلها أونلاين"
local wp_cmd_seq = 0
local wp_state = {
    active = false,
    room_id = "",
    is_host = false,
    host_name = "",
    allow_guests_control = false,
    member_count = 1,
}
local wp_toast_text = ""
local wp_toast_visible = false
local esc_bound = false
local media_title = ""
local show_remaining = false

-- Night Audio Mode, Clean Frame Capture & Seekbar Thumbnail Preview state
local NIGHT_AUDIO_AF = "@night_audio:lavfi=[highpass=f=80,equalizer=f=2400:t=q:w=1.15:g=5,acompressor=threshold=-20dB:ratio=4:attack=8:release=180:makeup=2.5]"
local night_audio_enabled = false
local night_audio_state_file = ""
local screenshot_dir = ""
local THUMB_W = 192
local THUMB_H = 108
local THUMB_OVERLAY_ID = 42
local thumb_dir = ""
local thumb_cache = {}
local thumb_order = {}
local thumb_disabled = false
local thumb_overlay_shown = false
local thumb_active_bucket = nil
local thumb_pending_bucket = nil
local thumb_pending_sec = 0
local thumb_req_gen = 0
local thumb_last_x = 0
local thumb_last_y = 0

local mouse_x = -1
local mouse_y = -1
local bar_visible = false
local hovered_id = nil
local dragging = nil -- "seekbar" | "volbar" | nil
local last_drag_seek = 0
local is_seeking = false
local pending_seek_target = nil
local pending_seek_time = 0
local pending_seek_delta = 0
local seek_toast_visible = false
local seek_toast_delta = 0
local render_depth = 0
local click_bound = false
local rclick_bound = false
local active_buttons = {}
local seekbar_rect = nil
local volbar_rect = nil
local last_render_key = ""
local last_auto_resync = 0
local avsync_drift_started = nil

-- Forward declarations (Lua lexical scoping does not hoist local functions)
local render
local show_bar_temporarily
local switch_episode
local sync_click_binding
local clear_thumb_overlay
local apply_night_audio
local capture_clean_frame

-- ---------------------------------------------------------------------------
-- Helpers
-- ---------------------------------------------------------------------------

local function trim(s)
    return (s or ""):match("^%s*(.-)%s*$")
end

local function is_finite_number(v)
    return type(v) == "number" and v == v and v ~= math.huge and v ~= -math.huge
end

local function safe_number(v, fallback)
    if is_finite_number(v) then
        return v
    end
    return fallback
end

local function safe_call(ctx, fn, ...)
    local ok, err = pcall(fn, ...)
    if not ok then
        msg.error(string.format("[%s] %s", tostring(ctx or "ani_controls"), tostring(err)))
    end
    return ok
end

local function clamp(v, lo, hi)
    if not is_finite_number(v) then return lo end
    if v < lo then return lo end
    if v > hi then return hi end
    return v
end

local function format_time(sec)
    sec = math.max(0, math.floor(safe_number(sec, 0) + 0.5))
    local h = math.floor(sec / 3600)
    local m = math.floor((sec % 3600) / 60)
    local s = sec % 60
    if h > 0 then
        return string.format("%d:%02d:%02d", h, m, s)
    end
    return string.format("%02d:%02d", m, s)
end

local function ass_escape(s)
    s = tostring(s or "")
    s = s:gsub("\\", "\\\\")
    s = s:gsub("{", "\\{")
    s = s:gsub("}", "\\}")
    return s
end

local function truncate_text(s, max_chars)
    s = tostring(s or "")
    if #s <= max_chars then
        return s
    end
    return s:sub(1, math.max(1, max_chars - 3)) .. "..."
end

local function read_kv_file(path)
    local f = io.open(path, "r")
    if not f then
        return nil
    end
    local kv = {}
    for line in f:lines() do
        local k, v = line:match("^([%w_]+)=(.*)$")
        if k then
            kv[k] = v
        end
    end
    f:close()
    return kv
end

local function parse_kv_string(str)
    local kv = {}
    for line in (str or ""):gmatch("[^\r\n]+") do
        local k, v = line:match("^([%w_]+)=(.*)$")
        if k then
            kv[k] = v
        end
    end
    return kv
end

local function is_ep_skipped(ep)
    return skip_filler and ep ~= nil and filler_set[tostring(ep)] == true
end

local function find_stepped_ep_idx(delta)
    if not ep_idx or #episodes == 0 then
        return nil
    end
    local step = (delta >= 0) and 1 or -1
    local idx = ep_idx + step
    while idx >= 1 and idx <= #episodes do
        if not is_ep_skipped(episodes[idx]) then
            return idx
        end
        idx = idx + step
    end
    return nil
end

local function get_prev_ep()
    local idx = find_stepped_ep_idx(-1)
    if idx then
        return episodes[idx]
    end
    return nil
end

local function get_next_ep()
    local idx = find_stepped_ep_idx(1)
    if idx then
        return episodes[idx]
    end
    return nil
end

-- ---------------------------------------------------------------------------
-- Skip Segment Detection (Miruro -> AniSkip -> .ass OP/ED styles -> Chapters)
-- ---------------------------------------------------------------------------

local function seg_label(kind)
    if kind == "op" then
        return "Skip Intro"
    elseif kind == "recap" then
        return "Skip Recap"
    elseif kind == "ed" then
        return "Skip Outro"
    end
    return "Skip"
end

local function set_segment(kind, start_t, end_t, source, allow_upgrade)
    start_t = tonumber(start_t)
    end_t = tonumber(end_t)
    if not start_t or not end_t or end_t <= start_t + 5 then
        return
    end
    local existing = segments[kind]
    if existing then
        if not allow_upgrade then
            return
        end
        local old_len = existing.stop - existing.start
        local new_len = end_t - start_t
        if not (kind == "op" and old_len < 45 and new_len >= 60 and new_len <= 135) then
            return
        end
    end
    segments[kind] = {
        kind = kind,
        label = seg_label(kind),
        start = start_t,
        stop = end_t,
        source = source,
    }
end

local function parse_miruro_skip_times(raw)
    if not raw or raw == "" then
        return
    end
    for item in raw:gmatch("[^,]+") do
        local k, s, e = item:match("^([%a_%-]+):([%d%.]+)%-([%d%.]+)$")
        if k and s and e then
            local kl = k:lower()
            if kl == "intro" or kl == "op" or kl == "opening" then
                set_segment("op", s, e, "miruro", false)
            elseif kl == "outro" or kl == "ed" or kl == "ending" then
                set_segment("ed", s, e, "miruro", false)
            elseif kl == "recap" then
                set_segment("recap", s, e, "miruro", false)
            end
        end
    end
end

local function parse_ass_time(ts)
    local h, m, s = ts:match("^(%d+):(%d+):(%d+%.?%d*)$")
    if not h then
        return nil
    end
    return tonumber(h) * 3600 + tonumber(m) * 60 + tonumber(s)
end

local function scan_local_ass_subtitles()
    if segments["op"] and segments["ed"] then
        return
    end
    local tracks = mp.get_property_native("track-list") or {}
    local ass_path = nil
    for _, tr in ipairs(tracks) do
        if tr.type == "sub" and tr.external and tr["external-filename"] then
            local fn = tr["external-filename"]
            if not fn:match("^https?://") and fn:lower():match("%.ass$") then
                ass_path = fn
                if tr.selected then
                    break
                end
            end
        end
    end
    if not ass_path then
        return
    end
    local f = io.open(ass_path, "r")
    if not f then
        return
    end
    local op_min, op_max = nil, nil
    local ed_min, ed_max = nil, nil
    for line in f:lines() do
        if line:sub(1, 9) == "Dialogue:" then
            local _, s_str, e_str, style = line:match("^Dialogue:%s*([^,]*),([^,]*),([^,]*),([^,]*),")
            if s_str and e_str and style then
                local st = trim(style):lower()
                local s_t = parse_ass_time(trim(s_str))
                local e_t = parse_ass_time(trim(e_str))
                if s_t and e_t and e_t > s_t then
                    local is_op = (st == "op" or st:match("^op[%d%s_%-]") or st:match("^op[ark]+$") or st:match("^opk") or st:match("opening"))
                        and not st:match("top")
                    local is_ed = (st == "ed" or st:match("^ed[%d%s_%-]") or st:match("^ed[ark]+$") or st:match("^edk") or st:match("ending"))
                    if is_op and s_t < 720 then
                        if not op_min or s_t < op_min then op_min = s_t end
                        if not op_max or e_t > op_max then op_max = e_t end
                    elseif is_ed and s_t > 300 then
                        if not ed_min or s_t < ed_min then ed_min = s_t end
                        if not ed_max or e_t > ed_max then ed_max = e_t end
                    end
                end
            end
        end
    end
    f:close()
    if op_min and op_max then
        local span = op_max - op_min
        if span >= 45 and span <= 150 then
            set_segment("op", op_min, op_max, "ass", false)
        end
    end
    if ed_min and ed_max then
        local span = ed_max - ed_min
        if span >= 45 and span <= 160 then
            set_segment("ed", ed_min, ed_max, "ass", false)
        end
    end
end

local function scan_chapters()
    if segments["op"] and segments["ed"] then
        return
    end
    local chapters = mp.get_property_native("chapter-list") or {}
    local dur = mp.get_property_number("duration", 0) or 0
    for i, ch in ipairs(chapters) do
        local title = trim(ch.title or ""):lower()
        local start_t = ch.time or 0
        local end_t = (chapters[i + 1] and chapters[i + 1].time) or dur
        local span = end_t - start_t
        if span >= 30 and span <= 180 then
            if title == "op" or title:match("^opening") or title:match("^intro") then
                set_segment("op", start_t, end_t, "chapter", false)
            elseif title == "ed" or title:match("^ending") or title:match("^outro") then
                set_segment("ed", start_t, end_t, "chapter", false)
            elseif title:match("^recap") then
                set_segment("recap", start_t, end_t, "chapter", false)
            end
        end
    end
end

local function fetch_aniskip_async(mal_id, ep_no, gen)
    if not mal_id or not tostring(mal_id):match("^%d+$") then
        return
    end
    local ep_num = tostring(ep_no or ""):match("^(%d+)")
    if not ep_num then
        return
    end
    local bin = (session and session.ani_cli_bin and session.ani_cli_bin ~= "") and session.ani_cli_bin or nil
    local cmd_args
    if bin then
        cmd_args = { bin, "--aniskip", tostring(mal_id), tostring(ep_num) }
    else
        local url = string.format(
            "https://api.aniskip.com/v2/skip-times/%s/%s?types=op&types=ed&types=mixed-op&types=mixed-ed&types=recap&episodeLength=0",
            mal_id, ep_num
        )
        cmd_args = { "curl", "-fsSL", "--max-time", "6", "-A", "ani-cli-mpv/1.0", url }
    end
    mp.command_native_async({
        name = "subprocess",
        playback_only = false,
        capture_stdout = true,
        capture_stderr = true,
        args = cmd_args,
    }, function(success, result)
        if gen ~= load_gen then
            return
        end
        if not success or not result or result.status ~= 0 or not result.stdout or result.stdout == "" then
            return
        end
        local data = utils.parse_json(result.stdout)
        if not data or not data.found or type(data.results) ~= "table" then
            return
        end
        local dur = mp.get_property_number("duration", 0) or 0
        for _, item in ipairs(data.results) do
            local iv = item.interval
            local stype = item.skipType
            if iv and iv.startTime and iv.endTime and stype then
                local s = tonumber(iv.startTime)
                local e = tonumber(iv.endTime)
                local ep_len = tonumber(item.episodeLength) or dur
                local ref_dur = (dur > 0 and dur) or ep_len or 1440
                if s and e and e > s then
                    local len = e - s
                    if (stype == "op" or stype == "mixed-op")
                        and len >= 30 and len <= 180
                        and s < math.max(720, ref_dur * 0.65)
                    then
                        set_segment("op", s, e, "aniskip", true)
                    elseif (stype == "ed" or stype == "mixed-ed")
                        and len >= 30 and len <= 240
                        and s > math.max(300, ref_dur * 0.45)
                    then
                        set_segment("ed", s, e, "aniskip", false)
                    elseif stype == "recap"
                        and len >= 15 and len <= 300
                        and s < 360
                    then
                        set_segment("recap", s, e, "aniskip", false)
                    end
                end
            end
        end
        render(true)
    end)
end

local function current_active_segment(pos)
    if not pos then
        return nil
    end
    for _, kind in ipairs({ "op", "recap", "ed" }) do
        local seg = segments[kind]
        if seg and pos >= seg.start and pos < (seg.stop - 1.0) then
            local skip_ts = skipped_segs[kind]
            if not skip_ts or (mp.get_time() - skip_ts) > 2.5 then
                return seg
            end
        end
    end
    return nil
end

local function segment_at_time(t)
    if not t then
        return nil
    end
    for _, kind in ipairs({ "op", "recap", "ed" }) do
        local seg = segments[kind]
        if seg and t >= seg.start and t <= seg.stop then
            return seg
        end
    end
    return nil
end

-- ---------------------------------------------------------------------------
-- Episode Switching & Playback Controls
-- ---------------------------------------------------------------------------

local function should_force_hls_demuxer(kv)
    if kv.force_hls ~= nil and kv.force_hls ~= "" then
        return kv.force_hls == "1"
    end
    if kv.hls ~= "1" or (kv.sub_link and kv.sub_link ~= "") then
        return false
    end
    local lower = (kv.video_link or ""):lower()
    return not (lower:find("%.m3u8", 1, true) or lower:find("vixsrc", 1, true) or lower:find("vidsrc", 1, true))
end

local function is_bar_hovered()
    return hovered_id ~= nil and hovered_id ~= "skip_seg" and hovered_id ~= "next_ep_prompt"
end

local seek_toast_timer = mp.add_timeout(1.0, function()
    safe_call("seek_toast_timer", function()
        seek_toast_visible = false
        render(true)
    end)
end, true)

local wp_toast_timer = mp.add_timeout(3.2, function()
    safe_call("wp_toast_timer", function()
        wp_toast_visible = false
        render(true)
    end)
end, true)

local function show_wp_toast(txt, dur_sec)
    wp_toast_text = tostring(txt or "")
    if wp_toast_text == "" then
        return
    end
    wp_toast_visible = true
    wp_toast_timer.timeout = safe_number(dur_sec, 3.2)
    wp_toast_timer:kill()
    wp_toast_timer:resume()
    render(true)
end

local function send_wp_cmd(action)
    wp_cmd_seq = wp_cmd_seq + 1
    local opts = mp.get_property_native("script-opts") or {}
    opts["ani_wp_cmd"] = tostring(wp_cmd_seq) .. ":" .. tostring(action)
    mp.set_property_native("script-opts", opts)
end

local function wp_guest_locked()
    return wp_state.active and not wp_state.is_host and not wp_state.allow_guests_control
end

local function show_wp_guest_locked_toast()
    show_wp_toast("المضيف يتحكم بالمشاهدة · اضغط «انتظروني» للتنبيه", 2.4)
end

local function hide_bar_if_idle()
    bar_visible = false
    clear_thumb_overlay()
    render(true)
end

local bar_timer = mp.add_timeout(BAR_HIDE_DELAY, function()
    safe_call("bar_timer", function()
        if dragging ~= nil or is_loading or is_bar_hovered() or cc_menu_open or wp_menu_open or ep_menu_open or bm_menu_open then
            return
        end
        hide_bar_if_idle()
    end)
end, true)

local function sanitize_fname(raw)
    local s = tostring(raw or "EMA"):gsub("[<>:\"/\\|%?%*\r\n\t]", "_"):gsub("%s+", "_")
    s = s:gsub("^_+", ""):gsub("_+$", "")
    if #s > 48 then s = s:sub(1, 48) end
    if s == "" then s = "EMA" end
    return s
end

local function is_arabic_lang()
    return session and session.lang == "ar"
end

clear_thumb_overlay = function()
    if thumb_overlay_shown then
        pcall(mp.command_native, { name = "overlay-remove", id = THUMB_OVERLAY_ID })
        thumb_overlay_shown = false
        thumb_active_bucket = nil
    end
end

local function reset_thumb_cache()
    clear_thumb_overlay()
    thumb_req_gen = thumb_req_gen + 1
    thumb_pending_bucket = nil
    thumb_disabled = false
    if thumb_dir ~= "" then
        for _, p in pairs(thumb_cache) do
            pcall(os.remove, p)
        end
    end
    thumb_cache = {}
    thumb_order = {}
end

local function ensure_thumb_dir()
    if thumb_dir ~= "" then return thumb_dir end
    local tmp = os.getenv("TMPDIR") or os.getenv("TEMP") or "/tmp"
    local dir = tmp .. "/e_ma_thumbs_" .. tostring(mp.get_property_number("pid", 0) or 0)
    pcall(utils.subprocess, { args = { "mkdir", "-p", dir }, cancellable = false })
    thumb_dir = dir
    return dir
end

local function is_remote_hls_path(path)
    if not path or path == "" then return true end
    local lower = path:lower()
    local is_remote = lower:match("^https?://") ~= nil
    if not is_remote then return false end
    return lower:find("%.m3u8") ~= nil or lower:find("vixsrc", 1, true) ~= nil or lower:find("vidsrc", 1, true) ~= nil
end

local function show_thumb_overlay_at(bgra_path, ox, oy)
    if not bgra_path or bgra_path == "" then return end
    local ok = pcall(mp.command_native, {
        name = "overlay-add",
        id = THUMB_OVERLAY_ID,
        x = math.floor(ox),
        y = math.floor(oy),
        file = bgra_path,
        offset = 0,
        fmt = "bgra",
        w = THUMB_W,
        h = THUMB_H,
        stride = THUMB_W * 4,
    })
    if ok then
        thumb_overlay_shown = true
    end
end

local thumb_debounce_timer = mp.add_timeout(0.22, function()
    safe_call("thumb_debounce_timer", function()
        local bucket = thumb_pending_bucket
        if bucket == nil or thumb_disabled then return end
        if thumb_cache[bucket] then return end
        if hovered_id ~= "seekbar" and dragging ~= "seekbar" then return end
        local media_path = mp.get_property("path", "") or ""
        if media_path == "" or is_remote_hls_path(media_path) then return end

        local dir = ensure_thumb_dir()
        local out_path = string.format("%s/t_%d.bgra", dir, bucket)
        local my_gen = thumb_req_gen
        local is_remote = media_path:lower():match("^https?://") ~= nil
        local args = {
            "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
            "-ss", tostring(thumb_pending_sec),
            "-i", media_path,
            "-frames:v", "1",
            "-vf", string.format("scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d", THUMB_W, THUMB_H, THUMB_W, THUMB_H),
            "-pix_fmt", "bgra",
            "-f", "rawvideo",
            out_path,
        }
        mp.command_native_async({
            name = "subprocess",
            playback_only = false,
            capture_stdout = false,
            capture_stderr = false,
            args = args,
        }, function(success, result)
            if my_gen ~= thumb_req_gen then
                pcall(os.remove, out_path)
                return
            end
            if not success or not result or result.status ~= 0 then
                pcall(os.remove, out_path)
                if is_remote then
                    thumb_disabled = true
                end
                return
            end
            local f = io.open(out_path, "rb")
            if not f then
                if is_remote then thumb_disabled = true end
                return
            end
            local sz = f:seek("end")
            f:close()
            if not sz or sz < (THUMB_W * THUMB_H * 4) then
                pcall(os.remove, out_path)
                if is_remote then thumb_disabled = true end
                return
            end
            thumb_cache[bucket] = out_path
            thumb_order[#thumb_order + 1] = bucket
            if #thumb_order > 30 then
                local oldest = table.remove(thumb_order, 1)
                if oldest ~= nil and thumb_cache[oldest] then
                    pcall(os.remove, thumb_cache[oldest])
                    thumb_cache[oldest] = nil
                end
            end
            if hovered_id == "seekbar" or dragging == "seekbar" then
                render(true)
            end
        end)
    end)
end, true)

local function request_seek_thumb(target_sec, ox, oy)
    if thumb_disabled then return false end
    local media_path = mp.get_property("path", "") or ""
    if media_path == "" or is_remote_hls_path(media_path) then return false end
    local is_remote = media_path:lower():match("^https?://") ~= nil
    local bucket_sz = is_remote and 10 or 5
    local bucket = math.floor(math.max(0, target_sec) / bucket_sz) * bucket_sz
    local cached = thumb_cache[bucket]
    if cached then
        if not thumb_overlay_shown or thumb_active_bucket ~= bucket or thumb_last_x ~= math.floor(ox) or thumb_last_y ~= math.floor(oy) then
            thumb_active_bucket = bucket
            thumb_last_x = math.floor(ox)
            thumb_last_y = math.floor(oy)
            show_thumb_overlay_at(cached, ox, oy)
        end
        return true
    end
    thumb_pending_bucket = bucket
    thumb_pending_sec = bucket
    thumb_debounce_timer.timeout = is_remote and 0.35 or 0.21
    thumb_debounce_timer:kill()
    thumb_debounce_timer:resume()
    return false
end

apply_night_audio = function(enabled, show_toast)
    night_audio_enabled = (enabled == true)
    pcall(mp.commandv, "af", "remove", "@night_audio")
    if night_audio_enabled then
        pcall(mp.commandv, "af", "add", NIGHT_AUDIO_AF)
    end
    if night_audio_state_file ~= "" then
        local f = io.open(night_audio_state_file, "w")
        if f then
            f:write(night_audio_enabled and "1\n" or "0\n")
            f:close()
        end
    end
    if show_toast then
        if is_arabic_lang() then
            show_wp_toast(night_audio_enabled and "وضع الصوت الليلي: مفعل" or "وضع الصوت الليلي: متوقف", 2.0)
        else
            show_wp_toast(night_audio_enabled and "Night Audio Mode: ON" or "Night Audio Mode: OFF", 2.0)
        end
    end
    render(true)
end

capture_clean_frame = function()
    local dir = screenshot_dir
    if dir == "" then
        dir = (os.getenv("HOME") or ".") .. "/Pictures/E-MA"
    end
    local title_tok = sanitize_fname(session and session.anime_title or media_title or "EMA")
    local ep_tok = sanitize_fname(session and session.ep_no or "1")
    local t_sec = math.floor(math.max(0, safe_number(mp.get_property_number("time-pos", cur_pos), cur_pos)))
    local ts_tag = string.format("%02dm%02ds_%d", math.floor(t_sec / 60), t_sec % 60, os.time())
    local sep = package.config:sub(1, 1)
    local out_path = dir .. sep .. "EMA_" .. title_tok .. "_Ep" .. ep_tok .. "_" .. ts_tag .. ".png"
    local ok = pcall(mp.commandv, "screenshot-to-file", out_path, "subtitles")
    if not ok then
        show_wp_toast(is_arabic_lang() and "تعذر التقاط اللقطة" or "Could not capture frame", 2.2)
        return
    end
    if sep == "/" then
        mp.command_native_async({
            name = "subprocess",
            playback_only = false,
            capture_stdout = false,
            capture_stderr = false,
            args = {
                "sh", "-c",
                'if command -v wl-copy >/dev/null 2>&1 && [ -n "$WAYLAND_DISPLAY" ]; then wl-copy --type image/png < "$1"; elif command -v xclip >/dev/null 2>&1; then xclip -selection clipboard -t image/png -i "$1"; fi',
                "_", out_path,
            },
        }, function() end)
    end
    if is_arabic_lang() then
        show_wp_toast("تم حفظ اللقطة النظيفة ونسخها · Pictures/E-MA", 2.8)
    else
        show_wp_toast("Clean snapshot saved & copied · Pictures/E-MA", 2.8)
    end
end

show_bar_temporarily = function(duration_sec)
    local was_hidden = not bar_visible
    bar_visible = true
    local dur = safe_number(duration_sec, BAR_HIDE_DELAY)
    if dur <= 0 then
        dur = BAR_HIDE_DELAY
    end
    bar_timer.timeout = dur
    bar_timer:kill()
    bar_timer:resume()
    if was_hidden then
        render(true)
    end
end

local function seek_relative(delta_sec)
    if wp_guest_locked() then
        show_wp_guest_locked_toast()
        return
    end
    if is_loading or not is_finite_number(delta_sec) then
        return
    end
    local now = mp.get_time()
    local live_pos = mp.get_property_number("time-pos")
    local live_dur = mp.get_property_number("duration")
    if is_finite_number(live_dur) and live_dur > 0 then
        cur_dur = live_dur
    end

    local rapid_chain = (pending_seek_target ~= nil) and (is_seeking or (now - pending_seek_time) < 0.9)
    local base_pos = nil
    if rapid_chain then
        base_pos = pending_seek_target
    elseif is_finite_number(live_pos) and live_pos >= 0 then
        base_pos = live_pos
    elseif is_finite_number(cur_pos) and cur_pos >= 0 and (cur_dur > 0 or cur_pos > 0) then
        base_pos = cur_pos
    end

    if rapid_chain and ((delta_sec >= 0 and pending_seek_delta >= 0) or (delta_sec < 0 and pending_seek_delta < 0)) then
        pending_seek_delta = pending_seek_delta + delta_sec
    else
        pending_seek_delta = delta_sec
    end

    if is_finite_number(base_pos) then
        local target = base_pos + delta_sec
        if target < 0 then
            target = 0
        end
        if cur_dur > 0 then
            local max_t = math.max(0, cur_dur - 0.5)
            if target > max_t then
                target = max_t
            end
        end
        cur_pos = target
        pending_seek_target = target
        pending_seek_time = now
        mp.commandv("no-osd", "seek", string.format("%.2f", target), "absolute+exact")
    else
        pending_seek_target = nil
        pending_seek_time = now
        mp.commandv("no-osd", "seek", tostring(delta_sec), "relative+exact")
    end

    seek_toast_delta = pending_seek_delta
    seek_toast_visible = true
    seek_toast_timer.timeout = 1.0
    seek_toast_timer:kill()
    seek_toast_timer:resume()
    show_bar_temporarily(BAR_HIDE_DELAY)
    render(true)
end

local function switch_to_episode_index(target_idx)
    if wp_guest_locked() then
        show_wp_guest_locked_toast()
        return
    end
    if not session or #episodes == 0 then
        return
    end
    if is_loading then
        mp.osd_message(loading_label, 1.5)
        return
    end
    if not target_idx or target_idx < 1 then
        mp.osd_message("Already on first episode", 1.8)
        return
    end
    if target_idx > #episodes then
        mp.osd_message("No next episode available", 1.8)
        return
    end

    local target_ep = episodes[target_idx]
    is_loading = true
    loading_label = "Loading Ep " .. target_ep .. "..."
    show_bar_temporarily(10.0)
    render(true)

    local bin = (session.ani_cli_bin and session.ani_cli_bin ~= "") and session.ani_cli_bin or "ani-cli"
    mp.command_native_async({
        name = "subprocess",
        playback_only = false,
        capture_stdout = true,
        capture_stderr = true,
        args = {
            bin,
            "--resolve-episode",
            session.anime_id,
            session.anime_title,
            target_ep,
            session.quality or "best",
            session.mode or "sub",
        },
    }, function(success, result)
        is_loading = false
        loading_label = ""
        if not success or not result or result.status ~= 0 then
            local err_msg = trim((result and result.stderr) or "")
            if err_msg ~= "" then
                err_msg = err_msg:match("([^\r\n]+)$") or err_msg
            end
            if err_msg:find("%[offline%]") then
                -- Next episode is not downloaded and there is no internet: pause cleanly, no spinner.
                mp.set_property_bool("pause", true)
                mp.osd_message(OFFLINE_MSG, 5.0)
            else
                mp.osd_message("Failed to load Ep " .. target_ep .. (err_msg ~= "" and (": " .. err_msg) or ""), 3.5)
            end
            show_bar_temporarily(BAR_HIDE_DELAY)
            render(true)
            return
        end

        local kv = parse_kv_string(result.stdout)
        if not kv.video_link or kv.video_link == "" then
            mp.osd_message("No stream found for Ep " .. target_ep, 3.0)
            render(true)
            return
        end

        ep_idx = target_idx
        session.ep_no = target_ep
        if not wp_state.active or wp_state.is_host or wp_state.allow_guests_control then
            send_wp_cmd("ep_switched:" .. tostring(target_ep))
        end
        session.skip_times = kv.skip_times or ""
        if kv.mal_id and kv.mal_id ~= "" then
            session.mal_id = kv.mal_id
        end

        if session.al_id and session.al_id ~= "" then
            local opts = mp.get_property_native("script-opts") or {}
            opts["ani_resume_key"] = "al_" .. session.al_id .. "_ep_" .. target_ep
            mp.set_property_native("script-opts", opts)
        end

        mp.set_property("referrer", kv.refr or "")
        if kv.origin and kv.origin ~= "" then
            mp.set_property_native("http-header-fields", { "Origin: " .. kv.origin })
        else
            mp.set_property_native("http-header-fields", {})
        end
        if kv.audio_link and kv.audio_link ~= "" then
            mp.set_property_native("audio-files", { kv.audio_link })
        else
            mp.set_property_native("audio-files", {})
        end
        if kv.sub_link and kv.sub_link ~= "" then
            mp.set_property_native("sub-files", { kv.sub_link })
        else
            mp.set_property_native("sub-files", {})
        end
        if should_force_hls_demuxer(kv) then
            mp.set_property("demuxer-lavf-format", "hls")
        else
            mp.set_property("demuxer-lavf-format", "")
        end
        mp.set_property("hr-seek", "yes")
        mp.set_property("force-seekable", "yes")
        mp.set_property_number("audio-delay", 0.0)
        mp.set_property_bool("pause", false)
        local new_title = session.anime_title .. " Episode " .. target_ep
        mp.set_property("force-media-title", new_title)
        media_title = new_title
        mp.set_property("start", "none")

        load_gen = load_gen + 1
        cur_pos = 0
        cur_dur = 0
        cur_cache_time = 0
        is_seeking = false
        pending_seek_target = nil
        pending_seek_time = 0
        pending_seek_delta = 0
        is_paused = false
        audio_delay = 0.0
        hovered_id = nil
        dragging = nil
        cc_menu_open = false
        segments = {}
        active_seg = nil
        skipped_segs = {}
        avsync_drift_started = nil
        last_render_key = ""
        sync_click_binding()
        show_bar_temporarily(3.2)
        render(true)

        mp.set_property("keep-open", get_next_ep() and "yes" or "no")
        mp.commandv("loadfile", kv.video_link, "replace")
    end)
end

switch_episode = function(delta)
    if wp_guest_locked() then
        show_wp_guest_locked_toast()
        return
    end
    if not session or #episodes == 0 then
        return
    end
    if delta == 1 or delta == -1 then
        local stepped = find_stepped_ep_idx(delta)
        if not stepped then
            mp.osd_message(delta > 0 and "No next episode available" or "Already on first episode", 1.8)
            return
        end
        switch_to_episode_index(stepped)
    else
        switch_to_episode_index((ep_idx or 0) + delta)
    end
end

local function skip_active_segment()
    if wp_guest_locked() then
        show_wp_guest_locked_toast()
        return false
    end
    local live_pos = mp.get_property_number("time-pos")
    if is_finite_number(live_pos) and live_pos >= 0 then
        cur_pos = live_pos
    end
    local seg = current_active_segment(cur_pos)
    if not seg then
        return false
    end
    skipped_segs[seg.kind] = mp.get_time()
    pending_seek_target = nil
    pending_seek_time = 0
    pending_seek_delta = 0
    cur_pos = seg.stop
    mp.commandv("no-osd", "seek", tostring(seg.stop), "absolute+exact")
    mp.osd_message(seg.label .. " -> " .. format_time(seg.stop), 1.8)
    show_bar_temporarily(BAR_HIDE_DELAY)
    render(true)
    return true
end

local function cycle_speed()
    if wp_guest_locked() then
        show_wp_guest_locked_toast()
        return
    end
    local steps = { 1.0, 1.25, 1.5, 2.0 }
    local next_spd = 1.0
    for i, sp in ipairs(steps) do
        if math.abs(cur_speed - sp) < 0.08 then
            next_spd = steps[(i % #steps) + 1]
            break
        end
    end
    mp.set_property_number("speed", next_spd)
end

local function reset_speed()
    if wp_guest_locked() then
        show_wp_guest_locked_toast()
        return
    end
    mp.set_property_number("speed", 1.0)
end

local function seek_to_mouse_x(x, force_now, exact)
    local live_dur = mp.get_property_number("duration")
    if is_finite_number(live_dur) and live_dur > 0 then
        cur_dur = live_dur
    end
    if not seekbar_rect or cur_dur <= 0 or not is_finite_number(x) then
        return
    end
    local now = mp.get_time()
    if not force_now and (now - last_drag_seek) < 0.06 then
        return
    end
    last_drag_seek = now
    local frac = clamp((x - seekbar_rect.x1) / math.max(1, seekbar_rect.x2 - seekbar_rect.x1), 0, 1)
    local target = frac * cur_dur
    cur_pos = target
    pending_seek_target = nil
    pending_seek_time = 0
    pending_seek_delta = 0
    mp.commandv("no-osd", "seek", string.format("%.2f", target), exact and "absolute+exact" or "absolute+keyframes")
    render(true)
end

local function set_volume_from_mouse_x(x)
    if not volbar_rect then
        return
    end
    local frac = clamp((x - volbar_rect.x1) / math.max(1, volbar_rect.x2 - volbar_rect.x1), 0, 1)
    local new_vol = math.floor(frac * 130 + 0.5)
    if is_muted and new_vol > 0 then
        mp.set_property_bool("mute", false)
    end
    mp.set_property_number("volume", new_vol)
end

-- ---------------------------------------------------------------------------
-- VLC-for-Windows Vector ASS Drawing Helpers (colors are &HBBGGRR&)
-- ---------------------------------------------------------------------------

local C_BAR_BG = "181513"      -- Deep VLC Windows dark toolbar (#131518)
local C_BAR_TOP = "38322D"     -- Crisp top hairline border
local C_BTN_HOV = "3A332D"     -- Button hover slate
local C_BTN_ACT = "2A2521"     -- Button resting subtle fill
local C_ORANGE = "FFFFFF"      -- Active theme accent (Obsidian Platinum White default)
local C_ORANGE_HI = "E7E4E4"   -- Active theme hover (Platinum Silver)
local C_ON_ACCENT = "0B0909"   -- High-contrast ink on filled accent surfaces
local glass_enabled = true
local C_TRACK = "453D36"       -- Timeline background track
local C_CHAPTER = "55B8E8"     -- Intro/Outro segment marker on timeline
local C_WHITE = "F5F4F2"
local C_MUTED = "A8A098"
local C_DISABLED = "66605A"
local C_VOL_GREEN = "71CC2E"   -- VLC green (#2ECC71)
local C_VOL_RED = "4444EF"     -- VLC overdrive red (#EF4444)

local function draw_shape(lines, ass_text, fill_bgr, fill_alpha, border_bgr, border_alpha, border_sz)
    lines[#lines + 1] = string.format(
        "{\\an7\\pos(0,0)\\p1\\bord%.2f\\shad0\\1c&H%s&\\1a&H%s&\\3c&H%s&\\3a&H%s&}%s{\\p0}",
        border_sz or 0,
        fill_bgr or C_WHITE,
        fill_alpha or "00",
        border_bgr or C_WHITE,
        border_alpha or "FF",
        ass_text
    )
end

local function draw_rect(lines, x1, y1, x2, y2, radius, fill_bgr, fill_alpha, border_bgr, border_alpha, border_sz)
    local a = assdraw.ass_new()
    a:draw_start()
    if radius and radius > 0 then
        a:round_rect_cw(x1, y1, x2, y2, radius)
    else
        a:rect_cw(x1, y1, x2, y2)
    end
    a:draw_stop()
    draw_shape(lines, a.text, fill_bgr, fill_alpha, border_bgr, border_alpha, border_sz)
end

local function draw_circle(lines, cx, cy, r, fill_bgr, fill_alpha, border_bgr, border_alpha, border_sz)
    local a = assdraw.ass_new()
    local k = 0.5522847498 * r
    a:draw_start()
    a:move_to(cx, cy - r)
    a:bezier_curve(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
    a:bezier_curve(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
    a:bezier_curve(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
    a:bezier_curve(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
    a:draw_stop()
    draw_shape(lines, a.text, fill_bgr, fill_alpha, border_bgr, border_alpha, border_sz)
end

local function draw_play_icon(lines, cx, cy, r, color_bgr)
    local a = assdraw.ass_new()
    local ox = r * 0.12
    a:draw_start()
    a:move_to(cx - r * 0.55 + ox, cy - r * 0.72)
    a:line_to(cx + r * 0.78 + ox, cy)
    a:line_to(cx - r * 0.55 + ox, cy + r * 0.72)
    a:draw_stop()
    draw_shape(lines, a.text, color_bgr, "00", color_bgr, "FF", 0)
end

local function draw_pause_icon(lines, cx, cy, r, color_bgr)
    local bw = r * 0.34
    local gap = r * 0.24
    local bh = r * 0.72
    local a = assdraw.ass_new()
    a:draw_start()
    a:rect_cw(cx - gap - bw, cy - bh, cx - gap, cy + bh)
    a:rect_cw(cx + gap, cy - bh, cx + gap + bw, cy + bh)
    a:draw_stop()
    draw_shape(lines, a.text, color_bgr, "00", color_bgr, "FF", 0)
end

local function draw_prev_icon(lines, cx, cy, r, color_bgr)
    local a = assdraw.ass_new()
    a:draw_start()
    -- Left bar
    a:rect_cw(cx - r * 0.68, cy - r * 0.64, cx - r * 0.44, cy + r * 0.64)
    -- Left-pointing triangle
    a:move_to(cx + r * 0.66, cy - r * 0.64)
    a:line_to(cx - r * 0.34, cy)
    a:line_to(cx + r * 0.66, cy + r * 0.64)
    a:draw_stop()
    draw_shape(lines, a.text, color_bgr, "00", color_bgr, "FF", 0)
end

local function draw_next_icon(lines, cx, cy, r, color_bgr)
    local a = assdraw.ass_new()
    a:draw_start()
    -- Right-pointing triangle
    a:move_to(cx - r * 0.66, cy - r * 0.64)
    a:line_to(cx + r * 0.34, cy)
    a:line_to(cx - r * 0.66, cy + r * 0.64)
    -- Right bar
    a:rect_cw(cx + r * 0.44, cy - r * 0.64, cx + r * 0.68, cy + r * 0.64)
    a:draw_stop()
    draw_shape(lines, a.text, color_bgr, "00", color_bgr, "FF", 0)
end

local function draw_seek_arrows(lines, cx, cy, r, forward, color_bgr)
    local a = assdraw.ass_new()
    a:draw_start()
    if forward then
        -- Two right triangles
        a:move_to(cx - r * 0.72, cy - r * 0.56)
        a:line_to(cx - r * 0.04, cy)
        a:line_to(cx - r * 0.72, cy + r * 0.56)
        a:move_to(cx + r * 0.02, cy - r * 0.56)
        a:line_to(cx + r * 0.72, cy)
        a:line_to(cx + r * 0.02, cy + r * 0.56)
    else
        -- Two left triangles
        a:move_to(cx - r * 0.02, cy - r * 0.56)
        a:line_to(cx - r * 0.72, cy)
        a:line_to(cx - r * 0.02, cy + r * 0.56)
        a:move_to(cx + r * 0.72, cy - r * 0.56)
        a:line_to(cx + r * 0.04, cy)
        a:line_to(cx + r * 0.72, cy + r * 0.56)
    end
    a:draw_stop()
    draw_shape(lines, a.text, color_bgr, "00", color_bgr, "FF", 0)
end

local function draw_speaker_icon(lines, cx, cy, r, muted, color_bgr)
    local a = assdraw.ass_new()
    a:draw_start()
    -- Speaker body + cone
    a:move_to(cx - r * 0.70, cy - r * 0.30)
    a:line_to(cx - r * 0.28, cy - r * 0.30)
    a:line_to(cx + r * 0.16, cy - r * 0.68)
    a:line_to(cx + r * 0.16, cy + r * 0.68)
    a:line_to(cx - r * 0.28, cy + r * 0.30)
    a:line_to(cx - r * 0.70, cy + r * 0.30)
    if not muted then
        -- Sound wave bar
        a:rect_cw(cx + r * 0.36, cy - r * 0.36, cx + r * 0.52, cy + r * 0.36)
        a:rect_cw(cx + r * 0.64, cy - r * 0.56, cx + r * 0.80, cy + r * 0.56)
    end
    a:draw_stop()
    draw_shape(lines, a.text, color_bgr, "00", color_bgr, "FF", 0)
    if muted then
        local x_a = assdraw.ass_new()
        x_a:draw_start()
        x_a:move_to(cx + r * 0.34, cy - r * 0.38)
        x_a:line_to(cx + r * 0.82, cy + r * 0.38)
        x_a:move_to(cx + r * 0.82, cy - r * 0.38)
        x_a:line_to(cx + r * 0.34, cy + r * 0.38)
        x_a:draw_stop()
        draw_shape(lines, x_a.text, C_VOL_RED, "00", C_VOL_RED, "00", 1.8)
    end
end

local function draw_fullscreen_icon(lines, cx, cy, r, is_fs, color_bgr)
    local t = r * 0.22
    local l = r * 0.44
    local o = r * 0.70
    local a = assdraw.ass_new()
    a:draw_start()
    if not is_fs then
        -- Outward corners
        a:rect_cw(cx - o, cy - o, cx - o + l, cy - o + t)
        a:rect_cw(cx - o, cy - o, cx - o + t, cy - o + l)
        a:rect_cw(cx + o - l, cy - o, cx + o, cy - o + t)
        a:rect_cw(cx + o - t, cy - o, cx + o, cy - o + l)
        a:rect_cw(cx - o, cy + o - t, cx - o + l, cy + o)
        a:rect_cw(cx - o, cy + o - l, cx - o + t, cy + o)
        a:rect_cw(cx + o - l, cy + o - t, cx + o, cy + o)
        a:rect_cw(cx + o - t, cy + o - l, cx + o, cy + o)
    else
        -- Inward corners
        local i_o = r * 0.22
        local i_l = r * 0.52
        a:rect_cw(cx - i_o - i_l, cy - i_o - t, cx - i_o, cy - i_o)
        a:rect_cw(cx - i_o - t, cy - i_o - i_l, cx - i_o, cy - i_o)
        a:rect_cw(cx + i_o, cy - i_o - t, cx + i_o + i_l, cy - i_o)
        a:rect_cw(cx + i_o, cy - i_o - i_l, cx + i_o + t, cy - i_o)
        a:rect_cw(cx - i_o - i_l, cy + i_o, cx - i_o, cy + i_o + t)
        a:rect_cw(cx - i_o - t, cy + i_o, cx - i_o, cy + i_o + i_l)
        a:rect_cw(cx + i_o, cy + i_o, cx + i_o + i_l, cy + i_o + t)
        a:rect_cw(cx + i_o, cy + i_o, cx + i_o + t, cy + i_o + i_l)
    end
    a:draw_stop()
    draw_shape(lines, a.text, color_bgr, "00", color_bgr, "FF", 0)
end

local function has_arabic_bytes(s)
    for i = 1, #s do
        local b = s:byte(i)
        if b and b >= 216 and b <= 219 then
            return true
        end
    end
    return false
end

local function draw_label(lines, cx, cy, text, font_size, color_hex, bold, align)
    local str = tostring(text or "")
    local fn = has_arabic_bytes(str) and "Noto Naskh Arabic" or "Sans"
    lines[#lines + 1] = string.format(
        "{\\an%d\\pos(%.1f,%.1f)\\fn%s\\fs%.1f\\b%d\\bord0\\shad0\\1c&H%s&\\1a&H00&}%s",
        align or 5, cx, cy, fn, font_size, bold and 1 or 0, color_hex, ass_escape(str)
    )
end

-- ---------------------------------------------------------------------------
-- Mouse Input & Hit Testing
-- ---------------------------------------------------------------------------

local function hit_test(mx, my)
    if not mx or not my or mx < 0 or my < 0 then
        return nil
    end
    for i = #active_buttons, 1, -1 do
        local btn = active_buttons[i]
        if mx >= btn.x1 and mx <= btn.x2 and my >= btn.y1 and my <= btn.y2 then
            return btn.id
        end
    end
    return nil
end

local function on_mouse_left(ev)
    if ev.event == "down" then
        if hovered_id == "seekbar" then
            if wp_guest_locked() then
                show_wp_guest_locked_toast()
                return
            end
            dragging = "seekbar"
            seek_to_mouse_x(mouse_x, true, false)
            return
        elseif hovered_id == "volbar" then
            dragging = "volbar"
            set_volume_from_mouse_x(mouse_x)
            return
        end
        for i = #active_buttons, 1, -1 do
            local btn = active_buttons[i]
            if btn.id == hovered_id and btn.action then
                btn.action()
                return
            end
        end
    elseif ev.event == "up" then
        if dragging == "seekbar" then
            seek_to_mouse_x(mouse_x, true, true)
        elseif dragging == "volbar" then
            set_volume_from_mouse_x(mouse_x)
        end
        dragging = nil
        show_bar_temporarily(BAR_HIDE_DELAY)
        render(true)
    elseif ev.event == "press" then
        for i = #active_buttons, 1, -1 do
            local btn = active_buttons[i]
            if btn.id == hovered_id and btn.action then
                btn.action()
                return
            end
        end
    end
end

local function on_mouse_right()
    for i = #active_buttons, 1, -1 do
        local btn = active_buttons[i]
        if btn.id == hovered_id and btn.rclick then
            btn.rclick()
            return
        end
    end
end

local function adjust_sub_delay(delta_secs)
    local cur = mp.get_property_number("sub-delay", sub_delay) or sub_delay
    local next_d = math.floor((cur + delta_secs) * 100 + 0.5) / 100
    if math.abs(next_d) < 0.005 then
        next_d = 0.0
    end
    sub_delay = next_d
    sub_sync_manual = true
    mp.set_property_number("sub-delay", next_d)
    local kind = next_d < 0 and "Earlier" or (next_d > 0 and "Latency" or "0.00s")
    mp.osd_message(string.format("Subtitle Sync: %+.2fs (%s)", next_d, kind), 1.6)
    render(true)
end

local function reset_sub_delay_auto()
    sub_delay = 0.0
    sub_sync_manual = false
    mp.set_property_number("sub-delay", 0.0)
    mp.osd_message("Subtitle Sync: Automatic (0.00s)", 1.6)
    render(true)
end

local function adjust_audio_delay(delta_secs)
    local cur = mp.get_property_number("audio-delay", audio_delay) or audio_delay
    local next_d = math.floor((cur + delta_secs) * 100 + 0.5) / 100
    if math.abs(next_d) < 0.005 then
        next_d = 0.0
    end
    audio_delay = next_d
    mp.set_property_number("audio-delay", next_d)
    mp.osd_message(string.format("Voice / Audio Delay: %+.2fs", next_d), 1.6)
    render(true)
end

local function resync_audio_video()
    audio_delay = 0.0
    mp.set_property_number("audio-delay", 0.0)
    if cur_dur > 0 then
        mp.commandv("no-osd", "seek", "0", "relative+exact")
    end
    mp.osd_message("Re-synced Voice & Video (0.00s)", 1.6)
    render(true)
end

local function format_sub_track_label(tracks)
    local count = 0
    local chosen = nil
    for _, tr in ipairs(tracks or {}) do
        if tr.type == "sub" then
            count = count + 1
            if tr.selected then
                chosen = tr
            end
        end
    end
    has_sub_tracks = (count > 0)
    if not chosen then
        sub_track_label = has_sub_tracks and "Off / None" or "No Track"
        return
    end
    local lbl = trim(chosen.title or "")
    if lbl == "" then
        lbl = trim(chosen.lang or "")
        if lbl ~= "" then
            lbl = lbl:upper()
        end
    end
    if lbl == "" then
        lbl = "Track #" .. tostring(chosen.id or count)
    end
    sub_track_label = truncate_text(lbl, 14)
end

local function json_escape(str)
    local out = tostring(str or "")
    out = out:gsub("\\", "\\\\")
    out = out:gsub('"', '\\"')
    out = out:gsub("\n", "\\n")
    out = out:gsub("\r", "\\r")
    return out
end

local function unbind_bm_keys()
    if bm_keys_bound then
        mp.remove_key_binding("ani-bm-quick")
        mp.remove_key_binding("ani-bm-note")
        bm_keys_bound = false
    end
end

local function close_bookmark_menu(resume_playback)
    unbind_bm_keys()
    bm_menu_open = false
    if resume_playback and bm_was_playing then
        mp.set_property_bool("pause", false)
    end
    bm_was_playing = false
    sync_click_binding()
    show_bar_temporarily(BAR_HIDE_DELAY)
    render(true)
end

local function submit_bookmark_trigger(action_kind)
    local tfile = bm_trigger_file
    if tfile ~= "" and session then
        local payload = string.format(
            '{"action":"%s","anime_id":"%s","al_id":"%s","ep_no":"%s","title":"%s","timestamp_sec":%d,"thumb_path":"%s"}',
            json_escape(action_kind),
            json_escape(session.anime_id or ""),
            json_escape(session.al_id or ""),
            json_escape(session.ep_no or ""),
            json_escape(session.anime_title or media_title or ""),
            math.floor(bm_pending_pos or 0),
            json_escape(bm_pending_thumb or "")
        )
        local tmp = tfile .. ".tmp"
        local f = io.open(tmp, "wb")
        if f then
            f:write(payload)
            f:close()
            os.remove(tfile)
            os.rename(tmp, tfile)
        end
    end
    local pos_txt = format_time(bm_pending_pos or 0)
    if action_kind == "note" then
        close_bookmark_menu(false)
        show_wp_toast("أضف ملاحظتك في نافذة التطبيق (" .. pos_txt .. ")", 2.8)
    else
        close_bookmark_menu(true)
        show_wp_toast("تم حفظ اللقطة (" .. pos_txt .. ")", 2.2)
    end
end

local function open_bookmark_quick_save()
    bm_was_playing = (not is_paused)
    if bm_was_playing then
        mp.set_property_bool("pause", true)
    end
    local live = mp.get_property_number("time-pos")
    bm_pending_pos = math.floor(math.max(0, safe_number(live, safe_number(cur_pos, 0))))
    bm_pending_thumb = ""
    if bm_thumb_dir ~= "" then
        local p = bm_thumb_dir .. "/pending_" .. tostring(math.floor(os.time())) .. ".png"
        local ok = pcall(function()
            mp.commandv("screenshot-to-file", p, "video")
        end)
        if ok then
            local check = io.open(p, "rb")
            if check then
                check:close()
                bm_pending_thumb = p
            end
        end
    end
    cc_menu_open = false
    wp_menu_open = false
    ep_menu_open = false
    bm_menu_open = true
    if not bm_keys_bound then
        mp.add_forced_key_binding("1", "ani-bm-quick", function()
            safe_call("bm-1", submit_bookmark_trigger, "quick")
        end)
        mp.add_forced_key_binding("2", "ani-bm-note", function()
            safe_call("bm-2", submit_bookmark_trigger, "note")
        end)
        bm_keys_bound = true
    end
    sync_click_binding()
    render(true)
end

sync_click_binding = function()
    local want_bind = (hovered_id ~= nil or dragging ~= nil)
    if want_bind and not click_bound then
        mp.add_forced_key_binding("MBTN_LEFT", "ani-vlc-click", function(ev)
            safe_call("MBTN_LEFT", on_mouse_left, ev)
        end, { complex = true })
        click_bound = true
    elseif not want_bind and click_bound then
        mp.remove_key_binding("ani-vlc-click")
        click_bound = false
    end

    if (cc_menu_open or wp_menu_open or ep_menu_open or bm_menu_open) and not esc_bound then
        mp.add_forced_key_binding("ESC", "ani-vlc-cc-esc", function()
            safe_call("ESC", function()
                if bm_menu_open then
                    close_bookmark_menu(true)
                    return
                end
                cc_menu_open = false
                wp_menu_open = false
                ep_menu_open = false
                sync_click_binding()
                show_bar_temporarily(BAR_HIDE_DELAY)
                render(true)
            end)
        end)
        esc_bound = true
    elseif not (cc_menu_open or wp_menu_open or ep_menu_open or bm_menu_open) and esc_bound then
        mp.remove_key_binding("ani-vlc-cc-esc")
        esc_bound = false
    end

    local has_rclick = false
    if hovered_id then
        for _, btn in ipairs(active_buttons) do
            if btn.id == hovered_id and btn.rclick then
                has_rclick = true
                break
            end
        end
    end
    if has_rclick and not rclick_bound then
        mp.add_forced_key_binding("MBTN_RIGHT", "ani-vlc-rclick", function()
            safe_call("MBTN_RIGHT", on_mouse_right)
        end)
        rclick_bound = true
    elseif not has_rclick and rclick_bound then
        mp.remove_key_binding("ani-vlc-rclick")
        rclick_bound = false
    end
end

-- ---------------------------------------------------------------------------
-- Render Loop (VLC Windows Bar + Top Bar + Skip Intro/Outro Action Pills)
-- ---------------------------------------------------------------------------

local function render_impl(force)
    local dim = mp.get_property_native("osd-dimensions")
    if not dim or not is_finite_number(dim.w) or not is_finite_number(dim.h) or dim.w <= 0 or dim.h <= 0 then
        return
    end
    local w, h = dim.w, dim.h
    local s = clamp(math.min(w / 1280, h / 720), 0.68, 2.0)

    cur_pos = safe_number(cur_pos, 0)
    cur_dur = safe_number(cur_dur, 0)
    cur_cache_time = safe_number(cur_cache_time, 0)
    cur_speed = safe_number(cur_speed, 1.0)
    cur_vol = safe_number(cur_vol, 100)
    sub_delay = safe_number(sub_delay, 0.0)
    audio_delay = safe_number(audio_delay, 0.0)
    mouse_x = safe_number(mouse_x, -1)
    mouse_y = safe_number(mouse_y, -1)

    local seg = current_active_segment(cur_pos)
    active_seg = seg

    local prev_ep = get_prev_ep()
    local next_ep = get_next_ep()
    local near_end = (next_ep ~= nil and cur_dur > 120 and cur_pos > 0 and (cur_dur - cur_pos) <= NEAR_END_SECONDS)
    local show_vlc_bar = (bar_visible or is_loading or dragging ~= nil or is_bar_hovered() or cc_menu_open or wp_menu_open or ep_menu_open or bm_menu_open)

    local bar_h = math.floor(82 * s)
    local seek_hover_bucket = (hovered_id == "seekbar" or dragging == "seekbar") and math.floor(mouse_x / 4) or -1
    local time_visible = (show_vlc_bar or seg ~= nil or near_end)
    local pos_sec = time_visible and math.floor(cur_pos + 0.5) or -1
    local dur_sec = time_visible and math.floor(cur_dur + 0.5) or -1
    local cache_sec = show_vlc_bar and math.floor(cur_cache_time + 0.5) or -1

    local rkey = table.concat({
        w, h,
        tostring(show_vlc_bar),
        tostring(is_paused),
        tostring(is_loading), loading_label,
        tostring(is_fullscreen),
        tostring(sub_visible), tostring(has_sub_tracks), sub_track_label,
        tostring(night_audio_enabled),
        tostring(cc_menu_open), tostring(wp_menu_open), tostring(ep_menu_open), tostring(ep_menu_off),
        tostring(wp_state.active), wp_state.room_id, tostring(wp_state.is_host),
        tostring(wp_state.allow_guests_control), tostring(wp_state.member_count),
        tostring(wp_toast_visible), wp_toast_text,
        tostring(sub_sync_manual), string.format("%.2f", sub_delay), string.format("%.2f", audio_delay),
        string.format("%.2f", cur_speed),
        tostring(math.floor(cur_vol + 0.5)), tostring(is_muted),
        tostring(show_remaining),
        pos_sec, dur_sec, cache_sec,
        tostring(seg and seg.kind or ""),
        tostring(near_end),
        tostring(prev_ep or ""), tostring(session and session.ep_no or ""), tostring(next_ep or ""),
        tostring(hovered_id or ""),
        tostring(dragging or ""),
        seek_hover_bucket,
        tostring(seek_toast_visible),
        seek_toast_visible and math.floor(seek_toast_delta + 0.5) or 0,
    }, "|")

    if not force and rkey == last_render_key then
        return
    end
    last_render_key = rkey

    active_buttons = {}
    seekbar_rect = nil
    volbar_rect = nil
    local lines = {}

    -- -----------------------------------------------------------------------
    -- 1. Top Minimal Title & Episode Switcher Bar (when VLC bar is visible)
    -- -----------------------------------------------------------------------
    if show_vlc_bar then
        local top_h = 46 * s
        local top_bg_alpha = glass_enabled and "38" or "20"
        draw_rect(lines, 0, 0, w, top_h, 0, C_BAR_BG, top_bg_alpha, C_BAR_TOP, "88", 0.8)

        local title_txt = media_title ~= "" and media_title or (session and (session.anime_title .. " — Episode " .. session.ep_no) or "Playing")
        if is_loading and loading_label ~= "" then
            title_txt = loading_label
        end
        draw_label(lines, 20 * s, top_h / 2, truncate_text(title_txt, 64), 16 * s, C_WHITE, true, 4)

        local rx = w - 18 * s
        if math.abs(cur_speed - 1.0) >= 0.08 then
            local sp_txt = string.format("%.2gx", cur_speed)
            local sw = 52 * s
            draw_rect(lines, rx - sw, 10 * s, rx, top_h - 10 * s, 5 * s, C_ORANGE, "15", C_ORANGE, "00", 1.0)
            draw_label(lines, rx - sw / 2, top_h / 2, sp_txt, 14 * s, "111111", true, 5)
            rx = rx - sw - 8 * s
        end
        if session and #episodes > 1 then
            local ep_badge = "Ep " .. tostring(session.ep_no) .. " / " .. tostring(#episodes)
            local bw = math.max(82 * s, (#ep_badge * 8.2 + 20) * s)
            local badge_hov = (hovered_id == "ep_badge") or ep_menu_open
            draw_rect(lines, rx - bw, 10 * s, rx, top_h - 10 * s, 5 * s, badge_hov and C_BTN_HOV or C_BTN_ACT, "30", badge_hov and C_ORANGE or C_BAR_TOP, "40", 1.0)
            draw_label(lines, rx - bw / 2, top_h / 2, ep_badge .. " ▾", 14 * s, badge_hov and C_ORANGE_HI or C_MUTED, false, 5)
            active_buttons[#active_buttons + 1] = {
                id = "ep_badge", x1 = rx - bw, y1 = 10 * s, x2 = rx, y2 = top_h - 10 * s,
                action = function()
                    ep_menu_open = not ep_menu_open
                    if ep_menu_open then
                        cc_menu_open = false
                        wp_menu_open = false
                        ep_menu_off = math.max(0, (ep_idx or 1) - 4)
                    end
                    sync_click_binding()
                    if not ep_menu_open then show_bar_temporarily(BAR_HIDE_DELAY) end
                    render(true)
                end,
            }
        end

        if ep_menu_open then
            local vis_indices = {}
            for i = 1, #episodes do
                if i == ep_idx or not is_ep_skipped(episodes[i]) then
                    vis_indices[#vis_indices + 1] = i
                end
            end
            local row_h = 30 * s
            local avail_menu_h = math.max(row_h + 60 * s, h - top_h - bar_h - 24 * s)
            local rows_max = math.max(1, math.min(8, math.floor((avail_menu_h - 60 * s) / row_h)))
            local menu_w = math.min(w - 28 * s, 350 * s)
            local menu_x2 = w - 14 * s
            local menu_x1 = menu_x2 - menu_w
            local menu_y1 = top_h + 8 * s
            local shown_rows = math.min(rows_max, math.max(1, #vis_indices))
            local menu_h = math.min(avail_menu_h, (shown_rows * row_h) + 60 * s)
            local menu_y2 = menu_y1 + menu_h
            ep_menu_off = clamp(ep_menu_off, 0, math.max(0, #vis_indices - rows_max))
            draw_rect(lines, menu_x1, menu_y1, menu_x2, menu_y2, 10 * s, "1E1A18", "0A", C_BAR_TOP, "20", 1.0 * s)
            active_buttons[#active_buttons + 1] = {
                id = "ep_menu_bg", x1 = menu_x1, y1 = menu_y1, x2 = menu_x2, y2 = menu_y2,
            }
            local mx1 = menu_x1 + 12 * s
            local mx2 = menu_x2 - 12 * s
            draw_label(lines, mx1, menu_y1 + 18 * s, skip_filler and "EPISODES (CANON)" or "EPISODES", 12.5 * s, C_ORANGE_HI, true, 4)
            local function pager(id, x1, label, delta)
                local hov = (hovered_id == id)
                draw_rect(lines, x1, menu_y1 + 6 * s, x1 + 28 * s, menu_y1 + 30 * s, 5 * s, hov and C_BTN_HOV or C_BTN_ACT, "20", hov and C_ORANGE or C_BAR_TOP, "50", 1.0 * s)
                draw_label(lines, x1 + 14 * s, menu_y1 + 18 * s, label, 13 * s, C_WHITE, true, 5)
                active_buttons[#active_buttons + 1] = {
                    id = id, x1 = x1, y1 = menu_y1 + 6 * s, x2 = x1 + 28 * s, y2 = menu_y1 + 30 * s,
                    action = function()
                        ep_menu_off = clamp(ep_menu_off + delta, 0, math.max(0, #vis_indices - rows_max))
                        render(true)
                    end,
                }
            end
            pager("ep_pg_dn", mx2 - 28 * s, "▼", rows_max - 1)
            pager("ep_pg_up", mx2 - 62 * s, "▲", -(rows_max - 1))
            for i = 1, rows_max do
                local idx = vis_indices[ep_menu_off + i]
                local ep = idx and episodes[idx] or nil
                if not ep then break end
                local ry1 = menu_y1 + 40 * s + (i - 1) * row_h
                local ry2 = ry1 + row_h - 3 * s
                local cy = (ry1 + ry2) / 2
                local is_cur = (idx == ep_idx)
                local is_dl = dl_set[ep] == true
                local is_fl = filler_set[ep] == true
                local id = "ep_row_" .. tostring(idx)
                local hov = (hovered_id == id)
                draw_rect(lines, mx1, ry1, mx2, ry2, 6 * s, is_cur and C_ORANGE or (hov and C_BTN_HOV or C_BTN_ACT), is_cur and "B8" or "25", is_cur and C_ORANGE_HI or C_BAR_TOP, "40", 1.0 * s)
                local ep_txt = is_fl and ("Episode " .. ep .. "  [FILLER]") or ("Episode " .. ep)
                draw_label(lines, mx1 + 10 * s, cy, ep_txt, 13 * s, is_cur and C_ORANGE_HI or (is_fl and "FBBF24" or C_WHITE), is_cur, 4)
                draw_label(lines, mx2 - 10 * s, cy, is_dl and "● DOWNLOADED" or "ONLINE", 10.5 * s, is_dl and C_VOL_GREEN or C_MUTED, is_dl, 6)
                active_buttons[#active_buttons + 1] = {
                    id = id, x1 = mx1, y1 = ry1, x2 = mx2, y2 = ry2,
                    action = function()
                        ep_menu_open = false
                        sync_click_binding()
                        if not is_cur then switch_to_episode_index(idx) end
                        render(true)
                    end,
                }
            end
        end
    end

    -- -----------------------------------------------------------------------
    -- 2. VLC for Windows Bottom Control Bar
    -- -----------------------------------------------------------------------
    if show_vlc_bar then
        local bar_y1 = h - bar_h
        local bar_y2 = h
        local bot_bg_alpha = glass_enabled and "32" or "12"
        draw_rect(lines, 0, bar_y1, w, h, 0, C_BAR_BG, bot_bg_alpha, C_BAR_BG, "FF", 0)
        draw_rect(lines, 0, bar_y1, w, bar_y1 + 1.0 * s, 0, C_BAR_TOP, "45", C_BAR_TOP, "FF", 0)

        local pad_x = 16 * s
        local row1_cy = bar_y1 + 19 * s

        -- Time labels + Full-width Seekbar
        local time_w = 64 * s
        local left_time_x = pad_x + time_w / 2
        local right_time_x = w - pad_x - time_w / 2
        draw_label(lines, left_time_x, row1_cy, format_time(cur_pos), 13.5 * s, C_WHITE, false, 5)

        local right_time_str = show_remaining and ("-" .. format_time(math.max(0, cur_dur - cur_pos))) or format_time(cur_dur)
        local time_hov = (hovered_id == "time_toggle")
        draw_label(lines, right_time_x, row1_cy, right_time_str, 13.5 * s, time_hov and C_ORANGE_HI or C_MUTED, false, 5)
        active_buttons[#active_buttons + 1] = {
            id = "time_toggle",
            x1 = w - pad_x - time_w, y1 = bar_y1 + 4 * s,
            x2 = w - pad_x, y2 = bar_y1 + 34 * s,
            action = function()
                show_remaining = not show_remaining
                render(true)
            end,
        }

        local sb_x1 = pad_x + time_w + 10 * s
        local sb_x2 = w - pad_x - time_w - 10 * s
        local sb_w = math.max(60, sb_x2 - sb_x1)
        local sb_h = (hovered_id == "seekbar" or dragging == "seekbar") and (7 * s) or (5 * s)
        local sb_y1 = row1_cy - sb_h / 2
        local sb_y2 = row1_cy + sb_h / 2
        seekbar_rect = { x1 = sb_x1, x2 = sb_x2 }

        -- Seekbar track
        draw_rect(lines, sb_x1, sb_y1, sb_x2, sb_y2, sb_h / 2, C_TRACK, "10", C_TRACK, "FF", 0)

        -- Subtle buffered range indicator
        if cur_dur > 0 and cur_cache_time > cur_pos then
            local c_frac = clamp(cur_cache_time / cur_dur, 0, 1)
            local cache_x = sb_x1 + sb_w * c_frac
            if cache_x > sb_x1 + 1 then
                draw_rect(lines, sb_x1, sb_y1, cache_x, sb_y2, sb_h / 2, "686058", "35", "686058", "FF", 0)
            end
        end

        -- Intro / Outro / Recap chapter markers on seekbar
        if cur_dur > 0 then
            for _, kind in ipairs({ "op", "recap", "ed" }) do
                local sg = segments[kind]
                if sg then
                    local f1 = clamp(sg.start / cur_dur, 0, 1)
                    local f2 = clamp(sg.stop / cur_dur, 0, 1)
                    if f2 > f1 then
                        draw_rect(
                            lines,
                            sb_x1 + sb_w * f1, sb_y1,
                            sb_x1 + sb_w * f2, sb_y2,
                            0, C_CHAPTER, "55", C_CHAPTER, "FF", 0
                        )
                    end
                end
            end
        end

        -- Seekbar progress fill + VLC orange thumb
        local frac = 0
        if cur_dur > 0 then
            frac = clamp(cur_pos / cur_dur, 0, 1)
        else
            local pct = mp.get_property_number("percent-pos")
            if is_finite_number(pct) then
                frac = clamp(pct / 100, 0, 1)
            end
        end
        local fill_x = sb_x1 + sb_w * frac
        if fill_x > sb_x1 + 1 then
            draw_rect(lines, sb_x1, sb_y1, fill_x, sb_y2, sb_h / 2, C_ORANGE, "00", C_ORANGE, "FF", 0)
        end
        local knob_r = (hovered_id == "seekbar" or dragging == "seekbar") and (7.5 * s) or (5.5 * s)
        draw_circle(lines, fill_x, row1_cy, knob_r, C_ORANGE_HI, "00", C_WHITE, "20", 1.2 * s)

        active_buttons[#active_buttons + 1] = {
            id = "seekbar",
            x1 = sb_x1 - 4 * s, y1 = bar_y1 + 2 * s,
            x2 = sb_x2 + 4 * s, y2 = bar_y1 + 34 * s,
        }

        -- Hover thumbnail preview card + timestamp tooltip above seekbar
        if (hovered_id == "seekbar" or dragging == "seekbar") and cur_dur > 0 then
            local hfrac = clamp((mouse_x - sb_x1) / sb_w, 0, 1)
            local ht = hfrac * cur_dur
            local hseg = segment_at_time(ht)
            local tip = format_time(ht) .. (hseg and (" · " .. hseg.label:gsub("^Skip ", "")) or "")
            local tw = math.max(66 * s, (#tip * 7.8 + 18) * s)
            local card_w = math.max(THUMB_W + 8, tw)
            local tx = clamp(mouse_x, sb_x1 + card_w / 2, sb_x2 - card_w / 2)
            local tip_y2 = bar_y1 - 8 * s
            local tip_y1 = tip_y2 - 26 * s
            local thumb_ox = math.floor(tx - THUMB_W / 2)
            local thumb_oy = math.floor(tip_y1 - THUMB_H - 6 * s)
            local has_thumb = request_seek_thumb(ht, thumb_ox, thumb_oy)
            if has_thumb then
                draw_rect(
                    lines,
                    thumb_ox - 4, thumb_oy - 4,
                    thumb_ox + THUMB_W + 4, tip_y2,
                    8 * s, C_BAR_BG, "10", C_ORANGE_HI, "35", 1.1 * s
                )
            else
                clear_thumb_overlay()
                local ttx = clamp(mouse_x, sb_x1 + tw / 2, sb_x2 - tw / 2)
                draw_rect(lines, ttx - tw / 2, tip_y1, ttx + tw / 2, tip_y2, 7 * s, C_BAR_BG, "10", glass_enabled and C_ORANGE_HI or C_BAR_TOP, "35", 1.0)
                tx = ttx
            end
            draw_label(lines, tx, (tip_y1 + tip_y2) / 2, tip, 13.5 * s, C_WHITE, true, 5)
        else
            clear_thumb_overlay()
        end

        -- -------------------------------------------------------------------
        -- Row 2: Transport Cluster (Left) + Utility & Volume Cluster (Right)
        -- -------------------------------------------------------------------
        local row2_y1 = bar_y1 + 37 * s
        local row2_y2 = bar_y2 - 10 * s
        local row2_cy = (row2_y1 + row2_y2) / 2
        local btn_h = row2_y2 - row2_y1
        local x = pad_x

        local function add_icon_btn(id, bw, draw_fn, enabled, action, rclick)
            local x1, x2 = x, x + bw
            local hov = enabled and (hovered_id == id)
            local bg = hov and C_BTN_HOV or C_BTN_ACT
            local bd = hov and C_ORANGE or C_BAR_TOP
            draw_rect(lines, x1, row2_y1, x2, row2_y2, 6 * s, bg, hov and "08" or "40", bd, hov and "10" or "75", 1.0 * s)
            draw_fn((x1 + x2) / 2, row2_cy, hov and C_WHITE or (enabled and C_WHITE or C_DISABLED))
            if enabled then
                active_buttons[#active_buttons + 1] = {
                    id = id, x1 = x1, y1 = row2_y1, x2 = x2, y2 = row2_y2,
                    action = action, rclick = rclick,
                }
            end
            x = x2 + 6 * s
        end

        -- 1. Play / Pause (primary VLC button)
        add_icon_btn("play_pause", 40 * s, function(cx, cy, col)
            if is_paused then
                draw_play_icon(lines, cx, cy, 10.5 * s, col)
            else
                draw_pause_icon(lines, cx, cy, 10.5 * s, col)
            end
        end, true, function()
            if wp_guest_locked() then
                show_wp_guest_locked_toast()
                return
            end
            mp.command("cycle pause")
        end)

        -- 2. Previous Episode
        local has_prev = (prev_ep ~= nil)
        add_icon_btn("prev_ep", 34 * s, function(cx, cy, col)
            draw_prev_icon(lines, cx, cy, 9.0 * s, col)
        end, has_prev, function()
            switch_episode(-1)
        end)

        -- 3. Rewind -10s
        add_icon_btn("seek_back", 34 * s, function(cx, cy, col)
            draw_seek_arrows(lines, cx, cy, 9.0 * s, false, col)
        end, true, function()
            seek_relative(-10)
        end)

        -- 4. Forward +10s
        add_icon_btn("seek_fwd", 34 * s, function(cx, cy, col)
            draw_seek_arrows(lines, cx, cy, 9.0 * s, true, col)
        end, true, function()
            seek_relative(10)
        end)

        -- 5. Next Episode
        local has_next = (next_ep ~= nil)
        add_icon_btn("next_ep", 34 * s, function(cx, cy, col)
            draw_next_icon(lines, cx, cy, 9.0 * s, col)
        end, has_next, function()
            switch_episode(1)
        end)

        -- Right cluster (build right-to-left)
        local rx = w - pad_x

        -- Fullscreen button
        local fs_w = 34 * s
        local fs_hov = (hovered_id == "fullscreen")
        draw_rect(lines, rx - fs_w, row2_y1, rx, row2_y2, 6 * s, fs_hov and C_BTN_HOV or C_BTN_ACT, fs_hov and "08" or "40", fs_hov and C_ORANGE or C_BAR_TOP, fs_hov and "10" or "75", 1.0 * s)
        draw_fullscreen_icon(lines, rx - fs_w / 2, row2_cy, 8.8 * s, is_fullscreen, C_WHITE)
        active_buttons[#active_buttons + 1] = {
            id = "fullscreen", x1 = rx - fs_w, y1 = row2_y1, x2 = rx, y2 = row2_y2,
            action = function() mp.command("cycle fullscreen") end,
        }
        rx = rx - fs_w - 8 * s

        -- VLC Volume Wedge Slider (0%..130%)
        local vb_w = 88 * s
        local vb_x1 = rx - vb_w
        local vb_x2 = rx
        volbar_rect = { x1 = vb_x1, x2 = vb_x2 }
        local vb_hov = (hovered_id == "volbar" or dragging == "volbar")
        draw_rect(lines, vb_x1 - 4 * s, row2_y1, vb_x2 + 4 * s, row2_y2, 6 * s, vb_hov and C_BTN_HOV or C_BTN_ACT, vb_hov and "20" or "65", vb_hov and C_ORANGE or C_BAR_TOP, vb_hov and "20" or "85", 1.0 * s)

        local num_bars = 10
        local gap_v = 2.0 * s
        local bar_w_v = (vb_w - gap_v * (num_bars - 1)) / num_bars
        local eff_vol = is_muted and 0 or cur_vol
        local vol_frac = clamp(eff_vol / 130, 0, 1)
        for i = 1, num_bars do
            local bx1 = vb_x1 + (i - 1) * (bar_w_v + gap_v)
            local bx2 = bx1 + bar_w_v
            local max_vh = btn_h * 0.64
            local min_vh = 4.0 * s
            local vh = min_vh + (max_vh - min_vh) * (i / num_bars)
            local by2 = row2_cy + max_vh / 2
            local by1 = by2 - vh
            local thresh = (i - 0.5) / num_bars
            local lit = (vol_frac >= thresh and eff_vol > 0)
            local col = C_TRACK
            if lit then
                if i <= 7 then
                    col = C_VOL_GREEN
                elseif i <= 9 then
                    col = C_ORANGE
                else
                    col = C_VOL_RED
                end
            end
            draw_rect(lines, bx1, by1, bx2, by2, 1.0 * s, col, "00", col, "FF", 0)
        end
        active_buttons[#active_buttons + 1] = {
            id = "volbar", x1 = vb_x1 - 4 * s, y1 = row2_y1, x2 = vb_x2 + 4 * s, y2 = row2_y2,
        }
        rx = vb_x1 - 10 * s

        -- Mute button + Volume % label
        local vol_txt = is_muted and "Mute" or (tostring(math.floor(cur_vol + 0.5)) .. "%")
        local mute_w = 68 * s
        local mute_x1 = rx - mute_w
        local mute_hov = (hovered_id == "mute")
        draw_rect(lines, mute_x1, row2_y1, rx, row2_y2, 6 * s, mute_hov and C_BTN_HOV or C_BTN_ACT, mute_hov and "08" or "40", mute_hov and C_ORANGE or C_BAR_TOP, mute_hov and "10" or "75", 1.0 * s)
        draw_speaker_icon(lines, mute_x1 + 16 * s, row2_cy, 8.2 * s, is_muted or cur_vol <= 0, C_WHITE)
        draw_label(lines, mute_x1 + 46 * s, row2_cy, vol_txt, 12.5 * s, is_muted and C_MUTED or C_WHITE, false, 5)
        active_buttons[#active_buttons + 1] = {
            id = "mute", x1 = mute_x1, y1 = row2_y1, x2 = rx, y2 = row2_y2,
            action = function() mp.command("cycle mute") end,
        }
        rx = mute_x1 - 8 * s

        -- Caption / Subtitle Settings (CC) — left click opens Caption Settings, right click quick On/Off
        local sub_w = 42 * s
        local sub_x1 = rx - sub_w
        local sub_x2 = rx
        local sub_hov = (hovered_id == "sub_btn")
        local sub_col = (not has_sub_tracks and not cc_menu_open) and C_DISABLED or ((sub_visible or cc_menu_open) and C_ORANGE_HI or C_MUTED)
        draw_rect(
            lines, sub_x1, row2_y1, sub_x2, row2_y2, 6 * s,
            (sub_hov or cc_menu_open) and C_BTN_HOV or C_BTN_ACT,
            (sub_hov or cc_menu_open) and "08" or "40",
            (sub_hov or cc_menu_open) and C_ORANGE or C_BAR_TOP,
            (sub_hov or cc_menu_open) and "08" or "75",
            1.0 * s
        )
        draw_label(lines, (sub_x1 + sub_x2) / 2, row2_cy, "CC", 13.5 * s, sub_col, true, 5)
        active_buttons[#active_buttons + 1] = {
            id = "sub_btn", x1 = sub_x1, y1 = row2_y1, x2 = sub_x2, y2 = row2_y2,
            action = function()
                cc_menu_open = not cc_menu_open
                if cc_menu_open then
                    wp_menu_open = false
                end
                sync_click_binding()
                if not cc_menu_open then
                    show_bar_temporarily(BAR_HIDE_DELAY)
                end
                render(true)
            end,
            rclick = function()
                if has_sub_tracks then
                    mp.command("cycle sub-visibility")
                end
            end,
        }
        rx = sub_x1 - 8 * s

        -- Playback Speed pill (left click cycles 1.0->1.25->1.5->2.0, right click resets 1.0x)
        local spd_txt = string.format("%.2gx", cur_speed)
        local spd_w = 50 * s
        local spd_x1 = rx - spd_w
        local spd_hov = (hovered_id == "speed_btn")
        local spd_active = math.abs(cur_speed - 1.0) >= 0.08
        draw_rect(lines, spd_x1, row2_y1, rx, row2_y2, 6 * s, spd_hov and C_BTN_HOV or C_BTN_ACT, spd_hov and "08" or "40", spd_active and C_ORANGE or (spd_hov and C_ORANGE or C_BAR_TOP), (spd_active or spd_hov) and "10" or "75", 1.0 * s)
        draw_label(lines, (spd_x1 + rx) / 2, row2_cy, spd_txt, 13.5 * s, spd_active and C_ORANGE_HI or C_WHITE, spd_active, 5)
        active_buttons[#active_buttons + 1] = {
            id = "speed_btn", x1 = spd_x1, y1 = row2_y1, x2 = rx, y2 = row2_y2,
            action = cycle_speed,
            rclick = reset_speed,
        }
        rx = spd_x1 - 8 * s

        -- Bookmark Quick-Save Moment button
        local bm_w = 54 * s
        local bm_x1 = rx - bm_w
        if bm_x1 > x + 12 * s then
            local bm_hov = (hovered_id == "bm_btn")
            draw_rect(
                lines, bm_x1, row2_y1, rx, row2_y2, 6 * s,
                (bm_hov or bm_menu_open) and C_BTN_HOV or C_BTN_ACT,
                (bm_hov or bm_menu_open) and "08" or "40",
                (bm_hov or bm_menu_open) and C_ORANGE or C_BAR_TOP,
                (bm_hov or bm_menu_open) and "10" or "75",
                1.0 * s
            )
            draw_label(lines, (bm_x1 + rx) / 2, row2_cy, "حفظ", 12.5 * s, (bm_hov or bm_menu_open) and C_ORANGE_HI or C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "bm_btn", x1 = bm_x1, y1 = row2_y1, x2 = rx, y2 = row2_y2,
                action = open_bookmark_quick_save,
            }
            rx = bm_x1 - 8 * s
        end

        -- Clean Frame Capture (Snapshot + active subtitle, zero UI overlays)
        local snap_w = 50 * s
        local snap_x1 = rx - snap_w
        if snap_x1 > x + 12 * s then
            local snap_hov = (hovered_id == "snap_btn")
            draw_rect(
                lines, snap_x1, row2_y1, rx, row2_y2, 6 * s,
                snap_hov and C_BTN_HOV or C_BTN_ACT,
                snap_hov and "08" or "40",
                snap_hov and C_ORANGE or C_BAR_TOP,
                snap_hov and "10" or "75",
                1.0 * s
            )
            draw_label(lines, (snap_x1 + rx) / 2, row2_cy, is_arabic_lang() and "لقطة" or "Snap", 12 * s, snap_hov and C_ORANGE_HI or C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "snap_btn", x1 = snap_x1, y1 = row2_y1, x2 = rx, y2 = row2_y2,
                action = capture_clean_frame,
            }
            rx = snap_x1 - 8 * s
        end

        -- Watch Party ("مشاهدة مشتركة") active session pill + quick guest "انتظروني" button
        local wp_x2 = rx
        if wp_state.active then
            local wp_lbl = "مشاهدة مشتركة · " .. tostring(wp_state.member_count)
            local wp_w = 136 * s
            local wp_x1 = rx - wp_w
            if wp_x1 > x + 12 * s then
                local wp_hov = (hovered_id == "wp_btn")
                draw_rect(
                    lines, wp_x1, row2_y1, wp_x2, row2_y2, 6 * s,
                    (wp_hov or wp_menu_open) and C_BTN_HOV or C_BTN_ACT,
                    (wp_hov or wp_menu_open) and "08" or "32",
                    C_ORANGE,
                    "08",
                    1.0 * s
                )
                draw_label(lines, (wp_x1 + wp_x2) / 2, row2_cy, wp_lbl, 12.5 * s, C_ORANGE_HI, true, 5)
                active_buttons[#active_buttons + 1] = {
                    id = "wp_btn", x1 = wp_x1, y1 = row2_y1, x2 = wp_x2, y2 = row2_y2,
                    action = function()
                        wp_menu_open = not wp_menu_open
                        if wp_menu_open then
                            cc_menu_open = false
                        else
                            show_bar_temporarily(BAR_HIDE_DELAY)
                        end
                        sync_click_binding()
                        render(true)
                    end,
                }
                rx = wp_x1 - 8 * s

                if not wp_state.is_host and not wp_state.allow_guests_control then
                    local wait_w = 78 * s
                    local wait_x1 = rx - wait_w
                    if wait_x1 > x + 10 * s then
                        local wait_hov = (hovered_id == "wp_wait_quick")
                        draw_rect(
                            lines, wait_x1, row2_y1, rx, row2_y2, 6 * s,
                            wait_hov and C_ORANGE_HI or C_ORANGE,
                            wait_hov and "08" or "18",
                            C_ORANGE_HI, "15", 1.0 * s
                        )
                        draw_label(lines, (wait_x1 + rx) / 2, row2_cy, "انتظروني", 12.5 * s, "111111", true, 5)
                        active_buttons[#active_buttons + 1] = {
                            id = "wp_wait_quick", x1 = wait_x1, y1 = row2_y1, x2 = rx, y2 = row2_y2,
                            action = function()
                                send_wp_cmd("ping")
                                show_wp_toast("تم إرسال تنبيه «انتظروني» للمضيف", 2.2)
                            end,
                        }
                        rx = wait_x1 - 8 * s
                    end
                end
            end
        end

        -- Watch Party Popover Overlay (only when already inside an active session)
        if wp_menu_open and wp_state.active then
            local menu_w = math.min(w - 28 * s, 326 * s)
            local avail_h = math.max(150 * s, bar_y1 - 56 * s)
            local menu_h = math.min(216 * s, avail_h)
            local vs = menu_h / 216
            local menu_x2 = clamp(wp_x2 + 24 * s, 14 * s + menu_w, w - 14 * s)
            local menu_x1 = menu_x2 - menu_w
            local menu_y2 = bar_y1 - 10 * s
            local menu_y1 = math.max(48 * s, menu_y2 - menu_h)
            draw_rect(lines, menu_x1, menu_y1, menu_x2, menu_y2, 10 * s, "1E1A18", "0A", C_BAR_TOP, "20", 1.0 * s)
            active_buttons[#active_buttons + 1] = {
                id = "wp_menu_bg", x1 = menu_x1, y1 = menu_y1, x2 = menu_x2, y2 = menu_y2,
            }

            local mpad = 14 * s
            local mx1 = menu_x1 + mpad
            local mx2 = menu_x2 - mpad
            local cy = menu_y1 + 20 * vs

            draw_label(lines, mx1, cy, "المشاهدة المشتركة", 13.5 * s, C_ORANGE_HI, true, 4)
            local cls_sz = 22 * s
            local cls_x1 = mx2 - cls_sz
            local cls_y1 = cy - cls_sz / 2
            local cls_hov = (hovered_id == "wp_close")
            draw_rect(lines, cls_x1, cls_y1, mx2, cls_y1 + cls_sz, 5 * s, cls_hov and C_BTN_HOV or C_BTN_ACT, "20", cls_hov and C_ORANGE or C_BAR_TOP, "50", 1.0 * s)
            draw_label(lines, cls_x1 + cls_sz / 2, cy, "×", 15 * s, C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "wp_close", x1 = cls_x1, y1 = cls_y1, x2 = mx2, y2 = cls_y1 + cls_sz,
                action = function()
                    wp_menu_open = false
                    sync_click_binding()
                    show_bar_temporarily(BAR_HIDE_DELAY)
                    render(true)
                end,
            }

            -- Room Code + Copy + Invite Friends row
            cy = cy + 30 * vs
            local row_h = 28 * vs
            local half_gap = 8 * s
            local half_w = ((mx2 - mx1) - half_gap) / 2

            local code_hov = (hovered_id == "wp_copy")
            draw_rect(lines, mx1, cy - row_h / 2, mx1 + half_w, cy + row_h / 2, 6 * s, code_hov and C_BTN_HOV or C_BTN_ACT, "18", code_hov and C_ORANGE or C_BAR_TOP, "55", 1.0 * s)
            draw_label(lines, mx1 + half_w / 2, cy, "نسخ: " .. tostring(wp_state.room_id), 12 * s, C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "wp_copy", x1 = mx1, y1 = cy - row_h / 2, x2 = mx1 + half_w, y2 = cy + row_h / 2,
                action = function()
                    send_wp_cmd("copy_code")
                    show_wp_toast("تم نسخ رمز الغرفة: " .. tostring(wp_state.room_id), 2.2)
                end,
            }

            local inv_x1 = mx1 + half_w + half_gap
            local inv_hov = (hovered_id == "wp_invite")
            draw_rect(lines, inv_x1, cy - row_h / 2, mx2, cy + row_h / 2, 6 * s, inv_hov and C_ORANGE_HI or C_ORANGE, "18", C_ORANGE_HI, "20", 1.0 * s)
            draw_label(lines, inv_x1 + half_w / 2, cy, "دعوة أصدقاء", 12 * s, "111111", true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "wp_invite", x1 = inv_x1, y1 = cy - row_h / 2, x2 = mx2, y2 = cy + row_h / 2,
                action = function()
                    wp_menu_open = false
                    send_wp_cmd("invite")
                    sync_click_binding()
                    render(true)
                end,
            }

            -- Member & Host Summary
            cy = cy + 28 * vs
            local role_txt = wp_state.is_host
                and ("أنت المضيف · المتصلون: " .. tostring(wp_state.member_count))
                or ("المضيف: " .. tostring(wp_state.host_name) .. " · المتصلون: " .. tostring(wp_state.member_count))
            draw_label(lines, (mx1 + mx2) / 2, cy, role_txt, 11.5 * s, C_MUTED, false, 5)

            -- Host Control Toggle OR Guest Wait Button
            cy = cy + 28 * vs
            if wp_state.is_host then
                local tog_hov = (hovered_id == "wp_toggle_ctrl")
                local tog_on = (wp_state.allow_guests_control == true)
                local tog_lbl = "السماح للأصدقاء بالتحكم: " .. (tog_on and "مفعل" or "مغلق")
                draw_rect(
                    lines, mx1, cy - row_h / 2, mx2, cy + row_h / 2, 6 * s,
                    tog_on and C_VOL_GREEN or (tog_hov and C_BTN_HOV or C_BTN_ACT),
                    tog_on and "22" or "18",
                    tog_on and C_VOL_GREEN or (tog_hov and C_ORANGE or C_BAR_TOP),
                    "40", 1.0 * s
                )
                draw_label(lines, (mx1 + mx2) / 2, cy, tog_lbl, 12 * s, C_WHITE, true, 5)
                active_buttons[#active_buttons + 1] = {
                    id = "wp_toggle_ctrl", x1 = mx1, y1 = cy - row_h / 2, x2 = mx2, y2 = cy + row_h / 2,
                    action = function()
                        send_wp_cmd("toggle_control")
                    end,
                }
            elseif not wp_state.allow_guests_control then
                local png_hov = (hovered_id == "wp_ping_btn")
                draw_rect(lines, mx1, cy - row_h / 2, mx2, cy + row_h / 2, 6 * s, png_hov and C_ORANGE_HI or C_ORANGE, "18", C_ORANGE_HI, "20", 1.0 * s)
                draw_label(lines, (mx1 + mx2) / 2, cy, "انتظروني", 12.5 * s, "111111", true, 5)
                active_buttons[#active_buttons + 1] = {
                    id = "wp_ping_btn", x1 = mx1, y1 = cy - row_h / 2, x2 = mx2, y2 = cy + row_h / 2,
                    action = function()
                        send_wp_cmd("ping")
                        show_wp_toast("تم إرسال تنبيه «انتظروني» للمضيف", 2.2)
                    end,
                }
            else
                draw_label(lines, (mx1 + mx2) / 2, cy, "التحكم المشترك مفعل للجميع", 12 * s, C_VOL_GREEN, true, 5)
            end

            -- Leave Watch Party button
            cy = cy + 36 * vs
            local lv_hov = (hovered_id == "wp_leave")
            draw_rect(lines, mx1, cy - row_h / 2, mx2, cy + row_h / 2, 6 * s, lv_hov and C_VOL_RED or C_BTN_ACT, lv_hov and "20" or "25", C_VOL_RED, "40", 1.0 * s)
            draw_label(lines, (mx1 + mx2) / 2, cy, wp_state.is_host and "إنهاء المشاهدة المشتركة" or "مغادرة الغرفة", 12 * s, C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "wp_leave", x1 = mx1, y1 = cy - row_h / 2, x2 = mx2, y2 = cy + row_h / 2,
                action = function()
                    wp_menu_open = false
                    send_wp_cmd("leave")
                    sync_click_binding()
                    render(true)
                end,
            }
        end

        -- Caption / Subtitle & Night Audio Settings Popover Menu (above CC button)
        if cc_menu_open then
            local menu_w = math.min(w - 28 * s, 356 * s)
            local avail_h = math.max(190 * s, bar_y1 - 56 * s)
            local menu_h = math.min(324 * s, avail_h)
            local vs = menu_h / 324
            local menu_x2 = clamp(sub_x2 + 64 * s, 14 * s + menu_w, w - 14 * s)
            local menu_x1 = menu_x2 - menu_w
            local menu_y2 = bar_y1 - 10 * s
            local menu_y1 = math.max(48 * s, menu_y2 - menu_h)
            draw_rect(lines, menu_x1, menu_y1, menu_x2, menu_y2, 10 * s, "1E1A18", "0A", C_BAR_TOP, "20", 1.0 * s)
            -- Prevent clicks inside menu body from passing through
            active_buttons[#active_buttons + 1] = {
                id = "cc_menu_bg", x1 = menu_x1, y1 = menu_y1, x2 = menu_x2, y2 = menu_y2,
            }

            local mpad = 14 * s
            local mx1 = menu_x1 + mpad
            local mx2 = menu_x2 - mpad
            local mw = mx2 - mx1
            local cy = menu_y1 + 20 * vs

            -- Row 1: Header + Close X
            draw_label(lines, mx1, cy, "CAPTION / SUBTITLE SETTINGS", 12.5 * s, C_ORANGE_HI, true, 4)
            local cls_sz = 22 * s
            local cls_x1 = mx2 - cls_sz
            local cls_y1 = cy - cls_sz / 2
            local cls_hov = (hovered_id == "cc_close")
            draw_rect(lines, cls_x1, cls_y1, mx2, cls_y1 + cls_sz, 5 * s, cls_hov and C_BTN_HOV or C_BTN_ACT, "20", cls_hov and C_ORANGE or C_BAR_TOP, "50", 1.0 * s)
            draw_label(lines, cls_x1 + cls_sz / 2, cy, "×", 15 * s, C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "cc_close", x1 = cls_x1, y1 = cls_y1, x2 = mx2, y2 = cls_y1 + cls_sz,
                action = function()
                    cc_menu_open = false
                    sync_click_binding()
                    show_bar_temporarily(BAR_HIDE_DELAY)
                    render(true)
                end,
            }

            -- Row 2: Visibility toggle & Subtitle Track cycler
            cy = cy + 28 * vs
            local half_gap = 8 * s
            local half_w = (mw - half_gap) / 2
            local row_h = 28 * vs
            local vis_hov = (hovered_id == "cc_vis")
            local vis_txt = sub_visible and "Captions: ON" or "Captions: OFF"
            draw_rect(
                lines, mx1, cy - row_h / 2, mx1 + half_w, cy + row_h / 2, 6 * s,
                vis_hov and C_BTN_HOV or C_BTN_ACT, "18",
                sub_visible and C_ORANGE or C_BAR_TOP, sub_visible and "20" or "60", 1.0 * s
            )
            draw_label(lines, mx1 + half_w / 2, cy, vis_txt, 12 * s, sub_visible and C_WHITE or C_MUTED, sub_visible, 5)
            active_buttons[#active_buttons + 1] = {
                id = "cc_vis", x1 = mx1, y1 = cy - row_h / 2, x2 = mx1 + half_w, y2 = cy + row_h / 2,
                action = function() mp.command("cycle sub-visibility") end,
            }

            local tr_x1 = mx1 + half_w + half_gap
            local tr_hov = (hovered_id == "cc_track")
            local tr_col = has_sub_tracks and C_WHITE or C_DISABLED
            draw_rect(lines, tr_x1, cy - row_h / 2, mx2, cy + row_h / 2, 6 * s, tr_hov and C_BTN_HOV or C_BTN_ACT, "18", tr_hov and C_ORANGE or C_BAR_TOP, "60", 1.0 * s)
            draw_label(lines, tr_x1 + half_w / 2, cy, "Track: " .. sub_track_label, 11.5 * s, tr_col, false, 5)
            if has_sub_tracks then
                active_buttons[#active_buttons + 1] = {
                    id = "cc_track", x1 = tr_x1, y1 = cy - row_h / 2, x2 = mx2, y2 = cy + row_h / 2,
                    action = function() mp.command("cycle sub") end,
                }
            end

            -- Divider
            cy = cy + 23 * vs
            draw_rect(lines, mx1, cy, mx2, cy + 1 * s, 0, C_BAR_TOP, "70", C_BAR_TOP, "FF", 0)

            -- Row 3: Timing Mode header + live offset readout
            cy = cy + 16 * vs
            draw_label(lines, mx1, cy, "Subtitle Timing", 12 * s, C_MUTED, true, 4)
            local is_auto_active = (not sub_sync_manual and math.abs(sub_delay) < 0.02)
            local status_txt
            local status_col
            if is_auto_active then
                status_txt = "Auto (0.00s)"
                status_col = C_VOL_GREEN
            elseif sub_delay < 0 then
                status_txt = string.format("%.2fs Earlier", math.abs(sub_delay))
                status_col = C_ORANGE_HI
            elseif sub_delay > 0 then
                status_txt = string.format("+%.2fs Latency", sub_delay)
                status_col = C_ORANGE_HI
            else
                status_txt = "Manual (0.00s)"
                status_col = C_WHITE
            end
            draw_label(lines, mx2, cy, status_txt, 12 * s, status_col, true, 6)

            -- Row 4: Automatic vs Manual mode pills
            cy = cy + 25 * vs
            local auto_hov = (hovered_id == "cc_mode_auto")
            local man_hov = (hovered_id == "cc_mode_man")
            draw_rect(
                lines, mx1, cy - row_h / 2, mx1 + half_w, cy + row_h / 2, 6 * s,
                is_auto_active and C_ORANGE or (auto_hov and C_BTN_HOV or C_BTN_ACT),
                is_auto_active and "15" or "25",
                is_auto_active and C_ORANGE_HI or C_BAR_TOP, "20", 1.0 * s
            )
            draw_label(lines, mx1 + half_w / 2, cy, "Automatic", 12.5 * s, is_auto_active and "111111" or C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "cc_mode_auto", x1 = mx1, y1 = cy - row_h / 2, x2 = mx1 + half_w, y2 = cy + row_h / 2,
                action = reset_sub_delay_auto,
            }

            local man_x1 = mx1 + half_w + half_gap
            local is_man_active = not is_auto_active
            draw_rect(
                lines, man_x1, cy - row_h / 2, mx2, cy + row_h / 2, 6 * s,
                is_man_active and C_ORANGE or (man_hov and C_BTN_HOV or C_BTN_ACT),
                is_man_active and "15" or "25",
                is_man_active and C_ORANGE_HI or C_BAR_TOP, "20", 1.0 * s
            )
            draw_label(lines, man_x1 + half_w / 2, cy, "Manual", 12.5 * s, is_man_active and "111111" or C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "cc_mode_man", x1 = man_x1, y1 = cy - row_h / 2, x2 = mx2, y2 = cy + row_h / 2,
                action = function()
                    sub_sync_manual = true
                    render(true)
                end,
            }

            -- Row 5: Appear Earlier (-)
            cy = cy + 36 * vs
            local lbl_w = 56 * s
            local btn_gap = 6 * s
            local step_w = (mw - lbl_w - btn_gap * 2) / 3
            local step_h = 26 * vs
            draw_label(lines, mx1, cy, "Earlier:", 12 * s, C_MUTED, false, 4)
            local early_steps = {
                { id = "cc_e20", lbl = "-2.0s", delta = -2.0 },
                { id = "cc_e05", lbl = "-0.5s", delta = -0.5 },
                { id = "cc_e01", lbl = "-0.1s", delta = -0.1 },
            }
            for i, st in ipairs(early_steps) do
                local bx1 = mx1 + lbl_w + (i - 1) * (step_w + btn_gap)
                local bx2 = bx1 + step_w
                local bhov = (hovered_id == st.id)
                draw_rect(lines, bx1, cy - step_h / 2, bx2, cy + step_h / 2, 5 * s, bhov and C_BTN_HOV or C_BTN_ACT, "18", bhov and C_ORANGE or C_BAR_TOP, "50", 1.0 * s)
                draw_label(lines, (bx1 + bx2) / 2, cy, st.lbl, 11.5 * s, C_WHITE, true, 5)
                active_buttons[#active_buttons + 1] = {
                    id = st.id, x1 = bx1, y1 = cy - step_h / 2, x2 = bx2, y2 = cy + step_h / 2,
                    action = function() adjust_sub_delay(st.delta) end,
                }
            end

            -- Row 6: Latency / Delay (+)
            cy = cy + 33 * vs
            draw_label(lines, mx1, cy, "Latency:", 12 * s, C_MUTED, false, 4)
            local late_steps = {
                { id = "cc_l01", lbl = "+0.1s", delta = 0.1 },
                { id = "cc_l05", lbl = "+0.5s", delta = 0.5 },
                { id = "cc_l20", lbl = "+2.0s", delta = 2.0 },
            }
            for i, st in ipairs(late_steps) do
                local bx1 = mx1 + lbl_w + (i - 1) * (step_w + btn_gap)
                local bx2 = bx1 + step_w
                local bhov = (hovered_id == st.id)
                draw_rect(lines, bx1, cy - step_h / 2, bx2, cy + step_h / 2, 5 * s, bhov and C_BTN_HOV or C_BTN_ACT, "18", bhov and C_ORANGE or C_BAR_TOP, "50", 1.0 * s)
                draw_label(lines, (bx1 + bx2) / 2, cy, st.lbl, 11.5 * s, C_WHITE, true, 5)
                active_buttons[#active_buttons + 1] = {
                    id = st.id, x1 = bx1, y1 = cy - step_h / 2, x2 = bx2, y2 = cy + step_h / 2,
                    action = function() adjust_sub_delay(st.delta) end,
                }
            end

            -- Row 7: Voice / Audio Sync (fixes A-V drift if voice lags behind video)
            cy = cy + 34 * vs
            local aud_lbl = math.abs(audio_delay) >= 0.02 and string.format("Voice %+.1fs:", audio_delay) or "Voice Sync:"
            draw_label(lines, mx1, cy, aud_lbl, 11.5 * s, math.abs(audio_delay) >= 0.02 and C_ORANGE_HI or C_MUTED, false, 4)
            local aud_gap = 6 * s
            local aud_lbl_w = 72 * s
            local aud_btn_w = (mw - aud_lbl_w - aud_gap * 2) / 3
            local aud_btns = {
                { id = "cc_a_m02", lbl = "-0.2s", act = function() adjust_audio_delay(-0.2) end },
                { id = "cc_a_p02", lbl = "+0.2s", act = function() adjust_audio_delay(0.2) end },
                { id = "cc_a_resync", lbl = "Re-sync A/V", act = resync_audio_video },
            }
            for i, ab in ipairs(aud_btns) do
                local bx1 = mx1 + aud_lbl_w + (i - 1) * (aud_btn_w + aud_gap)
                local bx2 = bx1 + aud_btn_w
                local bhov = (hovered_id == ab.id)
                draw_rect(lines, bx1, cy - step_h / 2, bx2, cy + step_h / 2, 5 * s, bhov and C_BTN_HOV or C_BTN_ACT, "18", bhov and C_ORANGE or C_BAR_TOP, "50", 1.0 * s)
                draw_label(lines, (bx1 + bx2) / 2, cy, ab.lbl, 11 * s, (i == 3) and C_ORANGE_HI or C_WHITE, true, 5)
                active_buttons[#active_buttons + 1] = {
                    id = ab.id, x1 = bx1, y1 = cy - step_h / 2, x2 = bx2, y2 = cy + step_h / 2,
                    action = ab.act,
                }
            end

            -- Row 8: Night Audio Mode / Voice Boost toggle
            cy = cy + 34 * vs
            local na_hov = (hovered_id == "cc_night_audio")
            local na_lbl = is_arabic_lang()
                and (night_audio_enabled and "وضع الصوت الليلي: مفعل (Shift+A)" or "وضع الصوت الليلي: متوقف (Shift+A)")
                or (night_audio_enabled and "Night Audio / Voice Boost: ON (Shift+A)" or "Night Audio / Voice Boost: OFF (Shift+A)")
            draw_rect(
                lines, mx1, cy - 13 * s, mx2, cy + 13 * s, 6 * s,
                night_audio_enabled and C_ORANGE or (na_hov and C_BTN_HOV or C_BTN_ACT),
                night_audio_enabled and "20" or "25",
                night_audio_enabled and C_ORANGE_HI or (na_hov and C_ORANGE or C_BAR_TOP),
                "25", 1.0 * s
            )
            draw_label(lines, (mx1 + mx2) / 2, cy, na_lbl, 11.5 * s, night_audio_enabled and C_ON_ACCENT or C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "cc_night_audio", x1 = mx1, y1 = cy - 13 * s, x2 = mx2, y2 = cy + 13 * s,
                action = function() apply_night_audio(not night_audio_enabled, true) end,
            }

            -- Row 9: Footer reset / tip
            cy = cy + 30 * vs
            if not is_auto_active then
                local rst_hov = (hovered_id == "cc_reset")
                draw_rect(lines, mx1, cy - 12 * s, mx2, cy + 12 * s, 5 * s, rst_hov and C_BTN_HOV or C_BTN_ACT, "20", rst_hov and C_ORANGE or C_BAR_TOP, "45", 1.0 * s)
                draw_label(lines, (mx1 + mx2) / 2, cy, "Reset Subtitle to Automatic (0.00s)", 11.5 * s, C_ORANGE_HI, true, 5)
                active_buttons[#active_buttons + 1] = {
                    id = "cc_reset", x1 = mx1, y1 = cy - 12 * s, x2 = mx2, y2 = cy + 12 * s,
                    action = reset_sub_delay_auto,
                }
            else
                draw_label(lines, (mx1 + mx2) / 2, cy, "Auto sync active · Right-click CC: quick On/Off", 10.5 * s, C_MUTED, false, 5)
            end
        end

        -- Bookmark Quick-Save Fullscreen-Safe ASS Modal
        if bm_menu_open then
            local menu_w = math.min(w - 32 * s, 320 * s)
            local avail_h = math.max(115 * s, bar_y1 - 56 * s)
            local menu_h = math.min(148 * s, avail_h)
            local vs = menu_h / 148
            local menu_x1 = (w - menu_w) / 2
            local menu_x2 = menu_x1 + menu_w
            local menu_y2 = bar_y1 - 14 * s
            local menu_y1 = math.max(48 * s, menu_y2 - menu_h)
            draw_rect(lines, menu_x1, menu_y1, menu_x2, menu_y2, 12 * s, C_BAR_BG, glass_enabled and "22" or "0A", C_BAR_TOP, "35", 1.0 * s)
            active_buttons[#active_buttons + 1] = {
                id = "bm_menu_bg", x1 = menu_x1, y1 = menu_y1, x2 = menu_x2, y2 = menu_y2,
            }

            local mpad = 14 * s
            local mx1 = menu_x1 + mpad
            local mx2 = menu_x2 - mpad
            local cy = menu_y1 + 22 * vs
            local ts_lbl = format_time(bm_pending_pos or 0)
            draw_label(lines, mx1, cy, "حفظ اللقطة  •  " .. ts_lbl, 13 * s, C_ORANGE_HI, true, 4)

            local cls_sz = 22 * s
            local cls_x1 = mx2 - cls_sz
            local cls_y1 = cy - cls_sz / 2
            local cls_hov = (hovered_id == "bm_close")
            draw_rect(lines, cls_x1, cls_y1, mx2, cls_y1 + cls_sz, 5 * s, cls_hov and C_BTN_HOV or C_BTN_ACT, "20", cls_hov and C_ORANGE or C_BAR_TOP, "50", 1.0 * s)
            draw_label(lines, cls_x1 + cls_sz / 2, cy, "×", 15 * s, C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "bm_close", x1 = cls_x1, y1 = cls_y1, x2 = mx2, y2 = cls_y1 + cls_sz,
                action = function() close_bookmark_menu(true) end,
            }

            cy = cy + 34 * vs
            local bh = 32 * vs
            local q_hov = (hovered_id == "bm_quick")
            draw_rect(lines, mx1, cy - bh / 2, mx2, cy + bh / 2, 7 * s, q_hov and C_BTN_HOV or C_ORANGE, q_hov and "12" or "22", C_ORANGE_HI, "10", 1.1 * s)
            draw_label(lines, (mx1 + mx2) / 2, cy, "[1]  حفظ سريع فوراً", 12.5 * s, q_hov and C_WHITE or C_ON_ACCENT, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "bm_quick", x1 = mx1, y1 = cy - bh / 2, x2 = mx2, y2 = cy + bh / 2,
                action = function() submit_bookmark_trigger("quick") end,
            }

            cy = cy + 40 * vs
            local n_hov = (hovered_id == "bm_note")
            draw_rect(lines, mx1, cy - bh / 2, mx2, cy + bh / 2, 7 * s, n_hov and C_BTN_HOV or C_BTN_ACT, "18", n_hov and C_ORANGE or C_BAR_TOP, "55", 1.0 * s)
            draw_label(lines, (mx1 + mx2) / 2, cy, "[2]  حفظ مع إضافة ملاحظة", 12 * s, C_WHITE, true, 5)
            active_buttons[#active_buttons + 1] = {
                id = "bm_note", x1 = mx1, y1 = cy - bh / 2, x2 = mx2, y2 = cy + bh / 2,
                action = function() submit_bookmark_trigger("note") end,
            }
        end
    end

    -- -----------------------------------------------------------------------
    -- 3. Floating Skip Intro / Skip Recap / Next Episode / Skip Outro Prompts
    --    Vertically centered on the right edge (middle-right of screen)
    -- -----------------------------------------------------------------------
    local p_h = 44 * s
    local p_gap = 10 * s
    local p_margin_r = 28 * s
    local p_rad = 8 * s
    local px = w - p_margin_r
    local safe_bottom = show_vlc_bar and (h - bar_h - 14 * s) or (h - 24 * s)
    local mid_y = math.min(math.floor(h * 0.50), safe_bottom - p_h)

    local function draw_prompt_btn(id, y1, y2, lbl, is_primary, on_click)
        local min_w = is_primary and (176 * s) or (160 * s)
        local bw = math.max(min_w, (#lbl * (is_primary and 9.8 or 9.2) + 38) * s)
        local x1 = px - bw
        local hov = (hovered_id == id)
        if is_primary then
            draw_rect(
                lines, x1, y1, px, y2, p_rad,
                hov and C_ORANGE_HI or C_WHITE, hov and "00" or "12",
                hov and C_WHITE or C_ORANGE, "00", 1.5 * s
            )
            draw_label(lines, (x1 + px) / 2, (y1 + y2) / 2, lbl, 18 * s, "121212", true, 5)
        else
            draw_rect(
                lines, x1, y1, px, y2, p_rad,
                hov and C_BTN_HOV or C_BAR_BG, hov and "08" or "22",
                hov and C_ORANGE_HI or C_BAR_TOP, "00", 1.5 * s
            )
            draw_label(lines, (x1 + px) / 2, (y1 + y2) / 2, lbl, 16.5 * s, C_WHITE, true, 5)
        end
        active_buttons[#active_buttons + 1] = {
            id = id, x1 = x1, y1 = y1, x2 = px, y2 = y2,
            action = on_click,
        }
    end

    if not is_loading and not cc_menu_open and not wp_menu_open and not ep_menu_open and not bm_menu_open then
        if seg and (seg.kind == "op" or seg.kind == "recap") then
            local y1 = math.floor(mid_y - p_h / 2)
            draw_prompt_btn(
                "skip_seg", y1, y1 + p_h,
                seg.label .. "  (Tab)", true,
                function() skip_active_segment() end
            )
        elseif (seg and seg.kind == "ed") or near_end then
            local show_outro_btn = (seg and seg.kind == "ed" and ((not next_ep) or (cur_dur > 0 and seg.stop < cur_dur - 5)))
            if next_ep and show_outro_btn then
                local y1 = math.min(math.floor(mid_y - p_h - p_gap / 2), safe_bottom - 2 * p_h - p_gap)
                draw_prompt_btn(
                    "next_ep_prompt", y1, y1 + p_h,
                    "Next Ep " .. next_ep .. "  (Tab)", true,
                    function() switch_episode(1) end
                )
                local y2 = y1 + p_h + p_gap
                draw_prompt_btn(
                    "skip_seg", y2, y2 + p_h,
                    "Skip Outro", false,
                    function() skip_active_segment() end
                )
            elseif next_ep then
                local y1 = math.floor(mid_y - p_h / 2)
                draw_prompt_btn(
                    "next_ep_prompt", y1, y1 + p_h,
                    "Next Ep " .. next_ep .. "  (Tab)", true,
                    function() switch_episode(1) end
                )
            elseif show_outro_btn then
                local y1 = math.floor(mid_y - p_h / 2)
                draw_prompt_btn(
                    "skip_seg", y1, y1 + p_h,
                    "Skip Outro  (Tab)", true,
                    function() skip_active_segment() end
                )
            end
        end
    end

    -- -----------------------------------------------------------------------
    -- 4. Top-Centered Vector Seek Pill (-10s / +10s)
    -- -----------------------------------------------------------------------
    if seek_toast_visible then
        local d_sec = seek_toast_delta >= 0 and math.floor(seek_toast_delta + 0.5) or math.ceil(seek_toast_delta - 0.5)
        local is_fwd = d_sec >= 0
        local txt = is_fwd and string.format("+%ds", d_sec) or string.format("%ds", d_sec)
        local pill_w = (96 + math.max(0, #txt - 3) * 10) * s
        local pill_h = 34 * s
        local pill_y1 = (show_vlc_bar and 58 or 20) * s
        local pill_x1 = (w - pill_w) / 2
        local pill_x2 = pill_x1 + pill_w
        local pill_cy = pill_y1 + pill_h / 2
        draw_rect(lines, pill_x1, pill_y1, pill_x2, pill_y1 + pill_h, 17 * s, C_BAR_BG, "1C", C_ORANGE, "35", 1.2 * s)
        if is_fwd then
            draw_label(lines, pill_x1 + pill_w * 0.36, pill_cy, txt, 15.5 * s, C_WHITE, true, 5)
            draw_seek_arrows(lines, pill_x2 - 24 * s, pill_cy, 8.5 * s, true, C_ORANGE_HI)
        else
            draw_seek_arrows(lines, pill_x1 + 24 * s, pill_cy, 8.5 * s, false, C_ORANGE_HI)
            draw_label(lines, pill_x1 + pill_w * 0.64, pill_cy, txt, 15.5 * s, C_WHITE, true, 5)
        end
    end

    if wp_toast_visible and wp_toast_text ~= "" then
        local pill_w = math.min(w - 40 * s, math.max(190 * s, (#wp_toast_text * 6.2 + 44) * s))
        local pill_h = 36 * s
        local base_y = (show_vlc_bar and 58 or 20) * s
        local pill_y1 = seek_toast_visible and (base_y + 42 * s) or base_y
        local pill_x1 = (w - pill_w) / 2
        local pill_x2 = pill_x1 + pill_w
        local pill_cy = pill_y1 + pill_h / 2
        draw_rect(lines, pill_x1, pill_y1, pill_x2, pill_y1 + pill_h, 18 * s, C_BAR_BG, "12", C_ORANGE_HI, "20", 1.3 * s)
        draw_label(lines, (pill_x1 + pill_x2) / 2, pill_cy, wp_toast_text, 14.5 * s, C_WHITE, true, 5)
    end

    if #lines > 0 then
        overlay.res_x = w
        overlay.res_y = h
        overlay.data = table.concat(lines, "\n")
        overlay:update()
    else
        overlay:remove()
    end

    local new_hov = hit_test(mouse_x, mouse_y)
    if new_hov ~= hovered_id then
        hovered_id = new_hov
        sync_click_binding()
        if new_hov ~= nil then
            render(true)
        end
    else
        sync_click_binding()
    end
end

render = function(force)
    if render_depth >= 2 then
        return
    end
    render_depth = render_depth + 1
    local ok, err = pcall(render_impl, force)
    render_depth = render_depth - 1
    if not ok then
        msg.error("[render] " .. tostring(err))
    end
end

-- ---------------------------------------------------------------------------
-- Initialization & Event Hooks
-- ---------------------------------------------------------------------------

local function handle_tab_skip()
    if wp_guest_locked() then
        show_wp_guest_locked_toast()
        return
    end
    local live_pos = mp.get_property_number("time-pos")
    if is_finite_number(live_pos) and live_pos >= 0 then
        cur_pos = live_pos
    end
    local seg = current_active_segment(cur_pos)
    local next_ep = get_next_ep()
    local near_end = (next_ep ~= nil and cur_dur > 120 and cur_pos > 0 and (cur_dur - cur_pos) <= NEAR_END_SECONDS)
    if (seg and seg.kind == "ed" and next_ep) or near_end then
        switch_episode(1)
        return
    end
    if not skip_active_segment() then
        local op_seg = segments["op"]
        if op_seg and cur_pos < op_seg.start then
            mp.osd_message("Intro starts at " .. format_time(op_seg.start), 1.5)
        end
    end
end

local function rebind_controls()
    mp.add_forced_key_binding("LEFT", "ani-seek-back-10", function()
        safe_call("LEFT", seek_relative, -10)
    end, { repeatable = true })
    mp.add_forced_key_binding("RIGHT", "ani-seek-fwd-10", function()
        safe_call("RIGHT", seek_relative, 10)
    end, { repeatable = true })
    mp.add_forced_key_binding("TAB", "ani-skip-intro", function()
        safe_call("TAB", handle_tab_skip)
    end)
    mp.add_key_binding("Ctrl+b", "ani-bookmark-moment", function()
        safe_call("Ctrl+b", open_bookmark_quick_save)
    end)
    mp.add_key_binding("Shift+S", "ani-clean-snapshot", function()
        safe_call("Shift+S", capture_clean_frame)
    end)
    mp.add_key_binding("Shift+A", "ani-night-audio-toggle", function()
        safe_call("Shift+A", apply_night_audio, not night_audio_enabled, true)
    end)

    if #episodes > 1 then
        mp.add_key_binding("Shift+N", "ani-next-episode", function() safe_call("Shift+N", switch_episode, 1) end)
        mp.add_key_binding(">", "ani-next-episode-gt", function() safe_call(">", switch_episode, 1) end)
        mp.add_key_binding("Shift+P", "ani-prev-episode", function() safe_call("Shift+P", switch_episode, -1) end)
        mp.add_key_binding("<", "ani-prev-episode-lt", function() safe_call("<", switch_episode, -1) end)
    end
end

local function load_session()
    local sfile = mp.get_opt("ani_session_file")
    if not sfile or sfile == "" then
        rebind_controls()
        return
    end
    local kv = read_kv_file(sfile)
    if not kv or not kv.anime_id or kv.anime_id == "" then
        rebind_controls()
        return
    end
    session = kv
    episodes = {}
    ep_idx = nil
    dl_set = {}
    filler_set = {}
    skip_filler = (kv.skip_filler == "1")
    glass_enabled = (kv.liquid_glass ~= "0")
    if glass_enabled then
        C_BAR_BG = "1C1510"
        C_BAR_TOP = "4A4038"
    else
        C_BAR_BG = "181513"
        C_BAR_TOP = "38322D"
    end
    local abgr = trim(kv.accent_bgr)
    if abgr:match("^[0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f]$") then
        C_ORANGE = abgr:upper()
    end
    local ahbgr = trim(kv.accent_hi_bgr)
    if ahbgr:match("^[0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f]$") then
        C_ORANGE_HI = ahbgr:upper()
    end
    local oabgr = trim(kv.on_accent_bgr)
    if oabgr:match("^[0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f][0-9A-Fa-f]$") then
        C_ON_ACCENT = oabgr:upper()
    end
    bm_trigger_file = trim(kv.bookmark_trigger_file)
    bm_thumb_dir = trim(kv.bookmark_thumb_dir)
    night_audio_enabled = (kv.night_audio == "1")
    night_audio_state_file = trim(kv.night_audio_state_file)
    screenshot_dir = trim(kv.screenshot_dir)
    for ep in (kv.dl_list or ""):gmatch("[^,]+") do
        dl_set[trim(ep)] = true
    end
    for ep in (kv.filler_eps or ""):gmatch("[^,]+") do
        ep = trim(ep)
        if ep ~= "" then
            filler_set[ep] = true
        end
    end
    for ep in (kv.ep_list or ""):gmatch("[^,]+") do
        ep = trim(ep)
        if ep ~= "" then
            episodes[#episodes + 1] = ep
            if ep == kv.ep_no then
                ep_idx = #episodes
            end
        end
    end
    mp.set_property("keep-open", get_next_ep() and "yes" or "no")
    rebind_controls()
end

mp.observe_property("time-pos", "number", function(_, val)
    if dragging == "seekbar" then
        return
    end
    if not is_finite_number(val) or val < 0 then
        return
    end
    if pending_seek_target ~= nil then
        local now = mp.get_time()
        if (is_seeking or (now - pending_seek_time) < 0.45) and math.abs(val - pending_seek_target) > 2.5 then
            return
        end
        pending_seek_target = nil
    end
    cur_pos = val
    render(false)
end)

mp.observe_property("duration", "number", function(_, val)
    if is_finite_number(val) and val > 0 then
        cur_dur = val
        render(false)
    end
end)

mp.observe_property("demuxer-cache-time", "number", function(_, val)
    if is_finite_number(val) and val >= 0 then
        cur_cache_time = val
        if bar_visible or is_loading or dragging ~= nil or is_bar_hovered() or cc_menu_open or wp_menu_open or ep_menu_open or bm_menu_open then
            render(false)
        end
    end
end)

mp.observe_property("seeking", "bool", function(_, val)
    is_seeking = (val == true)
    if not is_seeking and pending_seek_target ~= nil then
        local now = mp.get_time()
        if (now - pending_seek_time) >= 0.45 then
            pending_seek_target = nil
        end
    end
end)

mp.observe_property("pause", "bool", function(_, val)
    is_paused = (val == true)
    render(true)
end)

mp.observe_property("speed", "number", function(_, val)
    if is_finite_number(val) and val > 0 then
        cur_speed = val
        render(true)
    end
end)

mp.observe_property("volume", "number", function(_, val)
    if is_finite_number(val) then
        cur_vol = val
        render(true)
    end
end)

mp.observe_property("mute", "bool", function(_, val)
    is_muted = (val == true)
    render(true)
end)

mp.observe_property("fullscreen", "bool", function(_, val)
    is_fullscreen = (val == true)
    last_render_key = ""
    render(true)
end)

mp.observe_property("sub-visibility", "bool", function(_, val)
    sub_visible = (val ~= false)
    render(true)
end)

mp.observe_property("sub-delay", "number", function(_, val)
    if is_finite_number(val) then
        local rounded = math.floor(val * 100 + 0.5) / 100
        if math.abs(rounded) < 0.005 then
            rounded = 0.0
        end
        sub_delay = rounded
        if math.abs(rounded) >= 0.02 then
            sub_sync_manual = true
        end
        render(true)
    end
end)

mp.observe_property("audio-delay", "number", function(_, val)
    if is_finite_number(val) then
        local rounded = math.floor(val * 100 + 0.5) / 100
        if math.abs(rounded) < 0.005 then
            rounded = 0.0
        end
        audio_delay = rounded
        render(true)
    end
end)

mp.observe_property("avsync", "number", function(_, val)
    if not is_finite_number(val) or is_paused or dragging ~= nil or is_loading or cur_pos <= 2 then
        avsync_drift_started = nil
        return
    end
    if math.abs(val) > 0.75 then
        local now = mp.get_time()
        if not avsync_drift_started then
            avsync_drift_started = now
        elseif (now - avsync_drift_started) >= 1.8 and (now - last_auto_resync) >= 8.0 then
            avsync_drift_started = nil
            last_auto_resync = now
            mp.commandv("no-osd", "seek", "0", "relative+exact")
            mp.osd_message("Auto re-synced Voice & Video", 1.4)
        end
    else
        avsync_drift_started = nil
    end
end)

mp.observe_property("track-list", "native", function(_, tracks)
    format_sub_track_label(tracks)
    render(false)
end)

mp.observe_property("media-title", "string", function(_, val)
    if val and val ~= "" then
        media_title = val
        render(false)
    end
end)

mp.observe_property("osd-dimensions", "native", function()
    last_render_key = ""
    render(true)
end)

mp.observe_property("mouse-pos", "native", function(_, pos)
    if not pos then
        return
    end
    if pos.hover == false and dragging == nil then
        mouse_x, mouse_y = -1, -1
        local had_hov = (hovered_id ~= nil)
        hovered_id = nil
        sync_click_binding()
        if bar_visible and not is_loading and not cc_menu_open and not wp_menu_open and not ep_menu_open and not bm_menu_open then
            bar_timer.timeout = BAR_HIDE_DELAY
            bar_timer:kill()
            bar_timer:resume()
        end
        if had_hov then
            render(true)
        end
        return
    end
    local mx, my = safe_number(pos.x, -1), safe_number(pos.y, -1)
    local moved = (mx ~= mouse_x or my ~= mouse_y)
    mouse_x, mouse_y = mx, my

    if dragging == "seekbar" then
        seek_to_mouse_x(mx, false, false)
        return
    elseif dragging == "volbar" then
        set_volume_from_mouse_x(mx)
        return
    end

    if moved and mx >= 0 and my >= 0 then
        show_bar_temporarily(BAR_HIDE_DELAY)
    end
    local new_hov = hit_test(mx, my)
    if new_hov ~= hovered_id then
        hovered_id = new_hov
        sync_click_binding()
        render(true)
    elseif moved and hovered_id == "seekbar" then
        render(false)
    end
end)

mp.register_event("playback-restart", function()
    is_seeking = false
    pending_seek_target = nil
    pending_seek_delta = 0
    local live_pos = mp.get_property_number("time-pos")
    if is_finite_number(live_pos) and live_pos >= 0 then
        cur_pos = live_pos
    end
    local live_dur = mp.get_property_number("duration")
    if is_finite_number(live_dur) and live_dur > 0 then
        cur_dur = live_dur
    end
    render(false)
end)

mp.register_event("start-file", function()
    reset_thumb_cache()
    avsync_drift_started = nil
    segments = {}
    active_seg = nil
    skipped_segs = {}
    cur_pos = 0
    cur_dur = 0
    cur_cache_time = 0
    is_seeking = false
    pending_seek_target = nil
    pending_seek_time = 0
    pending_seek_delta = 0
    hovered_id = nil
    dragging = nil
    cc_menu_open = false
    last_render_key = ""
    sync_click_binding()
end)

mp.register_event("file-loaded", function()
    load_gen = load_gen + 1
    local my_gen = load_gen
    is_loading = false
    loading_label = ""
    dragging = nil
    hovered_id = nil
    cc_menu_open = false
    last_render_key = ""
    is_seeking = false
    pending_seek_target = nil
    pending_seek_time = 0
    pending_seek_delta = 0
    avsync_drift_started = nil
    last_auto_resync = mp.get_time()
    segments = {}
    active_seg = nil
    skipped_segs = {}

    mp.set_property("demuxer-lavf-format", "")
    mp.set_property("hr-seek", "yes")
    mp.set_property("force-seekable", "yes")

    cur_pos = safe_number(mp.get_property_number("time-pos", 0), 0)
    cur_dur = safe_number(mp.get_property_number("duration", 0), 0)
    cur_cache_time = safe_number(mp.get_property_number("demuxer-cache-time", 0), 0)
    is_paused = mp.get_property_bool("pause", false)
    cur_speed = safe_number(mp.get_property_number("speed", 1.0), 1.0)
    sub_delay = safe_number(mp.get_property_number("sub-delay", 0), 0)
    audio_delay = safe_number(mp.get_property_number("audio-delay", 0), 0)
    sub_sync_manual = (math.abs(sub_delay) >= 0.02)
    format_sub_track_label(mp.get_property_native("track-list"))
    media_title = mp.get_property("media-title", "") or ""
    local mpos = mp.get_property_native("mouse-pos")
    if mpos then
        mouse_x = safe_number(mpos.x, -1)
        mouse_y = safe_number(mpos.y, -1)
    end

    if session then
        parse_miruro_skip_times(session.skip_times)
        fetch_aniskip_async(session.mal_id, session.ep_no, my_gen)
    end
    scan_chapters()
    mp.add_timeout(0.4, function()
        if my_gen == load_gen then
            scan_local_ass_subtitles()
            render(true)
        end
    end)
    rebind_controls()
    sync_click_binding()
    if night_audio_enabled then
        apply_night_audio(true, false)
    end
    show_bar_temporarily(3.2)
    render(true)
end)

mp.register_event("end-file", function()
    reset_thumb_cache()
    hovered_id = nil
    dragging = nil
    cc_menu_open = false
    cur_pos = 0
    cur_dur = 0
    cur_cache_time = 0
    is_seeking = false
    pending_seek_target = nil
    pending_seek_time = 0
    pending_seek_delta = 0
    segments = {}
    active_seg = nil
    skipped_segs = {}
    avsync_drift_started = nil
    last_render_key = ""
    sync_click_binding()
end)

mp.register_script_message("wp-update", function(raw_json)
    safe_call("wp-update", function()
        local parsed = utils.parse_json(tostring(raw_json or ""))
        if type(parsed) ~= "table" then
            return
        end
        local was_active = wp_state.active
        wp_state.active = (parsed.active == true)
        wp_state.room_id = tostring(parsed.room_id or "")
        wp_state.is_host = (parsed.is_host == true)
        wp_state.host_name = tostring(parsed.host_name or "")
        wp_state.allow_guests_control = (parsed.allow_guests_control == true)
        wp_state.member_count = tonumber(parsed.member_count) or 1
        if not wp_state.active then
            wp_menu_open = false
            if was_active then
                sync_click_binding()
            end
        end
        render(true)
    end)
end)

mp.register_script_message("wp-toast", function(msg_txt)
    safe_call("wp-toast", function()
        show_wp_toast(msg_txt, 3.4)
    end)
end)

mp.register_event("shutdown", function()
    clear_thumb_overlay()
    if thumb_dir ~= "" then
        for _, p in pairs(thumb_cache) do
            pcall(os.remove, p)
        end
        pcall(os.remove, thumb_dir)
    end
end)

load_session()

-- Auto-Next: when an episode finishes (keep-open pauses at EOF), continue local-first / online fallback.
mp.observe_property("eof-reached", "bool", function(_, val)
    if val ~= true then return end
    safe_call("auto-next", function()
        if session and get_next_ep() and not is_loading and not wp_guest_locked() then
            switch_episode(1)
        end
    end)
end)
