#version 150
in vec3 Position;
in vec2 UV0;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float GameTime;
out vec3 eyeRay;
out vec2 uv;
flat out int style;
flat out vec3 center;
flat out vec4 control;
flat out vec2 spin;

const float PI = 3.141592654;
// 9.775 blocks across a 17-block opening. Keep the disk full-sized at the
// generator's minimum operating load (0.35); only ignition and shutdown scale it.
float photosphereRadius(float ignition, float load) {
    return 4.8875 * smoothstep(.45, 1., ignition) * smoothstep(0., .35, load);
}

// Direction and footprint of each bipolar active region, in the generator's local axes.
const vec4 POLES[7] = vec4[7](
    vec4(-.56, .82,-.11,.25), vec4(.94, .32,-.16,.19), vec4(-.34,-.94,-.05,.16),
    vec4(.74,-.64,.24,.22), vec4(.17,.69,-.70,.21), vec4(-.83,-.34,.45,.17),
    vec4(.35,.38,.86,.24));

vec3 prominence(int index, bool rotated, float radius, float clock) {
    vec4 pole = POLES[index];
    vec3 n = normalize(pole.xyz);
    if (rotated) n = vec3(-n.z,n.y,n.x);
    vec3 east = normalize(cross(n,vec3(0.,1.,0.)));
    vec3 north = cross(east,n);
    float tilt = float(index)*2.72 + .21;
    vec3 axis = north*cos(tilt) + east*sin(tilt);
    vec3 twist = cross(n,axis);
    // Stagger one short release per region in a 15-second period.
    float t = fract(clock + float(index)*.381966);
    float burst = smoothstep(.12,.147,t) * (1.-smoothstep(.147,.253,t));
    float phase = t*2.*PI;
    float span = pole.w;
    float height = .53*span*(1.2+.41*sin(phase)+.54*burst);
    float visibility = 1.-smoothstep(34.,54.,length(center));
    control = vec4(control.x*visibility*smoothstep(.6,.92,control.y),radius,burst,t);
    if (style == 21) {
        // A small patch of ejected plasma at the trailing foot. Collapse dormant quads.
        vec3 source = normalize(n - span*axis);
        vec3 view = normalize(center + radius*source);
        control.x *= 1.-smoothstep(.0,.32,dot(view,source));
        vec3 right = cross(view,source);
        right *= inversesqrt(max(.001,dot(right,right)));
        vec3 up = cross(right,view);
        return center + radius*(source*1.02 + (.21*burst)*(right*uv.x + up*uv.y));
    }
    float a = PI*uv.x;
    float arch = sin(a);
    vec3 foot = n*.938 - axis*(span*cos(a));
    vec3 lift = n*height + twist*(.093*sin(phase+a)+.07*cos(phase*2.));
    vec3 spine = foot + arch*lift;
    vec3 direction = axis*(span*arch) + lift*cos(a);
    vec3 side = cross(direction,center + radius*spine);
    side *= inversesqrt(max(.00001,dot(side,side)));
    return center + radius*(spine + side*uv.y*(.043+.019*burst));
}

void main() {
    style = int(round(Color.r * 255.));
    int id = int(round(Color.a * 255.));
    bool sphere = style == 19 || style == 22;
    float level = sphere ? UV0.y : Color.g;
    float ignition = sphere ? UV0.x : Color.b;
    vec3 p = Position;
    center = vec3(0.);
    uv = UV0;
    float clock = fract(GameTime * 80.);
    control = vec4(level, ignition, float(id), clock);
    spin = vec2(1.,0.);
    if (style == 17) {
        // Expand the line in the screen-facing transverse direction. Endpoints stay in world space.
        float angle = float(id & 7) * .7853981634;
        vec3 axis = id >= 128 ? vec3(0.,-cos(angle),sin(angle)) : vec3(sin(angle),-cos(angle),0.);
        vec3 side = cross(axis, p);
        p += UV0.y * .24 * side * inversesqrt(max(.0001, dot(side,side)));
        control.z = float(id & 7);
    } else if (sphere) {
        float angle = GameTime * 16. * PI;
        spin = vec2(cos(angle),sin(angle));
        vec3 signs = vec3(float(id & 1),float((id >> 1) & 1),float((id >> 2) & 1)) * 2. - 1.;
        center = Position - signs * 4.;
        float radius = photosphereRadius(ignition, level);
        control.z = radius; // The analytic intersection uses exactly the same radius as the hull.
        p = center + signs * (radius * (style == 19 ? 1.01 : 1.29) + .01);
    } else if (style == 20 || style == 21) {
        center = Position;
        float radius = photosphereRadius(ignition, level);
        p = prominence(id & 7, id >= 128, radius, clock);
    }
    eyeRay = p;
    gl_Position = ProjMat * ModelViewMat * vec4(p,1.);
}
