#version 150
#moj_import <fog.glsl>
uniform float FogStart;
uniform float FogEnd;
in vec4 ribbon;
in float vertexDistance;
flat in float style;
out vec4 fragColor;
void main() {
    float d = abs(ribbon.x);
    float edge = 1.-d;
    float center = 1.-smoothstep(.02,.23,d);
    vec3 hue = style > 3.5 ? vec3(.19,.52,1.) : vec3(.58,.23,1.);
    vec3 color = mix(hue,vec3(.98,.78,1.),center*.77);
    float alpha = ribbon.z*(center*.70 + edge*edge*.38);
    if (style > 3.5) alpha *= .54;
    fragColor = vec4(color,alpha * linear_fog_fade(vertexDistance,FogStart,FogEnd));
}
