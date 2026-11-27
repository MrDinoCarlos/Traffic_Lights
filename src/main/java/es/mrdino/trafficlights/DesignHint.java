package es.mrdino.trafficlights;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;

final class DesignHint {
    private static final Key FONT = Key.key("traffic_lights:design_panel");
    private static final TextColor PANEL_MARKER = TextColor.color(0x01c8db);
    private static final Component SPANISH = panel("\ue110");
    private static final Component SPANISH_ARM = panel("\ue111");
    private static final Component ENGLISH = panel("\ue112");
    private static final Component ENGLISH_ARM = panel("\ue113");
    private static final Component SPANISH_REMOVE = panel("\ue114");
    private static final Component ENGLISH_REMOVE = panel("\ue115");

    private DesignHint() {}

    static Component controls(boolean spanish, boolean arm) {
        if (spanish) return arm ? SPANISH_ARM : SPANISH;
        return arm ? ENGLISH_ARM : ENGLISH;
    }

    static Component removeHead(boolean spanish) {
        return spanish ? SPANISH_REMOVE : ENGLISH_REMOVE;
    }

    private static Component panel(String glyph) {
        // The pack's GUI text shader moves this marked glyph into the lower-right corner.
        return Component.text(glyph, PANEL_MARKER).font(FONT).shadowColor(ShadowColor.none());
    }
}
