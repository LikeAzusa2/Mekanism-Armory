#version 150
#moj_import <fog.glsl>
in vec3 Position;
in vec2 UV0;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;
out vec2 seedUV;
out vec4 seedColor;
out vec3 viewPosition;
out float vertexDistance;
void main() {
    vec4 view = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * view;
    seedUV = UV0;
    seedColor = Color;
    viewPosition = view.xyz;
    vertexDistance = fog_distance(Position, FogShape);
}
