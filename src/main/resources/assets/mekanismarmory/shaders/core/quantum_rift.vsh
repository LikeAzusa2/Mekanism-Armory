#version 150

// Quantum Judgment world rift, vertex stage.
// Position / Color / UV0 only; the fragment stage builds the whole appearance procedurally, so the
// pipeline declares no sampler at all. UV0.x is the 0..1 position along the slit and UV0.y is the
// 0..1 position across it (0.5 = centre line), written by the geometry of QuantumRiftRenderer.
// Fog is evaluated here exactly like the vanilla particle/programmatic shaders.

#moj_import <fog.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;

out vec2 vRift;
out vec4 vColor;
out float vDistance;

void main() {
    vRift = UV0;
    vColor = Color;
    vDistance = fog_distance(Position, FogShape);
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
}
