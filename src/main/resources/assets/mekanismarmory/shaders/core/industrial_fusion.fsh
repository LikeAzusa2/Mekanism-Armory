#version 150
#moj_import <fog.glsl>
uniform float GameTime;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
in vec2 fieldUV;
in vec4 fieldColor;
in vec3 viewPosition;
in float vertexDistance;
out vec4 fragColor;
void main() {
    float t = GameTime * 1200.0;
    float a = fieldUV.x * 6.2831853;
    float b = fieldUV.y * 6.2831853;
    float flow = sin(a*13.0 - t*5.2 + 1.6*sin(b*3.0+a*4.0+t*2.1));
    float eddy = sin(a*29.0+t*3.2+sin(b*5.0-t*1.8));
    float filament = pow(max(0.0,0.5+0.5*flow),5.0);
    float whorl = 0.5+0.5*sin(b*6.0+a*17.0-t*8.0+eddy);
    vec3 col = mix(vec3(0.035,0.18,0.38),vec3(0.11,0.65,0.93),whorl);
    col += vec3(0.64,0.88,0.98)*filament*0.9;
    float opacity = (0.24+0.39*whorl+0.23*filament)*fieldColor.a;
    fragColor = linear_fog(vec4(col,opacity),vertexDistance,FogStart,FogEnd,FogColor);
}

