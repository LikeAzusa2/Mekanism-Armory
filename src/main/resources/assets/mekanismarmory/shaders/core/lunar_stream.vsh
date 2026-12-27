#version 150
#moj_import <fog.glsl>
in vec3 Position;
in vec2 UV0;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;
uniform float GameTime;
out vec4 ribbon;
out float vertexDistance;
flat out float style;

void main() {
    style = floor(abs(UV0.y));
    float charge = fract(abs(UV0.y))*2.;
    float u = UV0.x, side = sign(UV0.y);
    vec3 tangent = round(Color.rgb * 255.) - 128.;
    vec3 across = cross(Position,tangent);
    across *= inversesqrt(max(dot(across,across),.000001));
    float time = fract(GameTime*100.)*6.28318531;
    float wave = sin(u*10.-time*3.);
    float width;
    float power;
    float bend = 0.;
    if (style < 2.5) {
        width = style < 1.5 ? .18 : .095;
        power = (1.-smoothstep(.45,1.,u)) * smoothstep(.0,.18,charge-u*.25);
        bend = sin(u*3.14159)*(.062*wave+.04*sin(17.*u-time*2.));
        power *= .84+.16*wave;
    } else {
        float start = style < 3.5 ? .18 : .0;
        width = style < 3.5 ? .29 : .18;
        power = smoothstep(.0,.18,charge-start-u*.40);
        float taper = smoothstep(.0,.14,u)*(1.-smoothstep(.82,1.,u));
        width *= .12+.88*taper;
        power *= (.72+.28*wave)*(.5+.5*taper);
    }
    vec3 point = Position + across*(width*side+bend);
    gl_Position = ProjMat*ModelViewMat*vec4(point,1.);
    vertexDistance = fog_distance(point,FogShape);
    ribbon = vec4(side,u,power*Color.a,wave);
}
