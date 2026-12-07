package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.portals.WorkshopQuickEdit;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Quick edit for the selected workshop helpers (G): each selected script step as its source line, editable in place,
 * plus renaming all of them at once (with {@code #} as their number) and an option to rename their quoted uses.
 */
public final class WorkshopQuickEditScreen extends Screen {
    private static final String KEY = "screen.crazy-world-progression.workshop.quick.";
    private static final int ROW = 34, MAX_TEXT = 2000;
    private final List<WorkshopQuickEdit.Entry> entries;
    private final List<String> texts = new ArrayList<>();
    private String rename;
    private boolean references = true;
    private int page;

    public WorkshopQuickEditScreen(List<WorkshopQuickEdit.Entry> entries) {
        super(Component.translatable(KEY + "title", entries.size()));
        this.entries = entries;
        for (WorkshopQuickEdit.Entry entry : entries) texts.add(entry.text());
        String first = entries.isEmpty() ? null : WorkshopQuickEdit.nameOf(entries.getFirst().text());
        rename = first == null ? "" : entries.size() > 1 ? first + "_#" : first;
    }

    private int boxWidth() { return Math.min(620, width - 40); }

    private int perPage() { return Math.max(1, (height - 130) / ROW); }

    @Override
    protected void init() {
        int left = width / 2 - boxWidth() / 2, y = 30;
        int pages = Math.max(1, (entries.size() + perPage() - 1) / perPage());
        page = Math.min(page, pages - 1);
        EditBox renameBox = new EditBox(font, left, y, boxWidth() - 216, 20, Component.translatable(KEY + "rename"));
        renameBox.setMaxLength(64);
        renameBox.setValue(rename);
        renameBox.setResponder(value -> rename = value);
        renameBox.setTooltip(Tooltip.create(Component.translatable(KEY + "rename.tooltip")));
        addRenderableWidget(renameBox);
        addRenderableWidget(Button.builder(Component.translatable(KEY + "apply"), ignored -> {
            for (int index = 0; index < texts.size(); index++)
                texts.set(index, WorkshopQuickEdit.withName(texts.get(index), WorkshopQuickEdit.numbered(rename, index)));
            rebuildWidgets();
        }).bounds(left + boxWidth() - 210, y, 60, 20).build());
        Button refs = Button.builder(referencesLabel(), button -> {
            references = !references;
            button.setMessage(referencesLabel());
        }).bounds(left + boxWidth() - 146, y, 146, 20).build();
        refs.setTooltip(Tooltip.create(Component.translatable(KEY + "references.tooltip")));
        addRenderableWidget(refs);
        y += 34;
        for (int index = page * perPage(); index < Math.min(entries.size(), (page + 1) * perPage()); index++) {
            int row = index;
            EditBox box = new EditBox(font, left, y + 11, boxWidth(), 18, Component.literal(entries.get(index).ref()));
            box.setMaxLength(MAX_TEXT);
            box.setValue(texts.get(index));
            box.moveCursorToStart(false);
            box.setResponder(value -> texts.set(row, value));
            addRenderableWidget(box);
            y += ROW;
        }
        int bottom = height - 28, quarter = (boxWidth() - 12) / 4;
        Button previous = Button.builder(Component.literal("<"), ignored -> { page--; rebuildWidgets(); })
                .bounds(left, bottom, quarter, 20).build();
        previous.active = page > 0;
        addRenderableWidget(previous);
        addRenderableWidget(Button.builder(Component.translatable(KEY + "save"), ignored -> save())
                .bounds(left + quarter + 4, bottom, quarter, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), ignored -> onClose())
                .bounds(left + 2 * (quarter + 4), bottom, quarter, 20).build());
        Button next = Button.builder(Component.literal(">"), ignored -> { page++; rebuildWidgets(); })
                .bounds(left + 3 * (quarter + 4), bottom, quarter, 20).build();
        next.active = page < pages - 1;
        addRenderableWidget(next);
    }

    private Component referencesLabel() {
        return Component.translatable(KEY + (references ? "references.on" : "references.off"));
    }

    private void save() {
        List<WorkshopQuickEdit.Entry> changed = new ArrayList<>();
        for (int index = 0; index < entries.size(); index++) {
            WorkshopQuickEdit.Entry entry = entries.get(index);
            String text = texts.get(index).strip();
            if (!text.equals(entry.original()))
                changed.add(new WorkshopQuickEdit.Entry(entry.ref(), entry.script(), entry.line(), entry.original(), text));
        }
        if (!changed.isEmpty())
            CwpClientPayloads.send(new WorkshopQuickEdit.SavePayload(WorkshopQuickEdit.encode(changed), references));
        onClose();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int left = width / 2 - boxWidth() / 2;
        graphics.centeredText(font, title, width / 2, 10, 0xFFFFFFFF);
        graphics.text(font, Component.translatable(KEY + "rename"), left, 21, 0xFFA0A0A0, false);
        int y = 64;
        for (int index = page * perPage(); index < Math.min(entries.size(), (page + 1) * perPage()); index++) {
            WorkshopQuickEdit.Entry entry = entries.get(index);
            boolean edited = !texts.get(index).strip().equals(entry.original());
            graphics.text(font, Component.literal(entry.ref() + "  ·  line " + (entry.line() + 1) + (edited ? "  *" : "")),
                    left, y, edited ? 0xFFFFD27C : 0xFF9CA3AF, false);
            y += ROW;
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
