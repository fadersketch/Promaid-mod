#version 150

in vec3 Position;
in vec4 Color;
in vec2 UV0;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
out vec4 tint;
out vec2 uv;
out vec3 viewPos;

void main() {
    vec4 view = ModelViewMat * vec4(Position,1.0);
    gl_Position = ProjMat * view;
    viewPos = view.xyz;
    tint = Color;
    uv = UV0;
}
