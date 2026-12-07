package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.portals.WorkshopHelpers;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Which scripts or encounters of the workshop show their helpers, for this designer only. Each row toggles one; its
 * "Only" button hides all the others.
 */
public final class WorkshopHelperFilterScreen extends Screen {
    private static final String KEY = "screen.crazy-world-progression.workshop.";
    private static final int WIDTH = 300, ROW = 22, PAGE = 10;
    private final Screen parent;
    /** "scripts" or "encounters". */
    private final String kind;
    private int page;

    public WorkshopHelperFilterScreen(Screen parent, String kind) {
        super(Component.translatable(KEY + "filter." + kind));
        this.parent = parent;
        this.kind = kind;
    }

    private List<String> values() {
        return kind.equals("scripts") ? WorkshopHelperClient.scripts() : WorkshopHelperClient.encounters();
    }

    private int top() { return Math.max(32, height / 2 - (PAGE + 3) * ROW / 2); }

    @Override
    protected void init() {
        List<String> values = values();
        int pages = Math.max(1, (values.size() + PAGE - 1) / PAGE);
        page = Math.min(page, pages - 1);
        int left = width / 2 - WIDTH / 2, y = top();
        int only = 50;
        for (int index = page * PAGE; index < Math.min(values.size(), (page + 1) * PAGE); index++) {
            String value = values.get(index);
            addRenderableWidget(Button.builder(label(value), button -> {
                WorkshopHelperClient.setFilterShown(kind, value, !WorkshopHelperClient.filterShown(kind, value));
                button.setMessage(label(value));
            }).bounds(left, y, WIDTH - only - 4, 20).build());
            Button alone = Button.builder(Component.translatable(KEY + "filter.only"), ignored -> {
                WorkshopHelperClient.showOnly(kind, value);
                rebuildWidgets();
            }).bounds(left + WIDTH - only, y, only, 20).build();
            alone.setTooltip(Tooltip.create(Component.translatable(KEY + "filter.only.tooltip")));
            addRenderableWidget(alone);
            y += ROW;
        }
        y = top() + PAGE * ROW + 6;
        int quarter = (WIDTH - 12) / 4;
        Button previous = Button.builder(Component.literal("<"), ignored -> { page--; rebuildWidgets(); })
                .bounds(left, y, quarter, 20).build();
        previous.active = page > 0;
        addRenderableWidget(previous);
        addRenderableWidget(Button.builder(Component.translatable(KEY + "all"), ignored -> {
            WorkshopHelperClient.showOnly(kind, null);
            rebuildWidgets();
        }).bounds(left + quarter + 4, y, quarter, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), ignored -> onClose())
                .bounds(left + 2 * (quarter + 4), y, quarter, 20).build());
        Button next = Button.builder(Component.literal(">"), ignored -> { page++; rebuildWidgets(); })
                .bounds(left + 3 * (quarter + 4), y, quarter, 20).build();
        next.active = page < pages - 1;
        addRenderableWidget(next);
    }

    private Component label(String value) {
        long count = WorkshopHelperClient.helpers().stream().filter(helper -> !helper.script().isEmpty()
                && (kind.equals("scripts") ? helper.script()
                : helper.encounter().isEmpty() ? WorkshopHelpers.OUTSIDE : helper.encounter()).equals(value)).count();
        Component name = kind.equals("encounters") && value.equals(WorkshopHelpers.OUTSIDE)
                ? Component.translatable(KEY + "filter.outside") : Component.literal(value);
        return Component.empty().append(name).append(" (" + count + "): ")
                .append(Component.translatable(WorkshopHelperClient.filterShown(kind, value) ? "options.on" : "options.off"));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, top() - 22, 0xFFFFFFFF);
        graphics.centeredText(font, Component.translatable(KEY + "filter.hint"), width / 2, top() - 11, 0xFFA8B0C0);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }
}
