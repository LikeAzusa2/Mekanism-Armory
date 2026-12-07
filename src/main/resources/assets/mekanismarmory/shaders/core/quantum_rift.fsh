#version 150

// Quantum Judgment world rift, fragment stage.
// The geometry carries the whole profile: a tapered three layer slit whose advancing front is
// enhanced by at most 1.2 and whose opacities are already faded from the release clock. This stage
// only shapes the strip across its width and along its length, so the vertex and the colour-only
// fallback path in QuantumRiftRenderer share one silhouette, tint and clock.

#moj_import <fog.glsl>

uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;

in vec2 vRift;
in vec4 vColor;
in float vDistance;

out vec4 fragColor;

void main() {
    // 0 at the centre line, 1 at both edges.
    float across = clamp(abs(vRift.y - 0.5) * 2.0, 0.0, 1.0);
    float soft = 1.0 - across * across;
    // The start stays fainter than the advancing tip; the revealed span never retracts.
    float along = mix(0.65, 1.0, clamp(vRift.x, 0.0, 1.0));
    float alpha = vColor.a * soft * soft * along;
    fragColor = vec4(vColor.rgb, alpha) * linear_fog_fade(vDistance, FogStart, FogEnd) * ColorModulator;
}
