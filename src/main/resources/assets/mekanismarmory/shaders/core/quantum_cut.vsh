#version 150

#moj_import <fog.glsl>

in vec3 Position;
in vec2 UV0;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;

out vec2 vCut;
out float vDistance;

void main() {
    // The cut mesh carries stable planar UVs in blocks, so the fissures stay locked to the slice.
    vCut = UV0;
    vDistance = fog_distance(Position, FogShape);
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
