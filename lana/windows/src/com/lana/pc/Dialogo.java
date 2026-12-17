package com.lana.pc;

import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

/** Ventanita de L.A.N.A (accesos, ajustes, claves...): cabecera en tinta, contenido y botones abajo a la derecha. */
public final class Dialogo extends JDialog {

    private final JPanel botones = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
    private Runnable alCerrar;
    private boolean cerrado;

    public Dialogo(Window duena, String titulo, JComponent contenido, int ancho, int altoMax) {
        super(duena, titulo.replaceAll("^[^·]*· ", ""), ModalityType.APPLICATION_MODAL);
        JPanel raiz = new JPanel(new BorderLayout());
        raiz.setBackground(Tema.FONDO);
        raiz.setBorder(Tema.borde(Tema.LINEA, 2, 0, 0, 12, 0));
        Rotulo cab = Controles.etiqueta(titulo, 13, Tema.FONDO).relleno(Tema.TINTA).margen(8, 14, 8, 14);
        raiz.add(cab, BorderLayout.NORTH);
        JPanel medio = new JPanel(new BorderLayout());
        medio.setOpaque(false);
        medio.setBorder(Tema.hueco(12, 16, 12, 16));
        medio.add(contenido, BorderLayout.CENTER);
        javax.swing.JScrollPane sp = Controles.desplaza(medio, Tema.FONDO);
        raiz.add(sp, BorderLayout.CENTER);
        botones.setOpaque(false);
        botones.setBorder(Tema.hueco(0, 16, 0, 10));
        raiz.add(botones, BorderLayout.SOUTH);
        setContentPane(raiz);
        setUndecorated(false);
        getRootPane().registerKeyboardAction(e -> cierra(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                avisa();
            }
        });
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        // ancho fijo; el alto el que pida el contenido, con un maximo
        this.contenido = contenido;
        this.sp = sp;
        this.medio = medio;
        this.ancho = ancho;
        this.altoMax = altoMax;
        setSize(ancho, 400);
        setLocationRelativeTo(duena);
    }

    private final JComponent contenido, medio;
    private final javax.swing.JScrollPane sp;
    private final int ancho, altoMax;

    /** Ajusta el alto a lo que pide el contenido (hasta el maximo) y lo centra. */
    void ajusta() {
        if (!isDisplayable()) pack();
        setSize(ancho, 400);
        validate();
        int vw = sp.getViewport().getWidth();
        java.awt.Insets in = medio.getInsets();
        int necesita = Columna.alto(contenido, vw - in.left - in.right) + in.top + in.bottom;
        int extra = getHeight() - sp.getViewport().getHeight();
        if (Boolean.getBoolean("lana.depura")) System.out.println("dialogo " + getTitle() + ": vista " + vw + " necesita " + necesita + " extra " + extra);
        setSize(ancho, Math.min(altoMax, Math.max(180, necesita + extra)));
        validate();
        setLocationRelativeTo(getOwner());
        sp.getViewport().setViewPosition(new java.awt.Point(0, 0));
    }

    public Rotulo boton(String texto, boolean lleno, Runnable r) {
        Rotulo b = Controles.boton(texto, lleno, r);
        botones.add(b);
        return b;
    }

    /** Lo que pasa al cerrar sin contestar (con la X, ESC o un boton que no responde). */
    public Dialogo alCerrar(Runnable r) {
        alCerrar = r;
        return this;
    }

    private void avisa() {
        if (cerrado) return;
        cerrado = true;
        if (alCerrar != null) alCerrar.run();
    }

    /** Cierra sin llamar a alCerrar (ya se ha contestado). */
    public void contestado() {
        cerrado = true;
        dispose();
    }

    public void cierra() {
        dispose();
    }

    private java.awt.Component foco;

    /** El que recibe el teclado al abrirse (la clave, el nombre...). */
    public Dialogo foco(java.awt.Component c) {
        foco = c;
        return this;
    }

    public void muestra() {
        if (foco != null) addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                foco.requestFocusInWindow();
            }
        });
        setMinimumSize(new Dimension(320, 160));
        ajusta();
        setVisible(true);
    }
}
