#version 150
#moj_import <fog.glsl>
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
uniform sampler2D Sampler0;
in vec3 eyeRay;
in vec2 uv;
flat in int style;
flat in vec3 center;
flat in vec4 control;
flat in vec2 spin;
out vec4 fragColor;

const vec3 WHITE = vec3(1.,.985,.845);
const vec3 GOLD = vec3(1.,.785,.342);
const vec3 AMBER = vec3(1.,.455,.095);
const float TAU = 6.28318530718;

float ridge(float v) { return 1. / (1. + v*v); }

// A single periodic texture packs convection, magnetic flux, cell interiors and fine filaments.
// Project in object space so that the surface stays attached at the poles and through camera orbits.
vec4 plasma(vec3 p, vec3 weights) {
    return texture(Sampler0,p.yz)*weights.x + texture(Sampler0,p.zx)*weights.y
         + texture(Sampler0,p.xy)*weights.z;
}

vec3 rotateStar(vec3 v) {
    v.xz = mat2(spin.x,spin.y,-spin.y,spin.x)*v.xz;
    return v;
}

vec3 solarSurface(vec3 normal, float mu, float detail, float phase) {
    vec3 n = rotateStar(normal);
    vec3 w = n*n;
    w *= w;
    w /= dot(w,vec3(1.));
    vec3 drift = .024*vec3(sin(phase),cos(phase),sin(phase*2.));
    vec4 flow = plasma(n*.89+drift,w);
    float heat = .70 + .44*(flow.r-.5) + .20*(flow.g-.5);
    if (detail > .0) {
        vec3 churn = n*1.38 - drift*.6 + .027*(flow.rga-.5);
        vec4 cells = plasma(churn,w);
        float granules = .19*(flow.b-.60) + .14*(cells.b-.60) + .18*(cells.a-.5);
        float lanes = 1.-smoothstep(.025,.19,abs(flow.g-.48+.18*(cells.r-.5)));
        float cool = 1.-smoothstep(.06,.21,flow.r+.38*(cells.r-.5));
        heat += detail*(granules + .18*(cells.r-.5) + .13*lanes - .25*cool);
    }
    // Limb darkening under a thin, luminous chromosphere.
    heat = clamp(heat * (.52+.48*mu),0.,1.);
    vec3 hot = mix(vec3(.36,.044,.018),vec3(1.,.35,.028),smoothstep(.0,.43,heat));
    hot = mix(hot,vec3(1.,.80,.23),smoothstep(.34,.78,heat));
    hot = mix(hot,WHITE,smoothstep(.70,1.,heat));
    return mix(hot,vec3(1.,.93,.54),.97*ridge(mu*7.));
}

// A bright head with a longer, softer trailing edge. Integral cycle counts keep the
// pulse continuous across the clock wrap. No extra texture sampling or particle emitters.
float currentPulse(float phase) {
    float u = fract(phase + .5) - .5;
    return smoothstep(-.26, .0, u) * (1. - smoothstep(.0, .07, u));
}

void main() {
    float load = control.x, ignition = control.y, id = control.z, time = control.w;
    float distanceToSurface = length(eyeRay);
    gl_FragDepth = gl_FragCoord.z;
    if (style <= 16 || style == 23) {
        // A temporal shader jitters the terrain depth under the unjittered inlay.
        // Allow a subpixel slope error only on flush panels, capped at 1/8 block in view space.
        float limit = .0625 * abs(ProjMat[3][2]) * gl_FragCoord.w * gl_FragCoord.w;
        gl_FragDepth -= min(limit, .8 * fwidth(gl_FragCoord.z) + 1.2e-7);
    }
    vec3 rgb;
    float opacity;
    if (style < 16) {
        // Same four-way routing as the connected texture. Only the central two pixels and trim glow.
        vec2 d = abs(uv);
        float width = max(d.x,d.y);
        if ((style & (uv.x > 0. ? 2 : 8)) != 0) width = min(width,d.y);
        if ((style & (uv.y > 0. ? 1 : 4)) != 0) width = min(width,d.x);
        if (width > .125) discard;
        float stage = mod(id, 64.);
        float horizontal = id >= 64. ? -uv.x : uv.x;
        if (stage == 0.) horizontal = d.x;
        if (stage == 40.) horizontal = -d.x;
        float path = stage + (d.x > d.y ? horizontal : uv.y);
        float charge = smoothstep(path * .023, path * .023 + .08, ignition);
        float hot = 1. - smoothstep(.041, .082, width);
        float wave = currentPulse(path * .1 - time * 4.) * smoothstep(.7, 1., ignition);
        // Amber and pale gold follow the connected ring inlay, including right-angle turns.
        rgb = mix(mix(AMBER, GOLD, hot * .68), mix(GOLD, WHITE, hot), wave);
        opacity = charge * sqrt(load) * (.37 + .31 * hot + .32 * wave);
    } else if (style == 23) {
        // Signed coordinate, increasing from the controller ring to the far ring.
        float path = uv.x + 2.5;
        float hot = 1. - smoothstep(.038, .079, abs(uv.y));
        float charge = smoothstep(.07 + .045 * path, .22 + .045 * path, ignition);
        float wave = currentPulse(path * .25 - time * 4.) * smoothstep(.50, .92, ignition);
        vec3 teal = mix(vec3(.16,.33,.36), vec3(.55,.83,.81), hot);
        rgb = mix(teal, mix(vec3(.20,.78,.81), vec3(.79,1.,.98), hot), wave);
        opacity = charge * sqrt(load) * (.38 + .30 * hot + .32 * wave);
    } else if (style == 16 || style == 17) {
        float charge = smoothstep(0.,1.,ignition * 8. - id);
        vec2 d = abs(uv);
        if (style == 16) {
            float radius = max(d.x,d.y);
            bool crossbar = radius >= .1875 && radius <= .25 && min(d.x,d.y) <= .125;
            if (!crossbar && radius > .125) discard;
            rgb = mix(WHITE, GOLD, smoothstep(.046,.11,radius));
            opacity = charge * sqrt(load);
        } else {
            float hot = ridge(d.y * 9.);
            float packet = ridge((fract(uv.x + time*5.) - .5) * 15.);
            rgb = mix(AMBER, WHITE, .76*hot + .22*packet);
            // Light travels inward from each emitter as it powers up.
            opacity = smoothstep(.0,.17,uv.x + charge - 1.) * (.95*hot + .26*ridge(d.y*2.8)) * load;
        }
    } else if (style == 18) {
        float coord = uv.x * 8. + (id < .5 ? time : -time) + .27*id;
        float gate = smoothstep(.06,.10,abs(fract(coord) - .5));
        float hot = ridge(uv.y * (id < .5 ? 4.5 : 8.));
        float secondary = ridge((uv.y - .81) * 19.);
        rgb = mix(AMBER,WHITE,.62*hot);
        opacity = (.82*hot+.39*secondary) * gate * smoothstep(.45,.94,ignition) * load;
    } else if (style == 20 || style == 21) {
        if (load <= .001) discard;
        // Clip the submerged sections of prominence ribbons at the stellar surface.
        vec3 rel = eyeRay-center;
        float radius = control.y;
        vec3 direction = eyeRay/distanceToSurface;
        float z = max(0.,dot(rel,direction));
        float burst = control.z;
        if (style == 20) {
            float clearance = (dot(rel,rel)-z*z)/(radius*radius);
            if (clearance < 1.) discard;
            float along = uv.x;
            float crossFlow = uv.y;
            vec4 gas = texture(Sampler0,vec2(along*.32-time,crossFlow*.032));
            float thread = crossFlow + (gas.g-.5)*.36 + .12*sin(12.*along + time*TAU);
            float filament = ridge(10.*thread) + .67*ridge(15.*(thread-.39+.19*gas.r));
            float plasmaGlow = (.32+.5*gas.b)*ridge(2.9*crossFlow);
            rgb = mix(vec3(1.,.23,.025),vec3(1.,.9,.41),min(1.,filament*.89+burst*.32));
            opacity = (plasmaGlow+filament) * (1.-smoothstep(.62,1.,abs(crossFlow))) * load
                  * smoothstep(1.,1.055,clearance);
        } else {
            // A flare is a halo around a visible foot, so let the glow spill onto the photosphere.
            float d = dot(uv,uv);
            float rays = ridge(uv.x*34.)*ridge(uv.y*3.) + .33*ridge(uv.y*29.);
            rgb = mix(GOLD,WHITE,clamp(.9-3.*d+rays,0.,1.));
            opacity = (1.25/(1.+11.*d) + rays) * (1.-smoothstep(.3,1.,d))*burst*load;
        }
    } else {
        if (gl_FrontFacing) discard;
        // Analytic surface in camera-relative world coordinates. Use the intersection's depth
        // rather than the enclosing cube, so foreground blocks still obscure the star.
        vec3 ray = normalize(eyeRay);
        float phase = TAU * time;
        float activeRadius = control.z;
        if (activeRadius < .025) discard;
        float closest = dot(center,ray);
        vec3 tangent = ray * closest - center;
        float r = length(tangent) / activeRadius;
        if (style == 19) {
            if (r > 1.) discard;
            float dz = sqrt(max(0.,1. - r*r));
            float along = closest - activeRadius*dz;
            if (along < 0.) along = closest + activeRadius*dz;
            if (along <= .01) discard;
            vec3 normal = (ray*along - center) / activeRadius;
            distanceToSurface = along;
            float detail = (1.-smoothstep(8.,26.,along)) * smoothstep(.05,.45,dz);
            rgb = solarSurface(normal,dz,detail,phase);
            // Fog attenuates the surface color, never its coverage.
            rgb = mix(FogColor.rgb, rgb, linear_fog_fade(along, FogStart, FogEnd));
            opacity = 1.;
        } else {
            if (r <= 1. || r > 1.28 || closest <= .01) discard;
            distanceToSurface = closest;
            // Keep the outer glow within the ring and retain a narrow, bright limb.
            float rim = (r - 1.) * 2.25;
            float tongues = .62;
            if (closest < 54.) {
                vec3 n = rotateStar(tangent/(activeRadius*r));
                vec4 gas = plasma(n*1.24+.14*rim-vec3(time),n*n);
                float streak = smoothstep(.25,.85,.62*gas.g+.38*gas.b);
                tongues += (.78*streak-.30)*(1.-smoothstep(9.,40.,closest));
            }
            rgb = mix(vec3(1.,.31,.04),vec3(1.,.91,.44),ridge(33.*rim));
            opacity = (.63*ridge(43.*rim) + .65*ridge(7.*rim)*tongues)
                  * (1.-smoothstep(.29,.63,rim)) * load;
        }
        vec4 clip = ProjMat * ModelViewMat * vec4(ray * distanceToSurface,1.);
        gl_FragDepth = .5 + .5 * clip.z / clip.w;
    }
    if (style != 19) opacity *= linear_fog_fade(distanceToSurface,FogStart,FogEnd);
    fragColor = vec4(rgb, clamp(opacity, 0., 1.));
}
