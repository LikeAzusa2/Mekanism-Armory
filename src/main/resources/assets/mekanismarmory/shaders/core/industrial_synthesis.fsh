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
    float distanceToCentre = abs(fieldUV.y-0.5)*2.0;
    float spiral=fieldUV.x*6.2831853*6.0+distanceToCentre*18.0+t*5.5;
    float streams=pow(max(0.0,cos(spiral)),12.0);
    float bands=pow(max(0.0,cos(distanceToCentre*43.0+t*8.0)),18.0);
    float cells=step(0.86,fract(sin(floor(fieldUV.x*94.0)*12.9898+floor((distanceToCentre+t*0.16)*92.0)*78.233)*43758.5453));
    float focus=exp(-distanceToCentre*11.0);
    vec3 col=vec3(0.025,0.20,0.17)+vec3(0.14,0.70,0.54)*streams+vec3(0.51,0.83,0.77)*bands;
    col+=vec3(0.69,0.96,0.88)*focus*0.65+vec3(0.35,0.9,0.8)*cells*0.45;
    float opacity=(0.10+streams*0.43+bands*0.27+focus*0.4+cells*0.14)*fieldColor.a;
    fragColor=linear_fog(vec4(col,clamp(opacity,0.0,0.92)),vertexDistance,FogStart,FogEnd,FogColor);
}

