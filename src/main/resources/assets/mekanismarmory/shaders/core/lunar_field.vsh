#version 150
in vec3 Position;
in vec2 UV0;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec3 eyeRay;
flat out vec3 axis;
flat out vec3 rightAxis;
flat out vec3 upAxis;
flat out vec4 params;
flat out vec4 diskView;
flat out float azimuth;
flat out float approach;

void main() {
    // LevelRenderer supplies camera-relative coordinates. Subtracting the local
    // hull point recovers the center without a per-instance shader uniform.
    vec3 center = Position - (round(Color.rgb * 255.) - 128.) * .125;
    float d = max(length(center), .001);
    axis = -center/d;
    vec3 side = vec3(axis.z, 0., -axis.x);
    rightAxis = dot(side,side) < 1e-8 ? vec3(1.,0.,0.) : normalize(side);
    upAxis = cross(axis, rightAxis);
    azimuth = atan(rightAxis.z,rightAxis.x);
    float charge = UV0.x;
    approach = Color.a;
    float radius = 2.67 * smoothstep(.12, .85, charge);
    params = vec4(d, UV0.y, radius, charge);
    // Give the thin disk a finite apparent thickness at grazing angles.
    float pitch = max(abs(axis.y), .035);
    diskView = vec4(pitch, sqrt(max(0.,1.-pitch*pitch)), axis.y < 0. ? -1. : 1.,
                    1.-smoothstep(30.,56.,d));
    eyeRay = Position;
    gl_Position = ProjMat * ModelViewMat * vec4(Position,1.);
}
