package com.lana.pc;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Component;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.io.File;

/** Capturas de la compilacion: la ventana en cada estado, las ventanitas y la burbuja flotante con su bocadillo. */
final class Capturas {

    static void espera(int ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void en(Runnable r) {
        try {
            SwingUtilities.invokeAndWait(r);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** Pinta un componente (y lo que tiene dentro) en una imagen. */
    static BufferedImage pinta(Component c) {
        BufferedImage[] r = new BufferedImage[1];
        en(() -> {
            BufferedImage im = new BufferedImage(Math.max(1, c.getWidth()), Math.max(1, c.getHeight()), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = im.createGraphics();
            c.paint(g);
            g.dispose();
            r[0] = im;
        });
        return r[0];
    }

    static void guarda(BufferedImage im, File f) {
        try {
            ImageIO.write(im, "png", f);
            System.out.println("captura: " + f);
        } catch (Exception e) {
            System.out.println("captura fallida " + f + ": " + e);
        }
    }

    static JDialog dialogo() {
        for (Window w : Window.getWindows()) if (w instanceof JDialog && w.isShowing()) return (JDialog) w;
        return null;
    }

    static void haz(File dir) {
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        Ventana v = Lana.ventana;
        Reloj7.fijo = "10:36";
        BurbujaPC.tiempoFijo = 0.35f;
        en(() -> {
            v.demo = true;
            v.setSize(470, 780);
            v.setLocation(40, 20);
            v.setVisible(true);
        });
        espera(1200);
        for (String q : new String[]{"inicio", "conversacion", "escena", "registro", "rechazo"}) {
            en(() -> {
                v.ocultaEscena();
                v.estado("espera");
                v.demo(q);
            });
            espera(900);
            en(() -> v.getRootPane().revalidate());
            espera(400);
            guarda(pinta(v.getRootPane()), new File(dir, "ventana-" + q + ".png"));
        }
        en(() -> {
            v.ocultaEscena();
            v.estado("espera");
            v.demo("inicio");
        });
        String[] dialogos = {"accesos", "ajustes", "groq"};
        for (String q : dialogos) {
            SwingUtilities.invokeLater(() -> {
                switch (q) {
                    case "accesos": Paneles.accesos(v); break;
                    case "ajustes": Paneles.ajustes(v); break;
                    default: Paneles.dialogoNube(v, AccesosPC.GROQ, si -> {
                    });
                }
            });
            espera(1500);
            JDialog d = dialogo();
            if (d != null) {
                guarda(pinta(d.getRootPane()), new File(dir, "dialogo-" + q + ".png"));
                en(d::dispose);
            }
            espera(300);
        }
        // la burbuja flotante con su bocadillo, sobre un escritorio de mentira
        Centro c = v.centro;
        c.aj.pon("burbuja", true).pon("microfono", true);
        FlotantePC.siempre = true;
        FlotantePC f = Lana.flotante;
        en(() -> {
            v.setVisible(false);
            f.actualiza();
        });
        espera(600);
        en(() -> f.bocadillo("Alarma puesta a las 07:30. Sonará si el PC está encendido y L.A.N.A abierta."));
        espera(700);
        Window wb = f.ventanaBurbuja(), wc = f.ventanaBocadillo();
        int x0 = Math.min(wb.getX(), wc.getX()) - 30, y0 = Math.min(wb.getY(), wc.getY()) - 30;
        int x1 = Math.max(wb.getX() + wb.getWidth(), wc.getX() + wc.getWidth()) + 30, y1 = Math.max(wb.getY() + wb.getHeight(), wc.getY() + wc.getHeight()) + 30;
        BufferedImage esc = new BufferedImage(x1 - x0, y1 - y0, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = esc.createGraphics();
        g.setPaint(new GradientPaint(0, 0, new Color(0x3B5A78), esc.getWidth(), esc.getHeight(), new Color(0x7A93A8)));
        g.fillRect(0, 0, esc.getWidth(), esc.getHeight());
        g.drawImage(pinta(((javax.swing.RootPaneContainer) wc).getRootPane()), wc.getX() - x0, wc.getY() - y0, null);
        g.drawImage(pinta(((JComponent) ((javax.swing.RootPaneContainer) wb).getContentPane())), wb.getX() - x0, wb.getY() - y0, null);
        g.dispose();
        guarda(esc, new File(dir, "burbuja-flotante.png"));
        // y la pantalla de verdad, si se puede
        try {
            java.awt.Rectangle r = new java.awt.Rectangle(x0, y0, x1 - x0, y1 - y0);
            guarda(new java.awt.Robot().createScreenCapture(r), new File(dir, "burbuja-flotante-pantalla.png"));
        } catch (Exception e) {
            System.out.println("sin captura de pantalla: " + e);
        }
        guarda(Lana.moneda(256), new File(dir, "icono.png"));
    }
}
