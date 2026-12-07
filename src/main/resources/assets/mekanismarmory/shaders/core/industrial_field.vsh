#version 150
#moj_import <fog.glsl>
in vec3 Position;
in vec4 Color;
in vec2 UV0;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;
out vec2 fieldUV;
out vec4 fieldColor;
out vec3 viewPosition;
out float vertexDistance;
void main() {
    vec4 view = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * view;
    viewPosition = view.xyz;
    vertexDistance = fog_distance(Position, FogShape);
    fieldUV = UV0;
    fieldColor = Color;
}

