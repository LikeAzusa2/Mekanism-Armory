#version 150
#moj_import <fog.glsl>
uniform sampler2D SceneColor;
uniform sampler2D SceneDepth;
uniform vec4 SceneRect;
uniform vec2 ViewSize;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
in vec3 eyeRay;
flat in vec3 axis;
flat in vec3 rightAxis;
flat in vec3 upAxis;
flat in vec4 params;    // distance, phase, horizon radius, startup
flat in float azimuth;
flat in float approach;
flat in vec4 diskView;  // sine, cosine, hemisphere, detail
out vec4 fragColor;

const vec3 INDIGO = vec3(.32,.11,.74);
const vec3 LILAC = vec3(.76,.43,1.);
const vec3 PEARL = vec3(1.,.87,.99);

float peak(float v) { return 1./(1.+v*v); }

// Composite in premultiplied space inside this fragment. Convert only once for the block render pass.
void cover(inout vec4 dst, vec3 color, float opacity) {
    float alpha = clamp(opacity, 0., 1.);
    dst = dst*(1.-alpha) + vec4(color, 1.)*alpha;
}

void main() {
    vec3 ray = normalize(eyeRay);
    float distanceToCenter = params.x, t = params.y, radius = params.z, charge = params.w;
    float pitch = diskView.x, tilt = diskView.y, detail = diskView.w;
    float toward = -dot(ray, axis);
    float closest = distanceToCenter * toward;
    vec2 dir = vec2(dot(ray,rightAxis),dot(ray,upAxis)*diskView.z);
    vec2 p = dir * distanceToCenter;
    float impact = length(p);
    float pixel = max(.002, length(dFdx(ray))*distanceToCenter);
    float hi = smoothstep(.09,.36,charge) * smoothstep(0.,.45,distanceToCenter-radius);
    float plane = toward*pitch - dir.y*tilt;
    float diskHit = distanceToCenter*pitch/max(.00001,plane);
    vec2 disk = vec2(dir.x, -dir.y/pitch) * diskHit;
    float r = length(disk);
    float outer = 9.35;
    float inner = radius*1.035;
    float hit = max(closest,.01);
    vec4 light = vec4(0.);
    bool inCore = impact < radius && (closest > 0. || distanceToCenter < radius);
    if (distanceToCenter < radius) {
        // A camera inside the volume must not see an inverted shell across the screen.
        discard;
    }
    // Thin-lens equation in angular coordinates. Map rays toward the source:
    // lines in the distance stretch into arcs just outside the photon ring.
    if (SceneRect.z > 0. && toward > 0. && !inCore && impact < 6.9 && charge > .22 && distanceToCenter < 56. && distanceToCenter > 2.) {
        float strength = smoothstep(.22,.95,charge)*smoothstep(2.,3.6,distanceToCenter)*(1.-smoothstep(38.,56.,distanceToCenter));
        float falloff = 1.-smoothstep(3.4,6.9,impact);
        float boost = smoothstep(0.,.66,approach);
        float deflect = strength*falloff * min(1.62 + .25*boost, (1.39 + .94*boost)*radius*radius/max(.001,impact*impact));
        vec3 bent = ray - (ray + toward*axis)*deflect;
        vec4 source = ProjMat * ModelViewMat * vec4(bent,0.);
        vec4 planeClip = ProjMat * ModelViewMat * vec4(ray*closest,1.);
        vec2 px = (source.xy / max(source.w,.0001)*.5+.5)*ViewSize - SceneRect.xy;
        vec2 pad = min(px, SceneRect.zw-px);
        float opacity = smoothstep(.5,5.,min(pad.x,pad.y)) * smoothstep(.0,.04,deflect);
        if (source.w > .0 && opacity > .0) {
            vec2 invSize = 1./vec2(textureSize(SceneColor,0));
            float barrier = planeClip.z/planeClip.w*.5+.5;
            // Both the visible pixel and the sampled pixel must be behind the lens.
            float z = min(texture(SceneDepth,px*invSize).r,
                          texture(SceneDepth,(gl_FragCoord.xy-SceneRect.xy)*invSize).r);
            if (z >= barrier) cover(light,texture(SceneColor,px*invSize).rgb,opacity);
        }
    }
    if (toward > 0. && impact < radius*2.3+.3 && hi > 0.) {
        float edge = impact-radius;
        float rim = max(.017,pixel*.55);
        float highlight = peak(edge/rim);
        float aura = peak(edge/.115);
        if (inCore) {
            float nearHit = closest - sqrt(max(0.,radius*radius-impact*impact));
            hit = max(nearHit,.01);
            cover(light,vec3(.004,.001,.013),hi);
        }
        float halo = peak(edge/.44) * (1.-smoothstep(.8,1.7,edge));
        vec3 col = mix(INDIGO,LILAC,clamp(aura+.32,0.,1.));
        cover(light,col,hi*(inCore ? .19*aura : .33*halo+.48*aura));
        cover(light,vec3(1.,.87,1.)+.3*highlight,hi*(highlight*1.38+.2*aura));

        // A secondary image of the far side of the disk curls up and
        // rejoins the primary image at the two shoulders of the horizon.
        float lens = smoothstep(.35,.99,charge)*(1.-smoothstep(.28,.86,pitch))*hi;
        if (!inCore && lens > 0.) {
            float arcR = radius*(1.045+.31*lens);
            // Cross-fade the upper and lower images as the observer crosses the disk.
            float side = smoothstep(-.105,-.018,axis.y);
            float vertical = p.y*diskView.z;
            lens *= mix(1.-side,side,smoothstep(-.18,.18,vertical));
            float delta = arcR*arcR - p.x*p.x;
            float arcY = sqrt(.5*(delta+sqrt(delta*delta+3.1)));
            float dy = (abs(vertical)-arcY)*clamp(arcY/max(.01,arcR),.42,1.);
            float envelope = 1.-smoothstep(radius*1.27,radius*1.95,abs(p.x));
            float stream = dy*27.+.52*sin(2.*p.x+t)+.24*sin(5.*p.x-2.*t);
            float strands = peak((sin(stream)+.6)*2.)*detail;
            envelope *= 1.-smoothstep(.3,1.05,abs(dy));
            float arc = peak(dy/max(.046,pixel*.86));
            float haze = peak(dy/.24);
            cover(light,vec3(.66,.35,.98),lens*envelope*(.40+strands*.28)*peak(dy/.42));
            cover(light,mix(LILAC,PEARL,.50+.45*strands),lens*envelope*haze*(.56+.55*strands));
            cover(light,vec3(1.28,1.09,1.13),lens*envelope*arc*1.25);
            float height = max(0.,abs(vertical)-radius*pitch*.7);
            float shoulder = peak((edge-.055)/(.30/(1.+height*2.1)))*peak(height/.68);
            cover(light,PEARL,lens*shoulder*1.35);
        }
    }

    if (plane > 0. && r < outer && r > inner && (!inCore || diskHit < hit)) {
        float spread = smoothstep(.0,.65,charge);
        float start = (1.-spread)*8.8;
        float end = smoothstep(0.,.22,charge) * (1.-smoothstep(7.3,outer,r));
        float density = smoothstep(start-.15,start+.25,r) * end;
        // Soften the far edge approaching the near plane when walking through the disk.
        density *= smoothstep(.06,.45,diskHit);
        float a = atan(disk.y,disk.x) + azimuth;
        float hot = peak((r-inner)/.97);
        float warp = r + .062*sin(3.*a+2.*t-r*1.4) + .045*sin(5.*a-r*2.+t);
        float stretch = smoothstep(.52, .95, approach);
        warp = mix(warp, inner + .22 * (warp - inner), stretch);
        float spiral = 8.*warp + 2.*a - t - stretch*9.;
        float bands = .5+.5*cos(spiral);
        float flow = .58+.42*sin(a*4.+warp*3.-t*3.);
        float radialPixel = pixel*max(.33,abs(disk.y)/r)/max(.025,plane) * (diskHit/distanceToCenter);
        float thin = 0.;
        if (detail > .0 && radialPixel < .29) {
            float fine = 19.*warp+.7*sin(spiral)+4.*a-2.*t;
            thin = peak(1.9*sin(fine))*(1.-smoothstep(.025,.29,radialPixel))*detail;
        }
        float thread = mix(bands*bands*bands, .26, smoothstep(.15,.68,radialPixel));
        float brightness = .11+.54*thread+.37*thin+.23*flow+.40*hot;
        float opacity = density*(.25+.53*brightness+.14*hot);
        vec3 gas = mix(INDIGO,LILAC,clamp(brightness+.09,0.,1.));
        gas = mix(gas,PEARL,clamp(.26*thread+.46*thin+.63*hot,0.,1.));
        gas += vec3(.28,.19,.12)*(hot*.73+thin*.33);
        cover(light,gas,opacity);
        if (opacity > .02) hit = light.a > opacity+.02 ? min(hit,diskHit) : diskHit;
    }
    if (light.a < .006) discard;
    // Test against the real block depth, not the proxy's back wall.
    vec3 point = ray*hit;
    vec4 clip = ProjMat * ModelViewMat * vec4(point,1.);
    gl_FragDepth = .5 + .5 * clip.z/clip.w;
    fragColor = linear_fog(vec4(light.rgb/light.a,light.a),fog_distance(point,FogShape),FogStart,FogEnd,FogColor);
}
