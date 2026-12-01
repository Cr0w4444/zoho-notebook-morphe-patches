package app.morphe.extension.zoho.notebook.export;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Reads every notebook / collection / note through Notebook's own (decrypting) data helper and writes a ZIP.
 *
 * <pre>
 * Notebook export YYYY-MM-DD HHmm.zip
 *   Markdown/&lt;Notebook&gt;/&lt;Collection&gt;/&lt;Note&gt;.md
 *   HTML/index.html, HTML/&lt;Notebook&gt;/&lt;Collection&gt;/&lt;Note&gt;.html
 *   Text/&lt;Notebook&gt;/&lt;Collection&gt;/&lt;Note&gt;.txt
 *   JSON/notes.json
 *   _attachments/&lt;noteId&gt;/&lt;file&gt;      (shared by every format)
 *   _export-report.txt
 * </pre>
 * Notes that aren't in a collection sit directly in the notebook folder.
 */
final class Exporter {
    static final int FMT_MARKDOWN = 1;
    static final int FMT_HTML = 2;
    static final int FMT_TEXT = 4;
    static final int FMT_JSON = 8;
    static final int OPT_LOCKED = 16;

    interface Progress {
        void update(String message);
    }

    static final class Result {
        String where;
        int notes;
        int attachments;
        final List<String> problems = new ArrayList<>();
    }

    private static final class Att {
        String resourceName;
        String zipPath;   // null if the file couldn't be found
        String display;
        String mime;
        String url;
        boolean referenced;
    }

    private static final class Entry {
        String notebook;
        String collection;
        String title;
        String base;       // unique file name without extension
        Object note;
        List<Att> atts = new ArrayList<>();
        String html;
        List<String[]> tasks = new ArrayList<>(); // {text, "1"/"0", depth}
        String extraText = "";                     // OCR / additional notes, as HTML
    }

    private final Context context;
    private final int formats;
    private final Progress progress;
    private final Result result = new Result();
    private final Set<String> zipNames = new HashSet<>();
    private final Map<String, Set<String>> usedNames = new HashMap<>();
    private final SimpleDateFormat iso;
    private ZipOutputStream zip;
    private final List<Entry> htmlIndex = new ArrayList<>();
    private final JSONArray jsonNotes = new JSONArray();

    Exporter(Context context, int formats, Progress progress) {
        this.context = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.formats = formats;
        this.progress = progress;
        iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
    }

    Result run() throws Exception {
        Class<?> appClass = Class.forName("com.zoho.notebook.NoteBookApplication");
        Object app = appClass.getMethod("getInstance").invoke(null);
        Object helper = Reflect.call(app, "getzNoteDataHelper");
        if (helper == null) throw new IllegalStateException("Notebook's data helper isn't ready yet. Open a notebook and try again.");

        String stamp = new SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(new Date());
        String fileName = "Notebook export " + stamp + ".zip";
        Uri pendingUri = null;
        OutputStream raw;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = context.getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
            pendingUri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (pendingUri == null) throw new IllegalStateException("Couldn't create a file in Downloads.");
            raw = cr.openOutputStream(pendingUri);
            result.where = "Downloads/" + fileName;
        } else {
            File dir = context.getExternalFilesDir(null);
            if (dir == null) dir = context.getFilesDir();
            File f = new File(dir, fileName);
            raw = new java.io.FileOutputStream(f);
            result.where = f.getAbsolutePath();
        }
        if (raw == null) throw new IllegalStateException("Couldn't open the output file.");

        boolean ok = false;
        try {
            zip = new ZipOutputStream(new BufferedOutputStream(raw, 1 << 16));
            zip.setLevel(Deflater.BEST_SPEED);
            export(helper);
            zip.close();
            ok = true;
        } finally {
            if (!ok) {
                try {
                    zip.close();
                } catch (Throwable ignored) {
                }
                if (pendingUri != null) {
                    try {
                        context.getContentResolver().delete(pendingUri, null, null);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        if (pendingUri != null) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
            context.getContentResolver().update(pendingUri, cv, null, null);
        }
        return result;
    }

    // ------------------------------------------------------------------ main walk

    private void export(Object helper) throws Exception {
        boolean includeLocked = (formats & OPT_LOCKED) != 0;
        List<Object> notebooks = Reflect.asList(Reflect.call(helper, "getAllNoteBooks"));
        if (notebooks.isEmpty()) notebooks = Reflect.asList(Reflect.call(helper, "getAllNotebooks"));

        int total = 0;
        for (Object nb : notebooks) total += Reflect.list(nb, "getNotes").size();
        int done = 0;
        Set<String> notebookNames = new HashSet<>();

        for (Object nb : notebooks) {
            if (Reflect.bool(nb, "getRemoved") || Reflect.bool(nb, "getTrashed")) continue;
            String nbName = clean(firstNonEmpty(Reflect.str(nb, "getTitle"), Reflect.str(nb, "getName")), "Notebook");
            nbName = unique(notebookNames, nbName);

            // Group notes by collection. A group with a single note is just that note, not a collection.
            Map<Long, List<Object>> byGroup = new LinkedHashMap<>();
            Map<Long, Object> groups = new HashMap<>();
            List<Object> loose = new ArrayList<>();
            List<Object> notes = Reflect.list(nb, "getNotes");
            for (Object n : notes) {
                if (Reflect.bool(n, "getRemoved") || Reflect.bool(n, "getTrashed")) continue;
                Object g = Reflect.call(n, "getZNoteGroup");
                Object gid = Reflect.call(g, "getId");
                if (g == null || !(gid instanceof Long)) {
                    loose.add(n);
                } else {
                    Long id = (Long) gid;
                    if (!byGroup.containsKey(id)) byGroup.put(id, new ArrayList<Object>());
                    byGroup.get(id).add(n);
                    groups.put(id, g);
                }
            }
            Set<String> collectionNames = new HashSet<>();
            for (Map.Entry<Long, List<Object>> e : byGroup.entrySet()) {
                if (e.getValue().size() <= 1) {
                    loose.addAll(e.getValue());
                    continue;
                }
                Object g = groups.get(e.getKey());
                String cName = clean(firstNonEmpty(Reflect.str(g, "getTitle"), Reflect.str(g, "getName")), "Collection");
                cName = unique(collectionNames, cName);
                for (Object n : sortByOrder(e.getValue())) {
                    done++;
                    note(n, helper, nbName, cName, includeLocked, done, total);
                }
            }
            for (Object n : sortByOrder(loose)) {
                done++;
                note(n, helper, nbName, null, includeLocked, done, total);
            }
        }

        if ((formats & FMT_JSON) != 0) {
            JSONObject root = new JSONObject();
            root.put("exportedAt", iso.format(new Date()));
            root.put("app", "Zoho Notebook");
            root.put("notes", jsonNotes);
            putString("JSON/notes.json", root.toString(2), null);
        }
        if ((formats & FMT_HTML) != 0) writeHtmlIndex();
        writeReport();
    }

    private static List<Object> sortByOrder(List<Object> in) {
        List<Object> out = new ArrayList<>(in);
        Collections.sort(out, new Comparator<Object>() {
            @Override
            public int compare(Object a, Object b) {
                Date x = Reflect.date(a, "getCreatedDate");
                Date y = Reflect.date(b, "getCreatedDate");
                if (x == null || y == null) return 0;
                return x.compareTo(y);
            }
        });
        return out;
    }

    // ------------------------------------------------------------------ one note

    private void note(Object note, Object helper, String nb, String coll, boolean includeLocked, int done, int total) {
        String title = Reflect.str(note, "getTitle").trim();
        try {
            boolean locked = Reflect.bool(note, "getIsEncrypted") || Reflect.bool(note, "getLocked")
                    || Reflect.bool(note, "isLocked");
            if (locked && !includeLocked) {
                result.problems.add("Skipped locked note: " + nb + (coll != null ? " / " + coll : "") + " / " + (title.isEmpty() ? "(untitled)" : title));
                return;
            }
            progress.update("Exporting " + done + " of " + total + "\n" + (title.isEmpty() ? nb : title));

            Entry e = new Entry();
            e.note = note;
            e.notebook = nb;
            e.collection = coll;
            e.html = Reflect.str(note, "getContent");
            if (title.isEmpty()) title = guessTitle(e.html);
            e.title = title;
            String dirKey = nb + "/" + (coll == null ? "" : coll);
            Set<String> used = usedNames.get(dirKey);
            if (used == null) {
                used = new HashSet<>();
                usedNames.put(dirKey, used);
            }
            e.base = unique(used, clean(title, "Untitled"));

            long noteId = Reflect.num(note, "getId");
            copyAttachments(e, noteId);
            loadTasks(e, note);
            loadExtras(e, note);
            List<String> tags = new ArrayList<>();
            for (Object t : Reflect.asList(Reflect.call2(helper, "getTagsListForModelTypeAndId", 1, noteId))) {
                String label = Reflect.str(t, "getLabel");
                if (!label.isEmpty()) tags.add(label);
            }
            List<String> reminders = new ArrayList<>();
            for (Object r : Reflect.list(note, "getReminders")) {
                Date d = Reflect.date(r, "getReminder_time");
                if (d != null) reminders.add(iso.format(d));
            }

            if ((formats & FMT_MARKDOWN) != 0) writeMarkdown(e, tags, reminders);
            if ((formats & FMT_TEXT) != 0) writeText(e, tags, reminders);
            if ((formats & FMT_HTML) != 0) {
                writeHtml(e, tags, reminders);
                htmlIndex.add(e);
            }
            if ((formats & FMT_JSON) != 0) jsonNotes.put(toJson(e, tags, reminders));
            result.notes++;
        } catch (Throwable t) {
            result.problems.add("Failed: " + nb + " / " + title + " (" + t + ")");
        }
    }

    private static String guessTitle(String html) {
        String t = HtmlConverter.toText(html, null).trim();
        if (t.isEmpty()) return "Untitled";
        int nl = t.indexOf('\n');
        if (nl > 0) t = t.substring(0, nl);
        return t.length() > 60 ? t.substring(0, 60) : t;
    }

    private void copyAttachments(Entry e, long noteId) {
        Set<String> used = new HashSet<>();
        for (Object r : Reflect.list(e.note, "getResources")) {
            if (Reflect.bool(r, "getRemoved")) continue;
            Att a = new Att();
            a.resourceName = Reflect.str(r, "getName");
            a.mime = Reflect.str(r, "getMimeType");
            a.url = firstNonEmpty(Reflect.str(r, "getUrl"), Reflect.str(r, "getRecordingUrl"));
            String fileName = Reflect.str(r, "getFileName");
            if (fileName.isEmpty()) fileName = a.resourceName + extFor(a.mime);
            fileName = unique(used, clean(fileName, "file"));
            a.display = fileName;

            File src = null;
            for (String key : new String[]{"getPath", "getPreviewPath"}) {
                String p = Reflect.str(r, key);
                if (!p.isEmpty()) {
                    File f = new File(p);
                    if (f.isFile() && f.length() > 0) {
                        src = f;
                        break;
                    }
                }
            }
            if (src != null) {
                String path = "_attachments/" + noteId + "/" + fileName;
                try {
                    copyFile(src, path, src.lastModified());
                    a.zipPath = path;
                    result.attachments++;
                } catch (Throwable t) {
                    result.problems.add("Couldn't copy attachment " + fileName + " of \"" + e.title + "\": " + t);
                }
            } else if (a.url.isEmpty()) {
                result.problems.add("Attachment not on this phone (not downloaded yet?): " + fileName + " in \"" + e.title + "\"");
            }
            e.atts.add(a);
        }
    }

    private void loadTasks(Entry e, Object note) {
        List<Object> todos = Reflect.list(note, "getZTodos");
        if (todos.isEmpty()) return;
        Collections.sort(todos, new Comparator<Object>() {
            @Override
            public int compare(Object a, Object b) {
                return Long.compare(Reflect.num(a, "getOrder"), Reflect.num(b, "getOrder"));
            }
        });
        Set<Long> seen = new HashSet<>();
        for (Object t : todos) {
            if (Reflect.bool(t, "isPendingDelete")) continue;
            String text = Reflect.str(t, "getContent");
            long parent = Reflect.num(t, "getParentId");
            boolean checked = Reflect.bool(t, "getChecked");
            e.tasks.add(new String[]{text, checked ? "1" : "0", parent > 0 && seen.contains(parent) ? "1" : "0"});
            seen.add(Reflect.num(t, "getId"));
        }
    }

    private void loadExtras(Entry e, Object note) {
        StringBuilder sb = new StringBuilder();
        Object ocr = Reflect.call1(note, "getStructuredContentByType", "OCR_HTML");
        String ocrPath = Reflect.str(ocr, "getPath");
        if (!ocrPath.isEmpty()) {
            String t = readText(new File(ocrPath));
            if (!HtmlConverter.toText(t, null).trim().isEmpty()) {
                sb.append("<h2>Scanned text</h2>").append(t);
            }
        }
        String extra = Reflect.str(note, "getAdditionalNotes");
        if (!extra.trim().isEmpty()) sb.append("<h2>Notes</h2><p>").append(escapeHtml(extra)).append("</p>");
        for (Att a : e.atts) {
            if (!a.url.isEmpty() && a.url.startsWith("http")) {
                sb.append("<p>Link: <a href=\"").append(escapeHtml(a.url)).append("\">").append(escapeHtml(a.url)).append("</a></p>");
            }
        }
        e.extraText = sb.toString();
    }

    // ------------------------------------------------------------------ writers

    private HtmlConverter.Resolver resolver(final Entry e, final int levels) {
        final StringBuilder up = new StringBuilder();
        for (int i = 0; i < levels; i++) up.append("../");
        return new HtmlConverter.Resolver() {
            @Override
            public String link(String name) {
                for (Att a : e.atts) {
                    if (a.resourceName.equals(name) && a.zipPath != null) {
                        a.referenced = true;
                        return up + a.zipPath;
                    }
                }
                return null;
            }

            @Override
            public String title(String name) {
                for (Att a : e.atts) if (a.resourceName.equals(name)) return a.display;
                return null;
            }
        };
    }

    private int levels(Entry e) {
        return 1 + (e.collection == null ? 1 : 2);
    }

    private String dir(String format, Entry e) {
        return format + "/" + e.notebook + (e.collection == null ? "" : "/" + e.collection) + "/";
    }

    private void markReferencedFalse(Entry e) {
        for (Att a : e.atts) a.referenced = false;
    }

    private String body(Entry e, boolean markdown) {
        HtmlConverter.Resolver r = resolver(e, levels(e));
        StringBuilder sb = new StringBuilder();
        if (!e.tasks.isEmpty()) {
            for (String[] t : e.tasks) {
                sb.append("1".equals(t[2]) ? "  " : "").append(markdown ? "- [" : "[").append("1".equals(t[1]) ? "x" : " ").append(markdown ? "] " : "] ").append(t[0].replace("\n", " ")).append('\n');
            }
            sb.append('\n');
        } else {
            String c = markdown ? HtmlConverter.toMarkdown(e.html, r) : HtmlConverter.toText(e.html, r);
            sb.append(c.trim()).append("\n\n");
        }
        if (!e.extraText.isEmpty()) {
            String x = markdown ? HtmlConverter.toMarkdown(e.extraText, r) : HtmlConverter.toText(e.extraText, r);
            sb.append(x.trim()).append("\n\n");
        }
        boolean header = false;
        for (Att a : e.atts) {
            if (a.referenced || a.zipPath == null) continue;
            if (!header) {
                sb.append(markdown ? "## Attachments\n\n" : "Attachments:\n");
                header = true;
            }
            String link = repeat("../", levels(e)) + a.zipPath;
            if (markdown) {
                String enc = link.replace(" ", "%20").replace(")", "%29");
                sb.append(isImage(a) ? "![" : "[").append(a.display).append("](").append(enc).append(")\n\n");
            } else {
                sb.append("- ").append(link).append('\n');
            }
        }
        return sb.toString();
    }

    private void writeMarkdown(Entry e, List<String> tags, List<String> reminders) throws Exception {
        markReferencedFalse(e);
        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("title: ").append(yaml(e.title)).append('\n');
        sb.append("notebook: ").append(yaml(e.notebook)).append('\n');
        if (e.collection != null) sb.append("collection: ").append(yaml(e.collection)).append('\n');
        Date c = Reflect.date(e.note, "getCreatedDate");
        Date m = Reflect.date(e.note, "getLastModifiedDate");
        if (c != null) sb.append("created: ").append(iso.format(c)).append('\n');
        if (m != null) sb.append("modified: ").append(iso.format(m)).append('\n');
        if (Reflect.bool(e.note, "getFavorite")) sb.append("favorite: true\n");
        String color = Reflect.str(e.note, "getColor");
        if (!color.isEmpty()) sb.append("color: ").append(yaml(color)).append('\n');
        String type = Reflect.str(Reflect.call(e.note, "getZNoteTypeTemplate"), "getType");
        if (!type.isEmpty()) sb.append("type: ").append(yaml(type)).append('\n');
        if (!tags.isEmpty()) {
            sb.append("tags:\n");
            for (String t : tags) sb.append("  - ").append(yaml(t)).append('\n');
        }
        if (!reminders.isEmpty()) {
            sb.append("reminders:\n");
            for (String r : reminders) sb.append("  - ").append(r).append('\n');
        }
        sb.append("---\n\n# ").append(e.title.replace("\n", " ")).append("\n\n");
        sb.append(body(e, true));
        putString(dir("Markdown", e) + e.base + ".md", sb.toString(), m);
    }

    private void writeText(Entry e, List<String> tags, List<String> reminders) throws Exception {
        markReferencedFalse(e);
        StringBuilder sb = new StringBuilder();
        sb.append(e.title).append('\n').append(repeat("=", Math.min(60, Math.max(3, e.title.length())))).append('\n');
        sb.append("Notebook: ").append(e.notebook);
        if (e.collection != null) sb.append(" / ").append(e.collection);
        sb.append('\n');
        Date c = Reflect.date(e.note, "getCreatedDate");
        Date m = Reflect.date(e.note, "getLastModifiedDate");
        if (c != null) sb.append("Created: ").append(iso.format(c)).append('\n');
        if (m != null) sb.append("Modified: ").append(iso.format(m)).append('\n');
        if (!tags.isEmpty()) sb.append("Tags: ").append(join(tags, ", ")).append('\n');
        if (!reminders.isEmpty()) sb.append("Reminders: ").append(join(reminders, ", ")).append('\n');
        sb.append('\n').append(body(e, false));
        putString(dir("Text", e) + e.base + ".txt", sb.toString(), m);
    }

    private static final String HTML_HEAD = "<!doctype html><html><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            + "<style>body{font:16px/1.5 system-ui,sans-serif;max-width:46rem;margin:2rem auto;padding:0 1rem;color:#222}"
            + "img{max-width:100%}.meta{color:#666;font-size:.85rem;margin-bottom:1.5rem}"
            + "table{border-collapse:collapse}td,th{border:1px solid #ccc;padding:.25rem .5rem}"
            + "ul.tasks{list-style:none;padding-left:0}ul.tasks ul{list-style:none}</style>";

    private void writeHtml(Entry e, List<String> tags, List<String> reminders) throws Exception {
        markReferencedFalse(e);
        final HtmlConverter.Resolver r = resolver(e, levels(e));
        StringBuilder sb = new StringBuilder(HTML_HEAD);
        sb.append("<title>").append(escapeHtml(e.title)).append("</title></head><body>");
        sb.append("<h1>").append(escapeHtml(e.title)).append("</h1><div class=\"meta\">")
                .append(escapeHtml(e.notebook + (e.collection != null ? " / " + e.collection : "")));
        Date c = Reflect.date(e.note, "getCreatedDate");
        Date m = Reflect.date(e.note, "getLastModifiedDate");
        if (c != null) sb.append(" &middot; created ").append(iso.format(c));
        if (m != null) sb.append(" &middot; modified ").append(iso.format(m));
        if (!tags.isEmpty()) sb.append("<br>Tags: ").append(escapeHtml(join(tags, ", ")));
        if (!reminders.isEmpty()) sb.append("<br>Reminders: ").append(escapeHtml(join(reminders, ", ")));
        sb.append("</div>");
        if (!e.tasks.isEmpty()) {
            sb.append("<ul class=\"tasks\">");
            for (String[] t : e.tasks) {
                sb.append("<li").append("1".equals(t[2]) ? " style=\"margin-left:1.5rem\"" : "").append(">")
                        .append("1".equals(t[1]) ? "&#9745; " : "&#9744; ").append(escapeHtml(t[0])).append("</li>");
            }
            sb.append("</ul>");
        } else {
            sb.append(resolveHtml(e.html, r));
        }
        sb.append(resolveHtml(e.extraText, r));
        boolean header = false;
        for (Att a : e.atts) {
            if (a.referenced || a.zipPath == null) continue;
            if (!header) {
                sb.append("<h2>Attachments</h2>");
                header = true;
            }
            String link = repeat("../", levels(e)) + a.zipPath;
            if (isImage(a)) sb.append("<p><img src=\"").append(escapeAttr(link)).append("\" alt=\"").append(escapeAttr(a.display)).append("\"></p>");
            else sb.append("<p><a href=\"").append(escapeAttr(link)).append("\">").append(escapeHtml(a.display)).append("</a></p>");
        }
        sb.append("</body></html>");
        putString(dir("HTML", e) + e.base + ".html", sb.toString(), m);
    }

    /** Replaces Notebook's {@code <img id=NAME label=KIND>} placeholders with real tags and drops scripts. */
    private static String resolveHtml(String html, HtmlConverter.Resolver r) {
        if (html == null) return "";
        String s = html.replaceAll("(?is)<script.*?</script>", "");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<img\\b([^>]*)>", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String attrs = m.group(1);
            String id = HtmlConverter.attr(attrs, "id");
            String label = HtmlConverter.attr(attrs, "label").toLowerCase(Locale.ROOT);
            String rep = m.group(0);
            if (!id.isEmpty() && HtmlConverter.attr(attrs, "src").isEmpty()) {
                String link = r.link(id);
                String title = r.title(id);
                if (link == null) {
                    rep = "<em>[" + escapeHtml(label.isEmpty() ? "attachment" : label) + " not found]</em>";
                } else if (label.equals("image") || label.equals("sketch")) {
                    rep = "<img src=\"" + escapeAttr(link) + "\" alt=\"" + escapeAttr(title == null ? id : title) + "\">";
                } else if (label.equals("audio")) {
                    rep = "<audio controls src=\"" + escapeAttr(link) + "\"></audio> <a href=\"" + escapeAttr(link) + "\">" + escapeHtml(title == null ? id : title) + "</a>";
                } else {
                    rep = "<a href=\"" + escapeAttr(link) + "\">" + escapeHtml(title == null ? id : title) + "</a>";
                }
            }
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(rep));
        }
        m.appendTail(out);
        return out.toString();
    }

    private void writeHtmlIndex() throws Exception {
        StringBuilder sb = new StringBuilder(HTML_HEAD);
        sb.append("<title>Notebook export</title></head><body><h1>Notebook export</h1>");
        String nb = null;
        String coll = null;
        List<Entry> sorted = new ArrayList<>(htmlIndex);
        Collections.sort(sorted, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                int c = a.notebook.compareToIgnoreCase(b.notebook);
                if (c != 0) return c;
                String x = a.collection == null ? "" : a.collection;
                String y = b.collection == null ? "" : b.collection;
                c = x.compareToIgnoreCase(y);
                return c != 0 ? c : a.base.compareToIgnoreCase(b.base);
            }
        });
        for (Entry e : sorted) {
            if (!e.notebook.equals(nb)) {
                nb = e.notebook;
                coll = null;
                sb.append("<h2>").append(escapeHtml(nb)).append("</h2>");
            }
            String c = e.collection;
            if (c != null && !c.equals(coll)) {
                coll = c;
                sb.append("<h3>").append(escapeHtml(c)).append("</h3>");
            }
            String href = encodePath(e.notebook + (e.collection == null ? "" : "/" + e.collection) + "/" + e.base + ".html");
            sb.append("<div><a href=\"").append(href).append("\">").append(escapeHtml(e.title)).append("</a></div>");
        }
        sb.append("</body></html>");
        putString("HTML/index.html", sb.toString(), null);
    }

    private JSONObject toJson(Entry e, List<String> tags, List<String> reminders) throws Exception {
        markReferencedFalse(e);
        JSONObject o = new JSONObject();
        o.put("id", Reflect.num(e.note, "getId"));
        o.put("title", e.title);
        o.put("notebook", e.notebook);
        o.put("collection", e.collection == null ? JSONObject.NULL : e.collection);
        o.put("type", Reflect.str(Reflect.call(e.note, "getZNoteTypeTemplate"), "getType"));
        Date c = Reflect.date(e.note, "getCreatedDate");
        Date m = Reflect.date(e.note, "getLastModifiedDate");
        o.put("created", c == null ? JSONObject.NULL : iso.format(c));
        o.put("modified", m == null ? JSONObject.NULL : iso.format(m));
        o.put("color", Reflect.str(e.note, "getColor"));
        o.put("favorite", Reflect.bool(e.note, "getFavorite"));
        o.put("tags", new JSONArray(tags));
        o.put("reminders", new JSONArray(reminders));
        o.put("html", e.html);
        o.put("text", HtmlConverter.toText(e.html, null).trim());
        JSONArray tasks = new JSONArray();
        for (String[] t : e.tasks) {
            JSONObject to = new JSONObject();
            to.put("text", t[0]);
            to.put("checked", "1".equals(t[1]));
            to.put("subtask", "1".equals(t[2]));
            tasks.put(to);
        }
        o.put("tasks", tasks);
        JSONArray atts = new JSONArray();
        for (Att a : e.atts) {
            JSONObject ao = new JSONObject();
            ao.put("resourceName", a.resourceName);
            ao.put("fileName", a.display);
            ao.put("mimeType", a.mime);
            ao.put("file", a.zipPath == null ? JSONObject.NULL : a.zipPath);
            if (!a.url.isEmpty()) ao.put("url", a.url);
            atts.put(ao);
        }
        o.put("attachments", atts);
        if (!e.extraText.isEmpty()) o.put("extraHtml", e.extraText);
        return o;
    }

    private void writeReport() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("Notebook export\n===============\n");
        sb.append("Notes exported: ").append(result.notes).append('\n');
        sb.append("Attachments copied: ").append(result.attachments).append('\n');
        sb.append("Problems: ").append(result.problems.size()).append("\n\n");
        for (String p : result.problems) sb.append("- ").append(p).append('\n');
        putString("_export-report.txt", sb.toString(), null);
    }

    // ------------------------------------------------------------------ zip + text utils

    private String entryName(String path) {
        String p = path;
        int n = 1;
        while (!zipNames.add(p.toLowerCase(Locale.ROOT))) {
            int dot = path.lastIndexOf('.');
            int slash = path.lastIndexOf('/');
            String stem = dot > slash ? path.substring(0, dot) : path;
            String ext = dot > slash ? path.substring(dot) : "";
            p = stem + " (" + (++n) + ")" + ext;
        }
        return p;
    }

    private void putString(String path, String content, Date modified) throws Exception {
        ZipEntry ze = new ZipEntry(entryName(path));
        if (modified != null) ze.setTime(modified.getTime());
        zip.putNextEntry(ze);
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private void copyFile(File src, String path, long time) throws Exception {
        ZipEntry ze = new ZipEntry(entryName(path));
        if (time > 0) ze.setTime(time);
        zip.putNextEntry(ze);
        try (InputStream in = new FileInputStream(src)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) zip.write(buf, 0, n);
        } finally {
            zip.closeEntry();
        }
    }

    private static String readText(File f) {
        if (f == null || !f.isFile()) return "";
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String clean(String name, String fallback) {
        String s = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("\\s+", " ").trim();
        while (s.startsWith(".")) s = s.substring(1);
        if (s.length() > 80) s = s.substring(0, 80).trim();
        return s.isEmpty() ? fallback : s;
    }

    private static String unique(Set<String> used, String name) {
        String candidate = name;
        int n = 1;
        while (!used.add(candidate.toLowerCase(Locale.ROOT))) candidate = name + " (" + (++n) + ")";
        return candidate;
    }

    private static String firstNonEmpty(String a, String b) {
        return a != null && !a.trim().isEmpty() ? a : b;
    }

    private static String extFor(String mime) {
        if (mime == null) return "";
        switch (mime.toLowerCase(Locale.ROOT)) {
            case "image/jpeg": return ".jpg";
            case "image/png": return ".png";
            case "image/gif": return ".gif";
            case "image/webp": return ".webp";
            case "audio/mpeg": return ".mp3";
            case "audio/mp4": case "audio/m4a": case "audio/x-m4a": return ".m4a";
            case "audio/aac": return ".aac";
            case "video/mp4": return ".mp4";
            case "application/pdf": return ".pdf";
            default: return "";
        }
    }

    private static boolean isImage(Att a) {
        return a.mime != null && a.mime.toLowerCase(Locale.ROOT).startsWith("image/");
    }

    private static String yaml(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
    }

    private static String escapeHtml(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String escapeAttr(String s) {
        return escapeHtml(s).replace("\"", "&quot;").replace(" ", "%20");
    }

    private static String encodePath(String p) {
        StringBuilder sb = new StringBuilder();
        for (String seg : p.split("/")) {
            if (sb.length() > 0) sb.append('/');
            try {
                sb.append(java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20"));
            } catch (Exception ex) {
                sb.append(seg);
            }
        }
        return sb.toString();
    }

    private static String repeat(String s, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(s);
        return sb.toString();
    }

    private static String join(List<String> l, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String s : l) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(s);
        }
        return sb.toString();
    }
}
