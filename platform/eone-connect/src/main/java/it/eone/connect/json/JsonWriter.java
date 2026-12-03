package it.eone.connect.json;

import java.math.BigDecimal;
import java.time.temporal.TemporalAccessor;
import java.util.Map;

/**
 * Scrittura JSON minima, simmetrica a {@link Json}: Map -> oggetto, Iterable/array -> array,
 * Number -> numero (BigDecimal senza notazione esponenziale), Boolean, null, tutto il resto come stringa
 * (date e orari con il loro toString ISO).
 *
 * Nessuna dipendenza esterna. Pensata per i corpi delle richieste OData (POST, PATCH, azioni).
 */
public final class JsonWriter {

    private JsonWriter() {
    }

    public static String write(Object value) {
        StringBuilder b = new StringBuilder();
        append(b, value);
        return b.toString();
    }

    private static void append(StringBuilder b, Object v) {
        if (v == null) {
            b.append("null");
        } else if (v instanceof String s) {
            string(b, s);
        } else if (v instanceof Boolean bool) {
            b.append(bool.booleanValue());
        } else if (v instanceof BigDecimal d) {
            b.append(d.toPlainString());
        } else if (v instanceof Double d) {
            if (d.isNaN() || d.isInfinite()) throw new IllegalArgumentException("JSON: numero non rappresentabile " + d);
            b.append(BigDecimal.valueOf(d).toPlainString());
        } else if (v instanceof Float f) {
            if (f.isNaN() || f.isInfinite()) throw new IllegalArgumentException("JSON: numero non rappresentabile " + f);
            b.append(new BigDecimal(f.toString()).toPlainString());
        } else if (v instanceof Number n) {
            b.append(n);                                  // Integer, Long, BigInteger, Short, Byte
        } else if (v instanceof Map<?, ?> m) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) b.append(',');
                first = false;
                string(b, String.valueOf(e.getKey()));
                b.append(':');
                append(b, e.getValue());
            }
            b.append('}');
        } else if (v instanceof Iterable<?> it) {
            b.append('[');
            boolean first = true;
            for (Object o : it) {
                if (!first) b.append(',');
                first = false;
                append(b, o);
            }
            b.append(']');
        } else if (v instanceof Object[] arr) {
            append(b, java.util.Arrays.asList(arr));
        } else if (v instanceof TemporalAccessor || v instanceof CharSequence || v instanceof Enum<?>) {
            string(b, v.toString());
        } else {
            throw new IllegalArgumentException("JSON: tipo non gestito " + v.getClass().getName());
        }
    }

    private static void string(StringBuilder b, String s) {
        b.append('"');
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                case '\b' -> b.append("\\b");
                case '\f' -> b.append("\\f");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        b.append('"');
    }
}
