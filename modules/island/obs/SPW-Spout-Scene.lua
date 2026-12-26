-- SPDX-License-Identifier: GPL-3.0-only
-- SPW Lyrics Island · optional scene filter for OBS Studio (Windows x64, D3D11 SDR).
-- Input is a private, explicitly named Spout2 Capture with premultiplied alpha.
-- The sender never receives OBS scene pixels. No network or display capture.
local obs = obslua
local ffi = require("ffi")
local bit = require("bit")
local defaultSender = "SPW Lyrics Island"
local filter = { id = "spw_spout_scene_v1", type = obs.OBS_SOURCE_TYPE_FILTER,
    output_flags = bit.bor(obs.OBS_SOURCE_VIDEO, obs.OBS_SOURCE_CUSTOM_DRAW) }

-- A single event (no image data). Older senders ignore the pulse.
ffi.cdef[[
void *OpenEventA(unsigned long, int, const char *);
int SetEvent(void *);
int CloseHandle(void *);
unsigned long GetTickCount(void);
]]
local win = ffi.C
local function lease_name(sender)
    -- Unpadded base64url keeps all 128 printable ASCII characters inside MAX_PATH.
    local alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_'
    local acc, n, r = 0, 0, 'Local\\SPWLI.Scene.1.'
    for i = 1, #sender do
        acc = acc * 256 + sender:byte(i)
        n = n + 8
        while n >= 6 do
            n = n - 6
            local index = math.floor(acc / (2^n)) + 1
            r = r .. alphabet:sub(index, index)
            acc = acc % (2^n)
        end
    end
    if n > 0 then
        local index = acc * 2^(6-n) + 1
        r = r .. alphabet:sub(index, index)
    end
    return r
end

local function notify(d)
    local now = d.used
    if d.pulse and (now - d.pulse) % 4294967296 < 250 then return end
    d.pulse = now
    local event = win.OpenEventA(2, 0, d.lease)
    if event ~= nil then win.SetEvent(event); win.CloseHandle(event) end
end

local effectSource = [[
uniform float4x4 ViewProj;
uniform texture2d image;
uniform texture2d overlay;
uniform float2 center;
uniform float2 span;
uniform float2 texel;
uniform float radius;
uniform float bend;
uniform float lift;
uniform float style;

sampler_state linearClamp {
    Filter = Linear;
    AddressU = Clamp;
    AddressV = Clamp;
};

struct Varying {
    float4 pos : POSITION;
    float2 uv : TEXCOORD0;
};
Varying VertexMain(Varying v)
{
    v.pos = mul(float4(v.pos.xyz, 1.0), ViewProj);
    return v;
}

// Soft coverage of the actual transmitted shape. Saturate early so text strokes
// do not become lenses. No fixed capsule dimensions, separate mask or CPU readback.
float coverage(float2 p)
{
    return smoothstep(0.005, 0.15, overlay.Sample(linearClamp, p).a);
}
float2 borderSlope(float2 uv, float2 d)
{
    float2 ex = float2(d.x, 0.0);
    float2 ey = float2(0.0, d.y);
    float2 slope;
    slope.x = coverage(uv - ex) - coverage(uv + ex);
    slope.y = coverage(uv - ey) - coverage(uv + ey);
    return slope;
}

// Filter only the pixels behind the visible island. Two rings of taps avoid
// large, visibly duplicated edges on high-contrast sources.
float4 soften(float2 uv, float2 stepUV)
{
    float2 p = stepUV * float2(0.31, 0.18);
    float2 q = stepUV * float2(-0.18, 0.31);
    float4 a = image.Sample(linearClamp, uv + p) + image.Sample(linearClamp, uv - p)
             + image.Sample(linearClamp, uv + q) + image.Sample(linearClamp, uv - q);
    float2 u = stepUV * float2(0.76, 0.08);
    float2 v = stepUV * float2(-0.08, 0.76);
    float2 x = stepUV * float2(0.48, 0.59);
    float2 y = stepUV * float2(-0.59, 0.48);
    float4 b = image.Sample(linearClamp, uv + u) + image.Sample(linearClamp, uv - u)
             + image.Sample(linearClamp, uv + v) + image.Sample(linearClamp, uv - v)
             + image.Sample(linearClamp, uv + x) + image.Sample(linearClamp, uv - x)
             + image.Sample(linearClamp, uv + y) + image.Sample(linearClamp, uv - y);
    return (image.Sample(linearClamp, uv) * 4.0 + a * 3.0 + b) / 24.0;
}

float4 PixelMain(Varying v) : TARGET
{
    float4 scene = image.Sample(linearClamp, v.uv);
    float2 uv = (v.uv - center) / span + 0.5;
    if (min(uv.x, uv.y) < 0.0 || max(uv.x, uv.y) > 1.0)
        return scene;
    float4 front = overlay.Sample(linearClamp, uv);
    if (front.a < 0.001)
        return scene;
    if (style < 0.5)
        return front + scene * (1.0 - front.a);
    float mask = smoothstep(0.005, 0.15, front.a);
    float4 back = soften(v.uv, texel * radius);
    if (style > 1.5) {
        float2 dp = texel / span;
        float2 n = borderSlope(uv, dp * 2.0) * 0.42
                 + borderSlope(uv, dp * 5.0) * 0.34
                 + borderSlope(uv, dp * 10.0) * 0.24;
        float rim = saturate(length(n));
        float2 offset = n * texel * bend;
        float4 lens = image.Sample(linearClamp, v.uv - offset);
        lens.r = image.Sample(linearClamp, v.uv - offset * 1.06).r;
        lens.b = image.Sample(linearClamp, v.uv - offset * 0.94).b;
        lens.rgb = min(lens.a, lens.rgb + lens.a * (0.08 + abs(n.y - n.x) * 0.23));
        back = lerp(back, lens, rim);
    }
    // Reduce the black component of the premultiplied tint only. Pure white
    // glyphs keep full opacity. A zero lift preserves original alpha exactly.
    float peak = max(front.r, max(front.g, front.b));
    // Write the adjusted alpha too. Nested, partly transparent scenes need it
    // for the next composition pass, even when the RGB already looks right.
    front.a = lerp(front.a, min(peak, front.a), lift);
    return front + lerp(scene, back, mask) * (1.0 - front.a);
}

technique Draw {
    pass {
        vertex_shader = VertexMain(v);
        pixel_shader = PixelMain(v);
    }
}
]]

function script_description()
    return [[<b>SPW Lyrics Island · Spout2 场景滤镜</b><br>需要 Spout2 Capture 接收插件。右击目标场景 → 滤镜 → 效果滤镜 → SPW 词岛 · 直播背景。请隐藏场景中原有的同名 Spout2 来源，避免重复叠加。仅在 Windows D3D11 / SDR 下验证。]]
end
function filter.get_name() return "SPW 词岛 · 直播背景" end
function filter.get_defaults(s)
    obs.obs_data_set_default_string(s, "sender", defaultSender)
    for name, value in pairs({mode=2, x=50, y=80, scale=100, blur=8, refract=14, transmit=42}) do
        obs.obs_data_set_default_int(s, name, value)
    end
end

function filter.get_properties(d)
    local props = obs.obs_properties_create()
    obs.obs_properties_add_text(props,"sender","Spout2 发送器名称",obs.OBS_TEXT_DEFAULT)
    local list = obs.obs_properties_add_list(props,"mode","画面效果",obs.OBS_COMBO_TYPE_LIST,obs.OBS_COMBO_FORMAT_INT)
    obs.obs_property_list_add_int(list,"原始透明画面",0)
    obs.obs_property_list_add_int(list,"背景模糊",1)
    obs.obs_property_list_add_int(list,"液态玻璃",2)
    obs.obs_properties_add_int_slider(props,"x","水平中心位置 (%)",0,100,1)
    obs.obs_properties_add_int_slider(props,"y","垂直中心位置 (%)",0,100,1)
    obs.obs_properties_add_int_slider(props,"scale","缩放 (%)",25,300,1)
    obs.obs_properties_add_int_slider(props,"blur","模糊半径 (px)",0,24,1)
    obs.obs_properties_add_int_slider(props,"refract","边缘折射 (px)",0,32,1)
    obs.obs_properties_add_int_slider(props,"transmit","深色底透光 (%)",0,85,1)
    return props
end

-- Source callbacks can run on the UI or destruction thread with OBS's Lua
-- source lock held. Waiting for the graphics lock there can block a render
-- that already owns it and is waiting to enter Lua. Retire GPU objects on
-- the next graphics tick. OBS undefines our source type before script_unload.
local oldEffects, oldTextures = {}, {}
local function drain_graphics()
    if not oldEffects[1] and not oldTextures[1] then return end
    obs.obs_enter_graphics()
    for i = #oldEffects, 1, -1 do
        obs.gs_effect_destroy(oldEffects[i])
        oldEffects[i] = nil
    end
    for i = #oldTextures, 1, -1 do
        obs.gs_texrender_destroy(oldTextures[i])
        oldTextures[i] = nil
    end
    obs.obs_leave_graphics()
end
function script_tick(seconds) drain_graphics() end
function script_unload() drain_graphics() end

-- Each filter owns its effect and transform. Only the unmodified sender image
-- and its private capture can be shared across scenes in this script instance.
local receivers = {}
local function close_input(r)
    local input = r.input
    r.input = nil
    if r.tex then
        oldTextures[#oldTextures+1] = r.tex
        r.tex, r.staged = nil, nil
    end
    if input then
        obs.obs_source_dec_showing(input)
        obs.obs_source_release(input)
    end
end
local function release_input(d)
    local r = d.receiver
    d.receiver = nil
    if not r then return end
    r.users = r.users - 1
    if r.users == 0 then
        receivers[r.sender] = nil
        close_input(r)
    end
end
local function receive(d, sender)
    if d.receiver and d.receiver.sender == sender then return end
    release_input(d)
    -- Never use the plugin's automatic "first available" fallback.
    if #sender == 0 or #sender > 128 or sender:find("[^ -~]") or sender == "usefirstavailablesender" then
        obs.script_log(obs.LOG_WARNING,"请输入明确的 Spout2 发送器名称（1–128 个可打印 ASCII 字符）。")
        return
    end
    local r = receivers[sender]
    if not r then
        r = {sender=sender, lease=lease_name(sender), users=0}
        receivers[sender] = r
    end
    r.users = r.users + 1
    d.receiver = r
end
local function open_input(r)
    -- OBS may return a non-nil placeholder for an unregistered source type.
    -- Never wake the on-demand sender unless this instance can receive video.
    if bit.band(obs.obs_get_source_output_flags("spout_capture"), obs.OBS_SOURCE_VIDEO) == 0 then
        r.failed = true
        obs.script_log(obs.LOG_WARNING,"找不到 Spout2 Capture 接收插件。")
        return
    end
    local cfg = obs.obs_data_create()
    obs.obs_data_set_string(cfg,"spoutsenders",r.sender)
    obs.obs_data_set_int(cfg,"compositemode",4)
    obs.obs_data_set_int(cfg,"tickspeedlimit",200)
    r.input = obs.obs_source_create_private("spout_capture","SPW / "..r.sender,cfg)
    obs.obs_data_release(cfg)
    if not r.input then
        r.failed = true
        obs.script_log(obs.LOG_WARNING,"无法创建 Spout2 Capture 接收器。")
        return
    end
    obs.obs_source_inc_showing(r.input)
end
-- win-spout 1.15 receives on every video tick, even for hidden sources.
-- Connect after the first actual render. Drop an unused capture before the
-- sender's 1.8 s timeout, allowing a quick cut back without reconnecting.
function filter.video_tick(d, seconds)
    local r = d.receiver
    if not r or not r.used then return end
    -- OBS ticks all sources before drawing any mix. Never cache the background scene.
    r.staged = false
    if (tonumber(win.GetTickCount()) - r.used) % 4294967296 >= 1000 then
        r.used, r.pulse, r.failed = nil, nil, nil
        close_input(r)
    elseif r.failed and r.input then
        -- Allocation failed during render. Release outside the draw call so an
        -- unusable filter cannot keep a private Spout capture polling every tick.
        close_input(r)
    elseif not r.input and not r.failed then
        open_input(r)
    end
end
function filter.update(d, s)
    local function value(key, low, high)
        return math.max(low,math.min(high,obs.obs_data_get_int(s,key)))
    end
    d.style = value("mode",0,2)
    d.x, d.y = value("x",0,100)/100, value("y",0,100)/100
    d.scale = value("scale",25,300)/100
    d.radius, d.bend, d.lift = value("blur",0,24), value("refract",0,32), value("transmit",0,85)/100
    receive(d, obs.obs_data_get_string(s,"sender"):match("^%s*(.-)%s*$"))
end
function filter.create(settings, source)
    local d = {source=source, params={}, pair=obs.vec2(), clear=obs.vec4()}
    obs.vec4_set(d.clear,0,0,0,0)
    filter.update(d,settings)
    return d
end
local function prepare_effect(d)
    -- A filename caches this in-memory effect until graphics shutdown, even
    -- when gs_effect_destroy is called. Keep its lifetime local to this filter.
    d.fx = obs.gs_effect_create(effectSource,nil,nil)
    if d.fx then
        for _,name in ipairs({"overlay","center","span","texel","radius","bend","lift","style"}) do
            d.params[name] = obs.gs_effect_get_param_by_name(d.fx,name)
        end
    end
    if not d.fx then
        d.failed = true
        obs.script_log(obs.LOG_ERROR,"词岛场景滤镜初始化失败，保留原场景。")
    end
end
function filter.destroy(d)
    release_input(d)
    if d.fx then
        oldEffects[#oldEffects+1] = d.fx
        d.fx = nil
    end
end
function filter.get_width(d)
    local t = obs.obs_filter_get_target(d.source)
    return t and obs.obs_source_get_base_width(t) or 0
end
function filter.get_height(d)
    local t = obs.obs_filter_get_target(d.source)
    return t and obs.obs_source_get_base_height(t) or 0
end

local function stage(d, r, w, h)
    if r.staged and r.width == w and r.height == h then return true end
    if not r.tex then
        r.tex = obs.gs_texrender_create(obs.GS_RGBA,obs.GS_ZS_NONE)
        if not r.tex then
            r.failed = true
            obs.script_log(obs.LOG_ERROR,"无法创建词岛纹理，保留原场景。")
            return false
        end
    end
    r.staged = false
    obs.gs_texrender_reset(r.tex)
    if not obs.gs_texrender_begin(r.tex,w,h) then return false end
    obs.gs_clear(obs.GS_CLEAR_COLOR,d.clear,1.0,0)
    obs.gs_ortho(0,w,0,h,-100,100)
    obs.gs_blend_state_push()
    obs.gs_blend_function(obs.GS_BLEND_ONE,obs.GS_BLEND_INVSRCALPHA)
    obs.obs_source_video_render(r.input)
    obs.gs_blend_state_pop()
    obs.gs_texrender_end(r.tex)
    r.width, r.height, r.staged = w, h, true
    return true
end
local function set_pair(d,param,x,y)
    obs.vec2_set(d.pair,x,y)
    obs.gs_effect_set_vec2(param,d.pair)
end

local function skip(source)
    -- Removal can detach the filter while its last render is pending.
    -- obs_source_skip_video_filter dereferences the parent in OBS 33.
    if obs.obs_filter_get_target(source) and obs.obs_filter_get_parent(source) then
        obs.obs_source_skip_video_filter(source)
    end
end
function filter.video_render(d)
    local r = d.receiver
    if not r or d.failed then return skip(d.source) end
    local w,h = filter.get_width(d),filter.get_height(d)
    if w < 1 or h < 1 then return skip(d.source) end
    -- OBS already owns the graphics context during video_render.
    if not d.fx then
        prepare_effect(d)
        if not d.fx then return skip(d.source) end
    end
    r.used = tonumber(win.GetTickCount())
    local input = r.input
    if not input or r.failed then return skip(d.source) end
    notify(r)
    local tw,th = obs.obs_source_get_width(input),obs.obs_source_get_height(input)
    -- Until connected, win-spout reports a 100x100 placeholder.
    if tw < 320 or th < 128 or tw > 3840 or th > 2160 or not stage(d,r,tw,th) then
        return skip(d.source)
    end
    if not obs.obs_source_process_filter_begin(d.source,obs.GS_RGBA,obs.OBS_NO_DIRECT_RENDERING) then return end
    local params = d.params
    local zoom = math.min(1,w/tw,h/th) * d.scale
    local ow,oh = math.max(1,math.floor(tw*zoom+0.5)),math.max(1,math.floor(th*zoom+0.5))
    set_pair(d,params.center,(math.floor(d.x*w-ow/2+0.5)+ow/2)/w,(math.floor(d.y*h-oh/2+0.5)+oh/2)/h)
    set_pair(d,params.span,ow/w,oh/h)
    set_pair(d,params.texel,1/w,1/h)
    obs.gs_effect_set_float(params.style,d.style)
    obs.gs_effect_set_float(params.radius,d.radius)
    obs.gs_effect_set_float(params.bend,d.bend)
    obs.gs_effect_set_float(params.lift,d.lift)
    obs.gs_effect_set_texture(params.overlay,obs.gs_texrender_get_texture(r.tex))
    obs.gs_blend_state_push()
    obs.gs_blend_function(obs.GS_BLEND_ONE,obs.GS_BLEND_INVSRCALPHA)
    obs.obs_source_process_filter_end(d.source,d.fx,w,h)
    obs.gs_blend_state_pop()
end
obs.obs_register_source(filter)
