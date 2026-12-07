#version 150
#moj_import <fog.glsl>
uniform float GameTime;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
in vec2 seedUV;
in vec4 seedColor;
in vec3 viewPosition;
in float vertexDistance;
out vec4 fragColor;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

void main() {
    // Integer phases meet at vanilla's 24,000-tick clock wrap.
    float t = GameTime * 6.2831853;
    float longitude = seedUV.x * 6.2831853;
    float latitude = (seedUV.y - 0.5) * 3.1415927;
    vec3 dir = vec3(cos(longitude) * cos(latitude), sin(latitude), sin(longitude) * cos(latitude));
    float cloud = 0.5 + 0.5 * sin(dir.x * 11.0 + sin(dir.y * 9.0 - t * 36.0) + dir.z * 8.0 + t * 24.0);
    float stream = pow(0.5 + 0.5 * sin(longitude * 3.0 + dir.y * 17.0 + sin(dir.z * 8.0 + t * 40.0) - t * 86.0), 15.0);
    vec3 col = mix(vec3(0.012, 0.006, 0.031), vec3(0.088, 0.028, 0.170), cloud * cloud);
    col += vec3(0.20, 0.065, 0.38) * stream * (0.4 + cloud * 0.6);
    for (int layer = 0; layer < 2; layer++) {
        float depth = float(layer);
        vec2 p = vec2(fract(seedUV.x + depth * 0.33), seedUV.y) * vec2(28.0, 14.0);
        float seed = hash(floor(p) + depth * 31.0);
        float star = (1.0 - smoothstep(0.025, 0.12, length(fract(p) - 0.5))) * step(0.972, seed);
        float twinkle = 0.65 + 0.35 * sin(t * 114.0 + seed * 15.0);
        col += star * twinkle * vec3(0.46, 0.38, 0.72);
    }
    vec3 normal = normalize(cross(dFdx(viewPosition), dFdy(viewPosition)));
    float rim = pow(1.0 - abs(dot(normal, normalize(viewPosition))), 2.7);
    float breath = 0.82 + 0.18 * sin(t * 300.0);
    col += vec3(0.39, 0.14, 0.66) * rim * breath;
    vec4 result = vec4(col, 1.0);
    fragColor = seedColor.b > 0.5 ? linear_fog(result, vertexDistance, FogStart, FogEnd, FogColor) : result;
}
