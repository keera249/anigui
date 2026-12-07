-- Tap SPACE to toggle pause/play; long-press (hold) SPACE for 2x playback speed.

local HOLD_DELAY = 0.22 -- seconds before hold activates 2x speed
local FAST_SPEED = 2.0

local is_down = false
local is_fast = false
local prev_speed = 1.0

local hold_timer = mp.add_timeout(HOLD_DELAY, function()
    if not is_down or is_fast then
        return
    end
    is_fast = true
    prev_speed = mp.get_property_number("speed", 1.0)
    if mp.get_property_bool("pause", false) then
        mp.set_property_bool("pause", false)
    end
    mp.set_property_number("speed", FAST_SPEED)
    mp.osd_message("2.0x Speed", 3600)
end, true)

local function stop_fast()
    if is_fast then
        is_fast = false
        mp.set_property_number("speed", prev_speed)
        mp.osd_message(string.format("%.2gx Speed", prev_speed), 1.0)
    end
end

local function on_space(event)
    if event.event == "down" then
        is_down = true
        is_fast = false
        hold_timer:kill()
        hold_timer:resume()
    elseif event.event == "up" then
        hold_timer:kill()
        local was_down = is_down
        is_down = false
        if is_fast then
            stop_fast()
        elseif was_down and not event.canceled then
            mp.command("cycle pause")
        end
    elseif event.event == "press" then
        hold_timer:kill()
        is_down = false
        stop_fast()
        mp.command("cycle pause")
    end
end

mp.register_event("file-loaded", function()
    hold_timer:kill()
    is_down = false
    is_fast = false
    mp.add_key_binding("SPACE", "hold-space-2x", on_space, { complex = true })
end)

mp.register_event("end-file", function()
    hold_timer:kill()
    is_down = false
    if is_fast then
        is_fast = false
        mp.set_property_number("speed", prev_speed)
    end
end)

mp.add_key_binding("SPACE", "hold-space-2x", on_space, { complex = true })
