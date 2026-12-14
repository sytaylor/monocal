package android.graphics;

import java.awt.font.FontRenderContext;

public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1;
    public enum Style { FILL, STROKE, FILL_AND_STROKE }
    public enum Align { LEFT, CENTER, RIGHT }
    static final FontRenderContext FRC = new FontRenderContext(null, true, true);

    int color = 0xFF000000;
    float textSize = 12f, strokeWidth = 1f;
    Style style = Style.FILL;
    Align align = Align.LEFT;
    Typeface typeface = Typeface.DEFAULT;

    public Paint() {}
    public Paint(int flags) {}
    public void setColor(int c) { color = c; }
    public int getColor() { return color; }
    public void setTextSize(float s) { textSize = s; }
    public float getTextSize() { return textSize; }
    public void setStrokeWidth(float w) { strokeWidth = w; }
    public float getStrokeWidth() { return strokeWidth; }
    public void setStyle(Style s) { style = s; }
    public Style getStyle() { return style; }
    public void setTextAlign(Align a) { align = a; }
    public Align getTextAlign() { return align; }
    public Typeface setTypeface(Typeface t) { typeface = t; return t; }
    public Typeface getTypeface() { return typeface; }
    java.awt.Font font() { return typeface.font.deriveFont(textSize); }
    public float measureText(String s) { return (float) font().getStringBounds(s, FRC).getWidth(); }
    public float ascent() { return -font().getLineMetrics("Ag", FRC).getAscent(); }
    public float descent() { return font().getLineMetrics("Ag", FRC).getDescent(); }
}
