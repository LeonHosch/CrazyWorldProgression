package ekuzo.crazyworldprogression.npc;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.util.Locale;
import java.util.UUID;

/**
 * A CWP NPC (cwp:npc): a person with a player model and skin, its name above its head, that never despawns. It knows
 * its definition (config/cwp/npcs/ID.yml) and keeps its three settings ({@link NpcSettings}), home, walk target,
 * followed player and downed state in its save data.
 * <p>
 * Downable NPCs fall over instead of dying: they lie on the ground, do nothing, cannot be targeted or hurt, and get up
 * after {@link #AUTO_REVIVE_TICKS} or when a player holds right-click on them ({@link Npcs}). Mortal NPCs die for real
 * and report it through {@link Npcs#onDeath}.
 */
public class NpcEntity extends PathfinderMob {
    public static final int AUTO_REVIVE_TICKS = 30 * 20;
    private static final EntityDataAccessor<String> SKIN = SynchedEntityData.defineId(NpcEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> SLIM = SynchedEntityData.defineId(NpcEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> DOWNED = SynchedEntityData.defineId(NpcEntity.class, EntityDataSerializers.BOOLEAN);

    private String definitionId = "";
    private NpcSettings settings = NpcSettings.NORMAL;
    private Vec3 home;
    private Vec3 walkTarget;
    private double arrivalRadius = 2;
    private UUID followed;
    private String scriptTag = "";
    private int downedTicks;
    private boolean arrived;
    /** Client only: ticks since it fell over, for the fall animation. */
    private float fallTicks;

    public NpcEntity(EntityType<? extends NpcEntity> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setCustomNameVisible(true);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes().add(Attributes.MAX_HEALTH, 20.0).add(Attributes.MOVEMENT_SPEED, 0.28)
                .add(Attributes.ATTACK_DAMAGE, 3.0).add(Attributes.FOLLOW_RANGE, 48.0);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(SKIN, "");
        builder.define(SLIM, false);
        builder.define(DOWNED, false);
    }

    // ---- definition and settings ----

    public String definitionId() { return definitionId; }
    public NpcSettings settings() { return settings; }
    public String scriptTag() { return scriptTag; }
    public Vec3 home() { return home == null ? position() : home; }
    public Vec3 walkTarget() { return walkTarget; }
    public UUID followed() { return followed; }
    public boolean downed() { return entityData.get(DOWNED); }
    public int downedTicks() { return downedTicks; }
    public boolean arrived() { return arrived; }
    public String skin() { return entityData.get(SKIN); }
    public boolean slim() { return entityData.get(SLIM); }

    /** Client: how far the fall-over animation is (0 to 20 ticks). */
    public float fallTicks(float partialTick) { return downed() ? Math.min(20, fallTicks + partialTick) : 0; }

    void scriptTag(String tag) { scriptTag = tag == null ? "" : tag; }

    /** Takes over name, skin, health and equipment of the definition (also after a reload). */
    public void applyDefinition(NpcDefinition definition, boolean fresh) {
        definitionId = definition.id();
        setCustomName(Component.literal(definition.name()));
        setCustomNameVisible(true);
        entityData.set(SKIN, definition.skin());
        entityData.set(SLIM, definition.slim());
        var maxHealth = getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth != null && maxHealth.getBaseValue() != definition.health()) maxHealth.setBaseValue(definition.health());
        if (fresh) {
            setHealth(getMaxHealth());
            settings = definition.settings();
        } else if (getHealth() > getMaxHealth()) setHealth(getMaxHealth());
        for (String slot : NpcDefinition.SLOTS) {
            String item = definition.equipment().get(slot);
            ItemStack stack = ItemStack.EMPTY;
            if (item != null) {
                Identifier id = Identifier.tryParse(item);
                var found = id == null ? java.util.Optional.<net.minecraft.world.item.Item>empty() : BuiltInRegistries.ITEM.getOptional(id);
                if (found.isPresent()) stack = new ItemStack(found.get());
            }
            setItemSlot(slot(slot), stack);
        }
    }

    private static EquipmentSlot slot(String name) {
        return switch (name) {
            case "mainhand" -> EquipmentSlot.MAINHAND;
            case "offhand" -> EquipmentSlot.OFFHAND;
            case "head" -> EquipmentSlot.HEAD;
            case "chest" -> EquipmentSlot.CHEST;
            case "legs" -> EquipmentSlot.LEGS;
            default -> EquipmentSlot.FEET;
        };
    }

    /** New settings; target and player are kept unless given (null). */
    public void configure(NpcSettings settings, Vec3 target, UUID player) {
        this.settings = settings;
        if (target != null) {
            walkTarget = target;
            arrived = false;
        }
        if (player != null) followed = player;
        if (settings.movement() == NpcSettings.Movement.STAND && target != null) home = target;
        if (settings.combat() == NpcSettings.Combat.PASSIVE) setTarget(null);
        if (settings.vulnerability() != NpcSettings.Vulnerability.DOWNABLE && downed()) revive(false);
        getNavigation().stop();
    }

    public void setHome(Vec3 home) { this.home = home; }

    public void arrivalRadius(double radius) { arrivalRadius = Math.max(0.5, radius); }

    // ---- downed ----

    /** Falls over: no AI, no target, nobody targets it, no more damage. */
    void down() { down(true); }

    private void down(boolean warnMobs) {
        if (downed()) return;
        entityData.set(DOWNED, true);
        downedTicks = 0;
        setHealth(1);
        setTarget(null);
        getNavigation().stop();
        setDeltaMovement(Vec3.ZERO);
        for (Goal.Flag flag : Goal.Flag.values()) {
            goalSelector.disableControlFlag(flag);
            targetSelector.disableControlFlag(flag);
        }
        if (warnMobs) forgetAsTarget();
    }

    /** Gets up again with half its health (or full health for {@code full}). */
    public void revive(boolean full) {
        if (!downed()) return;
        entityData.set(DOWNED, false);
        downedTicks = 0;
        setHealth(full ? getMaxHealth() : Math.max(1, getMaxHealth() * 0.5F));
        for (Goal.Flag flag : Goal.Flag.values()) {
            goalSelector.enableControlFlag(flag);
            targetSelector.enableControlFlag(flag);
        }
    }

    /** Mobs around that are after it look for someone else. */
    private void forgetAsTarget() {
        if (!(level() instanceof ServerLevel level)) return;
        for (Mob mob : level.getEntitiesOfClass(Mob.class, getBoundingBox().inflate(48), mob -> mob.getTarget() == this))
            mob.setTarget(null);
    }

    // ---- ticking ----

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide()) {
            fallTicks = downed() ? Math.min(20, fallTicks + 1) : 0;
            return;
        }
        if (downed()) {
            setDeltaMovement(getDeltaMovement().multiply(0, 1, 0));
            if (++downedTicks >= AUTO_REVIVE_TICKS) revive(false);
            return;
        }
        if (settings.movement() == NpcSettings.Movement.GOTO && walkTarget != null && !arrived
                && horizontalDistance(walkTarget) <= arrivalRadius && Math.abs(getY() - walkTarget.y) < 3) {
            arrived = true;
            Npcs.arrived(this);
        }
        if (tickCount % 20 == 0 && settings.vulnerability() != NpcSettings.Vulnerability.INVULNERABLE) attractHostiles();
    }

    private double horizontalDistance(Vec3 to) {
        double dx = getX() - to.x, dz = getZ() - to.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Hostile mobs close by without a target may go for a vulnerable NPC (escorts and defends need danger). */
    private void attractHostiles() {
        if (!(level() instanceof ServerLevel level)) return;
        for (Mob mob : level.getEntitiesOfClass(Mob.class, getBoundingBox().inflate(10),
                mob -> mob instanceof Enemy && mob.getTarget() == null && mob.isAlive())) {
            if (getRandom().nextFloat() < 0.35F && mob.getSensing().hasLineOfSight(this)) mob.setTarget(this);
        }
    }

    // ---- damage and death ----

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        boolean bypass = source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY);
        if (!bypass && (downed() || settings.vulnerability() == NpcSettings.Vulnerability.INVULNERABLE)) return false;
        // Players never hurt friendly NPCs by accident; only hostile NPCs (aggressive and mortal) can be fought.
        if (!bypass && source.getEntity() instanceof Player && settings.combat() != NpcSettings.Combat.AGGRESSIVE
                && settings.vulnerability() != NpcSettings.Vulnerability.MORTAL) return false;
        return super.hurtServer(level, source, amount);
    }

    @Override
    public boolean canBeSeenAsEnemy() {
        return !downed() && settings.vulnerability() != NpcSettings.Vulnerability.INVULNERABLE && super.canBeSeenAsEnemy();
    }

    @Override
    public boolean isPushable() { return false; }

    @Override
    public boolean removeWhenFarAway(double distance) { return false; }

    @Override
    public boolean requiresCustomPersistence() { return true; }

    @Override
    public boolean canBeLeashed() { return false; }

    @Override
    protected void dropAllDeathLoot(ServerLevel level, DamageSource source) { }

    @Override
    public boolean shouldDropExperience() { return false; }

    // ---- talking and reviving ----

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (player instanceof ServerPlayer serverPlayer) {
            if (downed()) Npcs.reviving(serverPlayer, this);
            else Npcs.talk(serverPlayer, this);
        }
        return InteractionResult.SUCCESS;
    }

    // ---- goals ----

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(2, new FightGoal());
        goalSelector.addGoal(3, new MoveGoal());
        goalSelector.addGoal(4, new LookAtPlayerGoal(this, Player.class, 8.0F));
        goalSelector.addGoal(5, new RandomLookAroundGoal(this));
        targetSelector.addGoal(1, new DefendGoal());
    }

    /** Melee only while it may fight. */
    private final class FightGoal extends MeleeAttackGoal {
        FightGoal() { super(NpcEntity.this, 1.2, true); }

        @Override
        public boolean canUse() { return settings.combat() != NpcSettings.Combat.PASSIVE && !downed() && super.canUse(); }

        @Override
        public boolean canContinueToUse() { return settings.combat() != NpcSettings.Combat.PASSIVE && !downed() && super.canContinueToUse(); }
    }

    /** stand: back home; goto: to the walk target; follow: after the player (teleports beside them when far). */
    private final class MoveGoal extends Goal {
        private int repath;

        MoveGoal() { setFlags(EnumSet.of(Flag.MOVE)); }

        @Override
        public boolean canUse() { return !downed() && destination() != null; }

        @Override
        public boolean canContinueToUse() { return canUse(); }

        @Override
        public void start() { repath = 0; }

        @Override
        public void stop() { getNavigation().stop(); }

        @Override
        public boolean requiresUpdateEveryTick() { return true; }

        @Override
        public void tick() {
            if (settings.movement() == NpcSettings.Movement.FOLLOW) {
                ServerPlayer player = followedPlayer();
                if (player != null) {
                    getLookControl().setLookAt(player, 10.0F, getMaxHeadXRot());
                    if (distanceToSqr(player) > 24 * 24) {
                        teleportTo(player.getX(), player.getY(), player.getZ());
                        getNavigation().stop();
                        return;
                    }
                }
            }
            Vec3 to = destination();
            if (to == null || --repath > 0) return;
            repath = 10;
            double speed = settings.movement() == NpcSettings.Movement.FOLLOW && distanceToSqr(to) > 64 ? 1.4 : 1.0;
            getNavigation().moveTo(to.x, to.y, to.z, speed);
        }

        /** Where it wants to go now, or null when it is where it should be. */
        private Vec3 destination() {
            return switch (settings.movement()) {
                case STAND -> horizontalDistance(home()) > 1.5 ? home() : null;
                case GOTO -> walkTarget == null || horizontalDistance(walkTarget) <= Math.max(0.8, arrivalRadius * 0.6) ? null : walkTarget;
                case FOLLOW -> {
                    ServerPlayer player = followedPlayer();
                    yield player == null || distanceToSqr(player) <= 9 ? null : player.position();
                }
            };
        }
    }

    /** The followed player while they are online and in this world. */
    public ServerPlayer followedPlayer() {
        if (followed == null || !(level() instanceof ServerLevel level)) return null;
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(followed);
        return player != null && player.level() == level && !player.isSpectator() ? player : null;
    }

    /**
     * defensive: whoever hostile hurt it, or a hostile that comes within 3 blocks (or stands in its way);
     * aggressive: any hostile it can see within 12 blocks.
     */
    private final class DefendGoal extends Goal {
        DefendGoal() { setFlags(EnumSet.of(Flag.TARGET)); }

        @Override
        public boolean canUse() {
            if (downed() || settings.combat() == NpcSettings.Combat.PASSIVE || tickCount % 5 != 0) return false;
            LivingEntity current = getTarget();
            return current == null || !current.isAlive();
        }

        @Override
        public boolean canContinueToUse() { return false; }

        @Override
        public void start() {
            LivingEntity attacker = getLastHurtByMob();
            if (attacker instanceof Mob && attacker.isAlive() && attacker instanceof Enemy
                    && tickCount - getLastHurtByMobTimestamp() < 200) {
                setTarget(attacker);
                return;
            }
            double range = settings.combat() == NpcSettings.Combat.AGGRESSIVE ? 12 : 3;
            AABB around = getBoundingBox().inflate(range, 3, range);
            Mob nearest = null;
            double best = Double.MAX_VALUE;
            for (Mob mob : level().getEntitiesOfClass(Mob.class, around, mob -> mob instanceof Enemy && mob.isAlive())) {
                double distance = distanceToSqr(mob);
                if (distance < best && getSensing().hasLineOfSight(mob)) {
                    best = distance;
                    nearest = mob;
                }
            }
            if (nearest != null) setTarget(nearest);
        }
    }

    // ---- saving ----

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        super.addAdditionalSaveData(output);
        output.putString("cwp_npc", definitionId);
        output.putString("movement", NpcSettings.name(settings.movement()));
        output.putString("vulnerability", NpcSettings.name(settings.vulnerability()));
        output.putString("combat", NpcSettings.name(settings.combat()));
        output.storeNullable("home", Vec3.CODEC, home);
        output.storeNullable("walk_target", Vec3.CODEC, walkTarget);
        output.putDouble("arrival_radius", arrivalRadius);
        output.storeNullable("followed", UUIDUtil.CODEC, followed);
        output.putString("script_tag", scriptTag);
        output.putBoolean("downed", downed());
        output.putInt("downed_ticks", downedTicks);
        output.putBoolean("arrived", arrived);
        output.putString("skin", skin());
        output.putBoolean("slim", slim());
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        definitionId = input.getStringOr("cwp_npc", "");
        try {
            settings = new NpcSettings(
                    NpcSettings.parse(NpcSettings.Movement.class, input.getStringOr("movement", "stand"), "movement"),
                    NpcSettings.parse(NpcSettings.Vulnerability.class, input.getStringOr("vulnerability", "invulnerable"), "vulnerability"),
                    NpcSettings.parse(NpcSettings.Combat.class, input.getStringOr("combat", "passive"), "combat"));
        } catch (IllegalArgumentException exception) {
            settings = NpcSettings.NORMAL;
        }
        home = input.read("home", Vec3.CODEC).orElse(null);
        walkTarget = input.read("walk_target", Vec3.CODEC).orElse(null);
        arrivalRadius = input.getDoubleOr("arrival_radius", 2);
        followed = input.read("followed", UUIDUtil.CODEC).orElse(null);
        scriptTag = input.getStringOr("script_tag", "");
        arrived = input.getBooleanOr("arrived", false);
        entityData.set(SKIN, input.getStringOr("skin", ""));
        entityData.set(SLIM, input.getBooleanOr("slim", false));
        if (input.getBooleanOr("downed", false)) {
            down(false);
            downedTicks = input.getIntOr("downed_ticks", 0);
        }
    }

    /** "Gate Guard (gate_guard)" for admin pages and commands. */
    public String label() {
        return (getCustomName() == null ? "NPC" : getCustomName().getString()) + " (" + (definitionId.isEmpty() ? "?" : definitionId) + ")";
    }

    public String state() {
        if (downed()) return "downed " + (AUTO_REVIVE_TICKS - downedTicks) / 20 + "s";
        return settings.movement() == NpcSettings.Movement.GOTO ? (arrived ? "arrived" : "walking") : "up";
    }

    static String mode(NpcSettings settings) { return settings.modeName().toLowerCase(Locale.ROOT); }
}
