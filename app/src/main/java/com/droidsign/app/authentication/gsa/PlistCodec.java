package com.droidsign.app.authentication.gsa;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Minimal XML property-list reader/writer for the GrandSlam request and response bodies. */
public final class PlistCodec {

    private PlistCodec() {}

    public static byte[] encode(Map<String, Object> root) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" ");
        sb.append("\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n");
        sb.append("<plist version=\"1.0\">\n");
        write(sb, root);
        sb.append("</plist>\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void write(StringBuilder sb, Object v) {
        if (v instanceof Map) {
            sb.append("<dict>");
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                sb.append("<key>").append(escape(String.valueOf(e.getKey()))).append("</key>");
                write(sb, e.getValue());
            }
            sb.append("</dict>\n");
        } else if (v instanceof Collection) {
            sb.append("<array>");
            for (Object o : (Collection<?>) v) write(sb, o);
            sb.append("</array>");
        } else if (v instanceof byte[]) {
            sb.append("<data>").append(Base64.getEncoder().encodeToString((byte[]) v)).append("</data>");
        } else if (v instanceof Boolean) {
            sb.append(((Boolean) v) ? "<true/>" : "<false/>");
        } else if (v instanceof Integer || v instanceof Long || v instanceof Short) {
            sb.append("<integer>").append(v).append("</integer>");
        } else if (v instanceof Double || v instanceof Float) {
            sb.append("<real>").append(v).append("</real>");
        } else {
            sb.append("<string>").append(escape(String.valueOf(v))).append("</string>");
        }
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> decode(byte[] data) {
        try {
            String text = new String(data, StandardCharsets.UTF_8).replaceAll("(?s)<!DOCTYPE[^>]*>", "");
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            try {
                factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            } catch (Exception ignored) {
                // Not supported on every parser.
            }
            DocumentBuilder builder = factory.newDocumentBuilder();
            Element plist = builder.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))
                .getDocumentElement();
            Element first = firstChildElement(plist);
            Object value = first == null ? null : read(first);
            if (!(value instanceof Map)) throw new IllegalArgumentException("Plist root is not a dictionary");
            return (Map<String, Object>) value;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid plist: " + e.getMessage(), e);
        }
    }

    private static Element firstChildElement(Element parent) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) return (Element) n;
        }
        return null;
    }

    private static Object read(Element e) {
        String tag = e.getTagName();
        switch (tag) {
            case "dict": {
                Map<String, Object> map = new LinkedHashMap<>();
                String key = null;
                for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (!(n instanceof Element)) continue;
                    Element child = (Element) n;
                    if (child.getTagName().equals("key")) {
                        key = child.getTextContent();
                    } else if (key != null) {
                        map.put(key, read(child));
                        key = null;
                    }
                }
                return map;
            }
            case "array": {
                List<Object> list = new ArrayList<>();
                for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (n instanceof Element) list.add(read((Element) n));
                }
                return list;
            }
            case "string":
            case "date":
                return e.getTextContent();
            case "integer": {
                String t = e.getTextContent().trim();
                try {
                    return Long.parseLong(t);
                } catch (NumberFormatException ex) {
                    return t;
                }
            }
            case "real":
                return Double.parseDouble(e.getTextContent().trim());
            case "true":
                return Boolean.TRUE;
            case "false":
                return Boolean.FALSE;
            case "data":
                return Base64.getMimeDecoder().decode(e.getTextContent().trim());
            default:
                return e.getTextContent();
        }
    }
}
