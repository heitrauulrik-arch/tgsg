package dev.obsidian.client.render;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2fStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Rechnet Weltkoordinaten auf den Bildschirm um und zeichnet 3D-Formen
 * (Linien und Flaechen) als Overlay in echten Bildschirm-Pixeln.
 *
 * Neu: Benutzt die echte Projektionsmatrix, mit der Minecraft die Welt in diesem Frame
 * gezeichnet hat (inkl. Sprint-/Trank-FOV, Kamerawackeln, Schaden-Neigung und Uebelkeit).
 * Dadurch sitzen alle Markierungen exakt auf den Bloecken und Spielern. Fehlt die Matrix
 * (z. B. weil ein anderes Mod sie ersetzt), wird wie frueher aus dem FOV gerechnet.
 *
 * Ablauf: create() → begin(g) → line/box/shape … → end(g).
 */
public final class Projector {
    public enum Shape { LINES, SIDES, BOTH }

    /** Kleinster w-Wert (≈ Abstand vor der Kamera), ab dem ein Punkt gezeichnet wird. */
    private static final double NEAR = 0.05;

    // ---------------- Daten des aktuellen Frames (nur Render-Thread) ----------------

    private static Vec3 cameraPos = null;
    private static Quaternionf cameraRot = null;
    private static final Matrix4f PENDING_PROJ = new Matrix4f();
    private static boolean pendingProjValid = false;
    private static float pendingFov = Float.NaN;
    private static final Matrix4f FRAME_PROJ = new Matrix4f();
    private static boolean frameProjValid = false;
    private static float frameFov = Float.NaN;

    /** Aus dem Mixin: Minecraft laedt gerade die Projektionsmatrix fuer die Welt. */
    public static void captureProjection(Matrix4f m) {
        if (m == null) return;
        PENDING_PROJ.set(m);
        pendingProjValid = true;
    }

    /** Aus dem Mixin: tatsaechliches Sichtfeld der Welt-Kamera in Grad. */
    public static void captureFov(float fov) {
        if (fov > 1f && fov < 179f) pendingFov = fov;
    }

    /** Waehrend des Welt-Renderns: Kamera und Matrix dieses Frames festhalten. */
    public static void captureFrame(Vec3 pos, Quaternionf rot) {
        cameraPos = pos;
        cameraRot = rot == null ? null : new Quaternionf(rot);
        frameFov = pendingFov;
        frameProjValid = pendingProjValid && looksLikePerspective(PENDING_PROJ) && matchesFov(PENDING_PROJ, frameFov);
        if (frameProjValid) FRAME_PROJ.set(PENDING_PROJ);
    }

    /** Passt die Matrix zum gemessenen Sichtfeld? (Schutz gegen eine falsche Matrix, z. B. von einem anderen Mod) */
    private static boolean matchesFov(Matrix4f m, float fov) {
        if (Float.isNaN(fov)) return true;
        double f = 1.0 / Math.tan(Math.toRadians(fov) / 2.0);
        // Kamerawackeln/Schaden-Neigung drehen die Matrix nur leicht, Uebelkeit verzerrt etwas staerker
        double len = Math.sqrt(m.m01() * m.m01() + m.m11() * m.m11() + m.m21() * m.m21());
        return Math.abs(len - f) / f < 0.35;
    }

    /** Wird die exakte Spielmatrix benutzt? (fuer die Anzeige im GUI) */
    public static boolean exact() {
        return frameProjValid;
    }

    private static boolean looksLikePerspective(Matrix4f m) {
        return Math.abs(m.m03()) < 0.35f && Math.abs(m.m13()) < 0.35f
                && Math.abs(m.m23() + 1f) < 0.35f && Math.abs(m.m33()) < 0.35f
                && m.m00() > 0.05f && m.m11() > 0.05f
                && Float.isFinite(m.m00()) && Float.isFinite(m.m11());
    }

    // ---------------- Instanz: eine fertige Abbildung Welt → Pixel ----------------

    private final double ex, ey, ez;
    private final double fx, fy, fz;
    /** Zeilen der Abbildung Welt-Differenz → Clip-Koordinaten (x, y, w). */
    private final double xx, xy, xz, x3;
    private final double yx, yy, yz, y3;
    private final double wx, wy, wz, w3;
    private final double width, height;
    private final double scale;

    private Projector(Vec3 eye, Vector3f forward, Vector3f up, Vector3f right,
                      double[] rowX, double[] rowY, double[] rowW, double width, double height, double scale) {
        this.ex = eye.x;
        this.ey = eye.y;
        this.ez = eye.z;
        this.fx = forward.x;
        this.fy = forward.y;
        this.fz = forward.z;
        this.width = width;
        this.height = height;
        this.scale = scale;
        // Sicht-Koordinaten: v = (d·rechts, d·oben, d·hinten). Clip = Zeile · (v, 1).
        double bx = -forward.x, by = -forward.y, bz = -forward.z;
        xx = rowX[0] * right.x + rowX[1] * up.x + rowX[2] * bx;
        xy = rowX[0] * right.y + rowX[1] * up.y + rowX[2] * by;
        xz = rowX[0] * right.z + rowX[1] * up.z + rowX[2] * bz;
        x3 = rowX[3];
        yx = rowY[0] * right.x + rowY[1] * up.x + rowY[2] * bx;
        yy = rowY[0] * right.y + rowY[1] * up.y + rowY[2] * by;
        yz = rowY[0] * right.z + rowY[1] * up.z + rowY[2] * bz;
        y3 = rowY[3];
        wx = rowW[0] * right.x + rowW[1] * up.x + rowW[2] * bx;
        wy = rowW[0] * right.y + rowW[1] * up.y + rowW[2] * by;
        wz = rowW[0] * right.z + rowW[1] * up.z + rowW[2] * bz;
        w3 = rowW[3];
    }

    /** Nutzt die echte Spielkamera – passt in 1st Person, F5, Freelook und Freecam. */
    public static Projector create(Minecraft mc, float partialTick) {
        LocalPlayer p = mc.player;
        if (p == null) return null;
        Window win = mc.getWindow();
        double w = win.getWidth(), h = win.getHeight();
        if (w <= 0 || h <= 0) return null;
        double s = win.getGuiScale();
        if (s <= 0) s = 1;
        Vec3 pos = cameraPos != null ? cameraPos : p.getEyePosition(partialTick);

        Quaternionf q = cameraRot;
        if (q == null) {
            // Ersatz: Drehung aus der Kamera-Entity berechnen (wie Minecraft selbst)
            Entity cam = mc.getCameraEntity() != null ? mc.getCameraEntity() : p;
            float yaw = cam.getViewYRot(partialTick);
            float pitch = cam.getViewXRot(partialTick);
            if (mc.options.getCameraType().isMirrored()) {
                yaw += 180f;
                pitch = -pitch;
            }
            q = new Quaternionf().rotationYXZ((float) Math.PI - yaw * ((float) Math.PI / 180f),
                    -pitch * ((float) Math.PI / 180f), 0f);
        }
        // Gleiche Basisvektoren wie Minecrafts Camera: vorne (0,0,-1), oben (0,1,0), rechts (1,0,0)
        Vector3f forward = q.transform(new Vector3f(0, 0, -1));
        Vector3f up = q.transform(new Vector3f(0, 1, 0));
        Vector3f right = q.transform(new Vector3f(1, 0, 0));

        double[] rx, ry, rw;
        if (frameProjValid) {
            Matrix4f m = FRAME_PROJ;
            rx = new double[] { m.m00(), m.m10(), m.m20(), m.m30() };
            ry = new double[] { m.m01(), m.m11(), m.m21(), m.m31() };
            rw = new double[] { m.m03(), m.m13(), m.m23(), m.m33() };
        } else {
            double fov = Float.isNaN(frameFov) ? mc.options.fov().get() : frameFov;
            double f = 1.0 / Math.tan(Math.toRadians(fov) / 2.0);
            rx = new double[] { f / (w / h), 0, 0, 0 };
            ry = new double[] { 0, f, 0, 0 };
            rw = new double[] { 0, 0, -1, 0 };
        }
        return new Projector(pos, forward, up, right, rx, ry, rw, w, h, s);
    }

    public Vec3 eye() {
        return new Vec3(ex, ey, ez);
    }

    public double eyeX() {
        return ex;
    }

    public double eyeY() {
        return ey;
    }

    public double eyeZ() {
        return ez;
    }

    /** Breite/Hoehe der Zeichenflaeche in echten Pixeln. */
    public double pixelWidth() {
        return width;
    }

    public double pixelHeight() {
        return height;
    }

    /** Wechselt in Echtpixel-Koordinaten. */
    public void begin(GuiGraphics g) {
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.scale((float) (1.0 / scale), (float) (1.0 / scale));
    }

    public void end(GuiGraphics g) {
        g.pose().popMatrix();
    }

    // ---------- Grundlagen ----------

    /** Weltpunkt → Clip-Koordinaten {x, y, w}. */
    private double[] clip(double x, double y, double z) {
        double dx = x - ex, dy = y - ey, dz = z - ez;
        return new double[] {
                xx * dx + xy * dy + xz * dz + x3,
                yx * dx + yy * dy + yz * dz + y3,
                wx * dx + wy * dy + wz * dz + w3
        };
    }

    private double[] toScreen(double[] c) {
        double iw = 1.0 / c[2];
        return new double[] { (c[0] * iw * 0.5 + 0.5) * width, (0.5 - c[1] * iw * 0.5) * height };
    }

    /** Punkt kurz vor der Kamera in Blickrichtung (= Bildmitte). */
    public Vec3 inFront(double distance) {
        return new Vec3(ex + fx * distance, ey + fy * distance, ez + fz * distance);
    }

    /** Bildschirmpunkt in GUI-Koordinaten (fuer Text), oder null wenn hinter der Kamera. */
    public float[] toGui(Vec3 v) {
        return toGui(v.x, v.y, v.z);
    }

    public float[] toGui(double x, double y, double z) {
        double[] c = clip(x, y, z);
        if (c[2] <= NEAR) return null;
        double[] s = toScreen(c);
        return new float[] { (float) (s[0] / scale), (float) (s[1] / scale) };
    }

    /** Liegt ein GUI-Punkt (mit Rand) auf dem Bildschirm? */
    public boolean onScreen(float[] gui, float margin) {
        if (gui == null) return false;
        double gw = width / scale, gh = height / scale;
        return gui[0] >= -margin && gui[1] >= -margin && gui[0] <= gw + margin && gui[1] <= gh + margin;
    }

    // ---------- Linien ----------

    public void line(GuiGraphics g, Vec3 a, Vec3 b, int color, int lineWidth) {
        line(g, a.x, a.y, a.z, b.x, b.y, b.z, color, lineWidth);
    }

    public void line(GuiGraphics g, double x1, double y1, double z1, double x2, double y2, double z2, int color, int lineWidth) {
        if ((color >>> 24) == 0) return;
        double[] a = clip(x1, y1, z1);
        double[] b = clip(x2, y2, z2);
        if (a[2] <= NEAR && b[2] <= NEAR) return;
        if (a[2] <= NEAR) a = clipNear(b, a);
        else if (b[2] <= NEAR) b = clipNear(a, b);
        double[] sa = toScreen(a);
        double[] sb = toScreen(b);
        double[] c = clip2D(sa[0], sa[1], sb[0], sb[1], -20, -20, width + 20, height + 20);
        if (c != null) drawLine(g, (float) c[0], (float) c[1], (float) c[2], (float) c[3], color, lineWidth);
    }

    private static void drawLine(GuiGraphics g, float x1, float y1, float x2, float y2, int color, int w) {
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 0.5f) return;
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(x1, y1);
        pose.rotate((float) Math.atan2(dy, dx));
        int half = w / 2;
        g.fill(0, -half, Math.round(len), w - half, color);
        pose.popMatrix();
    }

    /** Schnittpunkt der Strecke in→out mit der Ebene w = NEAR (Clip-Koordinaten sind linear). */
    private static double[] clipNear(double[] in, double[] out) {
        double t = (in[2] - NEAR) / (in[2] - out[2]);
        return new double[] { in[0] + (out[0] - in[0]) * t, in[1] + (out[1] - in[1]) * t, NEAR };
    }

    /** Liang-Barsky. */
    private static double[] clip2D(double x0, double y0, double x1, double y1, double minX, double minY, double maxX, double maxY) {
        double dx = x1 - x0, dy = y1 - y0;
        double[] p = { -dx, dx, -dy, dy };
        double[] q = { x0 - minX, maxX - x0, y0 - minY, maxY - y0 };
        double t0 = 0, t1 = 1;
        for (int i = 0; i < 4; i++) {
            if (p[i] == 0) {
                if (q[i] < 0) return null;
            } else {
                double t = q[i] / p[i];
                if (p[i] < 0) {
                    if (t > t1) return null;
                    if (t > t0) t0 = t;
                } else {
                    if (t < t0) return null;
                    if (t < t1) t1 = t;
                }
            }
        }
        return new double[] { x0 + t0 * dx, y0 + t0 * dy, x0 + t1 * dx, y0 + t1 * dy };
    }

    // ---------- Flaechen ----------

    /** Gefuelltes Viereck (4 Weltpunkte als x,y,z-Folge), an der Kamera abgeschnitten. */
    private void quad(GuiGraphics g, double[] p, int color) {
        polygon(g, p, color);
    }

    /** Gefuelltes konvexes Vieleck (Weltpunkte als x,y,z-Folge, mind. 3), an der Kamera abgeschnitten. */
    public void polygon(GuiGraphics g, double[] p, int color) {
        if ((color >>> 24) == 0) return;
        int count = p.length / 3;
        if (count < 3) return;
        double[][] in = new double[count][];
        for (int i = 0; i < count; i++) in[i] = clip(p[i * 3], p[i * 3 + 1], p[i * 3 + 2]);
        double[][] poly = new double[count * 2][];
        int n = 0;
        for (int i = 0; i < count; i++) {
            double[] a = in[i];
            double[] b = in[(i + 1) % count];
            boolean ain = a[2] > NEAR, bin = b[2] > NEAR;
            if (ain) poly[n++] = a;
            if (ain != bin) poly[n++] = ain ? clipNear(a, b) : clipNear(b, a);
        }
        if (n < 3) return;
        double[][] pts = new double[n][];
        for (int i = 0; i < n; i++) pts[i] = toScreen(poly[i]);
        fillConvex(g, pts, color);
    }

    /** Scanline-Fuellung eines konvexen Polygons in Echtpixeln. */
    private void fillConvex(GuiGraphics g, double[][] pts, int color) {
        double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
        for (double[] p : pts) {
            minY = Math.min(minY, p[1]);
            maxY = Math.max(maxY, p[1]);
            minX = Math.min(minX, p[0]);
            maxX = Math.max(maxX, p[0]);
        }
        if (maxX < 0 || minX > width || maxY < 0 || minY > height) return;
        int y0 = (int) Math.max(0, Math.floor(minY));
        int y1 = (int) Math.min(height, Math.ceil(maxY));
        int n = pts.length;
        // Benachbarte Zeilen mit gleicher Spanne werden zu einem Rechteck zusammengefasst
        int runStart = -1, runA = 0, runB = 0;
        for (int y = y0; y < y1; y++) {
            double sy = y + 0.5;
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                double[] a = pts[i], b = pts[(i + 1) % n];
                if ((a[1] <= sy && b[1] > sy) || (b[1] <= sy && a[1] > sy)) {
                    double x = a[0] + (sy - a[1]) / (b[1] - a[1]) * (b[0] - a[0]);
                    lo = Math.min(lo, x);
                    hi = Math.max(hi, x);
                }
            }
            int xa = 0, xb = 0;
            if (lo <= hi) {
                xa = (int) Math.max(0, Math.round(lo));
                xb = (int) Math.min(width, Math.round(hi));
            }
            if (runStart >= 0 && xa == runA && xb == runB) continue;
            if (runStart >= 0 && runB > runA) g.fill(runA, runStart, runB, y, color);
            runStart = y;
            runA = xa;
            runB = xb;
        }
        if (runStart >= 0 && runB > runA) g.fill(runA, runStart, runB, y1, color);
    }

    // ---------- Boxen ----------

    public void box(GuiGraphics g, AABB b, int color, int lineWidth) {
        box(g, b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ, color, lineWidth);
    }

    public void box(GuiGraphics g, double x0, double y0, double z0, double x1, double y1, double z1, int color, int lineWidth) {
        line(g, x0, y0, z0, x1, y0, z0, color, lineWidth);
        line(g, x1, y0, z0, x1, y0, z1, color, lineWidth);
        line(g, x1, y0, z1, x0, y0, z1, color, lineWidth);
        line(g, x0, y0, z1, x0, y0, z0, color, lineWidth);
        line(g, x0, y1, z0, x1, y1, z0, color, lineWidth);
        line(g, x1, y1, z0, x1, y1, z1, color, lineWidth);
        line(g, x1, y1, z1, x0, y1, z1, color, lineWidth);
        line(g, x0, y1, z1, x0, y1, z0, color, lineWidth);
        line(g, x0, y0, z0, x0, y1, z0, color, lineWidth);
        line(g, x1, y0, z0, x1, y1, z0, color, lineWidth);
        line(g, x1, y0, z1, x1, y1, z1, color, lineWidth);
        line(g, x0, y0, z1, x0, y1, z1, color, lineWidth);
    }

    /** Seiten einer Box: 0 = -X, 1 = +X, 2 = -Y (unten), 3 = +Y (oben), 4 = -Z, 5 = +Z. */
    public static final int WEST = 0, EAST = 1, DOWN = 2, UP = 3, NORTH = 4, SOUTH = 5;

    /** Zeigt diese Seite zur Kamera? */
    public boolean faces(int side, double x0, double y0, double z0, double x1, double y1, double z1) {
        return switch (side) {
            case WEST -> ex < x0;
            case EAST -> ex > x1;
            case DOWN -> ey < y0;
            case UP -> ey > y1;
            case NORTH -> ez < z0;
            default -> ez > z1;
        };
    }

    /** Fuellt eine Seite der Box (ohne Pruefung, ob sie zur Kamera zeigt). */
    public void face(GuiGraphics g, int side, double x0, double y0, double z0, double x1, double y1, double z1, int color) {
        double[] p = switch (side) {
            case WEST -> new double[] { x0, y0, z0, x0, y1, z0, x0, y1, z1, x0, y0, z1 };
            case EAST -> new double[] { x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0 };
            case DOWN -> new double[] { x0, y0, z0, x0, y0, z1, x1, y0, z1, x1, y0, z0 };
            case UP -> new double[] { x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1 };
            case NORTH -> new double[] { x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0 };
            default -> new double[] { x0, y0, z1, x0, y1, z1, x1, y1, z1, x1, y0, z1 };
        };
        quad(g, p, color);
    }

    /** Fuellt die zur Kamera zeigenden Seiten (hoechstens 3, keine doppelte Deckkraft). */
    public void sides(GuiGraphics g, AABB b, int color) {
        sides(g, b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ, color);
    }

    public void sides(GuiGraphics g, double x0, double y0, double z0, double x1, double y1, double z1, int color) {
        if ((color >>> 24) == 0) return;
        boolean inside = ex > x0 && ex < x1 && ey > y0 && ey < y1 && ez > z0 && ez < z1;
        if (inside) return;
        for (int side = 0; side < 6; side++) {
            if (faces(side, x0, y0, z0, x1, y1, z1)) face(g, side, x0, y0, z0, x1, y1, z1, color);
        }
    }

    public void shape(GuiGraphics g, AABB b, Shape mode, int lineColor, int sideColor, int lineWidth) {
        if (mode != Shape.LINES) sides(g, b, sideColor);
        if (mode != Shape.SIDES) box(g, b, lineColor, lineWidth);
    }

    /**
     * 2D-Rahmen um die Box (Meteor "2D"-Modus). Nur wenn die Box ganz vor der Kamera ist.
     * Gibt den Rahmen in Echtpixeln zurueck {x0, y0, x1, y1} oder null.
     */
    public int[] box2D(GuiGraphics g, AABB b, Shape mode, int lineColor, int sideColor, int lineWidth) {
        int[] r = screenRect(b);
        if (r == null) return null;
        int x0 = r[0], y0 = r[1], x1 = r[2], y1 = r[3];
        if (mode != Shape.LINES) g.fill(x0, y0, x1, y1, sideColor);
        if (mode != Shape.SIDES) {
            // Dunkle Kontur aussen, damit der Rahmen auf hellem Hintergrund lesbar bleibt
            int shadow = Theme.withAlpha(0xFF000000, ((lineColor >>> 24) / 255f) * 0.55f);
            g.fill(x0 - 1, y0 - 1, x1 + 1, y0, shadow);
            g.fill(x0 - 1, y1, x1 + 1, y1 + 1, shadow);
            g.fill(x0 - 1, y0, x0, y1, shadow);
            g.fill(x1, y0, x1 + 1, y1, shadow);
            g.fill(x0, y0, x1, y0 + lineWidth, lineColor);
            g.fill(x0, y1 - lineWidth, x1, y1, lineColor);
            g.fill(x0, y0, x0 + lineWidth, y1, lineColor);
            g.fill(x1 - lineWidth, y0, x1, y1, lineColor);
        }
        return r;
    }

    /** Bildschirm-Rechteck einer Box in Echtpixeln, oder null wenn ein Eckpunkt hinter der Kamera liegt. */
    public int[] screenRect(AABB b) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            double[] c = clip((i & 1) == 0 ? b.minX : b.maxX, (i & 2) == 0 ? b.minY : b.maxY, (i & 4) == 0 ? b.minZ : b.maxZ);
            if (c[2] <= NEAR) return null;
            double[] s = toScreen(c);
            minX = Math.min(minX, s[0]);
            minY = Math.min(minY, s[1]);
            maxX = Math.max(maxX, s[0]);
            maxY = Math.max(maxY, s[1]);
        }
        if (maxX < -50 || maxY < -50 || minX > width + 50 || minY > height + 50) return null;
        return new int[] { (int) Math.floor(minX), (int) Math.floor(minY), (int) Math.ceil(maxX), (int) Math.ceil(maxY) };
    }

    /** Umrechnung Echtpixel → GUI-Pixel. */
    public float toGuiUnits(double px) {
        return (float) (px / scale);
    }
}
