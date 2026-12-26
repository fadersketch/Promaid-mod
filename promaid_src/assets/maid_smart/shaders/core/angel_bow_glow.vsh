#version 150

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec4 tint;
out vec2 texCoord;
out vec2 overlayCoord;
out vec2 lightCoord;
out vec3 normalOut;

void main() {
    vec4 view = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * view;
    tint = Color;
    texCoord = UV0;
    overlayCoord = vec2(UV1);
    lightCoord = vec2(UV2);
    normalOut = Normal;
}
