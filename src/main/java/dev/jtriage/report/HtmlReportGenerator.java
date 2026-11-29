package dev.jtriage.report;

import dev.jtriage.ai.Diagnosis;
import dev.jtriage.collect.DiagnosticBundle;
import dev.jtriage.evidence.Evidence;
import dev.jtriage.evidence.GcEvidence;
import dev.jtriage.evidence.MemoryEvidence;
import dev.jtriage.evidence.ThreadEvidence;

import java.util.List;

/** Renders the final self-contained HTML report (no external dependencies). */
public final class HtmlReportGenerator {

    private HtmlReportGenerator() {
    }

    public static String generate(Evidence evidence, Diagnosis d, String analysisSource,
                                  String failureNote, DiagnosticBundle bundle) {
        StringBuilder html = new StringBuilder(16 * 1024);
        html.append("""
                <!doctype html>
                <html lang="en">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>JVM Performance Report</title>
                <style>
                  :root { --fg:#1f2430; --muted:#6b7280; --bg:#f5f6f8; --card:#ffffff; --line:#e5e7eb;
                          --accent:#2f5fd0; --warn-bg:#fdf5e6; --warn-line:#e8c98a; }
                  * { box-sizing:border-box; }
                  body { margin:0; padding:32px 16px; background:var(--bg); color:var(--fg);
                         font:15px/1.55 -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; }
                  main { max-width:920px; margin:0 auto; }
                  h1 { font-size:26px; margin:0 0 4px; }
                  h2 { font-size:17px; margin:0 0 12px; padding-bottom:8px; border-bottom:1px solid var(--line); }
                  .meta { color:var(--muted); font-size:13px; margin-bottom:24px; }
                  .card { background:var(--card); border:1px solid var(--line); border-radius:10px;
                          padding:20px 24px; margin-bottom:16px; }
                  .confidence { display:flex; align-items:center; gap:14px; margin-bottom:16px; }
                  .conf-num { font-size:30px; font-weight:700; color:var(--accent); min-width:86px; }
                  .conf-bar { flex:1; height:10px; background:var(--line); border-radius:5px; overflow:hidden; }
                  .conf-bar span { display:block; height:100%; background:var(--accent); }
                  .conf-label { color:var(--muted); font-size:13px; }
                  table { border-collapse:collapse; width:100%; font-size:14px; }
                  th, td { text-align:left; padding:7px 12px; border-bottom:1px solid var(--line); }
                  th { color:var(--muted); font-weight:600; }
                  td.num, th.num { text-align:right; font-variant-numeric:tabular-nums; }
                  .tablewrap { overflow-x:auto; }
                  pre { background:#22252d; color:#e8eaf0; padding:12px 16px; border-radius:8px;
                        overflow-x:auto; font-size:13px; margin:8px 0; }
                  code { font-family:"SF Mono", Menlo, Consolas, monospace; }
                  ul, ol { margin:8px 0; padding-left:22px; }
                  li { margin:4px 0; }
                  .warnings { background:var(--warn-bg); border-color:var(--warn-line); }
                  .none { color:var(--muted); font-style:italic; }
                  footer { color:var(--muted); font-size:12px; text-align:center; margin:24px 0 8px; }
                </style>
                </head>
                <body>
                <main>
                """);

        var target = evidence.target();
        html.append("<h1>JVM Performance Report</h1>\n<div class=\"meta\">Target: <b>")
                .append(esc(target.description())).append("</b> &middot; PID <b>")
                .append(target.pid()).append("</b> &middot; Generated ")
                .append(esc(target.collectedAt())).append("</div>\n");

        // Summary + root cause
        html.append("<section class=\"card\">\n")
                .append("<div class=\"confidence\"><div class=\"conf-num\">").append(d.confidence())
                .append("%</div><div class=\"conf-bar\"><span style=\"width:").append(d.confidence())
                .append("%\"></span></div><div class=\"conf-label\">diagnosis confidence</div></div>\n")
                .append("<h2>Summary</h2>\n<p>").append(esc(d.summary())).append("</p>\n")
                .append("<h2>Root Cause Analysis</h2>\n<p>").append(esc(d.rootCause())).append("</p>\n")
                .append("</section>\n");

        // Evidence
        html.append("<section class=\"card\">\n<h2>Evidence</h2>\n");
        appendList(html, d.evidence(), "ul", "No evidence items were reported.");
        html.append("</section>\n");

        appendThreadSection(html, evidence.threads());
        appendMemorySection(html, evidence.memory());
        appendGcSection(html, evidence.gc());

        html.append("<section class=\"card\">\n<h2>Recommendations</h2>\n");
        appendList(html, d.recommendations(), "ol", "No recommendations were reported.");
        html.append("</section>\n");

        html.append("<section class=\"card\">\n<h2>Next Steps</h2>\n");
        if (d.nextSteps() == null || d.nextSteps().isEmpty()) {
            html.append("<p class=\"none\">No next steps were reported.</p>\n");
        } else {
            for (String step : d.nextSteps()) {
                html.append("<pre><code>").append(esc(step)).append("</code></pre>\n");
            }
        }
        html.append("</section>\n");

        appendWarnings(html, bundle, failureNote);

        html.append("<footer>Generated by jtriage 0.1.0 &middot; analysis by ")
                .append(esc(analysisSource)).append("</footer>\n</main>\n</body>\n</html>\n");
        return html.toString();
    }

    private static void appendThreadSection(StringBuilder html, ThreadEvidence t) {
        html.append("<section class=\"card\">\n<h2>Thread Analysis</h2>\n");
        if (t == null) {
            html.append("<p class=\"none\">Thread dump could not be collected.</p>\n</section>\n");
            return;
        }
        html.append("<div class=\"tablewrap\"><table>\n<tr><th>Total</th><th class=\"num\">RUNNABLE</th>")
                .append("<th class=\"num\">BLOCKED</th><th class=\"num\">WAITING</th>")
                .append("<th class=\"num\">TIMED_WAITING</th><th class=\"num\">Deadlocks</th></tr>\n")
                .append("<tr><td>").append(t.totalThreads())
                .append("</td><td class=\"num\">").append(t.runnableThreads())
                .append("</td><td class=\"num\">").append(t.blockedThreads())
                .append("</td><td class=\"num\">").append(t.waitingThreads())
                .append("</td><td class=\"num\">").append(t.timedWaitingThreads())
                .append("</td><td class=\"num\">").append(t.deadlocks())
                .append("</td></tr>\n</table></div>\n");
        if (t.blockedDetails() != null && !t.blockedDetails().isEmpty()) {
            html.append("<h2 style=\"margin-top:20px\">Blocked Threads</h2>\n")
                    .append("<div class=\"tablewrap\"><table>\n<tr><th>Thread</th><th>Waiting to lock</th></tr>\n");
            for (var blocked : t.blockedDetails()) {
                html.append("<tr><td>").append(esc(blocked.thread()))
                        .append("</td><td><code>").append(esc(blocked.waitingToLock()))
                        .append("</code></td></tr>\n");
            }
            html.append("</table></div>\n");
        }
        html.append("</section>\n");
    }

    private static void appendMemorySection(StringBuilder html, MemoryEvidence m) {
        html.append("<section class=\"card\">\n<h2>Memory Analysis</h2>\n");
        if (m == null) {
            html.append("<p class=\"none\">Heap information could not be collected.</p>\n</section>\n");
            return;
        }
        if (m.heapUsedMb() != null) {
            html.append("<p>Heap: <b>").append(m.heapUsedMb()).append(" MB</b> used of <b>")
                    .append(m.heapTotalMb()).append(" MB</b>");
            if (m.heapUsedPct() != null) {
                html.append(" (<b>").append(m.heapUsedPct()).append("%</b>)");
            }
            if (m.metaspaceUsedMb() != null) {
                html.append(" &middot; Metaspace: ").append(m.metaspaceUsedMb()).append(" MB");
            }
            html.append("</p>\n");
        }
        if (m.topClasses() != null && !m.topClasses().isEmpty()) {
            html.append("<div class=\"tablewrap\"><table>\n<tr><th>#</th><th>Class</th>")
                    .append("<th class=\"num\">Instances</th><th class=\"num\">Size (MB)</th></tr>\n");
            int rank = 1;
            for (var cls : m.topClasses()) {
                html.append("<tr><td>").append(rank++)
                        .append("</td><td><code>").append(esc(cls.className()))
                        .append("</code></td><td class=\"num\">").append(String.format("%,d", cls.instances()))
                        .append("</td><td class=\"num\">").append(cls.sizeMb())
                        .append("</td></tr>\n");
            }
            html.append("</table></div>\n");
        }
        html.append("</section>\n");
    }

    private static void appendGcSection(StringBuilder html, GcEvidence g) {
        html.append("<section class=\"card\">\n<h2>GC Analysis</h2>\n");
        if (g == null) {
            html.append("<p class=\"none\">GC statistics could not be collected.</p>\n</section>\n");
            return;
        }
        html.append("<div class=\"tablewrap\"><table>\n<tr><th></th><th class=\"num\">Collections</th>")
                .append("<th class=\"num\">Total time (s)</th><th class=\"num\">Avg pause (ms)</th></tr>\n");
        appendGcRow(html, "Young GC", g.youngGcCount(), g.youngGcTotalSec(), g.avgYoungPauseMs());
        appendGcRow(html, "Full GC", g.fullGcCount(), g.fullGcTotalSec(), g.avgFullPauseMs());
        html.append("</table></div>\n");
        if (g.totalGcTimeSec() != null) {
            html.append("<p>Total time spent in GC: <b>").append(g.totalGcTimeSec()).append(" s</b></p>\n");
        }
        html.append("</section>\n");
    }

    private static void appendGcRow(StringBuilder html, String label, Long count, Double totalSec, Double avgMs) {
        html.append("<tr><td>").append(label)
                .append("</td><td class=\"num\">").append(count == null ? "&ndash;" : count)
                .append("</td><td class=\"num\">").append(totalSec == null ? "&ndash;" : totalSec)
                .append("</td><td class=\"num\">").append(avgMs == null ? "&ndash;" : avgMs)
                .append("</td></tr>\n");
    }

    private static void appendWarnings(StringBuilder html, DiagnosticBundle bundle, String failureNote) {
        boolean hasWarnings = (bundle.warnings() != null && !bundle.warnings().isEmpty())
                || failureNote != null || bundle.heapDumpPath() != null;
        if (!hasWarnings) {
            return;
        }
        html.append("<section class=\"card warnings\">\n<h2>Notes</h2>\n<ul>\n");
        if (failureNote != null) {
            html.append("<li>").append(esc(failureNote)).append("</li>\n");
        }
        if (bundle.warnings() != null) {
            for (String warning : bundle.warnings()) {
                html.append("<li>").append(esc(warning)).append("</li>\n");
            }
        }
        if (bundle.heapDumpPath() != null) {
            html.append("<li>Heap dump captured: <code>").append(esc(bundle.heapDumpPath()))
                    .append("</code></li>\n");
        }
        html.append("</ul>\n</section>\n");
    }

    private static void appendList(StringBuilder html, List<String> items, String tag, String emptyText) {
        if (items == null || items.isEmpty()) {
            html.append("<p class=\"none\">").append(emptyText).append("</p>\n");
            return;
        }
        html.append("<").append(tag).append(">\n");
        for (String item : items) {
            html.append("<li>").append(esc(item)).append("</li>\n");
        }
        html.append("</").append(tag).append(">\n");
    }

    private static String esc(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
