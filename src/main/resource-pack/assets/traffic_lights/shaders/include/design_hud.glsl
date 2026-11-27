// Select the single design-help glyph without changing other GUI text.
bool isDesignHud(vec3 color) {
    return all(equal(ivec3(round(color * 255.0)), ivec3(1, 200, 219)));
}

vec2 designHudPosition(mat4 projection, vec4 clip) {
    vec2 screen = 2.0 / vec2(projection[0][0], -projection[1][1]);
    // The action-bar glyph starts at the horizontal center minus half its width
    // and at screen height minus 72 before applying the font's 72-pixel ascent.
    // Identify the corners from their GUI coordinates, independently of draw batching.
    vec2 original = (clip.xy / clip.w * vec2(0.5, -0.5) + 0.5) * screen;
    vec2 corner = step(vec2(screen.x * 0.5, screen.y - 104.0), original);
    float bottom = screen.x < 446.0 ? 40.0 : 8.0;
    vec2 point = screen - vec2(8.0, bottom) - vec2(120.0, 72.0) * (vec2(1.0) - corner);
    return (point / screen * vec2(2.0, -2.0) + vec2(-1.0, 1.0)) * clip.w;
}
