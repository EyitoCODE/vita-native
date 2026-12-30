#version 450
// The fixed-function stencil test admits only fragments with this bit set.
layout(set = 3, binding = 0, std140) uniform Weight { float value; } bitWeight;
layout(location = 0) out vec4 color;
void main() {
    color = vec4(bitWeight.value, 0.0, 0.0, 0.0);
}
