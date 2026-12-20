package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.client.style.UiText;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * The menu's overview: one tile per part of the game (icon, name, what it holds and its key), the same parts as the
 * menu bar. Opened with the menu key (N) and from the pause menu.
 */
public final class CwpMenuScreen extends MenuScreen {
    private static final int GAP = 6, PADDING = 12;
    private int left, top, windowWidth, windowHeight, columns, tileWidth, tileHeight;

    public CwpMenuScreen(Screen parent) {
        super(MenuTabs.menuTitle(), parent);
    }

    @Override
    protected String tabId() { return "overview"; }

    private List<MenuTabs.Tab> tiles() {
        return MenuTabs.tabs().stream().filter(tab -> !tab.id().equals("overview")).toList();
    }

    @Override
    protected void init() {
        // The menu's standard window; the tiles share its room.
        windowWidth = menuWidth();
        windowHeight = menuHeight();
        columns = windowWidth >= 360 ? 3 : 2;
        tileWidth = (windowWidth - PADDING * 2 - GAP * (columns - 1)) / columns;
        int rows = (tiles().size() + columns - 1) / columns;
        tileHeight = Math.max(40, Math.min(70, (windowHeight - PADDING * 2 - GAP * (rows - 1)) / Math.max(1, rows)));
        left = menuLeft();
        top = menuTop();
    }

    private int[] tile(int index) {
        int column = index % columns, row = index / columns;
        return new int[] {left + PADDING + column * (tileWidth + GAP), top + PADDING + row * (tileHeight + GAP), tileWidth, tileHeight};
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        PanelStyle style = PanelStyle.get();
        shell(graphics, left, top, windowWidth, windowHeight);
        List<MenuTabs.Tab> tiles = tiles();
        int bottom = top + windowHeight - PADDING + 1;
        for (int index = 0; index < tiles.size(); index++) {
            MenuTabs.Tab tab = tiles.get(index);
            int[] box = tile(index);
            if (box[1] + box[3] > bottom) break;
            boolean hovered = mouseX >= box[0] && mouseX < box[0] + box[2] && mouseY >= box[1] && mouseY < box[1] + box[3];
            graphics.fill(box[0], box[1], box[0] + box[2], box[1] + box[3], hovered ? style.selection() : style.hover());
            graphics.outline(box[0], box[1], box[2], box[3], hovered ? style.accent() : style.rule());
            graphics.item(tab.icon(), box[0] + 6, box[1] + 6);
            String key = tab.keyName();
            int keyWidth = 0;
            if (!key.isEmpty()) {
                String shown = UiText.fit(font, key, 40);
                keyWidth = Math.max(11, font.width(shown) + 6);
                style.keyCap(graphics, font, shown, box[0] + box[2] - keyWidth - 5, box[1] + 6);
            }
            UiText.line(graphics, font, tab.label(), box[0] + 26, box[1] + 10, box[2] - 34 - keyWidth, style.title());
            UiText.paragraph(graphics, font, tab.hint(), box[0] + 6, box[1] + 27, box[2] - 12, Math.max(1, (box[3] - 30) / 10), style.muted());
        }
        PanelStyle.styling(true);
        try {
            super.extractRenderState(graphics, mouseX, mouseY, delta);
        } finally {
            PanelStyle.styling(false);
        }
        extractMenuBar(graphics, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0) {
            List<MenuTabs.Tab> tiles = tiles();
            for (int index = 0; index < tiles.size(); index++) {
                int[] box = tile(index);
                if (box[1] + box[3] > top + windowHeight - PADDING + 1) break;
                if (event.x() >= box[0] && event.x() < box[0] + box[2] && event.y() >= box[1] && event.y() < box[1] + box[3]) {
                    MenuTabs.open(tiles.get(index), parent);
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }
}
