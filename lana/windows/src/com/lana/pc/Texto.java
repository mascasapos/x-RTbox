package com.lana.pc;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTextArea;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** Texto que se parte en lineas segun el ancho, se puede seleccionar y copiar (clic derecho). */
public class Texto extends JTextArea implements Alto {

    public Texto(String t, Font f, Color c) {
        super();
        setFont(f);
        setForeground(c);
        setOpaque(false);
        setEditable(false);
        setLineWrap(true);
        setWrapStyleWord(true);
        setBorder(Tema.hueco(0, 0, 0, 0));
        setSelectionColor(Tema.TINTA);
        setSelectedTextColor(Tema.FONDO);
        setCaretColor(new Color(0, 0, 0, 0));
        setFocusable(true);
        javax.swing.text.DefaultCaret cursor = new javax.swing.text.DefaultCaret() {
            @Override
            public void paint(java.awt.Graphics g) {
                // sin cursor: es texto para leer (se puede seleccionar y copiar)
            }
        };
        cursor.setUpdatePolicy(javax.swing.text.DefaultCaret.NEVER_UPDATE);     // que no mueva la vista al cambiar el texto
        setCaret(cursor);
        setText(t);
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                menu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                menu(e);
            }
        });
    }

    private void menu(MouseEvent e) {
        if (!e.isPopupTrigger()) return;
        JPopupMenu m = new JPopupMenu();
        JMenuItem copia = new JMenuItem(getSelectedText() != null ? "Copiar lo seleccionado" : "Copiar todo");
        copia.addActionListener(a -> {
            String s = getSelectedText() != null ? getSelectedText() : getText();
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(s), null);
        });
        m.add(copia);
        m.show(this, e.getX(), e.getY());
    }

    /** Alto que necesita con ese ancho. */
    @Override
    public int alto(int ancho) {
        setSize(Math.max(1, ancho), Short.MAX_VALUE);
        return getPreferredSize().height;
    }

    /** Ancho del texto en una sola linea (sin partir). */
    public int anchoNatural() {
        Insets i = getInsets();
        int w = 0;
        for (String l : getText().split("\n", -1)) w = Math.max(w, getFontMetrics(getFont()).stringWidth(l));
        return w + i.left + i.right + 4;
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(10, 10);
    }
}
