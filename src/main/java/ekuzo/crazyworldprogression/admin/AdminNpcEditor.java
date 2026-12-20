package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.config.DefinitionFiles;
import ekuzo.crazyworldprogression.dialog.DialogDefinition;
import ekuzo.crazyworldprogression.dialog.DialogService;
import ekuzo.crazyworldprogression.npc.NpcDefinition;
import ekuzo.crazyworldprogression.npc.NpcEntity;
import ekuzo.crazyworldprogression.npc.NpcSettings;
import ekuzo.crazyworldprogression.npc.Npcs;
import ekuzo.crazyworldprogression.quest.QuestDefinition;
import ekuzo.crazyworldprogression.quest.QuestService;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.GOOD;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.NORMAL;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.WARNING;

/**
 * NPCs: the list (built like Pockets: categories as tabs at the top, a plus to create) and an editor per NPC with tabs:
 * General (its fields as a form and its equipment), Dialog (the YAML of its dialog in the code editor), NPC file (its
 * own YAML), In the world (every loaded copy: teleport there, set its mode, revive, remove) and Quests (quests it
 * starts or takes part in, opened in the quest editor). The panel's Save saves the open tab.
 */
final class AdminNpcEditor {
    static final String ROOT = "npcs";
    static final String CATEGORY_KIND = "npc";
    private static final String NEW = ROOT + "/new";
    private static final String EDIT = ROOT + "/edit/";
    private static final String QUEST_EDIT = "quests/edit/";
    private static final List<String> YES_NO = List.of("No", "Yes");
    private static final DefinitionFiles<NpcDefinition> FILES = new DefinitionFiles<>(Npcs.DEFINITIONS, NpcDefinition::id,
            Npcs::reload);
    private static final DefinitionFiles<DialogDefinition> DIALOGS = new DefinitionFiles<>(DialogService.DEFINITIONS,
            DialogDefinition::id, DialogService::reload);

    private AdminNpcEditor() { }

    static boolean owns(String pageId) { return pageId.equals(ROOT) || pageId.startsWith(ROOT + "/"); }

    static AdminPanelRegistry.AdminPage page(ServerPlayer player, String pageId, List<AdminPanelRegistry.AdminTab> tabs) {
        if (pageId.equals(NEW)) return newPage(tabs);
        if (pageId.startsWith(EDIT)) {
            String id = pageId.substring(EDIT.length());
            if (FILES.exists(id)) return editPage(player, id, tabs);
        }
        return list(player, tabs);
    }

    // ---- the list ----

    private static AdminPanelRegistry.AdminPage list(ServerPlayer player, List<AdminPanelRegistry.AdminTab> tabs) {
        MinecraftServer server = player.level().getServer();
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(CwpAdminModule.in("Create", new AdminPanelRegistry.AdminEntry("Create NPC",
                "Makes config/cwp/npcs/ID.yml and opens it in the editor.", GOOD,
                List.of(AdminPanelRegistry.AdminAction.navigate("Create", NEW)))));
        var problems = Npcs.DEFINITIONS.problems();
        rows.add(CwpAdminModule.in("Files", new AdminPanelRegistry.AdminEntry("NPC files",
                Npcs.DEFINITIONS.all().size() + " NPC(s) in config/cwp/npcs"
                        + (problems.isEmpty() ? "" : " · " + problems.size() + " failed: " + String.join("; ", problems)),
                problems.isEmpty() ? NORMAL : WARNING, List.of(),
                List.of(new AdminPanelRegistry.AdminAction("npc.reload", "Reload", false)), null)));
        List<NpcEntity> loaded = Npcs.loaded(server);
        Map<String, AdminPanelRegistry.AdminEntry> cards = new LinkedHashMap<>();
        for (NpcDefinition definition : Npcs.DEFINITIONS.all().stream()
                .sorted(java.util.Comparator.comparing(NpcDefinition::name, String.CASE_INSENSITIVE_ORDER)).toList()) {
            long copies = loaded.stream().filter(npc -> npc.definitionId().equals(definition.id())).count();
            String detail = definition.id() + " · " + definition.mode()
                    + (definition.dialog().isEmpty() ? " · no dialog" : " · dialog " + definition.dialog())
                    + (copies > 0 ? " · " + copies + " loaded" : "");
            cards.put(definition.id(), new AdminPanelRegistry.AdminEntry(definition.name(), detail, copies > 0 ? GOOD : NORMAL,
                    List.of(), List.of(AdminPanelRegistry.AdminAction.navigate("Edit", EDIT + definition.id()),
                    new AdminPanelRegistry.AdminAction("npc.spawn|" + definition.id(), "Spawn", false),
                    new AdminPanelRegistry.AdminAction("npc.delete|" + definition.id(), "Delete", true)),
                    new AdminPanelRegistry.EntryPreview("item", definition.equipment().getOrDefault("mainhand",
                            "minecraft:player_head"), 0)));
        }
        if (cards.isEmpty()) rows.add(CwpAdminModule.in("NPCs", AdminPanelRegistry.AdminEntry.info("No NPCs yet",
                "Press + to make one, or add config/cwp/npcs/ID.yml and Reload.")));
        rows.addAll(AdminCategories.sectioned(server, CATEGORY_KIND, "All NPCs", cards, ROOT));
        // Loaded NPCs whose file is gone can still be found and removed here.
        for (NpcEntity npc : loaded) {
            if (Npcs.DEFINITIONS.get(npc.definitionId()) != null) continue;
            rows.add(CwpAdminModule.in("Loaded without a file", new AdminPanelRegistry.AdminEntry(npc.label(),
                    npc.definitionId() + " · " + npc.blockPosition().toShortString(), WARNING, List.of(),
                    List.of(new AdminPanelRegistry.AdminAction("npc.tp|" + npc.getUUID(), "Teleport", false),
                            new AdminPanelRegistry.AdminAction("npc.remove|" + npc.getUUID(), "Remove", true)), null)));
        }
        return new AdminPanelRegistry.AdminPage(ROOT, "NPCs", Npcs.DEFINITIONS.all().size() + " NPC(s) · " + loaded.size()
                + " loaded", tabs, rows, AdminPanelRegistry.PageLayout.PREVIEW_CARDS);
    }

    private static AdminPanelRegistry.AdminPage newPage(List<AdminPanelRegistry.AdminTab> tabs) {
        List<AdminPanelRegistry.AdminEntry> rows = List.of(AdminPanelRegistry.AdminEntry.editor("NPC", "New NPC",
                "Makes config/cwp/npcs/ID.yml and opens it in the editor. Tick the dialog box to also make a dialog for it.",
                List.of(AdminPanelRegistry.AdminField.text("new_npc_id", "NPC id", "gate_guard", 64),
                        new AdminPanelRegistry.AdminField("new_npc_name", "Name", "Gate Guard", "", 120, List.of()),
                        AdminPanelRegistry.AdminField.select("new_npc_dialog", "With a dialog", "Yes", YES_NO)),
                List.of(AdminPanelRegistry.AdminAction.wide("npc.create", "Create NPC", false),
                        AdminPanelRegistry.AdminAction.navigate("Back to NPCs", ROOT))));
        return new AdminPanelRegistry.AdminPage(NEW, "Create NPC", "Choose an id; you can change everything else later.",
                tabs, rows, AdminPanelRegistry.PageLayout.EDITOR);
    }

    // ---- the editor ----

    private static AdminPanelRegistry.AdminPage editPage(ServerPlayer player, String id, List<AdminPanelRegistry.AdminTab> tabs) {
        MinecraftServer server = player.level().getServer();
        Map<String, Object> fields = FILES.fields(id);
        NpcDefinition definition = Npcs.DEFINITIONS.get(id);
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        List<String> effects = new ArrayList<>();
        effects.add("none");
        effects.addAll(ekuzo.crazyworldprogression.api.effects.VisualEffects.ids());
        List<String> bodies = new ArrayList<>();
        if (CwpModule.MOBFORGE.enabled())
            ekuzo.crazyworldprogression.mobforge.MobForge.TEMPLATES.all().forEach(template -> bodies.add(template.id()));
        BuiltInRegistries.ENTITY_TYPE.keySet().forEach(type -> bodies.add(type.toString()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("NPC", "NPC",
                (definition == null ? "This file does not load right now; fix it under NPC file. " : "")
                        + "Saving here rewrites the file from its fields, so comments in it are dropped.",
                List.of(AdminPanelRegistry.AdminField.readOnly("npc_id", "Id", id),
                        field("name", "Name", text(fields, "name"), "Gate Guard", 120, List.of()),
                        AdminPanelRegistry.AdminField.select("mode", "Mode", NpcSettings.MODES.contains(text(fields, "mode"))
                                ? text(fields, "mode") : "normal", NpcSettings.MODES),
                        field("health", "Health", text(fields, "health"), "20", 8, List.of()),
                        field("dialog", "Dialog (type to search)", text(fields, "dialog"), "guard_intro", 64,
                                DialogService.DEFINITIONS.ids()),
                        field("reputation", "Reputation (empty, true, or min max)", reputation(fields.get("reputation")),
                                "true", 40, List.of("true"))),
                List.of()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("NPC", "", "", List.of(),
                List.of(AdminPanelRegistry.AdminAction.wide("npc.save|" + id, "Save", false),
                        AdminPanelRegistry.AdminAction.navigate("Back to NPCs", ROOT))));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Look", "Look",
                "Skin: a texture id (empty: a default player skin). Body: look like a mob instead (an entity id or MobForge "
                        + "template); skin and equipment are not shown then.",
                List.of(field("skin", "Skin texture", text(fields, "skin"), "mymod:textures/entity/npc/guard.png", 160, List.of()),
                        AdminPanelRegistry.AdminField.select("slim", "Slim arms", yesNo(fields.get("slim")), YES_NO),
                        field("body", "Body (type to search)", text(fields, "body"), "minecraft:villager", 120, bodies),
                        field("spawn_effect", "Appears with", text(fields, "spawn_effect"), "none", 64, effects),
                        field("despawn_effect", "Vanishes with", text(fields, "despawn_effect"), "none", 64, effects)),
                List.of()));
        List<String> items = BuiltInRegistries.ITEM.keySet().stream().map(Object::toString).sorted().toList();
        Map<String, Object> equipment = map(fields.get("equipment"));
        List<AdminPanelRegistry.AdminField> slots = new ArrayList<>();
        for (String slot : NpcDefinition.SLOTS)
            slots.add(field("equip_" + slot, slotName(slot), text(equipment, slot), "", 120, items));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Equipment", "Equipment", "Empty slots stay empty.", slots, List.of()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("World", "Spawn a copy",
                "Spawns this NPC where you stand, facing you.", List.of(),
                List.of(AdminPanelRegistry.AdminAction.wide("npc.spawn|" + id, "Spawn here", false))));
        // Dialog: the NPC's dialog file in the code editor (made when saved), or a button that makes one.
        String dialog = text(fields, "dialog");
        if (dialog.isEmpty()) {
            rows.add(AdminPanelRegistry.AdminEntry.editor("Dialog", "No dialog yet",
                    "This NPC has no dialog. Make one: config/cwp/dialogs/" + id + ".yml, and the NPC uses it.", List.of(),
                    List.of(AdminPanelRegistry.AdminAction.wide("npc.dialog_create|" + id, "Make a dialog", false))));
        } else if (!DefinitionFiles.validId(dialog)) {
            rows.add(AdminPanelRegistry.AdminEntry.editor("Dialog", "Invalid dialog id", "Fix the dialog id under General.",
                    List.of(), List.of()));
        } else {
            boolean exists = DIALOGS.exists(dialog);
            String source = DIALOGS.source(dialog, dialogStarter(dialog, text(fields, "name")));
            if (source.length() > DefinitionFiles.MAX_SOURCE_LENGTH) rows.add(AdminPanelRegistry.AdminEntry.editor("Dialog",
                    "File too large", "Edit this dialog file on the server.", List.of(), List.of()));
            else rows.add(AdminPanelRegistry.AdminEntry.editor("Dialog", "config/cwp/dialogs/" + DIALOGS.file(dialog).getFileName(),
                    (exists ? "" : "The dialog file does not exist yet; saving makes it. ")
                            + "Nodes with text and options; if and do are script code (quest_start(\"id\"), quest_progress(...)).",
                    List.of(new AdminPanelRegistry.AdminField("dialog_yaml_source", "Dialog", "", source,
                            DefinitionFiles.MAX_SOURCE_LENGTH, List.of())),
                    List.of(AdminPanelRegistry.AdminAction.wide("npc.dialog_save|" + id, "Save", false))));
        }
        String source = FILES.source(id, "id: " + id + "\n");
        if (source.length() <= DefinitionFiles.MAX_SOURCE_LENGTH)
            rows.add(AdminPanelRegistry.AdminEntry.editor("NPC file", "config/cwp/npcs/" + FILES.file(id).getFileName(),
                    "YAML of the NPC. The server loads it before saving; a broken file is not saved.",
                    List.of(new AdminPanelRegistry.AdminField("yaml_source", "Source", "", source,
                            DefinitionFiles.MAX_SOURCE_LENGTH, List.of())),
                    List.of(AdminPanelRegistry.AdminAction.wide("npc.file_save|" + id, "Save", false))));
        else rows.add(AdminPanelRegistry.AdminEntry.editor("NPC file", "File too large", "Edit this file on the server.",
                List.of(), List.of()));
        // In the world: every loaded copy.
        List<NpcEntity> loaded = Npcs.loaded(server).stream().filter(npc -> npc.definitionId().equals(id)).toList();
        if (loaded.isEmpty()) rows.add(AdminPanelRegistry.AdminEntry.editor("Loaded", "No copy in a loaded chunk",
                "Spawn one under General, with a script, or with /cwp npc spawn " + id + ".", List.of(), List.of()));
        for (NpcEntity npc : loaded) {
            String mode = npc.settings().modeName();
            String uuid = npc.getUUID().toString();
            List<AdminPanelRegistry.AdminAction> actions = new ArrayList<>();
            actions.add(new AdminPanelRegistry.AdminAction("npc.tp|" + uuid, "Teleport", false));
            actions.add(new AdminPanelRegistry.AdminAction("npc.mode|" + uuid, "Set mode", false));
            if (npc.downed()) actions.add(new AdminPanelRegistry.AdminAction("npc.revive|" + uuid, "Revive", false));
            actions.add(new AdminPanelRegistry.AdminAction("npc.remove|" + uuid, "Remove", true));
            rows.add(AdminPanelRegistry.AdminEntry.editor("Loaded", npc.label(),
                    npc.level().dimension().identifier() + " " + npc.blockPosition().toShortString() + " · "
                            + npc.settings().describe() + " · " + npc.state()
                            + (npc.scriptTag().isEmpty() ? "" : " · tag " + npc.scriptTag()),
                    List.of(AdminPanelRegistry.AdminField.select("mode_" + uuid, "Mode",
                            NpcSettings.MODES.contains(mode) ? mode : "normal", NpcSettings.MODES)), actions));
        }
        // Quests the NPC starts or takes part in.
        List<QuestDefinition> quests = QuestService.DEFINITIONS.all().stream().filter(quest -> involves(quest, id))
                .sorted(java.util.Comparator.comparing(QuestDefinition::id)).toList();
        if (quests.isEmpty()) rows.add(AdminPanelRegistry.AdminEntry.editor("Quests", "No quests",
                "No quest starts at this NPC or has a step with it.", List.of(), List.of()));
        for (QuestDefinition quest : quests)
            rows.add(AdminPanelRegistry.AdminEntry.editor("Quests", quest.title(),
                    quest.id() + (id.equals(quest.start().npc()) ? " · starts here" : " · has a step with this NPC"),
                    List.of(), List.of(AdminPanelRegistry.AdminAction.navigate("Open quest", QUEST_EDIT + quest.id()))));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Actions", "Delete NPC",
                "Deletes the NPC file (its dialog stays). Loaded copies stay until removed.", List.of(),
                List.of(new AdminPanelRegistry.AdminAction("npc.delete|" + id, "Delete NPC", true))));
        return new AdminPanelRegistry.AdminPage(EDIT + id, "Edit NPC",
                (definition == null ? id : definition.name()) + " · " + loaded.size() + " loaded", tabs, rows,
                AdminPanelRegistry.PageLayout.EDITOR).withEditorTabs(
                AdminPanelRegistry.tab("general", "General", AdminPanelRegistry.card("NPC", 0, 0, 3, 15),
                        AdminPanelRegistry.card("Look", 3, 0, 3, 11), AdminPanelRegistry.card("Equipment", 3, 11, 3, 9),
                        AdminPanelRegistry.card("World", 0, 15, 3, 2), AdminPanelRegistry.card("Danger zone", 0, 17, 3, 3)),
                dialog.isEmpty() || !DefinitionFiles.validId(dialog)
                        ? AdminPanelRegistry.tab("dialog", "Dialog", AdminPanelRegistry.card("Dialog", 0, 0, 3, 5))
                        : AdminPanelRegistry.EditorTab.code("dialog", "Dialog", "Dialog"),
                AdminPanelRegistry.EditorTab.code("file", "NPC file", "NPC file"),
                AdminPanelRegistry.tab("world", "In the world (" + loaded.size() + ")", AdminPanelRegistry.card("Loaded", 0, 0, 6, 20)),
                AdminPanelRegistry.tab("quests", "Quests (" + quests.size() + ")", AdminPanelRegistry.card("Quests", 0, 0, 6, 20)));
    }

    private static boolean involves(QuestDefinition quest, String npc) {
        if (npc.equals(quest.start().npc())) return true;
        for (QuestDefinition.Step step : quest.steps()) if (npc.equals(step.npc())) return true;
        return false;
    }

    private static String dialogStarter(String dialog, String name) {
        return "id: " + dialog + "\n"
                + "start: greet\n"
                + "nodes:\n"
                + "  greet:\n"
                + "    text: Hello, {player}!\n"
                + "    options:\n"
                + "      - text: Farewell.\n"
                + "        next: end\n";
    }

    // ---- actions ----

    static AdminPanelRegistry.ActionResult action(ServerPlayer player, String actionId, Map<String, String> values) {
        MinecraftServer server = player.level().getServer();
        if (actionId.equals("npc.reload")) {
            int count = Npcs.reload(server);
            return AdminPanelRegistry.ActionResult.success("Loaded " + count + " NPC definition(s)");
        }
        if (actionId.equals("npc.create")) {
            String id = values.getOrDefault("new_npc_id", "").trim().toLowerCase(Locale.ROOT).replace(' ', '_');
            if (!DefinitionFiles.validId(id)) throw new IllegalArgumentException("Use lowercase letters, digits, _ - and . for the id");
            if (FILES.exists(id)) throw new IllegalArgumentException("An NPC " + id + " already exists");
            String name = values.getOrDefault("new_npc_name", "").trim();
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("name", name.isEmpty() ? id.replace('_', ' ') : name);
            fields.put("mode", "normal");
            fields.put("health", 20);
            if (values.getOrDefault("new_npc_dialog", "Yes").equals("Yes")) {
                if (!DIALOGS.exists(id)) DIALOGS.save(server, id, dialogStarter(id, String.valueOf(fields.get("name"))));
                fields.put("dialog", id);
            }
            FILES.save(server, id, fields);
            return AdminPanelRegistry.ActionResult.success("Created NPC " + id, EDIT + id);
        }
        String[] parts = actionId.split("\\|", 2);
        if (parts.length < 2) throw new IllegalArgumentException("Unknown NPC action");
        switch (parts[0]) {
            case "npc.spawn" -> {
                NpcEntity npc = Npcs.spawn((ServerLevel) player.level(), Npcs.definition(parts[1]), player.position(),
                        player.getYRot() + 180, null, null);
                return AdminPanelRegistry.ActionResult.success("Spawned " + npc.label());
            }
            case "npc.save" -> {
                NpcDefinition saved = FILES.save(server, known(parts[1]), formFields(parts[1], values));
                return AdminPanelRegistry.ActionResult.success("Saved " + saved.name());
            }
            case "npc.file_save" -> {
                NpcDefinition saved = FILES.save(server, known(parts[1]), values.get("yaml_source"));
                return AdminPanelRegistry.ActionResult.success("Saved " + saved.name());
            }
            case "npc.dialog_save" -> {
                String dialog = String.valueOf(FILES.fields(known(parts[1])).getOrDefault("dialog", "")).trim();
                if (!DefinitionFiles.validId(dialog)) throw new IllegalArgumentException("The NPC has no valid dialog id");
                DialogDefinition saved = DIALOGS.save(server, dialog, values.get("dialog_yaml_source"));
                return AdminPanelRegistry.ActionResult.success("Saved the dialog " + saved.id() + " (" + saved.nodes().size() + " nodes)");
            }
            case "npc.dialog_create" -> {
                String id = known(parts[1]);
                Map<String, Object> fields = FILES.fields(id);
                String dialog = DIALOGS.exists(id) ? id + "_dialog" : id;
                DIALOGS.save(server, dialog, dialogStarter(dialog, text(fields, "name")));
                fields.put("dialog", dialog);
                FILES.save(server, id, fields);
                return AdminPanelRegistry.ActionResult.success("Made the dialog " + dialog);
            }
            case "npc.delete" -> {
                String id = known(parts[1]);
                FILES.delete(server, id);
                AdminCategories.set(server, CATEGORY_KIND, id, "");
                return AdminPanelRegistry.ActionResult.success("Deleted NPC " + id, ROOT);
            }
            default -> { }
        }
        NpcEntity npc;
        try {
            npc = Npcs.find(server, UUID.fromString(parts[1]));
        } catch (IllegalArgumentException exception) {
            npc = null;
        }
        if (npc == null) return AdminPanelRegistry.ActionResult.failure("That NPC is no longer loaded");
        switch (parts[0]) {
            case "npc.tp" -> {
                player.teleportTo((ServerLevel) npc.level(), npc.getX(), npc.getY(), npc.getZ(), java.util.Set.of(),
                        player.getYRot(), player.getXRot(), false);
                return AdminPanelRegistry.ActionResult.success("Teleported to " + npc.label());
            }
            case "npc.mode" -> {
                String mode = values.getOrDefault("mode_" + parts[1], values.getOrDefault("mode", "normal"));
                NpcSettings settings = NpcSettings.preset(mode, npc.settings());
                npc.configure(settings, settings.movement() == NpcSettings.Movement.GOTO ? player.position() : null,
                        settings.movement() == NpcSettings.Movement.FOLLOW ? player.getUUID() : null);
                return AdminPanelRegistry.ActionResult.success(npc.label() + " is now " + settings.modeName());
            }
            case "npc.revive" -> {
                npc.revive(false);
                return AdminPanelRegistry.ActionResult.success("Revived " + npc.label());
            }
            case "npc.remove" -> {
                Npcs.remove(npc);
                return AdminPanelRegistry.ActionResult.success("Removed " + npc.label());
            }
            default -> throw new IllegalArgumentException("Unknown NPC action");
        }
    }

    private static String known(String id) {
        if (!FILES.exists(id)) throw new IllegalArgumentException("Unknown NPC: " + id);
        return id;
    }

    /** The file's fields with the General tab's values put in (fields the form doesn't show stay as they are). */
    private static Map<String, Object> formFields(String id, Map<String, String> values) {
        Map<String, Object> fields = FILES.fields(id);
        put(fields, "name", values.get("name"));
        String mode = values.getOrDefault("mode", "normal");
        if (mode.equals("normal")) fields.remove("mode");
        else fields.put("mode", mode);
        String health = values.getOrDefault("health", "").trim();
        if (health.isEmpty()) fields.remove("health");
        else try {
            double value = Double.parseDouble(health);
            fields.put("health", value == Math.rint(value) ? (Object) (int) value : (Object) value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Health must be a number");
        }
        put(fields, "dialog", values.get("dialog"));
        String reputation = values.getOrDefault("reputation", "").trim().toLowerCase(Locale.ROOT);
        if (reputation.isEmpty() || reputation.equals("false")) fields.remove("reputation");
        else if (reputation.equals("true")) fields.put("reputation", true);
        else {
            String[] bounds = reputation.split("[\\s,]+");
            if (bounds.length != 2) throw new IllegalArgumentException("Reputation: empty, true, or min max (such as -100 500)");
            try {
                Map<String, Object> range = new LinkedHashMap<>();
                range.put("min", Integer.parseInt(bounds[0]));
                range.put("max", Integer.parseInt(bounds[1]));
                fields.put("reputation", range);
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("Reputation bounds must be whole numbers");
            }
        }
        put(fields, "skin", values.get("skin"));
        if (values.containsKey("slim")) {
            if (values.get("slim").equals("Yes")) fields.put("slim", true);
            else fields.remove("slim");
        }
        put(fields, "body", values.get("body"));
        for (String key : List.of("spawn_effect", "despawn_effect")) {
            String effect = values.get(key);
            if (effect != null && effect.trim().equalsIgnoreCase("none")) effect = "";
            put(fields, key, effect);
        }
        Map<String, Object> equipment = new LinkedHashMap<>();
        for (String slot : NpcDefinition.SLOTS) {
            String item = values.get("equip_" + slot);
            if (item == null) item = text(map(fields.get("equipment")), slot);
            if (!item.isBlank()) equipment.put(slot, item.trim());
        }
        if (equipment.isEmpty()) fields.remove("equipment");
        else fields.put("equipment", equipment);
        return fields;
    }

    private static String slotName(String slot) {
        return switch (slot) {
            case "mainhand" -> "Main hand";
            case "offhand" -> "Off hand";
            case "head" -> "Head";
            case "chest" -> "Chest";
            case "legs" -> "Legs";
            default -> "Feet";
        };
    }

    private static String reputation(Object value) {
        if (value == null || value instanceof Boolean flag && !flag) return "";
        if (value instanceof Map<?, ?> range) return range.get("min") + " " + range.get("max");
        return "true";
    }

    private static AdminPanelRegistry.AdminField field(String id, String label, String value, String placeholder,
                                                        int maxLength, List<String> suggestions) {
        return new AdminPanelRegistry.AdminField(id, label, placeholder, value.length() > maxLength
                ? value.substring(0, maxLength) : value, maxLength, suggestions);
    }

    private static String text(Map<String, Object> fields, String key) {
        Object value = fields.get(key);
        if (value instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue()))
            return Long.toString(number.longValue());
        return value == null ? "" : String.valueOf(value);
    }

    private static Map<String, Object> map(Object value) {
        Map<String, Object> copy = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> raw) raw.forEach((key, item) -> copy.put(String.valueOf(key), item));
        return copy;
    }

    private static String yesNo(Object value) {
        return value instanceof Boolean flag ? (flag ? "Yes" : "No")
                : String.valueOf(value).equalsIgnoreCase("true") ? "Yes" : "No";
    }

    private static void put(Map<String, Object> fields, String key, String value) {
        if (value == null) return;
        if (value.isBlank()) fields.remove(key);
        else fields.put(key, value.trim());
    }
}
