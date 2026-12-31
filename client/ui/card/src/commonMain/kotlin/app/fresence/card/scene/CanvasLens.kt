package app.fresence.card.scene

/**
 * Refraction and dispersion of a rounded pane, for the `main` of each graphics stack.
 *
 * After RoundedRectRefractionWithDispersionShaderString of https://github.com/Kyant0/AndroidLiquidGlass,
 * Copyright 2025 Kyant, licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
 * Changed: one radius for all corners, three colour samples, the shift and the spread are functions of their own.
 */
internal const val LENS_FORMULAS = """
uniform shader content;
uniform float2 centre;
uniform float2 halfSize;
uniform float radius;
uniform float depth;
uniform float bend;
uniform float dispersion;

float distanceTo(float2 p, float r) {
    float2 q = abs(p) - (halfSize - float2(r));
    return length(max(q, 0.0)) - r + min(max(q.x, q.y), 0.0);
}

float2 normalAt(float2 p, float r) {
    float2 q = abs(p) - (halfSize - float2(r));
    if (q.x > 0.0 || q.y > 0.0) return sign(p) * normalize(max(q, 0.0));
    float along = step(q.y, q.x);
    return sign(p) * float2(along, 1.0 - along);
}

float2 shiftAt(float2 p) {
    float inside = -min(distanceTo(p, radius), 0.0);
    if (inside >= depth) return float2(0.0);
    float x = 1.0 - inside / depth;
    return -bend * (1.0 - sqrt(max(1.0 - x * x, 0.0))) * normalAt(p, min(radius * 1.5, min(halfSize.x, halfSize.y)));
}

float2 spreadAt(float2 p, float2 shift) {
    return shift * dispersion * (p.x * p.y) / (halfSize.x * halfSize.y);
}

half4 sampled(float2 at, float2 spread) {
    half4 green = content.eval(at);
    return half4(content.eval(at + spread).r, green.g, content.eval(at - spread).b, green.a);
}
"""
