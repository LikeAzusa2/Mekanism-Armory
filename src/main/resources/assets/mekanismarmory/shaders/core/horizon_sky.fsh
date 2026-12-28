#version 150
in vec3 direction;
uniform float Phase;
uniform sampler2D StarChart;
uniform sampler2D BlackHole;
uniform sampler2D OrbitalRing;
uniform float Detail;
out vec4 fragColor;

float hash(vec2 p) {
    vec3 q = fract(p.xyx * vec3(.1031,.1099,.0973));
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y)*q.z);
}
float mist(vec2 p){
    vec2 i=floor(p), f=fract(p);
    f=f*f*(3.-2.*f);
    return mix(mix(hash(i),hash(i+vec2(1,0)),f.x),
               mix(hash(i+vec2(0,1)),hash(i+vec2(1)),f.x),f.y);
}
vec3 stars(vec2 uv,float scale){
    vec2 p=uv*scale, i=floor(p);
    float s=hash(i);
    vec2 q=fract(p)-.25-.5*vec2(hash(i+1.),hash(i+7.));
    float r2=dot(q,q);
    float glint=exp2(-r2*380.)+.09*exp2(-r2*27.);
    return mix(vec3(.44,.67,.98),vec3(1.,.83,.67),hash(i-5.))*glint*smoothstep(.91,1.,s);
}
float gaussian(float x){return exp2(-x*x);}
vec3 space(vec3 n){
    // Two opposite stereographic charts. Neither pole nor a longitude seam is visible.
    vec2 a=n.xy/(1.14+n.z), b=n.zy/(1.14-n.x);
    vec3 col=vec3(.011,.017,.038);
    float band=gaussian(dot(n,vec3(.3,.86,-.36))*3.);
    if(Detail<.5){
        vec2 uv=vec2(atan(n.z,n.x)*.15915494+.5,acos(clamp(n.y,-1.,1.))*.31830989);
        return col+band*vec3(.029,.024,.057)+texture(StarChart,uv).rgb;
    }
    vec2 m=n.xy*5.+n.z*vec2(.7,2.5);
    float neb=mist(m)*.62+mist(m*3.6)*.38;
    if(Detail>1.) neb+=mist(m*13.)*.17+mist(m*43.)*.07;
    col+=band*neb*neb*vec3(.113,.107,.183);
    if(n.z>-.64) col+=stars(a,178.)*smoothstep(-.64,-.28,n.z);
    if(n.z<-.28) col+=stars(n.xy/(1.14-n.z),178.)*(1.-smoothstep(-.64,-.28,n.z));
    if(Detail>.5) col+=stars(b,326.)*(1.-smoothstep(.30,.80,n.x))*.47;
    return col;
}

// Black background emission map. Use the measured centre and photon radius
// rather than the centre of the image. This keeps the shadow opaque over stars.
vec3 accretion(vec3 sky, vec2 p) {
    vec2 uv = (vec2(870.5,439.) + vec2(248.,-246.)*p) / vec2(1774.,887.);
    vec2 edge = abs(uv-.5);
    if (max(edge.x,edge.y)>=.5) return sky;
    vec3 disk = textureLod(BlackHole,uv,0.).rgb;
    disk *= 1.-smoothstep(.462,.499,max(edge.x,edge.y));
    float r2 = dot(p,p);
    float intensity = disk.g;
    if (intensity>.04 && intensity<.99) {
        // Keep the photon line and the silhouette fixed. Vary only the light
        // running along the filaments. The clock wraps on whole cycles.
        float h = dot(p,vec2(-.296,.955))+.161;
        float x = dot(p,vec2(.955,.296));
        float wave = sin(5.8*x + 3.*intensity - Phase*.78539816);
        if (Detail>.5) {
            float arc = sin(7.4*x - 3.7*intensity + Phase*1.04719755);
            wave = mix(wave,arc,smoothstep(.17,.52,abs(h)));
        }
        float gain = smoothstep(.04,.20,intensity)*smoothstep(.015,.08,abs(r2-1.));
        disk += disk*(1.-disk)*wave*vec3(.27,.33,.4)*gain;
    }
    float visible = smoothstep(.995,1.026,r2);
    return disk + sky*visible*(1.-smoothstep(.06,.86,intensity));
}

// Independent cutout. The thin rear rail is behind the accretion disk;
// the broken near span occludes both the photon line and the disk.
vec4 orbitalRing(vec2 p) {
    vec2 uv = vec2(.51,.50) + p*vec2(.125,-.25);
    if (any(greaterThanEqual(abs(uv-.5),vec2(.5)))) return vec4(0.);
    vec4 ring = textureLod(OrbitalRing,uv,0.);
    vec3 metal = ring.rgb*.61;
    if (Detail>.5 && ring.a>.1 && ring.g>ring.r+.1) {
        float pulse = .65+.24*sin(Phase*.67020643+uv.x*23.);
        metal = ring.rgb*pulse;
    }
    return vec4(metal,ring.a);
}

void main() {
    vec3 n=normalize(direction);
    vec3 col=space(n);
    float z=dot(n,vec3(0.,.415,.9098));
    if (z>.63) {
        vec2 p=vec2(-n.x,dot(n,vec3(0.,.9098,-.415))) * (3.78/z);
        vec4 ring = orbitalRing(p);
        float nearSide = smoothstep(-.08,.08,p.y-.27*p.x);
        col=mix(col,ring.rgb,ring.a*(1.-nearSide));
        col=accretion(col,p);
        col=mix(col,ring.rgb,ring.a*nearSide);
    }
    col=mix(col,vec3(.088,.084,.131),1.-smoothstep(-.19,.07,n.y));
    fragColor=vec4(col,1.);
}
