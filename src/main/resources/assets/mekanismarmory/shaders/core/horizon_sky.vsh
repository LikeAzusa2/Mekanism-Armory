#version 150
in vec3 Position;
uniform mat4 InverseView;
out vec3 direction;
void main(){
    gl_Position=vec4(Position,1.);
    direction=(InverseView*vec4(Position.xy,.5,1.)).xyz;
}
