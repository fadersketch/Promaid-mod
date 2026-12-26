#version 150

uniform sampler2D Sampler0;

in vec4 tint;
in vec2 texCoord;
in vec2 overlayCoord;
in vec2 lightCoord;
in vec3 normalOut;
out vec4 fragColor;

void main() {
    vec4 tex = texture(Sampler0, texCoord);
    if (tex.a < 0.1) discard;
    float light = 0.90 + 0.10 * clamp(lightCoord.x / 240.0, 0.0, 1.0);
    float overlay = 1.0 - 0.03 * clamp(overlayCoord.x / 65535.0, 0.0, 1.0);
    float normalBias = dot(normalOut, vec3(0.0, 1.0, 0.0)) * 0.001;
    vec3 glow = mix(vec3(0.62, 0.86, 1.0), tex.rgb * 1.25, 0.35);
    glow = max(vec3(0.0), glow + normalBias);
    fragColor = vec4(glow * tint.rgb * light * overlay, tex.a * tint.a);
}
