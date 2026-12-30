#version 440

// Built by hand into the file the module loads:
// /usr/lib/qt6/bin/qsb --glsl "100 es,120,150" --hlsl 50 --msl 12 -o goo.frag.qsb goo.frag

layout(location = 0) in vec2 qt_TexCoord0;
layout(location = 0) out vec4 fragColor;

layout(std140, binding = 0) uniform buf {
    mat4 qt_Matrix;
    float qt_Opacity;
    float pad;
    vec2 span;
    float blend;
    float level;
    float wave;
    float phase;
    float inset;
    vec4 fill;
    vec4 fill2;
    mat4 blobs0;
    mat4 blobs1;
    mat4 blobs2;
    mat4 blobs3;
};

// The same steps as gooDistance() of scene.mjs.
float join(float d, vec2 p, vec4 blob) {
    if (blob.z <= 0.3)
        return d;
    float c = distance(p, blob.xy) - blob.z;
    float h = clamp(0.5 + 0.5 * (d - c) / blend, 0.0, 1.0);
    return mix(d, c, h) - blend * h * (1.0 - h);
}

void main() {
    vec2 p = qt_TexCoord0 * span - pad;
    float d = level + wave * sin(p.x * 0.045 + phase) - p.y;
    for (int i = 0; i < 4; i++) d = join(d, p, blobs0[i]);
    for (int i = 0; i < 4; i++) d = join(d, p, blobs1[i]);
    for (int i = 0; i < 4; i++) d = join(d, p, blobs2[i]);
    for (int i = 0; i < 4; i++) d = join(d, p, blobs3[i]);
    float pixel = max(length(vec2(dFdx(d), dFdy(d))), 0.0001);
    vec4 under = fill * clamp(0.5 - d / pixel, 0.0, 1.0) * qt_Opacity;
    vec4 over = fill2 * clamp(0.5 - (d + inset) / pixel, 0.0, 1.0) * qt_Opacity;
    fragColor = over + under * (1.0 - over.a);
}
