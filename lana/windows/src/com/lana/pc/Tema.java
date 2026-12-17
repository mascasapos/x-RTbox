package com.lana.pc;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.FontUIResource;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.plaf.metal.DefaultMetalTheme;
import javax.swing.plaf.metal.MetalLookAndFeel;
import javax.swing.text.StyleContext;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.font.TextAttribute;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** El aspecto de L.A.N.A: pantalla LCD apagadita al reves (fondo claro, tinta oscura), con etiquetas en japones y castellano. */
public final class Tema {

    public static final Color FONDO = new Color(0xD7D5CD), PAPEL = new Color(0xE0DED6), TINTA = new Color(0x2F2F2B),
            TINTA2 = new Color(0x6A6962), FANTASMA = new Color(0xC6C4BB), LINEA = new Color(0x3A3A36), TENUE = new Color(0xBDBBB3);

    private static String cuerpo, etiqueta, rotulo;

    private static synchronized void familias() {
        if (cuerpo != null) return;
        Set<String> hay = new HashSet<>(Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        cuerpo = primera(hay, "Segoe UI", "DejaVu Sans", "Dialog");
        // los rotulos grandes (L.A.N.A) en Bahnschrift, de aire industrial; las etiquetas pequenas en una seminegrita que se lea bien
        // (Java solo ve el estilo normal de Bahnschrift, que es una fuente variable, y en pequeno queda muy fina)
        rotulo = primera(hay, "Bahnschrift", "DejaVu Sans Condensed", "Segoe UI", "Dialog");
        etiqueta = primera(hay, "Segoe UI Semibold", "Bahnschrift", "DejaVu Sans Condensed", "Segoe UI", "Dialog");
    }

    private static String primera(Set<String> hay, String... f) {
        for (String x : f) if (hay.contains(x)) return x;
        return "Dialog";
    }

    /**
     * Fuente con relleno: si un caracter no esta (los kanji en Segoe UI, por ejemplo), Java lo pinta con una fuente que
     * si lo tenga (Yu Gothic o MS Gothic en Windows). Eso lo hace StyleContext, igual que en los controles de Swing.
     */
    public static Font texto(float tam) {
        familias();
        return StyleContext.getDefaultStyleContext().getFont(cuerpo, Font.PLAIN, Math.round(tam)).deriveFont(tam);
    }

    public static Font textoNegrita(float tam) {
        familias();
        return StyleContext.getDefaultStyleContext().getFont(cuerpo, Font.BOLD, Math.round(tam)).deriveFont(tam);
    }

    /** Las etiquetas: en seminegrita y con las letras separadas. Los rotulos grandes (20 o mas), en Bahnschrift. */
    public static Font etiqueta(float tam, float separacion) {
        familias();
        String fam = tam >= 20 ? rotulo : etiqueta;
        boolean yaGruesa = fam.contains("Semibold") || (tam >= 20 && fam.equals("Bahnschrift"));
        Font f = StyleContext.getDefaultStyleContext().getFont(fam, yaGruesa ? Font.PLAIN : Font.BOLD, Math.round(tam)).deriveFont(tam);
        if (separacion != 0) f = f.deriveFont(Map.of(TextAttribute.TRACKING, fam.contains("Segoe") ? separacion * 0.8f : separacion));
        return f;
    }

    public static Font etiqueta(float tam) {
        return etiqueta(tam, 0.12f);
    }

    public static void suave(Graphics g) {
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    public static Border borde(Color c, int grosor, int arriba, int izq, int abajo, int der) {
        return BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(c, grosor), BorderFactory.createEmptyBorder(arriba, izq, abajo, der));
    }

    public static Border hueco(int arriba, int izq, int abajo, int der) {
        return BorderFactory.createEmptyBorder(arriba, izq, abajo, der);
    }

    // ---------------- Swing con los colores de L.A.N.A ----------------
    private static final class Metal extends DefaultMetalTheme {
        @Override
        public String getName() {
            return "L.A.N.A";
        }

        @Override
        protected ColorUIResource getPrimary1() {
            return new ColorUIResource(LINEA);
        }

        @Override
        protected ColorUIResource getPrimary2() {
            return new ColorUIResource(TINTA2);
        }

        @Override
        protected ColorUIResource getPrimary3() {
            return new ColorUIResource(FANTASMA);
        }

        @Override
        protected ColorUIResource getSecondary1() {
            return new ColorUIResource(LINEA);
        }

        @Override
        protected ColorUIResource getSecondary2() {
            return new ColorUIResource(TINTA2);
        }

        @Override
        protected ColorUIResource getSecondary3() {
            return new ColorUIResource(FONDO);
        }

        @Override
        protected ColorUIResource getBlack() {
            return new ColorUIResource(TINTA);
        }

        @Override
        protected ColorUIResource getWhite() {
            return new ColorUIResource(PAPEL);
        }

        @Override
        public FontUIResource getControlTextFont() {
            return new FontUIResource(texto(14));
        }

        @Override
        public FontUIResource getSystemTextFont() {
            return new FontUIResource(texto(14));
        }

        @Override
        public FontUIResource getUserTextFont() {
            return new FontUIResource(texto(14));
        }

        @Override
        public FontUIResource getMenuTextFont() {
            return new FontUIResource(texto(14));
        }

        @Override
        public FontUIResource getWindowTitleFont() {
            return new FontUIResource(textoNegrita(14));
        }

        @Override
        public FontUIResource getSubTextFont() {
            return new FontUIResource(texto(12));
        }
    }

    public static void aplica() {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        try {
            MetalLookAndFeel.setCurrentTheme(new Metal());
            UIManager.setLookAndFeel(new MetalLookAndFeel());
        } catch (Exception e) {
            // se queda el de siempre
        }
        UIManager.put("Button.gradient", null);
        UIManager.put("CheckBox.gradient", null);
        UIManager.put("RadioButton.gradient", null);
        UIManager.put("ScrollBar.gradient", null);
        UIManager.put("Panel.background", FONDO);
        UIManager.put("OptionPane.background", FONDO);
        UIManager.put("CheckBox.background", FONDO);
        UIManager.put("RadioButton.background", FONDO);
        UIManager.put("TextField.background", PAPEL);
        UIManager.put("PasswordField.background", PAPEL);
        UIManager.put("TextArea.background", PAPEL);
        UIManager.put("TextField.selectionBackground", TINTA);
        UIManager.put("TextField.selectionForeground", FONDO);
        UIManager.put("TextArea.selectionBackground", TINTA);
        UIManager.put("TextArea.selectionForeground", FONDO);
        UIManager.put("PopupMenu.background", PAPEL);
        UIManager.put("MenuItem.background", PAPEL);
        UIManager.put("MenuItem.selectionBackground", TINTA);
        UIManager.put("MenuItem.selectionForeground", FONDO);
        UIManager.put("ToolTip.background", PAPEL);
        UIManager.put("ToolTip.foreground", TINTA);
        UIManager.put("ProgressBar.foreground", TINTA);
        UIManager.put("ProgressBar.background", FANTASMA);
        UIManager.put("ProgressBar.selectionForeground", FONDO);
        UIManager.put("ProgressBar.selectionBackground", TINTA);
    }

    /** Barra de desplazamiento fina, sin flechas. */
    public static final class Barra extends BasicScrollBarUI {
        @Override
        protected void configureScrollBarColors() {
            thumbColor = TINTA2;
            trackColor = FONDO;
        }

        @Override
        protected JButton createDecreaseButton(int o) {
            return cero();
        }

        @Override
        protected JButton createIncreaseButton(int o) {
            return cero();
        }

        private static JButton cero() {
            JButton b = new JButton();
            b.setPreferredSize(new Dimension(0, 0));
            b.setMinimumSize(new Dimension(0, 0));
            b.setMaximumSize(new Dimension(0, 0));
            return b;
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
            g.setColor(c.getBackground());
            g.fillRect(r.x, r.y, r.width, r.height);
        }

        @Override
        protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
            if (r.isEmpty()) return;
            g.setColor(isDragging ? TINTA : TINTA2);
            g.fillRect(r.x + 2, r.y, Math.max(2, r.width - 4), r.height);
        }
    }
}
