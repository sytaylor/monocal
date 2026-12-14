package android.graphics;

/** Desktop stand-in for android.graphics.Typeface. Preview only. */
public class Typeface {
    public static final int NORMAL = 0, BOLD = 1;
    public final java.awt.Font font;
    public static final Typeface DEFAULT = new Typeface(new java.awt.Font("Inter", java.awt.Font.PLAIN, 12));
    public static final Typeface DEFAULT_BOLD = new Typeface(new java.awt.Font("Inter", java.awt.Font.BOLD, 12));
    private Typeface(java.awt.Font f) { font = f; }
    public static Typeface create(String family, int style) {
        if (family != null && family.contains("medium")) {
            java.util.Map<java.awt.font.TextAttribute, Object> a = new java.util.HashMap<>();
            a.put(java.awt.font.TextAttribute.FAMILY, "Inter");
            a.put(java.awt.font.TextAttribute.WEIGHT, java.awt.font.TextAttribute.WEIGHT_SEMIBOLD);
            return new Typeface(new java.awt.Font(a));
        }
        return style == BOLD ? DEFAULT_BOLD : DEFAULT;
    }
}
