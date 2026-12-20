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
 * ordinary numbers stay plain text. JourneyMap's own waypoint links in chat ("Waypoint Shared: ...", which would make a
 * JourneyMap waypoint) are turned into the same guide links.
 */
public final class CoordinateLinks {
    private static final Identifier OVERWORLD = Identifier.withDefaultNamespace("overworld");
    private static final Pattern JM_X = Pattern.compile("\\bx\\s*:\\s*(-?\\d+)"), JM_Y = Pattern.compile("\\by\\s*:\\s*(-?\\d+)"),
            JM_Z = Pattern.compile("\\bz\\s*:\\s*(-?\\d+)"),
            JM_DIMENSION = Pattern.compile("\\bdim(?:ension)?\\s*:\\s*[\"'`]?([a-z0-9_.-]+:[a-z0-9_./-]+)");
    /** "[x, y, z]" or "[x, y, z, dimension]", optionally named: "[Name: x, y, z]" (a shared saved place). */
    static final Pattern COORDINATES = Pattern.compile(
            "\\[(?:([^\\[\\]:\\n]{1,32}): )?(-?\\d{1,8}), (-?\\d{1,4}), (-?\\d{1,8})(?:, ([a-z0-9_.-]+:[a-z0-9_./-]+))?]");

    private CoordinateLinks() { }

    static void initialize() {
        ClientReceiveMessageEvents.MODIFY_GAME.register((message, overlay) -> overlay ? message : decorate(message));
        // Player chat cannot be changed on its way in: a message with coordinates is shown as a decorated copy instead.
        ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signed, sender, type, received) -> {
            if (!linkable(message)) return true;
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
        if (!linkable(message)) return message;
        MutableComponent out = Component.empty();
        message.visit((original, text) -> {
            Style style = original;
            String guide = journeyMapGuide(original);
            if (guide != null) style = original.withClickEvent(new ClickEvent.RunCommand(guide))
                    .withHoverEvent(new HoverEvent.ShowText(Component.translatable("chat.crazy-world-progression.waypoint.navigate")));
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

    private static boolean linkable(Component message) {
        if (COORDINATES.matcher(message.getString()).find()) return true;
        return message.visit((style, text) -> journeyMapGuide(style) != null ? Optional.of(Boolean.TRUE) : Optional.empty(),
                Style.EMPTY).isPresent();
    }

    /** For a JourneyMap waypoint link (a command naming x and z): the /cwpnavigate command to the same point, else null. */
    private static String journeyMapGuide(Style style) {
        if (!(style.getClickEvent() instanceof ClickEvent.RunCommand(String command))) return null;
        if (command.startsWith("/cwpnavigate")) return null;
        Matcher x = JM_X.matcher(command), z = JM_Z.matcher(command);
        if (!x.find() || !z.find()) return null;
        Matcher y = JM_Y.matcher(command), dimension = JM_DIMENSION.matcher(command);
        return "/cwpnavigate " + (dimension.find() ? dimension.group(1) : OVERWORLD.toString()) + " " + x.group(1) + ".5 "
                + (y.find() ? y.group(1) : "64") + " " + z.group(1) + ".5";
    }

    /**
     * The link for one match. A named place shows only its name in chat ("⌖ Mine"); its coordinates are in the hover
     * text. Plain coordinates show as they are.
     */
    private static Component link(Matcher matcher, Style style) {
        String name = matcher.group(1) == null ? null : matcher.group(1).strip();
        String dimension = matcher.group(5) == null ? OVERWORLD.toString() : matcher.group(5);
        String command = "/cwpnavigate " + dimension + " " + matcher.group(2) + ".5 " + matcher.group(3) + " " + matcher.group(4) + ".5";
        String coordinates = matcher.group(2) + ", " + matcher.group(3) + ", " + matcher.group(4)
                + (matcher.group(5) == null ? "" : " (" + matcher.group(5) + ")");
        Component hover = name == null || name.isEmpty()
                ? Component.translatable("chat.crazy-world-progression.waypoint.navigate")
                : Component.translatable("chat.crazy-world-progression.waypoint.named", name, coordinates);
        String shown = name == null || name.isEmpty() ? matcher.group() : "⌖ " + name;
        return Component.literal(shown).setStyle(style.withColor(0x55FFFF).withUnderlined(true)
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(hover)));
    }
}
