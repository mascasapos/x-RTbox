package com.lana.asistente;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON minimo y sin dependencias: objetos como LinkedHashMap, listas como ArrayList, numeros como
 * Long o Double, y String, Boolean o null. Suficiente para la API de Claude.
 */
public final class Json {

    private Json() {
    }

    // ---------------- leer ----------------
    public static Object lee(String s) {
        P p = new P(s);
        p.blancos();
        Object v = p.valor();
        p.blancos();
        if (p.i != s.length()) throw new IllegalArgumentException("JSON: sobra texto en " + p.i);
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> objeto(String s) {
        Object o = lee(s);
        if (!(o instanceof Map)) throw new IllegalArgumentException("JSON: no es un objeto");
        return (Map<String, Object>) o;
    }

    private static final class P {
        final String s;
        int i = 0;

        P(String s) {
            this.s = s;
        }

        void blancos() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++;
                else break;
            }
        }

        IllegalArgumentException mal(String que) {
            return new IllegalArgumentException("JSON: " + que + " en " + i);
        }

        Object valor() {
            if (i >= s.length()) throw mal("fin inesperado");
            char c = s.charAt(i);
            switch (c) {
                case '{': return obj();
                case '[': return lista();
                case '"': return cadena();
                case 't': return palabra("true", Boolean.TRUE);
                case 'f': return palabra("false", Boolean.FALSE);
                case 'n': return palabra("null", null);
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return numero();
                    throw mal("caracter inesperado '" + c + "'");
            }
        }

        Object palabra(String w, Object v) {
            if (!s.startsWith(w, i)) throw mal("se esperaba " + w);
            i += w.length();
            return v;
        }

        Map<String, Object> obj() {
            Map<String, Object> m = new LinkedHashMap<>();
            i++;
            blancos();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return m;
            }
            while (true) {
                blancos();
                if (i >= s.length() || s.charAt(i) != '"') throw mal("se esperaba una clave");
                String k = cadena();
                blancos();
                if (i >= s.length() || s.charAt(i) != ':') throw mal("se esperaba ':'");
                i++;
                blancos();
                m.put(k, valor());
                blancos();
                if (i >= s.length()) throw mal("objeto sin cerrar");
                char c = s.charAt(i++);
                if (c == '}') return m;
                if (c != ',') throw mal("se esperaba ',' o '}'");
            }
        }

        List<Object> lista() {
            List<Object> l = new ArrayList<>();
            i++;
            blancos();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                return l;
            }
            while (true) {
                blancos();
                l.add(valor());
                blancos();
                if (i >= s.length()) throw mal("lista sin cerrar");
                char c = s.charAt(i++);
                if (c == ']') return l;
                if (c != ',') throw mal("se esperaba ',' o ']'");
            }
        }

        String cadena() {
            StringBuilder b = new StringBuilder();
            i++;
            while (true) {
                if (i >= s.length()) throw mal("texto sin cerrar");
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c != '\\') {
                    b.append(c);
                    continue;
                }
                if (i >= s.length()) throw mal("escape incompleto");
                char e = s.charAt(i++);
                switch (e) {
                    case '"': b.append('"'); break;
                    case '\\': b.append('\\'); break;
                    case '/': b.append('/'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw mal("\\u incompleto");
                        b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: throw mal("escape desconocido");
                }
            }
        }

        Object numero() {
            int ini = i;
            if (s.charAt(i) == '-') i++;
            boolean dec = false;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c >= '0' && c <= '9') i++;
                else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    dec = true;
                    i++;
                } else break;
            }
            String t = s.substring(ini, i);
            try {
                if (!dec) return Long.parseLong(t);
                return Double.parseDouble(t);
            } catch (NumberFormatException e) {
                throw mal("numero no valido");
            }
        }
    }

    // ---------------- escribir ----------------
    public static String escribe(Object v) {
        StringBuilder b = new StringBuilder();
        escribe(b, v);
        return b.toString();
    }

    @SuppressWarnings("unchecked")
    private static void escribe(StringBuilder b, Object v) {
        if (v == null) {
            b.append("null");
        } else if (v instanceof String) {
            cadena(b, (String) v);
        } else if (v instanceof Boolean) {
            b.append(v);
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 1e15) b.append((long) d);
            else b.append(d);
        } else if (v instanceof Number) {
            b.append(((Number) v).longValue());
        } else if (v instanceof Map) {
            b.append('{');
            boolean primero = true;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) {
                if (!primero) b.append(',');
                primero = false;
                cadena(b, e.getKey());
                b.append(':');
                escribe(b, e.getValue());
            }
            b.append('}');
        } else if (v instanceof List) {
            b.append('[');
            boolean primero = true;
            for (Object o : (List<Object>) v) {
                if (!primero) b.append(',');
                primero = false;
                escribe(b, o);
            }
            b.append(']');
        } else if (v instanceof Object[]) {
            b.append('[');
            Object[] a = (Object[]) v;
            for (int k = 0; k < a.length; k++) {
                if (k > 0) b.append(',');
                escribe(b, a[k]);
            }
            b.append(']');
        } else {
            cadena(b, v.toString());
        }
    }

    private static void cadena(StringBuilder b, String s) {
        b.append('"');
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20 || c == 0x2028 || c == 0x2029) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        b.append('"');
    }

    // ---------------- ayudas ----------------
    @SafeVarargs
    public static Map<String, Object> mapa(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int k = 0; k + 1 < kv.length; k += 2) m.put((String) kv[k], kv[k + 1]);
        return m;
    }

    public static String texto(Map<String, Object> m, String k, String def) {
        Object v = m == null ? null : m.get(k);
        return v == null ? def : v.toString();
    }

    public static long numero(Map<String, Object> m, String k, long def) {
        Object v = m == null ? null : m.get(k);
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) {
            try {
                return Long.parseLong(((String) v).trim());
            } catch (NumberFormatException e) {
                return def;
            }
        }
        return def;
    }

    public static double real(Map<String, Object> m, String k, double def) {
        Object v = m == null ? null : m.get(k);
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) {
            try {
                return Double.parseDouble(((String) v).trim());
            } catch (NumberFormatException e) {
                return def;
            }
        }
        return def;
    }

    public static boolean si(Map<String, Object> m, String k, boolean def) {
        Object v = m == null ? null : m.get(k);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) return "true".equalsIgnoreCase((String) v) || "si".equalsIgnoreCase((String) v);
        return def;
    }
}
