#version 150
#moj_import <fog.glsl>
uniform float GameTime;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
in vec2 fieldUV;
in vec4 fieldColor;
in float vertexDistance;
out vec4 fragColor;

void main() {
    int mask = int(fieldColor.r * 255.0 + 0.5);
    int kind = int(fieldColor.g * 255.0 + 0.5);
    vec2 p = fieldUV * 16.0;
    vec2 q = abs(p);
    // Distance to the union of the connected half-axes. Half-axes meet at the same optical depth.
    float radius = length(q);
    if ((mask & (p.x > 0.0 ? 2 : 8)) != 0) radius = min(radius,q.y);
    if ((mask & (p.y > 0.0 ? 1 : 4)) != 0) radius = min(radius,q.x);
    float d = mask == 0 ? max(q.x,q.y) : radius / 1.54;
    if (d >= 1.0) discard;
    vec3 tint = kind == 0 ? vec3(.22,.94,.65) : kind == 1 ? vec3(.22,.69,1.) : vec3(.73,.44,1.);
    float depth = sqrt(max(0., 1.-d*d));
    // Four-block period, five seconds at 20 TPS. Keep the uniform wrap seamless.
    float phase = fieldColor.b * (255.0 / 32.0) * 1.57079633;
    float t = fract(GameTime * 240.) * 6.28318531;
    float wave = sin(phase - t + 1.65 * depth);
    float strength = .50 + .32*depth + .14*wave;
    float shine = 0.;
    if (vertexDistance < 24.) {
        float detail = 1.-smoothstep(19.,24.,vertexDistance);
        float ridge = depth + .16*sin(phase*2.+t+depth) + .08*sin(phase*3.-t*2.);
        float delta = (ridge-.80)*27.;
        float caustic = 1./(1.+delta*delta);
        float edge = 1.-smoothstep(.025,.15,abs(d-.78));
        float crest = .5+.5*wave;
        shine = detail*(.24+.60*crest*crest)*(.56*edge+.77*caustic);
        strength += detail*(.18*wave-.19*d);
    }
    vec3 color = tint * strength + vec3(shine);
    fragColor = linear_fog(vec4(color,1.),vertexDistance,FogStart,FogEnd,FogColor);
}
