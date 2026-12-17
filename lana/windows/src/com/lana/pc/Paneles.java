package com.lana.pc;

import com.lana.asistente.Archivo;
import com.lana.asistente.Claude;
import com.lana.asistente.Correo;
import com.lana.asistente.Huella;
import com.lana.asistente.Json;
import com.lana.asistente.Nube;

import javax.swing.ButtonGroup;
import javax.swing.JCheckBox;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Las ventanitas: accesos, ajustes, claves de Groq, NVIDIA, Claude y correo, buscar en el archivo. */
final class Paneles {

    private static Rotulo seccion(String t) {
        return Controles.etiqueta(t, 11, Tema.TINTA2);
    }

    // =====================================================================
    //  Accesos
    // =====================================================================
    static void accesos(Ventana v) {
        Columna l = new Columna();
        final Dialogo[] dd = new Dialogo[1];
        for (String id : AccesosPC.TODOS) {
            boolean si = AccesosPC.tiene(id);
            Columna fila = new Columna();
            fila.setBorder(Tema.borde(Tema.LINEA, 1, 8, 10, 8, 10));
            JPanel arriba = new JPanel(new BorderLayout(8, 0));
            arriba.setOpaque(false);
            arriba.add(Controles.etiqueta(AccesosPC.japones(id) + "  " + AccesosPC.nombre(id), 14, Tema.TINTA), BorderLayout.CENTER);
            if (si) arriba.add(Controles.etiqueta("CONCEDIDO", 11, Tema.FONDO).relleno(Tema.TINTA).margen(4, 8, 4, 8), BorderLayout.EAST);
            else arriba.add(new Rayas(54, 20), BorderLayout.EAST);
            fila.pon(arriba, 0);
            fila.pon(Controles.parrafo(AccesosPC.descripcion(id), 12.5f, Tema.TINTA2), 4);
            JPanel b = new JPanel(new BorderLayout());
            b.setOpaque(false);
            b.add(Controles.boton(si ? "QUITAR" : "CONCEDER", !si, () -> {
                dd[0].contestado();
                if (si) {
                    v.quita(id);
                    accesos(v);
                } else v.concede(id, ok -> {
                    v.pintaAccesos();
                    if (ok) v.centro.creaAgente();
                    accesos(v);
                });
            }).medidas(-1, 34), BorderLayout.WEST);
            fila.pon(b, 6);
            l.pon(fila, 8);
        }
        dd[0] = new Dialogo(v, "接続 · ACCESOS DE L.A.N.A", l, 500, 700);
        dd[0].boton("CERRAR", false, dd[0]::cierra);
        dd[0].muestra();
    }

    // =====================================================================
    //  Ajustes
    // =====================================================================
    @SuppressWarnings("unchecked")
    static void ajustes(Ventana v) {
        Ajustes aj = v.aj;
        Centro c = v.centro;
        Columna l = new Columna();
        final Dialogo[] dd = new Dialogo[1];
        l.pon(seccion("TU NOMBRE"), 0);
        JTextField nombre = Controles.campo("Cómo quieres que te llame");
        nombre.setText(aj.texto("nombre", ""));
        l.pon(nombre, 4);

        l.pon(seccion("PARA LO COMPLICADO"), 16);
        l.pon(Controles.parrafo("Lo sencillo lo hago yo sola en el PC, sin IA y gratis. " + (AccesosPC.tiene(AccesosPC.GROQ) ? "Groq conectado. " : "Groq sin conectar. ")
                + (AccesosPC.tiene(AccesosPC.NVIDIA) ? "Nemotron conectado. " : "") + (AccesosPC.tiene(AccesosPC.CLAUDE) ? "Claude conectado." : ""), 13, Tema.TINTA), 4);
        ButtonGroup gc = new ButtonGroup();
        boolean esClaude = aj.texto("cerebro", "gratis").equals("claude");
        JRadioButton rGratis = Controles.opcion(gc, "Gratis: Groq (y Nemotron si falla)", !esClaude), rClaude = Controles.opcion(gc, "Claude (de pago)", esClaude);
        l.pon(rGratis, 4);
        l.pon(rClaude, 2);

        l.pon(seccion("MODELO DE CLAUDE (SI LO USAS)"), 14);
        ButtonGroup gm = new ButtonGroup();
        List<String[]> lista = new ArrayList<>();
        try {
            for (Object o : (List<Object>) Json.lee(aj.texto("modelos", "[]"))) {
                Map<String, Object> m = (Map<String, Object>) o;
                lista.add(new String[]{Json.texto(m, "id", ""), Json.texto(m, "n", "")});
            }
        } catch (RuntimeException e) {
            // sin lista
        }
        if (lista.isEmpty()) {
            lista.add(new String[]{"claude-sonnet-5-5", "Claude Sonnet 5.5"});
            lista.add(new String[]{"claude-haiku-5-5", "Claude Haiku 5.5"});
            lista.add(new String[]{"claude-opus-5-5", "Claude Opus 5.5"});
        }
        String actual = aj.texto("modelo", Centro.MODELO_POR_DEFECTO);
        List<JRadioButton> modelos = new ArrayList<>();
        for (String[] m : lista) {
            if (!m[0].contains("sonnet") && !m[0].contains("haiku") && !m[0].contains("opus")) continue;
            JRadioButton r = Controles.opcion(gm, m[1] + (m[0].contains("haiku") ? "  · rápida y barata" : m[0].contains("sonnet") ? "  · equilibrada" : "  · la más lista, más cara"), m[0].equals(actual));
            r.putClientProperty("id", m[0]);
            modelos.add(r);
            l.pon(r, 2);
        }
        l.pon(seccion("RESPUESTAS DE CLAUDE"), 14);
        ButtonGroup gv = new ButtonGroup();
        boolean rapidas = aj.texto("esfuerzo", "low").equals("low");
        JRadioButton rap = Controles.opcion(gv, "Rápidas (para hablar)", rapidas), pen = Controles.opcion(gv, "Más pensadas (tardan más)", !rapidas);
        l.pon(rap, 4);
        l.pon(pen, 2);

        l.pon(seccion("EN EL PC"), 16);
        JCheckBox hablar = Controles.casilla("Leer las respuestas en voz alta", aj.si("voz", true));
        JCheckBox web = Controles.casilla("Buscar en internet cuando haga falta (con Claude)", aj.si("web", true));
        JCheckBox flota = Controles.casilla("Burbuja flotante encima de todas las ventanas", aj.si("burbuja", false));
        JCheckBox brillo = Controles.casilla("Bajar el brillo al hablar conmigo (portátiles)", aj.si("brillo", true));
        JCheckBox arranque = Controles.casilla("Arrancar con Windows (junto al reloj, sin ventana)", Lana.arrancaConWindows());
        for (JCheckBox x : new JCheckBox[]{hablar, web, flota, brillo, arranque}) l.pon(x, 4);
        String vz = c.voz.voz();
        String tv = !Sistema.WINDOWS ? "La voz de Windows solo funciona en Windows."
                : vz.isEmpty() ? "No encuentro ninguna voz de Windows para hablar."
                : c.voz.enCastellano() ? "Hablo con la voz de Windows «" + vz + "»."
                : "Hablo con «" + vz + "», que no es en español. Añade una voz en español en Configuración > Hora e idioma > Voz y vuelve a abrirme.";
        l.pon(Controles.parrafo(tv, 13, Tema.TINTA), 8);
        if (Sistema.WINDOWS && !c.voz.enCastellano()) {
            JPanel bvz = new JPanel(new BorderLayout());
            bvz.setOpaque(false);
            bvz.add(Controles.boton("AÑADIR VOZ EN ESPAÑOL", false, () -> Sistema.abre("ms-settings:speech")).medidas(-1, 36), BorderLayout.WEST);
            l.pon(bvz, 6);
        }

        l.pon(seccion("TU VOZ (SOLO TE HACE CASO A TI)"), 16);
        Huella.Perfil pv = c.perfil();
        String estadoVoz;
        if (pv == null) estadoVoz = "Sin registrar. Di «Lana, inicia registro de voz» y lee seis frases.";
        else {
            int aprendidas = pv.frases.size() - pv.registradas;
            estadoVoz = "Registrada con " + pv.registradas + " frases" + (aprendidas > 0 ? " y " + aprendidas + " aprendidas al usarla" : "") + ". "
                    + (c.red != null && pv.usaRed() ? "Oído neuronal, en el PC." : "Oído clásico (menos fino que el neuronal).");
        }
        l.pon(Controles.parrafo(estadoVoz, 13, Tema.TINTA), 4);
        ButtonGroup ge = new ButtonGroup();
        String[] nombresEx = {"Flexible (te reconoce casi siempre)", "Normal", "Estricta (si hay voces parecidas cerca)"};
        JRadioButton[] rex = new JRadioButton[3];
        int ex = Math.max(0, Math.min(2, aj.entero("exigencia", 1)));
        for (int i = 0; i < 3; i++) {
            rex[i] = Controles.opcion(ge, nombresEx[i], i == ex);
            l.pon(rex[i], 2);
        }
        JPanel bv = new JPanel(new GridLayout(1, pv == null ? 1 : 2, 8, 0));
        bv.setOpaque(false);
        bv.add(Controles.boton(pv == null ? "REGISTRAR MI VOZ" : "REPETIR EL REGISTRO", pv == null, () -> {
            dd[0].contestado();
            v.iniciaRegistro();
        }).medidas(-1, 36));
        if (pv != null) bv.add(Controles.boton("BORRAR REGISTRO DE VOZ", false, () -> {
            dd[0].contestado();
            v.pideBorrarRegistro();
        }).medidas(-1, 36));
        l.pon(bv, 8);

        l.pon(seccion("MEMORIA Y CONVERSACIÓN"), 16);
        l.pon(Controles.parrafo("Archivo: " + Math.max(1, c.archivo.tamano() / 1024) + " KB en tu PC (" + Sistema.datos().getAbsolutePath()
                + "), con todo lo que habéis hablado y hecho.", 13, Tema.TINTA), 4);
        JPanel bm = new JPanel(new GridLayout(0, 2, 8, 8));
        bm.setOpaque(false);
        bm.add(Controles.boton("VER LO QUE RECUERDA", false, () -> {
            List<String> n = c.agente.memoria().notas();
            aviso(v, "記憶 · LO QUE RECUERDA", n.isEmpty() ? "Todavía nada." : "· " + String.join("\n· ", n));
        }).medidas(-1, 36));
        bm.add(Controles.boton("BUSCAR EN EL ARCHIVO", false, () -> buscaArchivo(v)).medidas(-1, 36));
        bm.add(Controles.boton("BORRAR LA CONVERSACIÓN", false, () -> {
            if (c.ocupado) return;
            c.agente.olvidaConversacion();
            c.pantalla.clear();
            v.limpia();
            c.guardaPantalla();
        }).medidas(-1, 36));
        bm.add(Controles.boton("BORRAR SU MEMORIA", false, () -> pregunta(v, "¿Borrar su memoria?", "Olvidará todo lo que sabe de ti.", "BORRAR",
                () -> c.agente.memoria().borraTodo())).medidas(-1, 36));
        bm.add(Controles.boton("BORRAR EL ARCHIVO", false, () -> pregunta(v, "¿Borrar el archivo?", "Olvidará todo lo que habéis hablado y hecho hasta hoy.", "BORRAR",
                c.archivo::borraTodo)).medidas(-1, 36));
        bm.add(Controles.boton("ABRIR LA CARPETA", false, () -> Sistema.abre(Sistema.datos().toURI().toString())).medidas(-1, 36));
        l.pon(bm, 8);
        JPanel bs = new JPanel(new BorderLayout());
        bs.setOpaque(false);
        bs.add(Controles.boton("SALIR DE L.A.N.A", false, Lana::sal).medidas(-1, 36), BorderLayout.WEST);
        l.pon(bs, 16);

        dd[0] = new Dialogo(v, "設定 · AJUSTES", l, 520, 760);
        dd[0].boton("CANCELAR", false, dd[0]::cierra);
        dd[0].boton("GUARDAR", true, () -> {
            aj.pon("nombre", nombre.getText().trim());
            for (JRadioButton r : modelos) if (r.isSelected()) aj.pon("modelo", r.getClientProperty("id"));
            aj.pon("esfuerzo", rap.isSelected() ? "low" : "medium");
            aj.pon("cerebro", rClaude.isSelected() ? "claude" : "gratis");
            aj.pon("voz", hablar.isSelected());
            aj.pon("web", web.isSelected());
            aj.pon("brillo", brillo.isSelected());
            aj.pon("exigencia", rex[0].isSelected() ? 0 : rex[2].isSelected() ? 2 : 1);
            boolean quiereBurbuja = flota.isSelected() && !aj.si("burbuja", false);
            if (!flota.isSelected()) aj.pon("burbuja", false);
            aj.guarda();
            if (arranque.isSelected() != Lana.arrancaConWindows()) Lana.arrancaConWindows(arranque.isSelected());
            if (!hablar.isSelected()) c.voz.calla();
            if (!c.ocupado) c.creaAgente();
            dd[0].contestado();
            v.alCambiarBurbuja.run();
            if (quiereBurbuja) v.concede(AccesosPC.BURBUJA, ok -> v.pintaAccesos());
        });
        dd[0].muestra();
    }

    static void aviso(Ventana v, String titulo, String texto) {
        Columna l = new Columna();
        l.pon(Controles.parrafo(texto, 14, Tema.TINTA), 0);
        Dialogo d = new Dialogo(v, titulo, l, 460, 560);
        d.boton("CERRAR", false, d::cierra);
        d.muestra();
    }

    static void pregunta(Ventana v, String titulo, String texto, String boton, Runnable si) {
        Columna l = new Columna();
        l.pon(Controles.parrafo(texto, 14, Tema.TINTA), 0);
        Dialogo d = new Dialogo(v, "確認 · " + titulo.toUpperCase(Sistema.ES), l, 420, 300);
        d.boton("NO", false, d::cierra);
        d.boton(boton, true, () -> {
            d.contestado();
            si.run();
        });
        d.muestra();
    }

    static void buscaArchivo(Ventana v) {
        Columna l = new Columna();
        JTextField q = Controles.campo("Palabras (p. ej. Ana cena)");
        l.pon(q, 0);
        Texto res = Controles.parrafo("", 13, Tema.TINTA);
        l.pon(res, 10);
        Dialogo d = new Dialogo(v, "記録 · BUSCAR EN EL ARCHIVO", l, 520, 640).foco(q);
        Runnable busca = () -> {
            String t = q.getText();
            new Thread(() -> {
                List<Archivo.Entrada> r = v.centro.archivo.busca(t, 0, System.currentTimeMillis(), 30);
                StringBuilder b = new StringBuilder();
                for (Archivo.Entrada e : r) b.append(e).append("\n\n");
                Ventana.ui(() -> {
                    res.setText(r.isEmpty() ? "Nada." : b.toString().trim());
                    l.revalidate();
                });
            }).start();
        };
        q.addActionListener(e -> busca.run());
        d.boton("CERRAR", false, d::cierra);
        d.boton("BUSCAR", true, busca);
        d.muestra();
    }

    // =====================================================================
    //  Claves
    // =====================================================================
    private static Texto estado(Columna l) {
        Texto e = Controles.parrafo("", 13, Tema.TINTA);
        l.pon(e, 8);
        return e;
    }

    static void dialogoClaude(Ventana v, Ventana.Hecho h) {
        Columna l = new Columna();
        l.pon(Controles.parrafo("Pega tu clave de la API de Claude. Se crea en console.anthropic.com > API Keys. "
                + "El uso de la API se paga aparte de la suscripción de Claude. La clave se guarda cifrada en este PC (protegida por tu cuenta de Windows).", 13, Tema.TINTA2), 0);
        JPanel ab = new JPanel(new BorderLayout());
        ab.setOpaque(false);
        ab.add(Controles.boton("ABRIR CONSOLE.ANTHROPIC.COM", false, () -> Sistema.abre("https://console.anthropic.com/settings/keys")).medidas(-1, 36), BorderLayout.WEST);
        l.pon(ab, 10);
        JPasswordField clave = Controles.clave("sk-ant-…");
        l.pon(clave, 10);
        Texto estado = estado(l);
        Dialogo d = new Dialogo(v, "頭脳 · ACCESO A CLAUDE", l, 480, 420).foco(clave);
        d.alCerrar(() -> h.hecho(false));
        d.boton("AHORA NO", false, d::cierra);
        d.boton("COMPROBAR Y GUARDAR", true, () -> {
            String k = new String(clave.getPassword()).trim();
            if (k.isEmpty()) return;
            estado.setText("Comprobando…");
            l.revalidate();
            new Thread(() -> {
                try {
                    List<String[]> mods = new Claude(k).modelos();
                    Ventana.ui(() -> {
                        Caja.pon(AccesosPC.CLAUDE, k);
                        guardaModelos(v.aj, mods);
                        d.contestado();
                        h.hecho(true);
                    });
                } catch (Exception e) {
                    Ventana.ui(() -> {
                        estado.setText(e.getMessage() == null ? e.toString() : e.getMessage());
                        l.revalidate();
                    });
                }
            }).start();
        });
        d.muestra();
    }

    private static void guardaModelos(Ajustes aj, List<String[]> mods) {
        List<Object> l = new ArrayList<>();
        boolean actualEsta = false;
        String actual = aj.texto("modelo", Centro.MODELO_POR_DEFECTO), sonnet = null;
        for (String[] m : mods) {
            l.add(Json.mapa("id", m[0], "n", m[1]));
            if (m[0].equals(actual)) actualEsta = true;
            if (sonnet == null && m[0].contains("sonnet")) sonnet = m[0];
        }
        aj.pon("modelos", Json.escribe(l));
        if (!actualEsta && !mods.isEmpty()) aj.pon("modelo", sonnet != null ? sonnet : mods.get(0)[0]);
        aj.guarda();
    }

    static void dialogoCorreo(Ventana v, Ventana.Hecho h) {
        Columna l = new Columna();
        l.pon(Controles.parrafo("Tu dirección y una contraseña de aplicación (no la normal). Se guarda cifrada en este PC.", 13, Tema.TINTA2), 0);
        JTextField email = Controles.campo("tu@gmail.com");
        JPasswordField clave = Controles.clave("contraseña de aplicación");
        l.pon(email, 10);
        l.pon(clave, 8);
        Texto ayuda = Controles.parrafo(Correo.ayudaClave(Correo.cuenta("x@gmail.com", "")), 12, Tema.TINTA2);
        l.pon(ayuda, 8);
        email.getDocument().addDocumentListener(new DocumentListener() {
            void cambia() {
                if (email.getText().contains("@")) {
                    ayuda.setText(Correo.ayudaClave(Correo.cuenta(email.getText(), "")));
                    l.revalidate();
                }
            }

            public void insertUpdate(DocumentEvent e) {
                cambia();
            }

            public void removeUpdate(DocumentEvent e) {
                cambia();
            }

            public void changedUpdate(DocumentEvent e) {
            }
        });
        Texto estado = estado(l);
        Dialogo d = new Dialogo(v, "メール · ACCESO AL CORREO", l, 480, 520).foco(email);
        d.alCerrar(() -> h.hecho(false));
        d.boton("AHORA NO", false, d::cierra);
        d.boton("COMPROBAR Y GUARDAR", true, () -> {
            String em = email.getText().trim(), cl = new String(clave.getPassword());
            if (!em.contains("@") || cl.trim().isEmpty()) return;
            estado.setText("Entrando en tu correo…");
            l.revalidate();
            new Thread(() -> {
                try {
                    new Correo().comprueba(Correo.cuenta(em, cl));
                    Ventana.ui(() -> {
                        Caja.pon("correo_email", em);
                        Caja.pon("correo_clave", cl.replace(" ", ""));
                        d.contestado();
                        h.hecho(true);
                    });
                } catch (Exception e) {
                    Ventana.ui(() -> {
                        estado.setText(e.getMessage() == null ? e.toString() : e.getMessage());
                        l.revalidate();
                    });
                }
            }).start();
        });
        d.muestra();
    }

    /** Groq o NVIDIA: como sacar la clave gratis; la comprueba con una pregunta minima y la guarda cifrada. */
    static void dialogoNube(Ventana v, String acceso, Ventana.Hecho h) {
        final boolean esGroq = acceso.equals(AccesosPC.GROQ);
        final String nombre = AccesosPC.nombreCorto(acceso), url = esGroq ? "https://console.groq.com/keys" : "https://build.nvidia.com";
        Columna l = new Columna();
        l.pon(Controles.parrafo(esGroq
                ? "1. Entra en console.groq.com (vale tu cuenta de Google; no pide tarjeta).\n2. Ve a API Keys y pulsa «Create API Key».\n3. Copia la clave (empieza por gsk_) y pégala aquí.\n\n"
                + "Es gratis, con un límite diario. Lo sencillo lo sigo haciendo yo sola; solo lo complicado se manda a Groq."
                : "1. Entra en build.nvidia.com y crea una cuenta gratis (no pide tarjeta).\n2. Abre un modelo Nemotron y pulsa «Get API Key».\n3. Copia la clave (empieza por nvapi-) y pégala aquí.\n\n"
                + "Es un servicio de prueba: NVIDIA puede guardar lo que se le manda. Solo lo uso de reserva, cuando Groq falla o se agota.", 13, Tema.TINTA2), 0);
        JPanel ab = new JPanel(new BorderLayout());
        ab.setOpaque(false);
        ab.add(Controles.boton("ABRIR " + (esGroq ? "CONSOLE.GROQ.COM" : "BUILD.NVIDIA.COM"), false, () -> Sistema.abre(url)).medidas(-1, 36), BorderLayout.WEST);
        l.pon(ab, 10);
        JPasswordField clave = Controles.clave(esGroq ? "gsk_…" : "nvapi-…");
        l.pon(clave, 10);
        Texto estado = estado(l);
        Dialogo d = new Dialogo(v, AccesosPC.japones(acceso) + " · " + AccesosPC.nombre(acceso), l, 480, 520).foco(clave);
        d.alCerrar(() -> h.hecho(false));
        d.boton("AHORA NO", false, d::cierra);
        d.boton("COMPROBAR Y GUARDAR", true, () -> {
            String k = new String(clave.getPassword()).trim();
            if (k.isEmpty()) return;
            estado.setText("Comprobando con " + nombre + "…");
            l.revalidate();
            String base = esGroq ? Nube.GROQ : Nube.NVIDIA;
            new Thread(() -> {
                try {
                    List<String> ids = new ArrayList<>();
                    try {
                        for (String[] m : new Nube(nombre, base, k, new ArrayList<>()).modelos()) ids.add(m[0]);
                    } catch (Claude.ErrorApi e) {
                        if (e.codigo == 401 || e.codigo == 403) throw e;
                    }
                    List<String> elegidos = Nube.elige(ids, esGroq);
                    if (elegidos.isEmpty()) elegidos = new ArrayList<>(Arrays.asList(esGroq ? Centro.GROQ_POR_DEFECTO : Centro.NVIDIA_POR_DEFECTO));
                    Nube n = new Nube(nombre, base, k, elegidos);
                    String usado = n.prueba();
                    List<String> orden = new ArrayList<>();
                    orden.add(usado);
                    for (String m : elegidos) if (!m.equals(usado)) orden.add(m);
                    Ventana.ui(() -> {
                        Caja.pon(acceso, k);
                        v.aj.pon(acceso + "_modelos", Json.escribe(orden)).guarda();
                        v.centro.creaAgente();
                        d.contestado();
                        v.anotaAccion(nombre + " conectado (" + usado + ")", true);
                        h.hecho(true);
                    });
                } catch (Exception e) {
                    Ventana.ui(() -> {
                        estado.setText(e.getMessage() == null ? e.toString() : e.getMessage());
                        l.revalidate();
                    });
                }
            }).start();
        });
        d.muestra();
    }

    static Dimension nada() {
        return new Dimension(0, 0);
    }
}
