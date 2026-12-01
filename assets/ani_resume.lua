-- Companion mpv Lua script compatible with edited ani-cli's ani_resume_key
local mp = require 'mp'
local options = require 'mp.options'
local utils = require 'mp.utils'

local opts = {
    ani_resume_key = ""
}
options.read_options(opts, "")

local raw_opts = mp.get_property_native("options/script-opts") or {}
if opts.ani_resume_key == "" and raw_opts["ani_resume_key"] then
    opts.ani_resume_key = raw_opts["ani_resume_key"]
end

if opts.ani_resume_key == "" then
    return
end

local is_windows = package.config:sub(1, 1) == "\\"
local sep = is_windows and "\\" or "/"
local home = os.getenv("HOME") or os.getenv("USERPROFILE") or "."
local state_home = os.getenv("XDG_STATE_HOME") or os.getenv("LOCALAPPDATA") or (home .. sep .. ".local" .. sep .. "state")
local resume_dir = os.getenv("ANI_CLI_RESUME_DIR") or (state_home .. sep .. "mpv" .. sep .. "resume")
local conf_path = resume_dir .. sep .. opts.ani_resume_key .. ".conf"

local function format_pos(sec)
    local total = math.floor(sec or 0)
    local h = math.floor(total / 3600)
    local m = math.floor((total % 3600) / 60)
    local s = total % 60
    if h > 0 then
        return string.format("%d:%02d:%02d", h, m, s)
    else
        return string.format("%02d:%02d", m, s)
    end
end

local restored = false
mp.register_event("file-loaded", function()
    if restored then return end
    restored = true
    local f = io.open(conf_path, "r")
    if not f then return end
    for line in f:lines() do
        local p = line:match("^pos=([%d%.]+)")
        if p then
            local pos_num = tonumber(p)
            if pos_num and pos_num > 5 then
                mp.commandv("seek", tostring(pos_num), "absolute")
                mp.osd_message("Resumed at " .. format_pos(pos_num), 3)
            end
            break
        end
    end
    f:close()
end)

local last_pos = 0
local last_dur = 0

mp.observe_property("time-pos", "number", function(_, val)
    if val and val > 0 then last_pos = val end
end)

mp.observe_property("duration", "number", function(_, val)
    if val and val > 0 then last_dur = val end
end)

local function save_or_clear()
    if last_dur > 0 and (last_pos / last_dur) >= 0.92 then
        os.remove(conf_path)
        return
    end
    if last_pos < 10 then
        return
    end
    if is_windows then
        os.execute(string.format("mkdir %q 2>nul", resume_dir))
    else
        os.execute(string.format("mkdir -p %q", resume_dir))
    end
    local f = io.open(conf_path, "w")
    if f then
        f:write(string.format("pos=%.2f\n", last_pos))
        f:write(string.format("duration=%.2f\n", last_dur))
        f:write(string.format("saved_at=%d\n", os.time()))
        f:write(string.format("pos_str=%s\n", format_pos(last_pos)))
        f:close()
    end
end

mp.register_event("end-file", function(ev)
    if ev and ev.reason == "eof" then
        os.remove(conf_path)
        return
    end
    save_or_clear()
end)

mp.register_event("shutdown", function()
    save_or_clear()
end)
