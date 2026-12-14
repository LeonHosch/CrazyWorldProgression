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
 * A local waypoint with a camera-anchored 3D arrow above the XP bar. The arrow turns smoothly: the direction it points
 * in (in the world, from the player's eyes) follows the steering point with a short exponential delay and only snaps
 * when the goal changes. How it is drawn can be replaced by a content mod ({@link #setArrowStyle}).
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
     * Where the arrow is and what way it points, for an {@link ArrowStyle}: {@code center} the arrow's middle,
     * {@code axis} the direction it points (unit), {@code cross} and {@code depth} two unit vectors across it,
     * {@code pixel} the size of one GUI pixel there and {@code seconds} a running time for animation. Quads are
     * projected onto the screen and drawn far faces first (the HUD has no depth buffer).
     */
    public static final class ArrowShape {
        public final Vec3 center, axis, cross, depth;
        public final double pixel, seconds;
        private final List<Face> faces = new ArrayList<>();

        ArrowShape(Vec3 center, Vec3 axis, Vec3 cross, Vec3 depth, double pixel, double seconds) {
            this.center = center;
            this.axis = axis;
            this.cross = cross;
            this.depth = depth;
            this.pixel = pixel;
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
        Vec3 camera = cameraState.pos;
        var view = client.gameRenderer.mainCamera();
        Vec3 forward = vector(view.forwardVector());
        Vec3 up = vector(view.upVector());
        Vec3 right = vector(view.leftVector()).scale(-1.0);
        double worldPerPixel = 2.0 * HUD_DEPTH / (projectionY * guiHeight);
        double screenY = guiHeight - 54.0;
        double heightFromCenter = (guiHeight / 2.0 - screenY) * worldPerPixel;
        Vec3 anchor = camera.add(forward.scale(HUD_DEPTH)).add(up.scale(heightFromCenter));

        // The direction to the steering point, seen from the player's eyes, turns smoothly over time; the arrow aims
        // from its own rendered position at the smoothed point (toward or away from the camera too).
        Vec3 eye = client.player.getEyePosition(delta.getGameTimeDeltaPartialTick(false));
        Vec3 wanted = steering.apply(waypoint).subtract(eye);
        double distance = Math.max(4.0, wanted.length());
        Vec3 direction = smooth(waypoint, wanted.lengthSqr() < 0.0001 ? forward : wanted.normalize());
        Vec3 destination = eye.add(direction.scale(distance)).subtract(anchor);
        Vec3 axis = destination.lengthSqr() < 0.0001 ? forward : destination.normalize();
        Vec3 reference = Math.abs(axis.dot(right)) < 0.95 ? right : up;
        Vec3 cross = reference.subtract(axis.scale(axis.dot(reference))).normalize();
        Vec3 radialDepth = axis.cross(cross).normalize();
        ArrowShape shape = new ArrowShape(anchor, axis, cross, radialDepth, worldPerPixel,
                (System.nanoTime() % 3_600_000_000_000L) / 1.0e9);
        try {
            arrowStyle.draw(shape);
        } catch (RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Guide arrow style failed, using CWP's arrow: {}", exception.toString());
            arrowStyle = DEFAULT_ARROW;
            return;
        }
        List<Face> faces = new ArrayList<>(shape.faces);
        // Draw far faces first because the GUI pass does not use world depth.
        faces.sort(Comparator.comparingDouble((Face face) -> face.depth(camera, forward)).reversed());
        List<GuiVertex> vertices = new ArrayList<>(faces.size() * 4);
        for (Face face : faces) {
            vertices.add(project(face.a(), face.color(), camera, right, up, forward,
                    graphics.guiWidth(), guiHeight, cameraState.projectionMatrix.m00(), projectionY));
            vertices.add(project(face.b(), face.color(), camera, right, up, forward,
                    graphics.guiWidth(), guiHeight, cameraState.projectionMatrix.m00(), projectionY));
            vertices.add(project(face.c(), face.color(), camera, right, up, forward,
                    graphics.guiWidth(), guiHeight, cameraState.projectionMatrix.m00(), projectionY));
            vertices.add(project(face.d(), face.color(), camera, right, up, forward,
                    graphics.guiWidth(), guiHeight, cameraState.projectionMatrix.m00(), projectionY));
        }
        client.gameRenderer.gameRenderState().guiRenderState.addGuiElement(new ArrowRenderState(
                vertices, new ScreenRectangle(0, 0, graphics.guiWidth(), guiHeight)));
        try {
            arrowStyle.decorate(graphics, graphics.guiWidth() / 2, (int) screenY,
                    Math.sqrt(client.player.distanceToSqr(waypoint.x(), waypoint.y(), waypoint.z())));
        } catch (RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Guide arrow style failed, using CWP's arrow: {}", exception.toString());
            arrowStyle = DEFAULT_ARROW;
        }
    }

    private static Vec3 vector(org.joml.Vector3fc value) {
        return new Vec3(value.x(), value.y(), value.z());
    }

    private static GuiVertex project(Vec3 position, int color, Vec3 camera, Vec3 right, Vec3 up, Vec3 forward,
                                     int width, int height, float projectionX, float projectionY) {
        Vec3 relative = position.subtract(camera);
        double depth = Math.max(0.05, relative.dot(forward));
        return new GuiVertex((float) (width * 0.5 + relative.dot(right) * projectionX * width * 0.5 / depth),
                (float) (height * 0.5 - relative.dot(up) * projectionY * height * 0.5 / depth), color);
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
