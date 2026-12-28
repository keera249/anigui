-- Remembers playback position per episode/video and auto-deletes saved positions older than 30 days.

local utils = require("mp.utils")

local MAX_AGE = 30 * 24 * 60 * 60 -- 30 days (1 month max)
local MIN_SAVE_POS = 5            -- ignore first 5 seconds
local FINISH_RATIO = 0.90         -- >= 90% watched counts as finished

local is_windows = package.config:sub(1, 1) == "\\"
local home = os.getenv("HOME") or os.getenv("USERPROFILE") or "."
local state_home = os.getenv("XDG_STATE_HOME")
    or (is_windows and os.getenv("LOCALAPPDATA"))
    or utils.join_path(home, ".local/state")
local RESUME_DIR = mp.get_opt("ani_resume_dir")
    or os.getenv("ANI_CLI_RESUME_DIR")
    or utils.join_path(state_home, "mpv/resume")
local WATCH_LATER_DIR = utils.join_path(state_home, "mpv/watch_later")
local CACHE_HOME = os.getenv("XDG_CACHE_HOME")
    or (is_windows and os.getenv("LOCALAPPDATA"))
    or utils.join_path(home, ".cache")
local DL_PROGRESS_DIR = utils.join_path(CACHE_HOME, "ani-cli")
local DL_PROGRESS_FILE = utils.join_path(DL_PROGRESS_DIR, "dl_watch_progress.tsv")
local EP_WATCHED_EVENTS_FILE = utils.join_path(DL_PROGRESS_DIR, "ep_watched_events.tsv")

local current_file = nil
local current_key = nil
local current_pos = nil
local current_duration = nil
local loaded_ok = false
local restored_pos = nil
local seek_timer = nil
local restore_timer = nil
local file_gen = 0
local completed_current = false
local marked_watched_current = false

local function ensure_dir(dir)
    local info = utils.file_info(dir)
    if not info or not info.is_dir then
        if is_windows then
            mp.command_native({
                name = "subprocess",
                playback_only = false,
                capture_stdout = false,
                capture_stderr = false,
                args = { "cmd", "/c", "mkdir", dir },
            })
        else
            mp.command_native({
                name = "subprocess",
                playback_only = false,
                capture_stdout = false,
                capture_stderr = false,
                args = { "mkdir", "-p", dir },
            })
        end
    end
end

local function is_finite_number(v)
    return type(v) == "number" and v == v and v ~= math.huge and v ~= -math.huge
end

local function format_time(sec)
    if not is_finite_number(sec) then
        sec = 0
    end
    sec = math.max(0, math.floor(sec + 0.5))
    local h = math.floor(sec / 3600)
    local m = math.floor((sec % 3600) / 60)
    local s = sec % 60
    if h > 0 then
        return string.format("%d:%02d:%02d", h, m, s)
    end
    return string.format("%02d:%02d", m, s)
end

local function cleanup_dir(dir)
    local entries = utils.readdir(dir, "files")
    if not entries then
        return
    end
    local now = os.time()
    for _, name in ipairs(entries) do
        local full = utils.join_path(dir, name)
        local info = utils.file_info(full)
        if info and info.mtime and (now - info.mtime) > MAX_AGE then
            os.remove(full)
        end
    end
end

local function cleanup_expired()
    cleanup_dir(RESUME_DIR)
    cleanup_dir(WATCH_LATER_DIR)
end

local function sanitize_key(raw)
    return (raw:gsub("[^%w%._%-]", function(c)
        return string.format("_%02X", string.byte(c))
    end)):sub(1, 200) .. ".conf"
end

local function resolve_resume_dir()
    local script_opts = mp.get_property_native("script-opts") or {}
    local dyn_dir = script_opts["ani_resume_dir"] or mp.get_opt("ani_resume_dir")
    if dyn_dir and dyn_dir ~= "" then
        return dyn_dir
    end
    return RESUME_DIR
end

local function resolve_resume_path()
    local rdir = resolve_resume_dir()
    local script_opts = mp.get_property_native("script-opts") or {}
    local explicit_key = script_opts["ani_resume_key"] or mp.get_opt("ani_resume_key")
    if explicit_key and explicit_key ~= "" then
        return utils.join_path(rdir, sanitize_key(explicit_key))
    end
    local forced_title = mp.get_property("options/force-media-title")
    if forced_title and forced_title ~= "" then
        return utils.join_path(rdir, sanitize_key(forced_title))
    end
    local path = mp.get_property("path")
    if not path or path == "" or path == "-" or path == "/dev/null" or path:match("^null://") or path:match("^edl://") then
        return nil
    end
    return utils.join_path(rdir, sanitize_key(path))
end

local function read_resume(filepath)
    local info = utils.file_info(filepath)
    if not info or not info.is_file then
        return nil
    end
    local now = os.time()
    if info.mtime and (now - info.mtime) > MAX_AGE then
        os.remove(filepath)
        return nil
    end
    local f = io.open(filepath, "r")
    if not f then
        return nil
    end
    local data = {}
    for line in f:lines() do
        local k, v = line:match("^([%w_]+)=(.*)$")
        if k and v then
            data[k] = v
        end
    end
    f:close()
    local saved_at = tonumber(data.saved_at)
    if saved_at and (now - saved_at) > MAX_AGE then
        os.remove(filepath)
        return nil
    end
    local pos = tonumber(data.pos)
    if not pos or pos < MIN_SAVE_POS then
        return nil
    end
    return pos
end

local function resolve_resume_key_raw()
    local script_opts = mp.get_property_native("script-opts") or {}
    local explicit_key = script_opts["ani_resume_key"] or mp.get_opt("ani_resume_key")
    if explicit_key and explicit_key ~= "" then
        return explicit_key
    end
    local forced_title = mp.get_property("options/force-media-title")
    if forced_title and forced_title ~= "" then
        return forced_title
    end
    return nil
end

local function record_local_dl_progress(key, ratio)
    if not key or key == "" or not is_finite_number(ratio) then
        return
    end
    local clean_key = tostring(key):gsub("[\t\r\n]", " ")
    local clamped = math.max(0.0, math.min(1.0, ratio))
    ensure_dir(DL_PROGRESS_DIR)
    local entries = {}
    local f_in = io.open(DL_PROGRESS_FILE, "r")
    if f_in then
        for line in f_in:lines() do
            local k, r, ts = line:match("^([^\t]+)\t([^\t]+)\t([^\t]+)$")
            if k and k ~= "" and k ~= clean_key then
                entries[#entries + 1] = k .. "\t" .. r .. "\t" .. ts
            end
        end
        f_in:close()
    end
    -- Keep file bounded (at most ~250 recent keys)
    local start_idx = math.max(1, #entries - 240)
    local tmp = DL_PROGRESS_FILE .. ".tmp"
    local f_out = io.open(tmp, "w")
    if not f_out then
        return
    end
    for i = start_idx, #entries do
        f_out:write(entries[i] .. "\n")
    end
    f_out:write(string.format("%s\t%.4f\t%d\n", clean_key, clamped, os.time()))
    f_out:close()
    if is_windows then
        os.remove(DL_PROGRESS_FILE)
    end
    if not os.rename(tmp, DL_PROGRESS_FILE) then
        os.remove(tmp)
    end
end

local function record_episode_watched_event(key)
    if not key or key == "" then
        return
    end
    local clean_key = tostring(key):gsub("[\t\r\n]", " ")
    ensure_dir(DL_PROGRESS_DIR)
    local f_out = io.open(EP_WATCHED_EVENTS_FILE, "a")
    if not f_out then
        return
    end
    f_out:write(string.format("%s\t%d\n", clean_key, os.time()))
    f_out:close()
end

local function write_or_clear(end_reason, trigger)
    if not current_file or not loaded_ok or not current_pos then
        return
    end
    if end_reason == "eof" then
        completed_current = true
        if not marked_watched_current then
            marked_watched_current = true
            record_episode_watched_event(current_key)
        end
        record_local_dl_progress(current_key, 1.0)
        os.remove(current_file)
        return
    end
    if current_duration and current_duration > 0 then
        local ratio = current_pos / current_duration
        local remaining = current_duration - current_pos
        if ratio >= FINISH_RATIO or (current_duration > 180 and remaining <= 60) then
            completed_current = true
            if ratio >= FINISH_RATIO and not marked_watched_current then
                marked_watched_current = true
                record_episode_watched_event(current_key)
            end
            local effective_ratio = (ratio >= FINISH_RATIO) and ratio or 0.91
            record_local_dl_progress(current_key, effective_ratio)
            os.remove(current_file)
            return
        end
        if current_pos >= MIN_SAVE_POS and trigger ~= "periodic" then
            record_local_dl_progress(current_key, ratio)
        end
    end
    if completed_current then
        return
    end
    if current_pos < MIN_SAVE_POS then
        return
    end
    ensure_dir(resolve_resume_dir())
    local tmp = current_file .. ".tmp"
    local f = io.open(tmp, "w")
    if not f then
        return
    end
    f:write(string.format("pos=%.2f\n", current_pos))
    if current_duration and current_duration > 0 then
        f:write(string.format("duration=%.2f\n", current_duration))
    end
    f:write(string.format("saved_at=%d\n", os.time()))
    f:write(string.format("pos_str=%s\n", format_time(current_pos)))
    if trigger and trigger ~= "" then
        f:write(string.format("trigger=%s\n", trigger))
    end
    f:close()
    if is_windows then
        os.remove(current_file)
    end
    if not os.rename(tmp, current_file) then
        os.remove(tmp)
    end
end

ensure_dir(RESUME_DIR)
cleanup_expired()

mp.observe_property("time-pos", "number", function(_, val)
    if is_finite_number(val) and val >= 0 then
        current_pos = val
        if not marked_watched_current and loaded_ok and current_duration and current_duration > 0 then
            local ratio = val / current_duration
            if ratio >= FINISH_RATIO then
                marked_watched_current = true
                completed_current = true
                record_episode_watched_event(current_key)
                record_local_dl_progress(current_key, ratio)
                if current_file then
                    os.remove(current_file)
                end
            end
        end
    end
end)

mp.observe_property("duration", "number", function(_, val)
    if is_finite_number(val) and val > 0 then
        current_duration = val
    end
end)

mp.add_hook("on_load", 50, function()
    file_gen = file_gen + 1
    if seek_timer then
        seek_timer:kill()
        seek_timer = nil
    end
    if restore_timer then
        restore_timer:kill()
        restore_timer = nil
    end
    current_file = resolve_resume_path()
    current_key = resolve_resume_key_raw()
    current_pos = nil
    current_duration = nil
    loaded_ok = false
    restored_pos = nil
    completed_current = false
    marked_watched_current = false

    if not current_file then
        return
    end
    local user_start = mp.get_property("options/start")
    if user_start and user_start ~= "none" and user_start ~= "" then
        return
    end
    local pos = read_resume(current_file)
    if pos then
        restored_pos = pos
        mp.set_property("file-local-options/start", string.format("%.2f", pos))
    end
end)

mp.register_event("file-loaded", function()
    loaded_ok = true
    local my_gen = file_gen
    if restore_timer then
        restore_timer:kill()
        restore_timer = nil
    end
    if restored_pos then
        local target = restored_pos
        mp.osd_message("Resumed at " .. format_time(target), 3.0)
        restore_timer = mp.add_timeout(0.5, function()
            restore_timer = nil
            if my_gen ~= file_gen or not loaded_ok then
                return
            end
            local p = mp.get_property_number("time-pos")
            if is_finite_number(p) and p < (target - 5) then
                mp.commandv("seek", tostring(target), "absolute")
            end
        end)
    end
end)

mp.add_periodic_timer(10, function()
    if loaded_ok and not mp.get_property_bool("pause", false) then
        write_or_clear(nil, "periodic")
    end
end)

mp.observe_property("pause", "bool", function(_, paused)
    if paused and loaded_ok then
        write_or_clear(nil, "pause")
    end
end)

mp.register_event("seek", function()
    if not loaded_ok then
        return
    end
    if seek_timer then
        seek_timer:kill()
    end
    seek_timer = mp.add_timeout(2.0, function()
        seek_timer = nil
        if loaded_ok then
            write_or_clear(nil, "seek")
        end
    end)
end)

mp.register_event("end-file", function(ev)
    if seek_timer then
        seek_timer:kill()
        seek_timer = nil
    end
    if restore_timer then
        restore_timer:kill()
        restore_timer = nil
    end
    write_or_clear(ev and ev.reason or nil, "exit")
    current_file = nil
    current_key = nil
    current_pos = nil
    current_duration = nil
    loaded_ok = false
    restored_pos = nil
    completed_current = false
    marked_watched_current = false
    cleanup_expired()
end)

mp.register_event("shutdown", function()
    if seek_timer then
        seek_timer:kill()
        seek_timer = nil
    end
    if restore_timer then
        restore_timer:kill()
        restore_timer = nil
    end
    write_or_clear(nil, "exit")
end)
