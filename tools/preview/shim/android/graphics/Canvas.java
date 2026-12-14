package android.graphics;

import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayDeque;

/** Desktop stand-in for android.graphics.Canvas, backed by Java2D. Covers only what the renderers call. */
public class Canvas {
    private Graphics2D g;
    private final ArrayDeque<Graphics2D> stack = new ArrayDeque<>();

    public Canvas(java.awt.image.BufferedImage img) {
        g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    private void apply(Paint p) {
        g.setColor(new java.awt.Color(p.color, true));
        g.setStroke(new BasicStroke(p.strokeWidth, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
    }
    private void paint(java.awt.Shape s, Paint p) { apply(p); if (p.style == Paint.Style.STROKE) g.draw(s); else g.fill(s); }

    public int save() { stack.push(g); g = (Graphics2D) g.create(); return stack.size(); }
    public void restore() { g.dispose(); g = stack.pop(); }
    public void translate(float dx, float dy) { g.translate((double) dx, (double) dy); }
    public void rotate(float degrees) { g.rotate(Math.toRadians(degrees)); }
    public boolean clipRect(float l, float t, float r, float b) { g.clip(new Rectangle2D.Float(l, t, r - l, b - t)); return true; }
    public void drawColor(int c) { g.setColor(new java.awt.Color(c, true)); g.fillRect(-100000, -100000, 200000, 200000); }
    public void drawRect(float l, float t, float r, float b, Paint p) { paint(new Rectangle2D.Float(l, t, r - l, b - t), p); }
    public void drawRoundRect(RectF r, float rx, float ry, Paint p) { paint(new RoundRectangle2D.Float(r.left, r.top, r.width(), r.height(), rx * 2, ry * 2), p); }
    public void drawCircle(float cx, float cy, float rad, Paint p) { paint(new Ellipse2D.Float(cx - rad, cy - rad, rad * 2, rad * 2), p); }
    public void drawLine(float x1, float y1, float x2, float y2, Paint p) { apply(p); g.draw(new Line2D.Float(x1, y1, x2, y2)); }
    public void drawPath(Path path, Paint p) { paint(path.p, p); }
    public void drawText(String s, float x, float y, Paint p) {
        apply(p);
        g.setFont(p.font());
        float w = p.align == Paint.Align.LEFT ? 0 : p.measureText(s);
        float dx = p.align == Paint.Align.CENTER ? -w / 2 : p.align == Paint.Align.RIGHT ? -w : 0;
        g.drawString(s, x + dx, y);
    }
}
