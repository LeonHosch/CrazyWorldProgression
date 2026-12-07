package ekuzo.crazyworldprogression.portals;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.mobforge.MobForge;
import ekuzo.crazyworldprogression.mobforge.script.MobScriptCode;
import net.minecraft.ChatFormatting;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The quick edit menu for selected workshop helpers (G in move mode): each selected script step shows its source line,
 * which the designer edits directly. Renaming a step's {@code name} or {@code tag} can also rename the quoted uses of
 * the old name in the same script.
 */
public final class WorkshopQuickEdit {
    private static final Gson GSON = new Gson();
    private static final Type ENTRIES = new TypeToken<List<Entry>>() { }.getType();
    private static final Pattern NAME = Pattern.compile("\\b(name|tag)\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final int MAX_ENTRIES = 64, MAX_TEXT = 2000;

    private WorkshopQuickEdit() { }

    /**
     * One selected step: its helper {@code ref} ("script #step"), its script, the source {@code line} (from 0), the
     * line as it was sent ({@code original}, without indentation) and the edited {@code text}.
     */
    public record Entry(String ref, String script, int line, String original, String text) { }

    /** The step's name: its {@code name="..."}, else its {@code tag="..."}, else null. */
    public static String nameOf(String text) {
        String tag = null;
        Matcher matcher = NAME.matcher(text == null ? "" : text);
        while (matcher.find()) {
            if (matcher.group(1).equals("name")) return matcher.group(2);
            if (tag == null) tag = matcher.group(2);
        }
        return tag;
    }

    /** The line with its name (or tag, when it has no name) replaced, or unchanged when it has neither. */
    public static String withName(String text, String name) {
        Matcher matcher = NAME.matcher(text);
        int start = -1, end = -1;
        while (matcher.find()) {
            if (start < 0 || matcher.group(1).equals("name")) {
                start = matcher.start(2);
                end = matcher.end(2);
                if (matcher.group(1).equals("name")) break;
            }
        }
        if (start < 0) return text;
        String escaped = name.replace("\\", "\\\\").replace("\"", "\\\"");
        return text.substring(0, start) + escaped + text.substring(end);
    }

    /** A rename pattern for the {@code index}-th (from 0) selected step: every {@code #} becomes its number. */
    public static String numbered(String pattern, int index) { return pattern.replace("#", Integer.toString(index + 1)); }

    /** Result of applying edits to one script's source. */
    public record Applied(String source, int changed, int references, String conflict) { }

    /**
     * Applies edits to a source. Each edit's line must still read {@code original} (after its indentation), or nothing
     * is applied. With {@code references}, every other occurrence of a renamed step's old name as a whole quoted string
     * in this source becomes the new name.
     */
    public static Applied apply(String source, List<Entry> edits, boolean references) {
        String separator = source.contains("\r\n") ? "\r\n" : "\n";
        String[] lines = source.split("\\R", -1);
        Map<String, String> renames = new LinkedHashMap<>();
        Set<Integer> edited = new LinkedHashSet<>();
        int changed = 0;
        for (Entry edit : edits) {
            if (edit.line() < 0 || edit.line() >= lines.length) return new Applied(source, 0, 0, "line " + (edit.line() + 1));
            String line = lines[edit.line()];
            int spaces = 0;
            while (spaces < line.length() && (line.charAt(spaces) == ' ' || line.charAt(spaces) == '\t')) spaces++;
            if (!line.substring(spaces).equals(edit.original()))
                return new Applied(source, 0, 0, "line " + (edit.line() + 1) + " changed since the menu opened");
            String text = edit.text().strip();
            if (text.isEmpty() || text.contains("\n") || text.contains("\r"))
                return new Applied(source, 0, 0, "line " + (edit.line() + 1) + " must stay one line");
            if (text.equals(edit.original())) continue;
            lines[edit.line()] = line.substring(0, spaces) + text;
            edited.add(edit.line());
            changed++;
            String before = nameOf(edit.original()), after = nameOf(text);
            if (before != null && after != null && !before.isEmpty() && !before.equals(after))
                renames.putIfAbsent(before, after);
        }
        int replaced = 0;
        if (references && !renames.isEmpty()) {
            for (int index = 0; index < lines.length; index++) {
                if (edited.contains(index)) continue;
                String line = lines[index];
                for (Map.Entry<String, String> rename : renames.entrySet()) {
                    String from = "\"" + rename.getKey() + "\"", to = "\"" + rename.getValue() + "\"";
                    int at = line.indexOf(from);
                    while (at >= 0) {
                        line = line.substring(0, at) + to + line.substring(at + from.length());
                        replaced++;
                        at = line.indexOf(from, at + to.length());
                    }
                }
                lines[index] = line;
            }
        }
        return new Applied(String.join(separator, lines), changed, replaced, null);
    }

    static void registerPayloadTypes() {
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.clientboundPlay().register(MenuPayload.TYPE, MenuPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.serverboundPlay().register(RequestPayload.TYPE, RequestPayload.CODEC);
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.serverboundPlay().register(SavePayload.TYPE, SavePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(RequestPayload.TYPE, (payload, context) ->
                open(context.player(), payload.helpers()));
        ServerPlayNetworking.registerGlobalReceiver(SavePayload.TYPE, (payload, context) ->
                save(context.player(), payload.json(), payload.references()));
    }

    public static List<Entry> decode(String json) {
        try {
            List<Entry> entries = GSON.fromJson(json, ENTRIES);
            return entries == null ? List.of() : entries;
        } catch (RuntimeException exception) {
            return List.of();
        }
    }

    public static String encode(List<Entry> entries) { return GSON.toJson(entries, ENTRIES); }

    /** Sends the source lines of the selected script helpers; world helpers and the workshop entry are skipped. */
    private static void open(ServerPlayer player, List<String> refs) {
        MinecraftServer server = player.level().getServer();
        Identifier pocket = WorkshopHelpers.workshop(player);
        if (!WorkshopHelpers.seesHelpers(player) || pocket == null) return;
        Set<String> scripts = WorkshopHelpers.workshopScripts(server, pocket).keySet();
        MobScriptCode code = new MobScriptCode();
        Map<String, String> sources = new LinkedHashMap<>();
        List<Entry> entries = new ArrayList<>();
        for (String ref : new LinkedHashSet<>(refs)) {
            if (entries.size() >= MAX_ENTRIES) break;
            int hash = ref.lastIndexOf(" #");
            if (hash < 0) continue;
            String scriptId = ref.substring(0, hash);
            if (!scripts.contains(scriptId)) continue;
            int index;
            try { index = Integer.parseInt(ref.substring(hash + 2)) - 1; }
            catch (NumberFormatException exception) { continue; }
            try {
                String source = sources.get(scriptId);
                if (source == null) {
                    source = MobForge.SCRIPTS.source(scriptId);
                    sources.put(scriptId, source);
                }
                int line = code.stepLine(source, index);
                if (line < 0) continue;
                String text = source.split("\\R", -1)[line].stripLeading();
                if (text.length() > MAX_TEXT) continue;
                entries.add(new Entry(ref, scriptId, line, text, text));
            } catch (Exception exception) {
                player.sendSystemMessage(Component.translatable("message.crazy-world-progression.workshop.quick_failed",
                        scriptId, message(exception)).withStyle(ChatFormatting.RED));
            }
        }
        if (entries.isEmpty()) {
            player.sendOverlayMessage(Component.translatable("message.crazy-world-progression.workshop.quick_none"));
            return;
        }
        ServerPlayNetworking.send(player, new MenuPayload(encode(entries)));
    }

    /** Checks every edited script, then saves them; a script that does not load is not saved. */
    private static void save(ServerPlayer player, String json, boolean references) {
        MinecraftServer server = player.level().getServer();
        Identifier pocket = WorkshopHelpers.workshop(player);
        if (!WorkshopHelpers.seesHelpers(player) || pocket == null) return;
        Set<String> scripts = WorkshopHelpers.workshopScripts(server, pocket).keySet();
        Map<String, List<Entry>> byScript = new LinkedHashMap<>();
        for (Entry entry : decode(json)) {
            if (entry == null || entry.script() == null || entry.original() == null || entry.text() == null
                    || entry.text().length() > MAX_TEXT || !scripts.contains(entry.script())) continue;
            byScript.computeIfAbsent(entry.script(), ignored -> new ArrayList<>()).add(entry);
        }
        MobScriptCode code = new MobScriptCode();
        int changed = 0, renamed = 0, saved = 0;
        for (Map.Entry<String, List<Entry>> script : byScript.entrySet()) {
            try {
                Applied applied = apply(MobForge.SCRIPTS.source(script.getKey()), script.getValue(), references);
                if (applied.conflict() != null) throw new IllegalArgumentException(applied.conflict());
                if (applied.changed() == 0) continue;
                code.decode(applied.source());
                MobForge.SCRIPTS.saveSource(applied.source());
                changed += applied.changed();
                renamed += applied.references();
                saved++;
            } catch (Exception exception) {
                player.sendSystemMessage(Component.translatable("message.crazy-world-progression.workshop.quick_failed",
                        script.getKey(), message(exception)).withStyle(ChatFormatting.RED));
            }
        }
        if (saved > 0) {
            player.sendOverlayMessage(Component.translatable("message.crazy-world-progression.workshop.quick_saved",
                    changed, saved, renamed));
            WorkshopHelpers.refresh(server);
        }
    }

    private static String message(Exception exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    /** Server to client: open the quick edit menu with these entries. */
    public record MenuPayload(String json) implements CustomPacketPayload {
        public static final Type<MenuPayload> TYPE = new Type<>(CrazyWorldProgression.id("workshop_quick_menu"));
        public static final StreamCodec<RegistryFriendlyByteBuf, MenuPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(262_144), MenuPayload::json, MenuPayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Client to server: open the quick edit menu for these helpers (their sources). */
    public record RequestPayload(List<String> helpers) implements CustomPacketPayload {
        public static final Type<RequestPayload> TYPE = new Type<>(CrazyWorldProgression.id("workshop_quick_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RequestPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(256).apply(ByteBufCodecs.list(256)), RequestPayload::helpers,
                RequestPayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Client to server: the edited entries, and whether renames also rename their quoted uses. */
    public record SavePayload(String json, boolean references) implements CustomPacketPayload {
        public static final Type<SavePayload> TYPE = new Type<>(CrazyWorldProgression.id("workshop_quick_save"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SavePayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(262_144), SavePayload::json, ByteBufCodecs.BOOL, SavePayload::references,
                SavePayload::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
