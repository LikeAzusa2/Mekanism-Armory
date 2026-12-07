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
float hash(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5453);}
void main() {
    float t=GameTime*1200.0;
    vec3 col; float opacity;
    if(fieldColor.r>0.5) {
        float a=fieldUV.x*6.2831853;
        float r=fieldUV.y;
        float arms=0.5+0.5*sin(a*4.0-r*19.0+t*1.3+sin(a*7.0+r*8.0-t*0.7));
        float bands=pow(0.5+0.5*sin(r*67.0-a*5.0+t*2.0),5.0);
        float edge=smoothstep(0.0,0.08,r)*(1.0-smoothstep(0.65,1.0,r));
        col=mix(vec3(0.12,0.035,0.22),vec3(0.53,0.25,0.82),arms);
        col+=vec3(0.38,0.40,0.61)*bands*0.7;
        opacity=edge*(0.18+arms*0.38+bands*0.19)*fieldColor.a;
    } else {
        vec3 ray=normalize(viewPosition);
        col=vec3(0.006,0.004,0.019);
        for(int layer=0;layer<6;layer++) {
            float depth=float(layer)+1.0;
            vec2 p=fieldUV*vec2(26.0,13.0)*(1.0+depth*0.46)+ray.xy*depth*1.25+vec2(depth*19.0,depth*7.0);
            vec2 cell=floor(p); vec2 local=fract(p)-vec2(0.5);
            float seed=hash(cell+depth);
            float star=(1.0-smoothstep(0.025,0.10,length(local)))*step(0.955,seed);
            col+=star*mix(vec3(0.22,0.13,0.46),vec3(0.75,0.83,0.98),seed)/sqrt(depth);
        }
        float cloud=pow(0.5+0.5*sin(fieldUV.x*24.0+sin(fieldUV.y*19.0)+t*0.09),7.0);
        col+=vec3(0.075,0.022,0.14)*cloud;
        opacity=fieldColor.a;
    }
    fragColor=linear_fog(vec4(col,opacity),vertexDistance,FogStart,FogEnd,FogColor);
}

