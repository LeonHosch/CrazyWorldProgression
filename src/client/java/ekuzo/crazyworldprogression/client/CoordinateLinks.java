package ekuzo.crazyworldprogression.client;

import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Coordinates in chat that start the guide. The map's "Copy coordinates" puts a position on the clipboard as
 * {@code [x, y, z]} (or {@code [x, y, z, dimension]} outside the overworld); wherever such text shows up in chat, from
 * anyone, it becomes a link that runs {@code /cwpnavigate} to that point. Only that exact bracketed form is linked, so
 * ordinary numbers stay plain text.
 */
public final class CoordinateLinks {
    private static final Identifier OVERWORLD = Identifier.withDefaultNamespace("overworld");
    static final Pattern COORDINATES = Pattern.compile(
            "\\[(-?\\d{1,8}), (-?\\d{1,4}), (-?\\d{1,8})(?:, ([a-z0-9_.-]+:[a-z0-9_./-]+))?]");

    private CoordinateLinks() { }

    static void initialize() {
        ClientReceiveMessageEvents.MODIFY_GAME.register((message, overlay) -> overlay ? message : decorate(message));
        // Player chat cannot be changed on its way in: a message with coordinates is shown as a decorated copy instead.
        ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, type, received) -> {
            if (!COORDINATES.matcher(message.getString()).find()) return true;
            Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(decorate(message));
            return false;
        });
    }

    /** The text "Copy coordinates" puts on the clipboard. */
    public static String format(Identifier dimension, int x, int y, int z) {
        return "[" + x + ", " + y + ", " + z + (OVERWORLD.equals(dimension) ? "" : ", " + dimension) + "]";
    }

    public static void copy(Identifier dimension, int x, int y, int z) {
        Minecraft.getInstance().keyboardHandler.setClipboard(format(dimension, x, y, z));
    }

    /** The message with every coordinate text turned into a link; the message itself if it has none. */
    static Component decorate(Component message) {
        if (!COORDINATES.matcher(message.getString()).find()) return message;
        MutableComponent out = Component.empty();
        message.visit((style, text) -> {
            Matcher matcher = COORDINATES.matcher(text);
            int last = 0;
            while (matcher.find()) {
                if (matcher.start() > last) out.append(Component.literal(text.substring(last, matcher.start())).setStyle(style));
                out.append(link(matcher, style));
                last = matcher.end();
            }
            if (last < text.length()) out.append(Component.literal(text.substring(last)).setStyle(style));
            return Optional.empty();
        }, Style.EMPTY);
        return out;
    }

    private static Component link(Matcher matcher, Style style) {
        String dimension = matcher.group(4) == null ? OVERWORLD.toString() : matcher.group(4);
        String command = "/cwpnavigate " + dimension + " " + matcher.group(1) + ".5 " + matcher.group(2) + " " + matcher.group(3) + ".5";
        return Component.literal(matcher.group()).setStyle(style.withColor(0x55FFFF).withUnderlined(true)
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Navigate here"))));
    }
}
