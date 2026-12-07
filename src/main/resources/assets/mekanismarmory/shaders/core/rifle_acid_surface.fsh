#version 150

#moj_import <fog.glsl>

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

in float vertexDistance;
in vec4 vertexColor;
in vec4 lightMapColor;
in vec4 overlayColor;
in vec2 texCoord0;

out vec4 fragColor;

void main() {
    // Keep the current skin/armor cutouts, without tinting the liquid by its underlying pigment.
    float surfaceAlpha = texture(Sampler0, texCoord0).a;
    if (surfaceAlpha < 0.1) {
        discard;
    }
    vec4 color = vertexColor * ColorModulator;
    color.a *= surfaceAlpha;
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
    color *= lightMapColor;
    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);
}
