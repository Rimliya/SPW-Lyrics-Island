-- SPDX-License-Identifier: GPL-3.0-only
-- Run from the repository root with LuaJIT 2.1. No OBS instance or GPU required.
-- Stub only the lifetime and staging API. A placeholder input must bypass all drawing.
local filter, now = nil, 4294967000
local opened, released, active, pulses, skipped = 0, 0, 0, 0, 0
local function noop() end
local inGraphics, allowGraphics, entries = false, false, 0
local function drain(last)
    allowGraphics=true
    if last then script_unload() else script_tick(1/60) end
    allowGraphics=false
    assert(not inGraphics)
end
package.loaded.ffi = {cdef=noop, C={
    GetTickCount=function() return now end,
    OpenEventA=function(_,_,lease) return lease end,
    SetEvent=function() pulses=pulses+1 end, CloseHandle=noop,
}}
obslua = {
    OBS_SOURCE_VIDEO=1, OBS_SOURCE_CUSTOM_DRAW=2, OBS_SOURCE_TYPE_FILTER=3,
    obs_register_source=function(f) filter=f end, script_log=noop,
    obs_data_get_int=function() return 0 end,
    obs_data_get_string=function(s,key) return s[key] end,
    obs_data_create=function() return {} end, obs_data_release=noop,
    obs_data_set_string=function(s,key,v) s[key]=v end, obs_data_set_int=noop,
    obs_get_source_output_flags=function() return 1 end,
    obs_source_create_private=function(id,_,cfg)
        assert(id=="spout_capture" and cfg.spoutsenders)
        opened=opened+1
        if cfg.spoutsenders=="missing" then return nil end
        return {showing=0}
    end,
    obs_source_inc_showing=function(i) i.showing=i.showing+1; active=active+1 end,
    obs_source_dec_showing=function(i) assert(i.showing==1); i.showing=0; active=active-1 end,
    obs_source_release=function(i)
        assert(i.showing==0 and not i.closed)
        i.closed=true
        released=released+1
    end,
    obs_filter_get_target=function(s) if not s.detached then return s end end,
    obs_filter_get_parent=function(s) if not s.noParent then return s end end,
    obs_source_get_base_width=function() return 1920 end,
    obs_source_get_base_height=function() return 1080 end,
    obs_source_get_width=function(i) assert(not i.closed); return 100 end,
    obs_source_get_height=function() return 100 end,
    obs_source_skip_video_filter=function() skipped=skipped+1 end,
    obs_enter_graphics=function()
        assert(allowGraphics and not inGraphics, "do not take the graphics lock from source callbacks")
        inGraphics=true; entries=entries+1
    end,
    obs_leave_graphics=function() assert(inGraphics); inGraphics=false end,
    gs_texrender_destroy=noop, gs_effect_destroy=noop,
}
dofile("modules/island/obs/SPW-Spout-Scene.lua")
local function setup(name)
    local d = {source={}, fx={}}
    filter.update(d,{sender=name})
    return d
end
local function show(d)
    filter.video_render(d)
    filter.video_tick(d,1/60)
end
local a,b = setup(" QA "), setup("QA")
filter.video_tick(a,1/60)
assert(opened==0 and pulses==0)
show(a); show(b)
assert(opened==1 and active==1 and pulses==1)
now=40 -- GetTickCount crossed its 32-bit boundary.
show(b)
assert(opened==1 and pulses==2)
filter.update(a,{sender="Other"})
show(a)
assert(active==2 and opened==2)
filter.update(a,{sender="QA"})
assert(active==1 and released==1)
filter.destroy(b)
show(a)
assert(opened==2 and active==1)
now=1039
filter.video_tick(a,1/60)
assert(active==1)
now=1040
filter.video_tick(a,1/60)
assert(active==0 and released==2)
show(a)
assert(active==1 and opened==3)
for _,bad in ipairs({"","usefirstavailablesender",string.rep("x",129),"a\1b"}) do
    filter.update(a,{sender=bad})
    show(a)
    assert(active==0 and opened==3)
end
filter.update(a,{sender="missing"})
show(a); show(a)
assert(active==0 and opened==4)
filter.destroy(a)
assert(released==3 and skipped==12)
local oldPulses=pulses
obslua.obs_get_source_output_flags=function() return 0 end
local c=setup("no plugin")
now=1600
show(c); show(c)
filter.destroy(c)
assert(opened==4 and pulses==oldPulses and active==0)

local created, drawn, freed = 0, 0, 0
obslua.obs_get_source_output_flags=function() return 1 end
obslua.obs_source_get_width=function() return 1280 end
obslua.obs_source_get_height=function() return 512 end
obslua.gs_texrender_create=function() created=created+1; return {} end
obslua.gs_texrender_begin=function() return true end
obslua.gs_texrender_destroy=function(t)
    assert(inGraphics and not t.closed)
    t.closed=true;freed=freed+1
end
obslua.gs_texrender_reset, obslua.gs_texrender_end = noop, noop
obslua.gs_clear, obslua.gs_ortho = noop, noop
obslua.gs_blend_state_push, obslua.gs_blend_state_pop, obslua.gs_blend_function = noop, noop, noop
obslua.obs_source_video_render=function() drawn=drawn+1 end
obslua.obs_source_process_filter_begin=function() return false end
local first,second = setup("shared"),setup("shared")
show(first)
filter.video_render(first)
filter.video_render(second)
assert(created==1 and drawn==1 and freed==0)
filter.destroy(first)
filter.video_tick(second,1/60)
filter.video_render(second)
assert(created==1 and drawn==2 and freed==0)
now=now+1100
filter.video_tick(second,1/60)
assert(freed==0 and active==0)
drain()
assert(freed==1 and active==0)
filter.destroy(second)
drain()
assert(freed==1)
-- A failed texture allocation must not leave win-spout polling a video source
-- while we can only pass the scene through. The next activation can retry.
local broken = setup("failed allocation")
local create = obslua.gs_texrender_create
obslua.gs_texrender_create=function() return nil end
show(broken)
assert(active==1)
show(broken)
assert(active==0)
local before=pulses
show(broken)
assert(active==0 and pulses==before)
now=now+1100
filter.video_tick(broken,1/60)
obslua.gs_texrender_create=create
show(broken)
filter.video_render(broken)
assert(active==1 and created==2 and drawn==3)
filter.destroy(broken)
assert(active==0 and freed==1)
drain()
assert(active==0 and freed==2)
-- A filename makes libobs cache this in-memory shader until graphics shutdown.
-- Each instance must own an uncached effect that it can release on removal.
local effects = 0
obslua.vec2,obslua.vec4 = function() return {} end,function() return {} end
obslua.vec4_set=noop
obslua.gs_effect_create=function(source,filename)
    assert(#source>0 and filename==nil)
    effects=effects+1
    return {}
end
obslua.gs_effect_get_param_by_name=function(_,name) return name end
obslua.gs_effect_destroy=function(fx) assert(inGraphics and not fx.closed);fx.closed=true;effects=effects-1 end
drain()
local initial=entries
local unused=filter.create({sender="never rendered"},{})
filter.destroy(unused)
drain()
assert(entries==initial and effects==0)
for i=1,10 do
    local f=filter.create({sender="effect test"},{})
    assert(effects==0)
    filter.video_render(f)
    assert(effects==1 and f.params.overlay=="overlay")
    filter.destroy(f)
    assert(effects==1)
    drain()
    assert(effects==0 and active==0)
end
assert(entries==initial+10)
-- The last video callback can outlive detachment. Calling the native bypass
-- with no parent is invalid. A failed compile must not wake the sender.
local late=filter.create({sender="late"},{detached=true})
local prior=skipped
filter.video_render(late)
assert(skipped==prior and effects==0)
late.source.detached=false
late.source.noParent=true
filter.video_render(late)
assert(skipped==prior)
filter.destroy(late)
drain()
local old_create=obslua.gs_effect_create
local attempts=0
obslua.gs_effect_create=function() attempts=attempts+1;return nil end
local fail=filter.create({sender="broken"},{})
show(fail);show(fail)
assert(attempts==1 and active==0 and skipped==prior+2)
filter.destroy(fail)
obslua.gs_effect_create=old_create
-- Remove the final filters and immediately unload, before another tick.
local x=filter.create({sender="unload"},{})
local y=filter.create({sender="unload"},{})
show(x);show(y);filter.video_render(x)
assert(effects==2 and active==1)
filter.destroy(x);filter.destroy(y)
assert(effects==2 and freed==2 and active==0)
drain(true)
assert(effects==0 and freed==3)
local done=entries
drain(true);drain()
assert(entries==done)
print("PASS shared receiver and texture, expiry, rename, missing plugin, lifetime and clock wrap")
print("PASS lazy effect, detached filter, deferred GPU cleanup, compile failure and final unload")
