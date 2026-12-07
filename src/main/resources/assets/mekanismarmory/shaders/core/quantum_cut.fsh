#version 150

#moj_import <fog.glsl>

uniform float u_Time;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

in vec2 vCut;
in float vDistance;

out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float valueNoise(vec2 p) {
    vec2 cell = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(cell);
    float b = hash21(cell + vec2(1.0, 0.0));
    float c = hash21(cell + vec2(0.0, 1.0));
    float d = hash21(cell + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

void main() {
    vec2 p = vCut * 4.6;
    float t = u_Time;

    vec2 warp = vec2(
        valueNoise(p * 0.78 + vec2(0.0, t * 0.07)),
        valueNoise(p * 0.90 + vec2(7.3, -t * 0.055))
    ) - 0.5;
    vec2 q = p + warp * 0.82;

    // Contours of two fields make fissures that continue across the whole cut, including
    // disconnected pieces of the same slice.
    float coreDistance = abs(valueNoise(q + vec2(0.9, 1.8)) - 0.51);
    float branchDistance = abs(valueNoise(q * 2.3 + vec2(5.2, -3.7)) - 0.46);
    float coreWidth = min(fwidth(coreDistance), 0.075);
    float branchWidth = min(fwidth(branchDistance), 0.075);
    float core = 1.0 - smoothstep(0.014, 0.062 + coreWidth, coreDistance);
    float branch = (1.0 - smoothstep(0.012, 0.048 + branchWidth, branchDistance))
                 * (1.0 - smoothstep(0.085, 0.29, coreDistance));
    float halo = 1.0 - smoothstep(0.055, 0.26, coreDistance);

    float grain = valueNoise(p * 3.7 + vec2(19.1, -7.7));
    float flow = 0.54 + 0.46 * sin(t * 2.0 + p.x * 1.6 - p.y + 5.5 * grain);
    // Dark quantum matter with a cold cyan core that cools into violet along the fissures.
    vec3 base = vec3(0.006, 0.014, 0.036) + vec3(0.010, 0.026, 0.062) * grain;
    vec3 vein = mix(vec3(0.055, 0.560, 0.760), vec3(0.430, 0.170, 0.880), flow);
    vec3 color = mix(base, vein, max(core, branch * 0.62));
    color += vec3(0.030, 0.140, 0.230) * halo;

    vec2 emberGrid = p * 7.0;
    float emberSeed = hash21(floor(emberGrid) + vec2(13.7, 4.1));
    float ember = (1.0 - smoothstep(0.055, 0.19, length(fract(emberGrid) - 0.5)))
                * step(0.930, emberSeed) * (0.38 + 0.62 * halo);
    color += vec3(0.220, 0.760, 1.000) * ember * (0.6 + 0.4 * sin(t * 2.1 + emberSeed * 37.0));

    vec4 fogged = linear_fog(vec4(color, 1.0), vDistance, FogStart, FogEnd, FogColor);
    // Cut faces stay fully opaque so they never read as a hollow shell.
    fragColor = vec4(fogged.rgb, 1.0);
}
