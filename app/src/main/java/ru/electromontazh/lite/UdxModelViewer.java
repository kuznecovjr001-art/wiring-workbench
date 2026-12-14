package ru.electromontazh.lite;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.TextureView;

import com.google.android.filament.Camera;
import com.google.android.filament.Engine;
import com.google.android.filament.EntityManager;
import com.google.android.filament.Filament;
import com.google.android.filament.IndirectLight;
import com.google.android.filament.LightManager;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Renderer;
import com.google.android.filament.Scene;
import com.google.android.filament.SwapChain;
import com.google.android.filament.View;
import com.google.android.filament.Viewport;
import com.google.android.filament.android.UiHelper;
import com.google.android.filament.gltfio.AssetLoader;
import com.google.android.filament.gltfio.FilamentAsset;
import com.google.android.filament.gltfio.Gltfio;
import com.google.android.filament.gltfio.ResourceLoader;
import com.google.android.filament.gltfio.UbershaderProvider;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One GLB on a TextureView through Google Filament. Renders only when something changed (no background loop):
 * one finger orbits, two fingers pan and pinch-zoom, double tap resets, a tap picks the touched part, a long press
 * picks it for a context menu.
 * All calls on the main thread; {@link #destroy()} frees every GPU object.
 */
final class UdxModelViewer {
    interface Listener { void onPick(String nodeName); }

    private static Boolean available;

    /** False when the native Filament libraries cannot load (unsupported ABI/device, JVM unit tests). */
    static synchronized boolean available() {
        if (available == null) {
            try { Filament.init(); Gltfio.init(); available = true; }
            catch (Throwable e) { available = false; }
        }
        return available;
    }

    final TextureView surface;
    private final Engine engine;
    private final Renderer renderer;
    private final Scene scene;
    private final View view;
    private final Camera camera;
    private final int cameraEntity, sun, fill;
    private final IndirectLight ambient;
    private final com.google.android.filament.Texture studio;
    private final UiHelper ui = new UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK);
    private final UbershaderProvider materials;
    private final AssetLoader loader;
    private final ResourceLoader resources;
    private final FilamentAsset asset;
    private final Map<Integer, MaterialInstance[]> highlighted = new HashMap<>();
    private final List<MaterialInstance> highlightCopies = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SwapChain swapChain;
    private boolean paused, framePending, destroyed;
    private Listener listener, longListener;
    // A confirmed tap can arrive after the Android double-tap delay and Filament resolves it a frame later.
    private long pickEpoch;
    /** When set, a tap reports the nearest node (the tapped one or an ancestor) whose name passes it — whole-cabinet scenes. */
    private java.util.function.Predicate<String> pickable;
    /** Double tap; the connector view returns to its isometric preset. */
    private Runnable home = () -> preset("iso");
    private String presetName="iso";
    private java.util.function.Consumer<String> faceChanged;

    void bindFace(java.util.function.Consumer<String> listener) {
        faceChanged=listener;
        if (listener!=null) listener.accept(presetName);
    }

    private void face(String name) {
        if (name.equals(presetName)) return;
        presetName=name;
        if (faceChanged!=null) faceChanged.accept(name);
    }
    /** Debug builds only: frames rendered per second while the model moves, read with `adb logcat -s udx3d`. */
    private final boolean debug;
    private long fpsWindow; private int fpsFrames; private long frameNanosMax;

    // orbit camera around the model centre; glTF is Y-up, contact side +Y
    private final double[] centre = new double[3];
    private double radius, yaw, pitch, dist;
    private final double[] target = new double[3];
    private double aspect = 1;
    private final double[] fullHalf = new double[3];
    private double[] framedHalf;
    private double framedRadius;
    private boolean automatic;
    /** Section view: the near plane goes through the camera target, so everything in front of it is cut away. */
    private boolean section;
    private final Map<MaterialInstance, Material.CullingMode> culling = new HashMap<>();

    @SuppressLint("ClickableViewAccessibility")
    UdxModelViewer(Context context, ByteBuffer glb, int background) {
        this(context, glb, background, "3D model of separation");
    }

    UdxModelViewer(Context context, ByteBuffer glb, int background, String what) {
        debug = (context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        engine = Engine.create();
        renderer = engine.createRenderer();
        scene = engine.createScene();
        view = engine.createView();
        cameraEntity = EntityManager.get().create();
        camera = engine.createCamera(cameraEntity);
        view.setScene(scene); view.setCamera(camera);
        Renderer.ClearOptions clear = new Renderer.ClearOptions();
        // clear colour is linear: undo the sRGB curve of the theme colour
        clear.clearColor = new double[]{Math.pow(Color.red(background) / 255.0, 2.2), Math.pow(Color.green(background) / 255.0, 2.2), Math.pow(Color.blue(background) / 255.0, 2.2), 1.0};
        clear.clear = true;
        renderer.setClearOptions(clear);
        camera.setExposure(16f, 1f / 125f, 100f);

        sun = EntityManager.get().create();
        new LightManager.Builder(LightManager.Type.DIRECTIONAL).color(1f, 1f, 1f).intensity(75_000f)
                .direction(0.35f, -1f, -0.55f).castShadows(false).build(engine, sun);
        fill = EntityManager.get().create();
        new LightManager.Builder(LightManager.Type.DIRECTIONAL).color(1f, 1f, 1f).intensity(45_000f)
                .direction(-0.3f, 1f, 0.45f).castShadows(false).build(engine, fill);
        studio = studioCubemap(engine);
        ambient = new IndirectLight.Builder().reflections(studio).irradiance(1, new float[]{1f, 1f, 1f}).intensity(22_000f).build(engine);
        scene.addEntity(sun); scene.addEntity(fill); scene.setIndirectLight(ambient);

        materials = new UbershaderProvider(engine);
        loader = new AssetLoader(engine, materials, EntityManager.get());
        resources = new ResourceLoader(engine);
        asset = loader.createAsset(glb);
        if (asset == null) { destroyCore(); throw new IllegalArgumentException("GLB not readable"); }
        resources.loadResources(asset);
        asset.releaseSourceData();
        scene.addEntities(asset.getEntities());
        float[] c = asset.getBoundingBox().getCenter(), h = asset.getBoundingBox().getHalfExtent();
        for (int i = 0; i < 3; i++) { centre[i] = c[i]; fullHalf[i] = h[i]; }
        radius = Math.max(1e-3, Math.sqrt(h[0] * h[0] + h[1] * h[1] + h[2] * h[2]));

        surface = new TextureView(context);
        surface.setContentDescription(what + ". One finger — spinning, two — shifting and scale, two touch — dropping a species.");
        ui.setRenderCallback(new UiHelper.RendererCallback() {
            @Override public void onNativeWindowChanged(Surface s) {
                pickEpoch++;
                if (swapChain != null) engine.destroySwapChain(swapChain);
                swapChain = engine.createSwapChain(s);
                requestFrame();
            }
            @Override public void onDetachedFromSurface() {
                pickEpoch++;
                if (swapChain != null) { engine.destroySwapChain(swapChain); engine.flushAndWait(); swapChain = null; }
            }
            @Override public void onResized(int w, int hgt) {
                if (destroyed || w <= 0 || hgt <= 0) return;
                view.setViewport(new Viewport(0, 0, w, hgt));
                aspect = (double) w / hgt;
                if (automatic && (flight == null || !flight.isRunning())) dist = fit(yaw,pitch);
                updateCamera();
            }
        });
        ui.attachTo(surface);
        installGestures(context);
        preset("iso");
    }

    /** A toolbar selection may follow a tap still waiting for double-tap detection or a GPU hit. */
    void cancelPendingPick() { pickEpoch++; }

    void setListener(Listener l) { cancelPendingPick(); listener = l; }

    void setPickable(java.util.function.Predicate<String> p) { pickable = p; }

    void setHome(Runnable r) { home = r; }

    void setLongPressListener(Listener l) { pickEpoch++; longListener = l; }

    private void projection() {
        // a connector keeps 2 mm…5 m; a whole cabinet (radius ~1 m) gets planes that follow its size
        double near = section ? Math.max(0.002, dist) : Math.max(0.002, radius / 1000);
        camera.setProjection(35.0, aspect, near, Math.max(5.0, Math.max(radius * 12, dist + radius * 4)), Camera.Fov.VERTICAL);
    }

    /**
     * Section through the point the camera looks at, square to the view: with the view aligned to a plane of the
     * cabinet it is the section along that axis. Back faces are drawn while it is on, so cut parts show their inside
     * instead of vanishing. Filament has no user clip planes; the near plane does the cut.
     */
    void section(boolean on) {
        if (section == on) return;
        section = on;
        pickEpoch++;
        for (MaterialInstance mi : asset.getInstance().getMaterialInstances()) {
            if (on) { culling.put(mi, mi.getCullingMode()); mi.setCullingMode(Material.CullingMode.NONE); }
            else { Material.CullingMode c = culling.get(mi); if (c != null) mi.setCullingMode(c); }
        }
        if (!on) culling.clear();
        projection();
        requestFrame();
    }

    boolean section() { return section; }

    /** Whole model in view from the given direction (degrees; yaw 0 looks from +Z, pitch 90 from above). */
    void look(double yawDeg, double pitchDeg) {
        cancelFlight();
        System.arraycopy(centre, 0, target, 0, 3);
        yaw = yawDeg; pitch = pitchDeg;
        automatic = true; framedHalf = fullHalf; framedRadius = radius;
        dist = fit(yaw,pitch);
        updateCamera();
    }

    private double fit(double azimuth,double elevation) {
        return ModelFraming.distance(framedHalf,azimuth,elevation,aspect,framedRadius) * (1 + 0.25 * explodeAmount);
    }

    private void cancelFlight() {
        if (flight != null) { flight.cancel(); flight = null; }
    }

    private void manualCamera() {
        cancelFlight();
        automatic = false;
    }

    /**
     * Soft studio environment for reflections, generated in code (no asset): bright above, grey around, darker below.
     * Without it metallic PBR surfaces (frame, levers, contacts) render black.
     */
    private static com.google.android.filament.Texture studioCubemap(Engine engine) {
        int n = 16;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocateDirect(n * n * 4 * 6);
        for (int face = 0; face < 6; face++)
            for (int row = 0; row < n; row++)
                for (int col = 0; col < n; col++) {
                    // height of the direction: +Y face up, -Y face down, side faces from top row to bottom row
                    float y = face == 2 ? 1f : face == 3 ? -1f : 1f - 2f * (row + 0.5f) / n;
                    float v = y > 0 ? 0.55f + 0.40f * y : 0.55f + 0.30f * y;
                    byte c = (byte) Math.round(255 * Math.max(0, Math.min(1, v)));
                    b.put(c).put(c).put(c).put((byte) 255);
                }
        b.flip();
        com.google.android.filament.Texture t = new com.google.android.filament.Texture.Builder().width(n).height(n).levels(1)
                .sampler(com.google.android.filament.Texture.Sampler.SAMPLER_CUBEMAP).format(com.google.android.filament.Texture.InternalFormat.RGBA8).build(engine);
        t.setImage(engine, 0, 0, 0, 0, n, n, 6, new com.google.android.filament.Texture.PixelBufferDescriptor(b,
                com.google.android.filament.Texture.Format.RGBA, com.google.android.filament.Texture.Type.UBYTE));
        return t;
    }

    /** "front" — contact side, "rear" — wire side, "iso" — three-quarter view. */
    void preset(String name) {
        face(name);
        cancelFlight();
        System.arraycopy(centre, 0, target, 0, 3);
        if ("front".equals(name)) { yaw = -90; pitch = 90; }
        else if ("rear".equals(name)) { yaw = 90; pitch = -90; }
        else { yaw = -35; pitch = 38; }
        automatic = true; framedHalf = fullHalf; framedRadius = radius;
        dist = fit(yaw,pitch);
        updateCamera();
    }

    void highlight(Collection<String> nodeNames) {
        List<Integer> entities = new ArrayList<>();
        for (String name : nodeNames) for (int e : asset.getEntitiesByName(name)) entities.add(e);
        highlightEntities(entities);
    }

    /** Highlights the named nodes with everything under them (an assembly node has no mesh of its own). */
    void highlightTrees(Collection<String> nodeNames) { highlightEntities(trees(nodeNames)); }

    private void highlightEntities(Collection<Integer> entities) {
        clearHighlight();
        RenderableManager rm = engine.getRenderableManager();
        for (int e : entities) {
            int ri = rm.getInstance(e);
            if (ri == 0) continue;
            int n = rm.getPrimitiveCount(ri);
            MaterialInstance[] original = new MaterialInstance[n];
            for (int p = 0; p < n; p++) {
                original[p] = rm.getMaterialInstanceAt(ri, p);
                MaterialInstance copy = MaterialInstance.duplicate(original[p], "highlight");
                copy.setParameter("baseColorFactor", 0.10f, 0.45f, 1.0f, 1.0f); // blue: yellow is reserved for the real labels
                copy.setParameter("emissiveFactor", 0.02f, 0.12f, 0.35f);
                highlightCopies.add(copy);
                rm.setMaterialInstanceAt(ri, p, copy);
            }
            highlighted.put(e, original);
        }
        requestFrame();
    }

    void clearHighlight() {
        RenderableManager rm = engine.getRenderableManager();
        for (Map.Entry<Integer, MaterialInstance[]> x : highlighted.entrySet()) {
            int ri = rm.getInstance(x.getKey());
            for (int p = 0; p < x.getValue().length; p++) rm.setMaterialInstanceAt(ri, p, x.getValue()[p]);
        }
        highlighted.clear();
        for (MaterialInstance m : highlightCopies) engine.destroyMaterialInstance(m);
        highlightCopies.clear();
        requestFrame();
    }

    void setVisible(Collection<String> nodeNames, boolean visible) {
        pickEpoch++;
        for (String name : nodeNames) for (int e : asset.getEntitiesByName(name)) {
            if (visible) scene.addEntity(e); else scene.removeEntity(e);
        }
        requestFrame();
    }

    /** Shows or hides the named nodes together with their descendants (the scene is a flat list of entities). */
    void setTreesVisible(Collection<String> nodeNames, boolean visible) {
        pickEpoch++;
        // one native call for the whole set: hiding a unit of hundreds of parts no longer stalls the frame
        int[] all = ints(trees(nodeNames));
        if (visible) scene.addEntities(all); else scene.removeEntities(all);
        requestFrame();
    }

    private static int[] ints(List<Integer> list) { int[] out = new int[list.size()]; for (int i = 0; i < out.length; i++) out[i] = list.get(i); return out; }

    /** Points the camera at the given part trees and keeps the current direction; {@code fly} moves there smoothly. */
    void frame(Collection<String> partNames, boolean fly) { frame(partNames, fly, Double.NaN, Double.NaN); }

    /**
     * Points the camera at the given part trees (null: the whole model) looking from {@code yawDeg}/{@code pitchDeg}
     * as in {@link #look}; NaN keeps the current direction. {@code fly} moves there smoothly.
     */
    void frame(Collection<String> partNames, boolean fly, double yawDeg, double pitchDeg) {
        double[] to = centre.clone();
        if (partNames == null) { framedHalf=fullHalf; framedRadius=radius; }
        else {
            float[] box = framedBox(partNames);
            if (box == null) return;
            framedHalf=new double[3];
            double r = 0;
            for (int i = 0; i < 3; i++) {
                to[i] = (box[i] + box[3 + i]) / 2;
                framedHalf[i] = (box[3 + i] - box[i]) / 2;
                r = Math.max(r, framedHalf[i]);
            }
            framedRadius = Math.max(radius * 0.05, r * 1.8);
        }
        double toYaw = Double.isNaN(yawDeg) ? yaw : yaw + turn(yaw, yawDeg), toPitch = Double.isNaN(pitchDeg) ? pitch : pitchDeg;
        cancelFlight();
        automatic = true;
        if (!fly || !MainActivity.motion()) {
            System.arraycopy(to, 0, target, 0, 3);
            yaw = toYaw; pitch = toPitch; dist = fit(yaw,pitch); updateCamera(); return;
        }
        double[] from = target.clone(); double fromDist = dist, fromYaw = yaw, fromPitch = pitch;
        android.animation.ValueAnimator anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        flight = anim;
        anim.setDuration(650); anim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
        anim.addUpdateListener(x -> {
            if (destroyed) { x.cancel(); return; }
            float t = (float) x.getAnimatedValue();
            for (int i = 0; i < 3; i++) target[i] = from[i] + (to[i] - from[i]) * t;
            dist = fromDist + (fit(toYaw,toPitch) - fromDist) * t;
            yaw = fromYaw + (toYaw - fromYaw) * t; pitch = fromPitch + (toPitch - fromPitch) * t;
            updateCamera();
        });
        anim.start();
    }

    private android.animation.ValueAnimator flight;

    /** Shortest signed turn in degrees from one yaw to another, so the camera never spins the long way round. */
    static double turn(double from, double to) {
        double d = ((to - from) % 360 + 360) % 360;
        return d > 180 ? d - 360 : d;
    }

    void frame(Collection<String> partNames) { frame(partNames, false); }

    /** Search and isolation frame the part where it is visible. Neighbour lookup still uses the assembly. */
    private float[] framedBox(Collection<String> names) {
        if (explodeAmount==0 || exploded==null) return box(names);
        float[] out=null;
        for (String name:names) for (int entity:asset.getEntitiesByName(name))
            out=union(out,worldBox(entity));
        return out;
    }

    /** World boxes of named part trees as assembled, computed once per viewer. */
    private final Map<String, float[]> boxes = new HashMap<>();

    /** {minX, minY, minZ, maxX, maxY, maxZ} of the union of named part trees as assembled; null when none has meshes. */
    float[] box(Collection<String> names) {
        float[] out = null;
        boolean reassembled = false;
        for (String name : names) {
            if (!boxes.containsKey(name)) {
                // boxes are cached as assembled: measure with the explode taken back for a moment
                if (!reassembled && exploded != null && explodeAmount != 0) { place(0); reassembled = true; }
                float[] b = null;
                for (int e : asset.getEntitiesByName(name)) b = union(b, worldBox(e));
                boxes.put(name, b);
            }
            out = union(out, boxes.get(name));
        }
        if (reassembled) place(explodeAmount);
        return out;
    }

    float[] boxOf(String name) { return box(java.util.Collections.singletonList(name)); }

    /** Boxes of the given candidates (computed and cached on demand). */
    Map<String, float[]> boxesOf(Collection<String> names) {
        Map<String, float[]> out = new HashMap<>();
        for (String n : names) out.put(n, boxOf(n));
        return out;
    }

    private static float[] union(float[] a, float[] b) {
        if (a == null) return b == null ? null : b.clone();
        if (b == null) return a;
        for (int i = 0; i < 3; i++) { a[i] = Math.min(a[i], b[i]); a[3 + i] = Math.max(a[3 + i], b[3 + i]); }
        return a;
    }

    /**
     * Parts near the focus: those whose box meets the focus box grown by {@code margin} metres on every side. Pure, so
     * the choice of what stays around a device is tested without a GPU.
     */
    static List<String> neighbours(Map<String, float[]> boxes, float[] focus, float margin) {
        List<String> out = new ArrayList<>();
        if (focus == null) return out;
        for (Map.Entry<String, float[]> e : boxes.entrySet()) {
            float[] b = e.getValue();
            if (b == null) continue;
            boolean meets = true;
            for (int i = 0; i < 3 && meets; i++) meets = b[3 + i] >= focus[i] - margin && b[i] <= focus[3 + i] + margin;
            if (meets) out.add(e.getKey());
        }
        return out;
    }

    /**
     * The box that overlaps {@code focus} by the largest volume, null when none overlaps: the panel a row of connectors
     * passes through (a side panel only touching the row's edge overlaps by nothing).
     */
    static String mostOverlap(Map<String, float[]> boxes, float[] focus) {
        String best = null; double most = 0;
        if (focus == null) return null;
        for (Map.Entry<String, float[]> e : boxes.entrySet()) {
            float[] b = e.getValue();
            if (b == null) continue;
            double v = 1;
            for (int i = 0; i < 3; i++) v *= Math.max(0, Math.min(b[3 + i], focus[3 + i]) - Math.max(b[i], focus[i]));
            if (v > most) { most = v; best = e.getKey(); }
        }
        return best;
    }

    /** Only these part trees stay in the scene; the rest of the model is taken out of view (nothing is deleted). */
    void showOnly(Collection<String> names) {
        scene.removeEntities(asset.getEntities());
        scene.addEntities(ints(trees(names)));
        respectExplode();
        requestFrame();
    }

    /** The whole model back in the scene. */
    void showAll() { scene.addEntities(asset.getEntities()); respectExplode(); requestFrame(); }

    private void respectExplode() {
        if (explodeAmount > 0 && plan != null && !plan.hidden.isEmpty()) setTreesVisible(plan.hidden,false);
    }

    /** {minX…maxZ} of a part tree in world space as it stands now; null without meshes. */
    private float[] worldBox(int root) {
        com.google.android.filament.TransformManager tm = engine.getTransformManager();
        RenderableManager rm = engine.getRenderableManager();
        float[] out = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE}, w = new float[16], c = new float[4];
        boolean any = false;
        for (int e : subtree(root)) {
            int ri = rm.getInstance(e), ti = tm.getInstance(e);
            if (ri == 0 || ti == 0) continue;
            com.google.android.filament.Box b = rm.getAxisAlignedBoundingBox(ri, new com.google.android.filament.Box());
            float[] bc = b.getCenter(), bh = b.getHalfExtent();
            tm.getWorldTransform(ti, w);
            // all 8 corners: a part rotated in STEP has a different world box than its centre ± half extent
            for (int k = 0; k < 8; k++) {
                android.opengl.Matrix.multiplyMV(c, 0, w, 0, new float[]{bc[0] + ((k & 1) == 0 ? -bh[0] : bh[0]), bc[1] + ((k & 2) == 0 ? -bh[1] : bh[1]), bc[2] + ((k & 4) == 0 ? -bh[2] : bh[2]), 1}, 0);
                for (int i = 0; i < 3; i++) { out[i] = Math.min(out[i], c[i]); out[3 + i] = Math.max(out[3 + i], c[i]); }
            }
            any = true;
        }
        return any ? out : null;
    }

    /** Rest local transform and the full offset in the parent's frame of every moving group root ({@link ExplodePlan}). */
    private Map<Integer, float[][]> exploded;
    private ExplodePlan plan;
    private ExplodePlan assembledPlan;

    ExplodePlan cabinetPlan(CabinetSceneManifest manifest) {
        if (assembledPlan == null) {
            assemble();
            assembledPlan = ExplodePlan.build(manifest, this::boxOf);
        }
        return assembledPlan;
    }
    /** The moves of each entity of {@link #exploded} with their steps in the parent's frame: a part may move in two phases. */
    private final Map<Integer, List<Object[]>> moveOf = new HashMap<>();

    /**
     * Exploded view by phases (owner 27.10.2026): housing, then the control unit rolled out whole, then the panels —
     * only the roots of the plan's groups move, by a pure function of {@code t}; parts the plan cannot place are hidden
     * while t > 0. The camera backs off by up to a quarter so the parts stay in view. Positions in the data never change.
     */
    void explode(ExplodePlan p, float t) {
        pickEpoch++;
        com.google.android.filament.TransformManager tm = engine.getTransformManager();
        if (exploded == null || plan != p) {
            if (exploded != null) { float was = explodeAmount; explodeAmount = 0; apply(0, was); }
            exploded = new HashMap<>(); moveOf.clear(); plan = p;
            for (ExplodePlan.Move mv : p.moves)
                for (int e : asset.getEntitiesByName(mv.node)) {
                    int ti = tm.getInstance(e);
                    if (ti == 0) continue;
                    float[] parent = new float[16];
                    int up = tm.getParent(ti);
                    if (up != 0 && tm.getInstance(up) != 0) tm.getWorldTransform(tm.getInstance(up), parent); else android.opengl.Matrix.setIdentityM(parent, 0);
                    float[] step = localStep(mv.offset, new double[3], parent);
                    if (step == null) continue;
                    if (!exploded.containsKey(e)) exploded.put(e, new float[][]{tm.getTransform(ti, new float[16])});
                    moveOf.computeIfAbsent(e, k -> new ArrayList<>()).add(new Object[]{step, mv});
                }
        }
        float was = explodeAmount;
        explodeAmount = t;
        apply(t, was);
    }

    /** Explode amount now on screen (0 = assembled). */
    private float explodeAmount;

    /** Back to the assembled model; nothing to do when it was never exploded. */
    void assemble() {
        pickEpoch++;
        if (exploded == null || explodeAmount == 0) return;
        float was = explodeAmount;
        explodeAmount = 0;
        apply(0, was);
    }

    /** The group roots at t, nothing else (a box measured as assembled puts them back for a moment). */
    private void place(float t) {
        com.google.android.filament.TransformManager tm = engine.getTransformManager();
        for (Map.Entry<Integer, float[][]> x : exploded.entrySet()) {
            float[] m = x.getValue()[0].clone();
            for (Object[] sm : moveOf.get(x.getKey())) {
                float[] step = (float[]) sm[0];
                float k = ((ExplodePlan.Move) sm[1]).progress(t);
                for (int i = 0; i < 3; i++) m[12 + i] += step[i] * k;
            }
            tm.setTransform(tm.getInstance(x.getKey()), m);
        }
    }

    private void apply(float t, float was) {
        place(t);
        if (plan != null && !plan.hidden.isEmpty() && (t > 0) != (was > 0)) setTreesVisible(plan.hidden, t == 0);
        // back off with the explode, and come back: the user's own zoom is kept as a ratio
        dist *= (1 + 0.25 * t) / (1 + 0.25 * was);
        updateCamera();
        requestFrame();
    }

    /** World offset centre→part expressed in the parent's local frame (w = 0: a direction); null if the parent is singular. */
    static float[] localStep(float[] part, double[] modelCentre, float[] parentWorld) {
        float[] inv = new float[16], out = new float[4];
        if (!android.opengl.Matrix.invertM(inv, 0, parentWorld, 0)) return null;
        android.opengl.Matrix.multiplyMV(out, 0, inv, 0, new float[]{part[0] - (float) modelCentre[0], part[1] - (float) modelCentre[1], part[2] - (float) modelCentre[2], 0}, 0);
        return new float[]{out[0], out[1], out[2]};
    }

    private List<Integer> subtree(int root) {
        List<Integer> out = new ArrayList<>();
        out.add(root);
        return walk(out);
    }

    private List<Integer> trees(Collection<String> nodeNames) {
        List<Integer> roots = new ArrayList<>();
        for (String name : nodeNames) for (int e : asset.getEntitiesByName(name)) roots.add(e);
        return walk(roots);
    }

    private List<Integer> walk(List<Integer> roots) {
        com.google.android.filament.TransformManager tm = engine.getTransformManager();
        List<Integer> out = new ArrayList<>();
        java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>(roots);
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        while (!todo.isEmpty()) {
            int e = todo.poll();
            if (!seen.add(e)) continue;
            out.add(e);
            int ti = tm.getInstance(e);
            if (ti != 0 && tm.getChildCount(ti) > 0) for (int c : tm.getChildren(ti, null)) todo.add(c);
        }
        return out;
    }

    /** Name of the tapped entity or, with {@link #setPickable}, of its nearest ancestor that passes the filter. */
    private String pickedName(int entity) {
        if (entity == 0) return null;
        if (pickable == null) return asset.getName(entity);
        com.google.android.filament.TransformManager tm = engine.getTransformManager();
        for (int e = entity, guard = 0; e != 0 && guard < 64; guard++) {
            String n = asset.getName(e);
            if (n != null && pickable.test(n)) return n;
            int ti = tm.getInstance(e);
            e = ti == 0 ? 0 : tm.getParent(ti);
        }
        return null;
    }

    void pause() { pickEpoch++; paused = true; }
    void resume() { paused = false; requestFrame(); }

    void destroy() {
        faceChanged=null;
        if (destroyed) return;
        destroyed = true;
        cancelFlight();
        assembledPlan = null;
        Choreographer.getInstance().removeFrameCallback(frame);
        ui.detach();
        clearHighlight();
        scene.removeEntities(asset.getEntities());
        loader.destroyAsset(asset);
        destroyCore();
    }

    private void destroyCore() {
        resources.destroy(); loader.destroy(); materials.destroyMaterials(); materials.destroy();
        engine.destroyEntity(sun); engine.destroyEntity(fill); engine.destroyIndirectLight(ambient); engine.destroyTexture(studio);
        EntityManager.get().destroy(sun); EntityManager.get().destroy(fill);
        engine.destroyRenderer(renderer); engine.destroyView(view); engine.destroyScene(scene);
        engine.destroyCameraComponent(cameraEntity); EntityManager.get().destroy(cameraEntity);
        if (swapChain != null) engine.destroySwapChain(swapChain);
        engine.destroy();
    }

    // ------------------------------------------------------------------ rendering on demand
    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long nanos) {
            framePending = false;
            if (destroyed || paused || swapChain == null || !ui.isReadyToRender()) return;
            long t0 = System.nanoTime();
            if (renderer.beginFrame(swapChain, nanos)) { renderer.render(view); renderer.endFrame(); if (debug) countFrame(nanos, System.nanoTime() - t0); }
            else requestFrame(); // GPU busy: retry next vsync instead of dropping the update
        }
    };

    private void countFrame(long nanos, long cost) {
        if (nanos - fpsWindow > 1_000_000_000L) {
            if (fpsFrames > 1) android.util.Log.d("udx3d", "fps=" + fpsFrames + " maxCpuFrameMs=" + frameNanosMax / 1_000_000);
            fpsWindow = nanos; fpsFrames = 0; frameNanosMax = 0;
        }
        fpsFrames++; frameNanosMax = Math.max(frameNanosMax, cost);
    }

    private void requestFrame() {
        if (framePending || destroyed) return;
        framePending = true;
        Choreographer.getInstance().postFrameCallback(frame);
    }

    private void updateCamera() {
        pickEpoch++;
        double p = Math.toRadians(pitch), y = Math.toRadians(yaw);
        double[] dir = {Math.cos(p) * Math.sin(y), Math.sin(p), Math.cos(p) * Math.cos(y)};
        double[] right = {Math.cos(y), 0, -Math.sin(y)};
        double[] up = {dir[1] * right[2] - dir[2] * right[1], dir[2] * right[0] - dir[0] * right[2], dir[0] * right[1] - dir[1] * right[0]};
        camera.lookAt(target[0] + dir[0] * dist, target[1] + dir[1] * dist, target[2] + dir[2] * dist,
                target[0], target[1], target[2], up[0], up[1], up[2]);
        projection(); // The cut and far clipping distance follow the zoom and the viewport.
        requestFrame();
    }

    private void pan(float dx, float dy) {
        double p = Math.toRadians(pitch), y = Math.toRadians(yaw);
        double[] dir = {Math.cos(p) * Math.sin(y), Math.sin(p), Math.cos(p) * Math.cos(y)};
        double[] right = {Math.cos(y), 0, -Math.sin(y)};
        double[] up = {dir[1] * right[2] - dir[2] * right[1], dir[2] * right[0] - dir[0] * right[2], dir[0] * right[1] - dir[1] * right[0]};
        double s = 2 * dist * Math.tan(Math.toRadians(17.5)) / Math.max(1, surface.getHeight());
        for (int i = 0; i < 3; i++) target[i] += (-dx * right[i] + dy * up[i]) * s;
        // keep the model reachable: the target never leaves the model's bounding sphere
        double d = 0; for (int i = 0; i < 3; i++) d += (target[i] - centre[i]) * (target[i] - centre[i]);
        if (d > radius * radius) { double k = radius / Math.sqrt(d); for (int i = 0; i < 3; i++) target[i] = centre[i] + (target[i] - centre[i]) * k; }
        updateCamera();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void installGestures(Context context) {
        android.view.View.OnTouchListener touch=gestures(context, () -> home.run(), (x, y) -> pick(x, y, listener), this::longPick,
                (dx, dy) -> { manualCamera(); face(""); yaw -= dx * 0.4; pitch = Math.max(-90, Math.min(90, pitch + dy * 0.4)); updateCamera(); },
                (dx, dy) -> { manualCamera(); pan(dx,dy); },
                factor -> { manualCamera(); dist = ModelFraming.zoom(radius,dist,factor,aspect); updateCamera(); },()->pickEpoch);
        surface.setOnTouchListener((view,event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && flight != null && flight.isRunning()) manualCamera();
            return touch.onTouch(view,event);
        });
    }

    /** The real input path is testable without creating a native Filament engine. */
    static android.view.View.OnTouchListener gestures(Context context, Runnable reset,
            java.util.function.BiConsumer<Float, Float> pick,
            java.util.function.BiConsumer<Float, Float> longPress,
            java.util.function.BiConsumer<Float, Float> orbit,
            java.util.function.BiConsumer<Float, Float> pan,
            java.util.function.DoubleConsumer zoom) {
        return gestures(context,reset,pick,longPress,orbit,pan,zoom,()->0);
    }

    static android.view.View.OnTouchListener gestures(Context context,Runnable reset,
            java.util.function.BiConsumer<Float,Float> pick,java.util.function.BiConsumer<Float,Float> longPress,
            java.util.function.BiConsumer<Float,Float> orbit,java.util.function.BiConsumer<Float,Float> pan,
            java.util.function.DoubleConsumer zoom,java.util.function.LongSupplier currentEpoch) {
        final class Touch {
            android.view.View target;
            android.view.ViewParent parent;
            long epoch;
            boolean current() {
                return target!=null && target.getParent()==parent && epoch==currentEpoch.getAsLong();
            }
        }
        Touch touch=new Touch();
        float[] tapStart = new float[2];
        boolean[] resetCandidate = new boolean[1];
        boolean[] held = new boolean[1]; // after a long press the finger no longer turns the model under the menu
        int slop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        ScaleGestureDetector scale = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                zoom.accept(d.getScaleFactor()); return true;
            }
        });
        scale.setQuickScaleEnabled(false); // A double-tap drag still orbits; zoom uses two fingers.
        GestureDetector taps = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { return true; }
            @Override public boolean onDoubleTapEvent(MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    tapStart[0] = e.getX(); tapStart[1] = e.getY(); resetCandidate[0] = true;
                } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
                    float dx = e.getX() - tapStart[0], dy = e.getY() - tapStart[1];
                    if (dx * dx + dy * dy > slop * slop) resetCandidate[0] = false;
                    if (action == MotionEvent.ACTION_UP) {
                        if (resetCandidate[0] && touch.current()) reset.run();
                        resetCandidate[0] = false;
                    }
                }
                return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (touch.current()) pick.accept(e.getX(),e.getY());
                return true;
            }
            @Override public void onLongPress(MotionEvent e) {
                held[0]=true;
                if (touch.current()) longPress.accept(e.getX(),e.getY());
            }
        });
        float[] last = new float[2];
        boolean[] dragging = new boolean[1];
        int[] fingers = new int[1];
        return (v, e) -> {
            int a = e.getActionMasked();
            if (v.getParent()!=null) v.getParent().requestDisallowInterceptTouchEvent(a != MotionEvent.ACTION_UP && a != MotionEvent.ACTION_CANCEL);
            if (e.getPointerCount() > 1 || a == MotionEvent.ACTION_CANCEL) resetCandidate[0] = false;
            if (a==MotionEvent.ACTION_DOWN) {
                held[0]=false;
                touch.target=v;
                touch.parent=v.getParent();
                touch.epoch=currentEpoch.getAsLong();
            } else if (a==MotionEvent.ACTION_CANCEL) touch.target=null;
            scale.onTouchEvent(e); taps.onTouchEvent(e);
            int lifted = a == MotionEvent.ACTION_POINTER_UP ? e.getActionIndex() : -1;
            int n = e.getPointerCount() - (lifted >= 0 ? 1 : 0);
            float x = 0, y = 0;
            for (int i = 0; i < e.getPointerCount(); i++) if (i != lifted) { x += e.getX(i); y += e.getY(i); }
            x /= n; y /= n;
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_POINTER_DOWN || a == MotionEvent.ACTION_POINTER_UP || n != fingers[0]) {
                last[0] = x; last[1] = y; fingers[0] = n; dragging[0] = false;
                return true;
            }
            if (a == MotionEvent.ACTION_MOVE && !held[0]) {
                float dx = x - last[0], dy = y - last[1];
                // Keep the model still until Android can distinguish a tap from an orbit.
                if (n==1 && !dragging[0]) {
                    if (dx*dx + dy*dy <= slop*slop) return true;
                    dragging[0]=true;
                }
                last[0] = x; last[1] = y;
                if (n == 1) orbit.accept(dx, dy);
                else pan.accept(dx, dy);
            }
            return true;
        };
    }

    private void longPick(float x, float y) {
        if (longListener == null) return;
        surface.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        pick(x, y, longListener);
    }

    // Filament uses the bottom left pixel as (0,0). Touch coordinates start at the top.
    static int pixelRow(int height,float y) { return height-1-(int)y; }

    private void pick(float x, float y, Listener to) {
        if (destroyed || paused || swapChain==null || to==null) return;
        long epoch=pickEpoch;
        if (!(x>=0 && x<surface.getWidth() && y>=0 && y<surface.getHeight())) return;
        view.pick((int) x, pixelRow(surface.getHeight(),y), main, result -> {
            if (destroyed || paused || epoch!=pickEpoch || (to != listener && to != longListener)) return; // the screen re-bound the viewer meanwhile
            to.onPick(pickedName(result.renderable));
        });
        requestFrame(); // picking is resolved during the next rendered frame
    }
}
