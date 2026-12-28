#version 150
in vec3 Position;
out vec2 point;
void main(){
    gl_Position=vec4(Position,1.);
    point=Position.xy;
}
