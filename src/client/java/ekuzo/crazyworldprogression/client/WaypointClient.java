package ekuzo.crazyworldprogression.client;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.mixin.client.RenderPipelinesAccessor;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A local waypoint with a 3D arrow above the XP bar that reads like a compass on the HUD: it lies in a flat plane
 * tilted toward the player at a fixed angle, and only the horizontal direction to the goal (relative to where the
 * player looks) turns it. So it looks the same whether the player looks down, level or up, and its colors never change
 * with the camera or the world's light. The direction (in the world, from the player's eyes) follows the steering
 * point with a short exponential delay and only snaps when the goal changes. How it is drawn can be replaced by a
 * content mod ({@link #setArrowStyle}).
 */
public final class WaypointClient {
    public record Waypoint(Identifier dimension, double x, double y, double z) { }

    /**
     * Draws the guide arrow: adds quads to {@link ArrowShape} (in the arrow's own frame, see there). The default is
     * CWP's round golden arrow ({@link #DEFAULT_ARROW}).
     */
    @FunctionalInterface
    public interface ArrowStyle {
        void draw(ArrowShape shape);

        /**
         * Draws 2D extras around the arrow (a distance plate, ...) after it, in GUI coordinates: {@code x, y} is the
         * arrow's middle on screen, {@code blocks} the distance to the goal. Nothing by default.
         */
        default void decorate(GuiGraphicsExtractor graphics, int x, int y, double blocks) { }
    }

    /**
     * Where the arrow is and what way it points, for an {@link ArrowStyle}, in a small model space of its own:
     * {@code center} the arrow's middle, {@code axis} the direction it points (unit, always level), {@code cross} the
     * level unit vector to its right and {@code depth} straight up (the arrow plane's normal), {@code pixel} the size of
     * one GUI pixel there, {@code heading} the angle (radians) the arrow is turned by from pointing straight ahead
     * (clockwise seen from above) and {@code seconds} a running time for animation. The model is seen from above and in
     * front at a fixed tilt; quads are projected onto the screen and drawn far faces first (the HUD has no depth buffer).
     * Light comes from a fixed direction in this space, so colors from {@link #shade} stay put while the arrow turns:
     * for a lit angle in the arrow's plane (0 = toward the goal), add {@code heading}.
     */
    public static final class ArrowShape {
        public final Vec3 center, axis, cross, depth;
        public final double pixel, heading, seconds;
        private final List<Face> faces = new ArrayList<>();

        ArrowShape(Vec3 center, Vec3 axis, Vec3 cross, Vec3 depth, double pixel, double heading, double seconds) {
            this.center = center;
            this.axis = axis;
            this.cross = cross;
            this.depth = depth;
            this.pixel = pixel;
            this.heading = heading;
            this.seconds = seconds;
        }

        /** The point {@code along} pixels along the axis from the middle. */
        public Vec3 along(double along) { return center.add(axis.scale(along * pixel)); }

        /** An offset across the axis at {@code angle} (radians, 0 = cross) of {@code radius} pixels. */
        public Vec3 radial(double angle, double radius) { return WaypointClient.radial(cross, depth, angle, radius * pixel); }

        /** A point {@code along} pixels along the axis and {@code radius} pixels out at {@code angle}. */
        public Vec3 at(double along, double angle, double radius) { return along(along).add(radial(angle, radius)); }

        public void quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int argb) { faces.add(new Face(a, b, c, d, argb)); }

        public void triangle(Vec3 a, Vec3 b, Vec3 c, int argb) { faces.add(new Face(a, b, c, c, argb)); }

        /** A color lit from one side by the angle around the axis (like the default arrow). */
        public static int shade(int rgb, double angle) { return WaypointClient.shade(rgb, angle); }
    }

    /** CWP's arrow: a round golden shaft and cone with a glint at the tip. */
    public static final ArrowStyle DEFAULT_ARROW = WaypointClient::defaultArrow;

    private static ArrowStyle arrowStyle = DEFAULT_ARROW;
    /** How fast the arrow turns toward a new direction: the time constant of its smoothing, in seconds. */
    private static final double TURN_SECONDS = 0.18;
    private static Vec3 smoothedDirection;
    private static Waypoint smoothedFor;
    private static long lastFrame;

    private static Waypoint active;
    /** Where the arrow points for a goal (a route planner points along its route); by default the goal itself. */
    private static java.util.function.Function<Waypoint, Vec3> steering = waypoint -> new Vec3(waypoint.x(), waypoint.y(), waypoint.z());
    private static final int SIDES = 12;
    private static final double HUD_DEPTH = 2.0;
    /** How far the arrow's plane is tipped toward the player (radians from lying flat seen edge-on): 0.9 is about 52°. */
    private static final double TILT = 0.9;
    private static final double ARRIVAL_DISTANCE_SQUARED = 10.0 * 10.0;
    private static final Matrix3x2f GUI_POSE = new Matrix3x2f();
    private static final RenderPipeline ARROW_PIPELINE = RenderPipelinesAccessor.cwp$register(RenderPipeline.builder()
            .withLocation(CrazyWorldProgression.id("pipeline/waypoint_gui"))
            .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
            .withVertexShader("core/gui")
            .withFragmentShader("core/gui")
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withCull(false)
            .build());

    private WaypointClient() { }

    public static void initialize() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) -> dispatcher.register(
                ClientCommands.literal("cwpnavigate")
                        .then(ClientCommands.argument("dimension", StringArgumentType.word())
                                .then(ClientCommands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(ClientCommands.argument("y", DoubleArgumentType.doubleArg())
                                                .then(ClientCommands.argument("z", DoubleArgumentType.doubleArg())
                                                        .executes(context -> {
                                                            Identifier dimension = Identifier.tryParse(
                                                                    StringArgumentType.getString(context, "dimension"));
                                                            if (dimension == null) return 0;
                                                            set(dimension, DoubleArgumentType.getDouble(context, "x"),
                                                                    DoubleArgumentType.getDouble(context, "y"),
                                                                    DoubleArgumentType.getDouble(context, "z"));
                                                            context.getSource().sendFeedback(Component.literal(
                                                                    "Guiding to " + coordinates(active)));
                                                            return 1;
                                                        })))))));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> active = null);
        ClientTickEvents.END_CLIENT_TICK.register(WaypointClient::tick);
        HudElementRegistry.attachElementAfter(VanillaHudElements.INFO_BAR,
                CrazyWorldProgression.id("waypoint_arrow"), WaypointClient::render);
    }

    public static Waypoint active() { return active; }

    /** Replaces how the arrow is drawn (null: CWP's own). */
    public static void setArrowStyle(ArrowStyle style) { arrowStyle = style == null ? DEFAULT_ARROW : style; }

    /** Lets a route planner choose where the arrow points on the way to the goal. */
    public static void setSteering(java.util.function.Function<Waypoint, Vec3> steer) { steering = steer; }

    public static void clear() { active = null; }

    public static void set(Identifier dimension, double x, double y, double z) {
        if (dimension == null || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
            throw new IllegalArgumentException("Waypoint coordinates must be finite");
        active = new Waypoint(dimension, x, y, z);
    }

    public static String coordinates(Waypoint waypoint) {
        return waypoint.x() + ", " + waypoint.y() + ", " + waypoint.z()
                + " (" + waypoint.dimension() + ")";
    }

    private static void tick(Minecraft client) {
        Waypoint waypoint = active;
        if (waypoint == null || client.level == null || client.player == null
                || !client.level.dimension().identifier().equals(waypoint.dimension())) return;
        if (client.player.position().distanceToSqr(waypoint.x(), waypoint.y(), waypoint.z())
                > ARRIVAL_DISTANCE_SQUARED) return;
        active = null;
        client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.15F, 0.8F));
        client.gui.hud.setOverlayMessage(Component.translatable("screen.crazy-world-progression.waypoint.arrived"), false);
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        Minecraft client = Minecraft.getInstance();
        Waypoint waypoint = active;
        if (waypoint == null || client.level == null || client.player == null
                || !client.level.dimension().identifier().equals(waypoint.dimension())) return;
        int guiHeight = graphics.guiHeight();
        var cameraState = client.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        float projectionY = cameraState.projectionMatrix.m11();
        if (guiHeight <= 0 || projectionY <= 0.0F) return;
        var view = client.gameRenderer.mainCamera();
        Vec3 viewForward = vector(view.forwardVector());
        double worldPerPixel = 2.0 * HUD_DEPTH / (projectionY * guiHeight);
        double screenX = graphics.guiWidth() / 2.0, screenY = guiHeight - 54.0;

        // The direction to the steering point, seen from the player's eyes, turns smoothly over time; only its level
        // part counts, measured against where the player looks (also level).
        Vec3 eye = client.player.getEyePosition(delta.getGameTimeDeltaPartialTick(false));
        Vec3 wanted = steering.apply(waypoint).subtract(eye);
        Vec3 direction = smooth(waypoint, wanted.lengthSqr() < 0.0001 ? viewForward : wanted.normalize());
        double heading = heading(direction, client.player.getViewYRot(delta.getGameTimeDeltaPartialTick(false)));

        // Model space: the viewer looks along +Z, tipped down by TILT; the arrow lies level at the middle.
        Vec3 axis = new Vec3(Math.sin(heading), 0, Math.cos(heading));
        Vec3 cross = new Vec3(Math.cos(heading), 0, -Math.sin(heading));
        Vec3 up = new Vec3(0, 1, 0);
        Vec3 forward = new Vec3(0, -Math.sin(TILT), Math.cos(TILT));
        Vec3 screenUp = new Vec3(0, Math.cos(TILT), Math.sin(TILT));
        Vec3 right = new Vec3(1, 0, 0);
        Vec3 camera = forward.scale(-HUD_DEPTH);
        ArrowShape shape = new ArrowShape(Vec3.ZERO, axis, cross, up, worldPerPixel, heading,
                (System.nanoTime() % 3_600_000_000_000L) / 1.0e9);
        try {
            arrowStyle.draw(shape);
        } catch (RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Guide arrow style failed, using CWP's arrow: {}", exception.toString());
            arrowStyle = DEFAULT_ARROW;
            return;
        }
        List<Face> faces = new ArrayList<>(shape.faces);
        // Draw far faces first because the GUI pass does not use depth.
        faces.sort(Comparator.comparingDouble((Face face) -> face.depth(camera, forward)).reversed());
        List<GuiVertex> vertices = new ArrayList<>(faces.size() * 4);
        for (Face face : faces)
            for (Vec3 corner : new Vec3[] {face.a(), face.b(), face.c(), face.d()})
                vertices.add(project(corner, face.color(), camera, right, screenUp, forward, screenX, screenY, worldPerPixel));
        client.gameRenderer.gameRenderState().guiRenderState.addGuiElement(new ArrowRenderState(
                vertices, new ScreenRectangle(0, 0, graphics.guiWidth(), guiHeight)));
        try {
            arrowStyle.decorate(graphics, (int) screenX, (int) screenY,
                    Math.sqrt(client.player.distanceToSqr(waypoint.x(), waypoint.y(), waypoint.z())));
        } catch (RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Guide arrow style failed, using CWP's arrow: {}", exception.toString());
            arrowStyle = DEFAULT_ARROW;
        }
    }

    private static Vec3 vector(org.joml.Vector3fc value) {
        return new Vec3(value.x(), value.y(), value.z());
    }

    /** A model point on the screen: perspective around the arrow's middle, which sits at (screenX, screenY). */
    private static GuiVertex project(Vec3 position, int color, Vec3 camera, Vec3 right, Vec3 up, Vec3 forward,
                                     double screenX, double screenY, double pixel) {
        Vec3 relative = position.subtract(camera);
        double scale = HUD_DEPTH / Math.max(0.05, relative.dot(forward)) / pixel;
        return new GuiVertex((float) (screenX + relative.dot(right) * scale), (float) (screenY - relative.dot(up) * scale), color);
    }

    /**
     * The angle (radians, clockwise seen from above) from where the player looks to the level part of
     * {@code direction}; straight up or down counts as ahead. {@code yaw} is the player's yaw in degrees.
     */
    public static double heading(Vec3 direction, float yaw) {
        double level = Math.sqrt(direction.x * direction.x + direction.z * direction.z);
        if (level < 1.0e-4) return 0;
        // Minecraft: yaw 0 looks south (+Z), 90 west (-X).
        double look = Math.toRadians(yaw);
        double lookX = -Math.sin(look), lookZ = Math.cos(look);
        double dx = direction.x / level, dz = direction.z / level;
        double dot = lookX * dx + lookZ * dz;
        // Seen from above with north up, clockwise is to the player's right: right of (lookX, lookZ) is (-lookZ, lookX).
        double side = -lookZ * dx + lookX * dz;
        return Math.atan2(side, dot);
    }

    private record GuiVertex(float x, float y, int color) { }

    private record ArrowRenderState(List<GuiVertex> vertices, ScreenRectangle bounds)
            implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return ARROW_PIPELINE; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        @Override public ScreenRectangle scissorArea() { return null; }
        @Override public void buildVertices(VertexConsumer consumer) {
            for (GuiVertex vertex : vertices)
                consumer.addVertexWith2DPose(GUI_POSE, vertex.x(), vertex.y()).setColor(vertex.color());
        }
    }

    /**
     * The smoothed world direction: exponential smoothing toward {@code wanted} that does not depend on the frame
     * rate; a new goal (or the first frame) snaps.
     */
    private static Vec3 smooth(Waypoint goal, Vec3 wanted) {
        long now = System.nanoTime();
        double seconds = lastFrame == 0 ? 0 : Math.min(0.25, (now - lastFrame) / 1.0e9);
        lastFrame = now;
        if (smoothedDirection == null || !goal.equals(smoothedFor)) {
            smoothedFor = goal;
            smoothedDirection = wanted;
            return wanted;
        }
        smoothedDirection = smoothStep(smoothedDirection, wanted, seconds, TURN_SECONDS);
        return smoothedDirection;
    }

    /** One step of frame-rate independent smoothing from {@code current} toward {@code wanted} (unit vectors). */
    public static Vec3 smoothStep(Vec3 current, Vec3 wanted, double seconds, double timeConstant) {
        double keep = Math.exp(-seconds / timeConstant);
        Vec3 mixed = current.scale(keep).add(wanted.scale(1 - keep));
        // Opposite directions would cancel out: turn through the side instead.
        if (mixed.lengthSqr() < 1.0e-6) return wanted;
        return mixed.normalize();
    }

    private static void defaultArrow(ArrowShape shape) {
        Vec3 center = shape.center, axis = shape.axis, cross = shape.cross, depth = shape.depth;
        double pixel = shape.pixel;
        Vec3 rear = center.add(axis.scale(-11.0 * pixel));
        Vec3 shoulder = center.add(axis.scale(2.0 * pixel));
        Vec3 tip = center.add(axis.scale(12.0 * pixel));
        for (int side = 0; side < SIDES; side++) {
            double a = Math.PI * 2.0 * side / SIDES;
            double b = Math.PI * 2.0 * (side + 1) / SIDES;
            Vec3 r0 = radial(cross, depth, a, 2.5 * pixel);
            Vec3 r1 = radial(cross, depth, b, 2.5 * pixel);
            Vec3 h0 = radial(cross, depth, a, 5.0 * pixel);
            Vec3 h1 = radial(cross, depth, b, 5.0 * pixel);
            int shaftColor = shade(0xE5A525, a);
            int headColor = shade(0xFFD34D, a);
            shape.quad(rear.add(r0), rear.add(r1), shoulder.add(r1), shoulder.add(r0), shaftColor);
            shape.quad(rear, rear.add(r1), rear.add(r0), rear, 0xFF805018);
            shape.quad(shoulder.add(h0), shoulder.add(h1), tip, tip, headColor);
            shape.quad(shoulder, shoulder.add(h0), shoulder.add(h1), shoulder, 0xFF9C6D24);
            Vec3 glint0 = radial(cross, depth, a, 1.2 * pixel);
            Vec3 glint1 = radial(cross, depth, b, 1.2 * pixel);
            Vec3 glint = tip.add(axis.scale(0.15 * pixel));
            shape.quad(glint, glint.add(glint0), glint.add(glint1), glint, 0xFFFFF3B0);
        }
    }

    private record Face(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int color) {
        double depth(Vec3 camera, Vec3 forward) {
            return a.add(b).add(c).add(d).scale(0.25).subtract(camera).dot(forward);
        }
    }

    private static Vec3 radial(Vec3 cross, Vec3 depth, double angle, double radius) {
        return cross.scale(Math.cos(angle) * radius).add(depth.scale(Math.sin(angle) * radius));
    }

    private static int shade(int rgb, double angle) {
        double light = 0.58 + 0.42 * Math.max(0.0, Math.sin(angle) * 0.7 + Math.cos(angle) * 0.3);
        return 0xFF000000 | ((int) (((rgb >> 16) & 255) * light) << 16)
                | ((int) (((rgb >> 8) & 255) * light) << 8) | (int) ((rgb & 255) * light);
    }

}
