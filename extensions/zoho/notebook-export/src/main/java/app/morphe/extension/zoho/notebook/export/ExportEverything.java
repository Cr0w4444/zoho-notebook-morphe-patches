package app.morphe.extension.zoho.notebook.export;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Adds "Export everything (offline)" to Notebook's Settings screen and runs the export.
 * Entry point: {@link #install(FrameLayout)}, called at the end of SettingsViewNavBar's constructor.
 */
@SuppressWarnings("unused")
public final class ExportEverything {
    private static final String[] FORMAT_LABELS = {
            "Markdown  (recommended)",
            "HTML  (open in a browser, with index)",
            "Plain text",
            "JSON  (everything, for scripts / re-import)",
            "Include locked notes (stored unencrypted in the ZIP)"
    };
    private static final int[] FORMAT_BITS = {
            Exporter.FMT_MARKDOWN, Exporter.FMT_HTML, Exporter.FMT_TEXT, Exporter.FMT_JSON, Exporter.OPT_LOCKED
    };

    private static volatile boolean running;

    private ExportEverything() {
    }

    public static void install(FrameLayout settingsView) {
        try {
            Context ctx = settingsView.getContext();
            int containerId = ctx.getResources().getIdentifier("export_container", "id", ctx.getPackageName());
            int buttonId = ctx.getResources().getIdentifier("settings_export_notes_btn", "id", ctx.getPackageName());
            View c = settingsView.findViewById(containerId);
            View b = settingsView.findViewById(buttonId);
            if (!(c instanceof LinearLayout) || !(b instanceof TextView)) return;
            LinearLayout container = (LinearLayout) c;
            TextView template = (TextView) b;

            TextView row = new TextView(ctx);
            row.setText("Export everything (offline)");
            row.setTextSize(TypedValue.COMPLEX_UNIT_PX, template.getTextSize());
            row.setTextColor(template.getTextColors());
            Typeface tf = template.getTypeface();
            if (tf != null) row.setTypeface(tf);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMaxLines(1);
            row.setPadding(template.getPaddingLeft(), template.getPaddingTop(),
                    template.getPaddingRight(), template.getPaddingBottom());
            TypedValue tv = new TypedValue();
            if (ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) {
                row.setBackgroundResource(tv.resourceId);
            }
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showOptions(v.getContext());
                }
            });
            container.addView(row, 0);
        } catch (Throwable t) {
            // Never break the Settings screen because of this feature.
        }
    }

    private static void showOptions(final Context ctx) {
        if (running) {
            Toast.makeText(ctx, "An export is already running.", Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean[] checked = {true, false, false, false, false};
        new AlertDialog.Builder(ctx)
                .setTitle("Export everything")
                .setMultiChoiceItems(FORMAT_LABELS, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which, boolean isChecked) {
                        checked[which] = isChecked;
                    }
                })
                .setPositiveButton("Export", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        int formats = 0;
                        for (int i = 0; i < checked.length; i++) if (checked[i]) formats |= FORMAT_BITS[i];
                        if ((formats & 15) == 0) {
                            Toast.makeText(ctx, "Pick at least one format.", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        start(ctx, formats);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void start(final Context ctx, final int formats) {
        running = true;
        final Handler ui = new Handler(Looper.getMainLooper());
        final AlertDialog progress = new AlertDialog.Builder(ctx)
                .setTitle("Exporting...")
                .setMessage("Starting...")
                .setCancelable(false)
                .create();
        progress.show();

        new Thread(new Runnable() {
            @Override
            public void run() {
                String title;
                String message;
                try {
                    Exporter exporter = new Exporter(ctx, formats, new Exporter.Progress() {
                        @Override
                        public void update(final String m) {
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    progress.setMessage(m);
                                }
                            });
                        }
                    });
                    Exporter.Result r = exporter.run();
                    title = "Export finished";
                    StringBuilder sb = new StringBuilder();
                    sb.append(r.notes).append(" notes, ").append(r.attachments).append(" attachments\n\nSaved to:\n")
                            .append(r.where);
                    if (!r.problems.isEmpty()) {
                        sb.append("\n\n").append(r.problems.size()).append(" problem(s) - the ZIP has _export-report.txt. First ones:\n");
                        for (int i = 0; i < Math.min(5, r.problems.size()); i++) sb.append("- ").append(r.problems.get(i)).append('\n');
                    }
                    message = sb.toString();
                } catch (Throwable t) {
                    title = "Export failed";
                    message = String.valueOf(t);
                }
                final String fTitle = title;
                final String fMessage = message;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        running = false;
                        try {
                            progress.dismiss();
                        } catch (Throwable ignored) {
                        }
                        if (ctx instanceof Activity && ((Activity) ctx).isFinishing()) {
                            Toast.makeText(ctx, fTitle + ": " + fMessage, Toast.LENGTH_LONG).show();
                            return;
                        }
                        new AlertDialog.Builder(ctx).setTitle(fTitle).setMessage(fMessage)
                                .setPositiveButton("OK", null).show();
                    }
                });
            }
        }, "notebook-export").start();
    }
}
