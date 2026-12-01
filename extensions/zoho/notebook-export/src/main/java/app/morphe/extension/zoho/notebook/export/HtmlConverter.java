package app.morphe.extension.zoho.notebook.export;

import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Small, dependency-free converter from Notebook's stored note HTML to Markdown or plain text.
 * Notebook stores attachments as {@code <img id="RESOURCE_NAME" label="image|sketch|audio|file">}.
 * Those are resolved through {@link Resolver}.
 */
final class HtmlConverter {

    interface Resolver {
        /** Returns the relative link target for a resource name, or null if unknown. */
        String link(String resourceName);

        /** Display name of the resource, or null. */
        String title(String resourceName);
    }

    private static final Pattern TOKEN = Pattern.compile("<!--.*?-->|<(/?)([a-zA-Z][a-zA-Z0-9]*)([^>]*?)(/?)>", Pattern.DOTALL);
    private static final Pattern ATTR = Pattern.compile("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*(?:=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+)))?");

    private final boolean markdown;
    private final Resolver resolver;
    private final StringBuilder out = new StringBuilder();

    private final ArrayList<String> listTypes = new ArrayList<>();
    private final ArrayList<int[]> listCounters = new ArrayList<>();
    private final ArrayList<String> hrefs = new ArrayList<>();
    private final ArrayList<Integer> linkStarts = new ArrayList<>();
    private int pre;
    private int quote;
    private int skip; // inside <script>/<style>
    private boolean inTable;
    private int tableRowCells;
    private boolean tableHeaderDone;
    private boolean tableFirstRow;
    private boolean pendingCheckbox;
    private boolean pendingChecked;

    private HtmlConverter(boolean markdown, Resolver resolver) {
        this.markdown = markdown;
        this.resolver = resolver;
    }

    static String toMarkdown(String html, Resolver resolver) {
        return new HtmlConverter(true, resolver).run(html);
    }

    static String toText(String html, Resolver resolver) {
        return new HtmlConverter(false, resolver).run(html);
    }

    private String run(String html) {
        if (html == null) return "";
        Matcher m = TOKEN.matcher(html);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) text(html.substring(last, m.start()));
            last = m.end();
            if (m.group(0).startsWith("<!--")) continue;
            boolean closing = !m.group(1).isEmpty();
            String tag = m.group(2).toLowerCase();
            String attrs = m.group(3);
            boolean selfClosing = !m.group(4).isEmpty();
            if (closing) closeTag(tag); else {
                openTag(tag, attrs);
                if (selfClosing) closeTag(tag);
            }
        }
        if (last < html.length()) text(html.substring(last));
        return tidy(out.toString());
    }

    // ---------------------------------------------------------------- text

    private void text(String raw) {
        if (skip > 0) return;
        String s = decode(raw);
        if (pre == 0) {
            s = s.replace('\u00a0', ' ').replaceAll("[\\s]+", " ");
            if (s.equals(" ") && (out.length() == 0 || endsWithWhitespace())) return;
            if (s.startsWith(" ") && endsWithWhitespace()) s = s.substring(1);
            if (markdown) s = escape(s);
        }
        flushCheckbox();
        if (quote > 0 && endsWithNewline()) out.append(quotePrefix());
        out.append(s);
    }

    private static String escape(String s) {
        // Only escape what commonly corrupts Markdown in ordinary prose.
        return s.replace("\\", "\\\\").replace("*", "\\*").replace("_", "\\_").replace("`", "\\`")
                .replace("<", "&lt;");
    }

    private boolean endsWithWhitespace() {
        if (out.length() == 0) return true;
        char c = out.charAt(out.length() - 1);
        return c == ' ' || c == '\n';
    }

    private boolean endsWithNewline() {
        return out.length() == 0 || out.charAt(out.length() - 1) == '\n';
    }

    private String quotePrefix() {
        if (!markdown) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < quote; i++) sb.append("> ");
        return sb.toString();
    }

    private void newline() {
        if (out.length() == 0) return;
        if (!endsWithNewline()) out.append('\n');
    }

    private void blankLine() {
        if (out.length() == 0) return;
        newline();
        int n = out.length();
        if (n < 2 || out.charAt(n - 2) != '\n') out.append('\n');
    }

    private void flushCheckbox() {
        if (!pendingCheckbox) return;
        pendingCheckbox = false;
        out.append(markdown ? (pendingChecked ? "[x] " : "[ ] ") : (pendingChecked ? "[x] " : "[ ] "));
    }

    // ---------------------------------------------------------------- tags

    private void openTag(String tag, String attrs) {
        switch (tag) {
            case "script": case "style": case "head": skip++; return;
            default: break;
        }
        if (skip > 0) return;
        switch (tag) {
            case "br":
                flushCheckbox();
                out.append(markdown && pre == 0 && quote == 0 ? "  \n" : "\n");
                if (quote > 0) out.append(quotePrefix());
                break;
            case "p": case "div": case "section": case "article": case "header": case "footer":
                blankOrNewline(tag);
                break;
            case "h1": case "h2": case "h3": case "h4": case "h5": case "h6":
                blankLine();
                if (markdown) {
                    int level = tag.charAt(1) - '0';
                    for (int i = 0; i < level; i++) out.append('#');
                    out.append(' ');
                }
                break;
            case "b": case "strong":
                if (markdown) out.append("**");
                break;
            case "i": case "em":
                if (markdown) out.append('*');
                break;
            case "s": case "strike": case "del":
                if (markdown) out.append("~~");
                break;
            case "code": case "tt":
                if (markdown && pre == 0) out.append('`');
                break;
            case "pre":
                blankLine();
                pre++;
                if (markdown) out.append("```\n");
                break;
            case "blockquote":
                blankLine();
                quote++;
                break;
            case "ul": case "ol":
                if (listTypes.isEmpty()) blankLine(); else newline();
                listTypes.add(tag);
                listCounters.add(new int[]{0});
                break;
            case "li":
                newline();
                flushCheckbox();
                if (quote > 0) out.append(quotePrefix());
                for (int i = 1; i < listTypes.size(); i++) out.append("  ");
                if (!listTypes.isEmpty() && listTypes.get(listTypes.size() - 1).equals("ol")) {
                    int[] c = listCounters.get(listCounters.size() - 1);
                    c[0]++;
                    out.append(c[0]).append(". ");
                } else {
                    out.append("- ");
                }
                String liClass = (attr(attrs, "class") + " " + attr(attrs, "label") + " " + attr(attrs, "data-checked")).toLowerCase();
                if (liClass.contains("checked") || liClass.contains("done") || liClass.contains("true")) {
                    pendingCheckbox = true;
                    pendingChecked = true;
                } else if (liClass.contains("check") || liClass.contains("todo")) {
                    pendingCheckbox = true;
                    pendingChecked = false;
                }
                break;
            case "input":
                if ("checkbox".equalsIgnoreCase(attr(attrs, "type"))) {
                    boolean checked = attrs.toLowerCase().matches("(?s).*\\bchecked\\b.*")
                            && !"false".equalsIgnoreCase(attr(attrs, "checked"));
                    pendingCheckbox = false;
                    out.append(checked ? "[x] " : "[ ] ");
                }
                break;
            case "a": {
                String href = attr(attrs, "href");
                hrefs.add(href);
                linkStarts.add(out.length());
                if (markdown && !href.isEmpty()) out.append('[');
                break;
            }
            case "img":
                image(attrs);
                break;
            case "hr":
                blankLine();
                out.append(markdown ? "---" : "----------").append("\n\n");
                break;
            case "table":
                blankLine();
                inTable = true;
                tableHeaderDone = false;
                tableFirstRow = true;
                break;
            case "tr":
                newline();
                tableRowCells = 0;
                if (markdown) out.append("| ");
                break;
            case "td": case "th":
                if (tableRowCells > 0) out.append(markdown ? " | " : "\t");
                tableRowCells++;
                break;
            default:
                break;
        }
    }

    private void blankOrNewline(String tag) {
        if (!listTypes.isEmpty()) newline(); else if (tag.equals("div")) newline(); else blankLine();
    }

    private void closeTag(String tag) {
        switch (tag) {
            case "script": case "style": case "head": if (skip > 0) skip--; return;
            default: break;
        }
        if (skip > 0) return;
        switch (tag) {
            case "p": case "section": case "article":
                if (listTypes.isEmpty()) blankLine(); else newline();
                break;
            case "div": case "header": case "footer":
                newline();
                break;
            case "h1": case "h2": case "h3": case "h4": case "h5": case "h6":
                blankLine();
                break;
            case "b": case "strong":
                if (markdown) out.append("**");
                break;
            case "i": case "em":
                if (markdown) out.append('*');
                break;
            case "s": case "strike": case "del":
                if (markdown) out.append("~~");
                break;
            case "code": case "tt":
                if (markdown && pre == 0) out.append('`');
                break;
            case "pre":
                if (pre > 0) pre--;
                newline();
                if (markdown) out.append("```");
                out.append("\n\n");
                break;
            case "blockquote":
                if (quote > 0) quote--;
                blankLine();
                break;
            case "ul": case "ol":
                if (!listTypes.isEmpty()) {
                    listTypes.remove(listTypes.size() - 1);
                    listCounters.remove(listCounters.size() - 1);
                }
                if (listTypes.isEmpty()) blankLine(); else newline();
                break;
            case "li":
                newline();
                break;
            case "a": {
                if (!hrefs.isEmpty()) {
                    String href = hrefs.remove(hrefs.size() - 1);
                    int start = linkStarts.remove(linkStarts.size() - 1);
                    if (!href.isEmpty()) {
                        String label = out.substring(Math.min(start, out.length())).trim();
                        if (markdown) {
                            out.append("](").append(href.replace(" ", "%20").replace(")", "%29")).append(')');
                        } else if (!label.equals(href)) {
                            out.append(" (").append(href).append(')');
                        }
                    }
                }
                break;
            }
            case "tr":
                if (markdown) {
                    out.append(" |\n");
                    if (tableFirstRow && !tableHeaderDone) {
                        out.append('|');
                        for (int i = 0; i < Math.max(1, tableRowCells); i++) out.append(" --- |");
                        out.append('\n');
                        tableHeaderDone = true;
                    }
                } else {
                    out.append('\n');
                }
                tableFirstRow = false;
                break;
            case "table":
                inTable = false;
                blankLine();
                break;
            default:
                break;
        }
    }

    private void image(String attrs) {
        flushCheckbox();
        String id = attr(attrs, "id");
        String label = attr(attrs, "label").toLowerCase();
        String src = attr(attrs, "src");
        String link = null;
        String title = null;
        if (!id.isEmpty() && resolver != null) {
            link = resolver.link(id);
            title = resolver.title(id);
        }
        if (link == null && !src.isEmpty() && !src.startsWith("data:")) link = src;
        if (title == null || title.isEmpty()) title = !id.isEmpty() ? id : "attachment";
        if (link == null) {
            out.append(markdown ? "*[" + (label.isEmpty() ? "attachment" : label) + " not found]*" : "[missing attachment]");
            return;
        }
        String enc = link.replace(" ", "%20").replace(")", "%29");
        boolean isImage = label.equals("image") || label.equals("sketch") || label.isEmpty() && !id.isEmpty() && looksLikeImage(link);
        if (markdown) {
            if (isImage) out.append("![").append(title).append("](").append(enc).append(')');
            else out.append('[').append(title).append("](").append(enc).append(')');
        } else {
            out.append('[').append(isImage ? "image" : label.isEmpty() ? "file" : label).append(": ").append(link).append(']');
        }
    }

    private static boolean looksLikeImage(String s) {
        String l = s.toLowerCase();
        return l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".gif")
                || l.endsWith(".webp") || l.endsWith(".bmp");
    }

    // ---------------------------------------------------------------- utils

    static String attr(String attrs, String name) {
        if (attrs == null) return "";
        Matcher m = ATTR.matcher(attrs);
        while (m.find()) {
            if (m.group(1).equalsIgnoreCase(name)) {
                String v = m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : m.group(4);
                return v == null ? "" : decode(v);
            }
        }
        return "";
    }

    static String decode(String s) {
        if (s.indexOf('&') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '&') {
                int semi = s.indexOf(';', i);
                if (semi > i && semi - i <= 10) {
                    String ent = s.substring(i + 1, semi);
                    String rep = entity(ent);
                    if (rep != null) {
                        sb.append(rep);
                        i = semi + 1;
                        continue;
                    }
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    private static String entity(String e) {
        switch (e) {
            case "amp": return "&";
            case "lt": return "<";
            case "gt": return ">";
            case "quot": return "\"";
            case "apos": return "'";
            case "nbsp": return "\u00a0";
            case "ndash": return "\u2013";
            case "mdash": return "\u2014";
            case "hellip": return "\u2026";
            case "lsquo": return "\u2018";
            case "rsquo": return "\u2019";
            case "ldquo": return "\u201c";
            case "rdquo": return "\u201d";
            default: break;
        }
        try {
            if (e.startsWith("#x") || e.startsWith("#X")) return new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
            if (e.startsWith("#")) return new String(Character.toChars(Integer.parseInt(e.substring(1))));
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    private static String tidy(String s) {
        // Trim trailing spaces per line (but keep the 2-space hard breaks), collapse 3+ newlines.
        String[] lines = s.split("\n", -1);
        StringBuilder sb = new StringBuilder(s.length());
        boolean inFence = false;
        int blank = 0;
        for (String line : lines) {
            if (line.startsWith("```")) inFence = !inFence;
            String l = line;
            if (!inFence) {
                String t = l.replaceAll("[ \\t\u00a0]+$", "");
                l = l.endsWith("  ") && !t.isEmpty() ? t + "  " : t;
            }
            if (l.trim().isEmpty() && !inFence) {
                blank++;
                if (blank > 1) continue;
            } else {
                blank = 0;
            }
            sb.append(l).append('\n');
        }
        return sb.toString().trim() + "\n";
    }
}
