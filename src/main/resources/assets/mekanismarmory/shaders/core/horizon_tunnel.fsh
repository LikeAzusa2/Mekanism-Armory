#version 150
in vec2 point;
uniform vec3 Travel;
out vec4 fragColor;
void main(){
    vec2 p=point*vec2(Travel.z,1.);
    float r=length(p);
    float theta=atan(p.y,p.x)*.15915494+.5;
    float lane=floor(theta*490.);
    float seed=fract(sin(lane*31.3)*7154.2);
    float z=fract(log(.005+r)*.75-Travel.x*(1.3+seed)+seed*82.);
    float streak=pow(z,10.)*exp2(-abs(fract(theta*490.)-.5)*14.)*smoothstep(.03,.33,r);
    vec3 color=mix(vec3(.32,.5,1.),vec3(.75,1.,.95),seed);
    vec3 tunnel=vec3(.01,.012,.033)+color*streak*1.6;
    tunnel+=vec3(.45,.42,.85)*(.027/(.04+r)+.62*exp2(-r*18.));
    fragColor=vec4(tunnel,Travel.y);
}
