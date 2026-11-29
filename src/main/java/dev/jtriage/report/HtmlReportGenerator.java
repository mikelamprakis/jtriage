package dev.jtriage.report;

import dev.jtriage.ai.Diagnosis;
import dev.jtriage.collect.DiagnosticBundle;
import dev.jtriage.evidence.Evidence;
import dev.jtriage.evidence.GcEvidence;
import dev.jtriage.evidence.MemoryEvidence;
import dev.jtriage.evidence.ThreadEvidence;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;

/** Renders the final self-contained HTML report (no external dependencies). */
public final class HtmlReportGenerator {

    /** Light-theme colour tokens (also used for printing). */
    private static final String LIGHT_VARS = """
            --paper:#fbfaf8; --ink:#15171c; --ink-2:#3b404a; --muted:#6b717c; --faint:#9aa0a9;
              --rule:#e6e3dd; --rule-2:#d6d2ca; --surface:#f3f1ed;
              --accent:#2445b3; --accent-soft:#e4e9f8; --alert:#b42318; --alert-soft:#fbeae8;
              --code-bg:#15171c; --code-fg:#e7e5e0; --code-muted:#8b909a;
              --s-run:#3b404a; --s-blk:#b42318; --s-wait:#9aa0a9; --s-tw:#cfcbc3;""";

    /** Dark-theme colour tokens: applied by the OS preference (theme "auto") or by the toggle. */
    private static final String DARK_VARS = """
            --paper:#111215; --ink:#ecebe7; --ink-2:#c4c6cc; --muted:#9aa0aa; --faint:#6f747d;
              --rule:#25272c; --rule-2:#33363c; --surface:#18191d;
              --accent:#93a8ff; --accent-soft:#1c2340; --alert:#ff8f84; --alert-soft:#2e1a19;
              --code-bg:#1a1c20; --code-fg:#e7e5e0; --code-muted:#868b94;
              --s-run:#c4c6cc; --s-blk:#ff8f84; --s-wait:#6f747d; --s-tw:#3a3d44;""";

    private static final String CSS = """
            :root {
              /*LIGHT*/
              --serif: "Iowan Old Style", Charter, "Source Serif Pro", Georgia, serif;
              --sans: -apple-system, BlinkMacSystemFont, "Inter", "Segoe UI", system-ui, sans-serif;
              --mono: ui-monospace, "SF Mono", "JetBrains Mono", Menlo, Consolas, monospace;
            }
            /* data-theme on <html> is set by the theme toggle; without it the OS preference decides. */
            @media (prefers-color-scheme: dark) {
              :root:not([data-theme="light"]) { /*DARK*/ }
            }
            :root[data-theme="dark"] { /*DARK*/ }
            * { box-sizing:border-box; }
            html { -webkit-text-size-adjust:100%; }
            body { margin:0; background:var(--paper); color:var(--ink);
                   font:16px/1.6 var(--sans); -webkit-font-smoothing:antialiased; }
            .page { max-width:1080px; margin:0 auto; padding:56px 40px 40px; }
            code, pre, .mono { font-family:var(--mono); }
            code { font-size:.88em; overflow-wrap:anywhere; }
            p { margin:0 0 12px; max-width:72ch; }
            p:last-child { margin-bottom:0; }

            /* Masthead */
            .masthead { display:flex; justify-content:space-between; align-items:center; gap:16px; flex-wrap:wrap;
                        padding-bottom:14px; border-bottom:2px solid var(--ink); }
            .brand { font:600 13px/1 var(--mono); letter-spacing:.02em; }
            .brand span { color:var(--muted); font-weight:400; }
            .doc-type { font:12px/1 var(--mono); color:var(--muted); text-transform:uppercase; letter-spacing:.1em; }
            .masthead-end { display:flex; align-items:center; gap:20px; }
            .theme { display:inline-flex; gap:2px; padding:2px; border:1px solid var(--rule-2); border-radius:4px; }
            .theme button { font:11px/1 var(--mono); letter-spacing:.06em; text-transform:uppercase; color:var(--muted);
                            background:transparent; border:0; border-radius:3px; padding:6px 10px; min-height:26px;
                            cursor:pointer; transition:background-color .15s ease, color .15s ease; }
            .theme button:hover { color:var(--ink); }
            .theme button[aria-pressed="true"] { background:var(--ink); color:var(--paper); }
            .theme button:focus-visible { outline:2px solid var(--accent); outline-offset:2px; }
            @media (prefers-reduced-motion: reduce) { .theme button { transition:none; } }
            h1 { font:600 15px/1.3 var(--sans); margin:28px 0 0; color:var(--muted); letter-spacing:.01em; }
            .meta { display:grid; grid-template-columns:repeat(4, minmax(0,1fr)); margin:20px 0 0;
                    border-top:1px solid var(--rule); border-bottom:1px solid var(--rule); }
            .meta div { padding:12px 16px 12px 0; min-width:0; }
            .meta div + div { padding-left:16px; border-left:1px solid var(--rule); }
            .meta dt { font:11px/1.4 var(--mono); text-transform:uppercase; letter-spacing:.08em; color:var(--muted); }
            .meta dd { margin:4px 0 0; font-size:14px; font-weight:500; overflow-wrap:anywhere;
                       font-variant-numeric:tabular-nums; }

            /* Verdict */
            .verdict { display:grid; grid-template-columns:minmax(0,1fr) 240px; gap:56px; padding:44px 0 40px; }
            .eyebrow { font:11px/1.4 var(--mono); text-transform:uppercase; letter-spacing:.1em;
                       color:var(--muted); margin:0 0 12px; }
            .headline { font:400 clamp(22px, 2.6vw, 30px)/1.32 var(--serif); letter-spacing:-.005em;
                        margin:0; max-width:34ch; text-wrap:pretty; }
            .confidence { border-left:1px solid var(--rule); padding-left:28px; align-self:start; }
            .conf-value { font:500 52px/1 var(--sans); letter-spacing:-.03em; font-variant-numeric:tabular-nums; }
            .conf-level { display:inline-block; margin-top:12px; font:600 11px/1 var(--mono);
                          text-transform:uppercase; letter-spacing:.08em; padding:5px 8px;
                          border:1px solid currentColor; border-radius:2px; color:var(--accent); }
            .conf-level.low { color:var(--muted); }
            .meter { display:grid; grid-template-columns:repeat(10,1fr); gap:3px; margin-top:16px; }
            .meter i { height:6px; background:var(--rule-2); }
            .meter i.on { background:var(--accent); }
            .conf-note { margin-top:10px; font-size:12px; color:var(--muted); line-height:1.45; }

            /* Vitals */
            .vitals { display:grid; grid-template-columns:repeat(5, minmax(0,1fr));
                      border-top:1px solid var(--rule); border-bottom:1px solid var(--rule); margin-bottom:8px; }
            .vital { padding:20px 20px 20px 0; min-width:0; }
            .vital + .vital { padding-left:20px; border-left:1px solid var(--rule); }
            .vital .k { font:11px/1.4 var(--mono); text-transform:uppercase; letter-spacing:.08em; color:var(--muted); }
            .vital .v { font:500 28px/1.1 var(--sans); letter-spacing:-.02em; margin-top:8px;
                        font-variant-numeric:tabular-nums; }
            .vital .v small { font-size:14px; font-weight:400; color:var(--muted); letter-spacing:0; margin-left:2px; }
            .vital .d { font-size:12px; color:var(--muted); margin-top:4px; }
            .vital.flag .v { color:var(--alert); }
            .vital.flag .d { color:var(--alert); }

            /* Sections */
            .section { display:grid; grid-template-columns:200px minmax(0,1fr); gap:48px;
                       padding:36px 0; border-top:1px solid var(--rule); }
            .vitals + .section { border-top:0; }
            .section-head { position:relative; }
            .section-head .num { display:block; font:12px/1 var(--mono); color:var(--faint); margin-bottom:8px; }
            h2 { font:600 15px/1.35 var(--sans); margin:0; letter-spacing:.005em; }
            h3 { font:11px/1.4 var(--mono); text-transform:uppercase; letter-spacing:.08em; color:var(--muted);
                 margin:28px 0 10px; font-weight:400; }
            h3:first-child { margin-top:0; }
            .lead { font:400 19px/1.55 var(--serif); color:var(--ink); }

            /* Lists */
            ul.evidence { list-style:none; margin:0; padding:0; }
            ul.evidence li { position:relative; padding:10px 0 10px 22px; border-bottom:1px solid var(--rule); max-width:80ch; }
            ul.evidence li:first-child { padding-top:0; }
            ul.evidence li:first-child::before { top:.8em; }
            ul.evidence li:last-child { border-bottom:0; }
            ul.evidence li::before { content:""; position:absolute; left:2px; top:calc(10px + .8em); width:8px; height:1px;
                                     background:var(--ink); }
            ol.recs { list-style:none; margin:0; padding:0; counter-reset:rec; }
            ol.recs li { counter-increment:rec; display:grid; grid-template-columns:36px minmax(0,1fr);
                         padding:12px 0; border-bottom:1px solid var(--rule); max-width:84ch; }
            ol.recs li:first-child { padding-top:0; }
            ol.recs li:last-child { border-bottom:0; }
            ol.recs li::before { content:counter(rec, decimal-leading-zero); font:12px/1.9 var(--mono); color:var(--accent); }
            ul.plain { margin:0; padding-left:18px; }
            ul.plain li { margin:6px 0; }

            /* Tables */
            .tablewrap { overflow-x:auto; }
            table { border-collapse:collapse; width:100%; font-size:14px; font-variant-numeric:tabular-nums; }
            th { font:11px/1.4 var(--mono); text-transform:uppercase; letter-spacing:.06em; color:var(--muted);
                 font-weight:400; text-align:left; padding:0 12px 10px 0; border-bottom:1px solid var(--ink); white-space:nowrap; }
            td { padding:10px 12px 10px 0; border-bottom:1px solid var(--rule); vertical-align:top; }
            tr:last-child td { border-bottom:0; }
            th.num, td.num { text-align:right; }
            th:last-child, td:last-child { padding-right:0; }
            td.rank { color:var(--faint); font-family:var(--mono); font-size:12px; width:32px; }
            td.cls code { font-size:13px; }
            td.bar { width:22%; min-width:90px; vertical-align:middle; }
            .hbar { height:4px; background:var(--rule); }
            .hbar span { display:block; height:100%; background:var(--ink-2); }

            /* Distribution bar */
            .dist { display:flex; height:10px; gap:2px; margin:4px 0 14px; }
            .dist span { display:block; min-width:2px; }
            .legend { display:flex; flex-wrap:wrap; gap:8px 28px; margin:0; padding:0; list-style:none; font-size:14px; }
            .legend li { display:flex; align-items:baseline; gap:8px; }
            .legend i { width:10px; height:10px; display:inline-block; flex:none; transform:translateY(1px); }
            .legend b { font-weight:600; font-variant-numeric:tabular-nums; }
            .legend em { font-style:normal; color:var(--muted); font-family:var(--mono); font-size:12px; }
            .gauge { height:10px; background:var(--rule); margin:4px 0 10px; }
            .gauge span { display:block; height:100%; background:var(--ink-2); }
            .gauge.hot span { background:var(--alert); }
            .figline { font-size:14px; color:var(--ink-2); font-variant-numeric:tabular-nums; }
            .figline b { color:var(--ink); font-weight:600; }
            .figline .sep { color:var(--faint); margin:0 8px; }

            /* Commands */
            .cmd { position:relative; background:var(--code-bg); color:var(--code-fg); border-radius:4px; border:1px solid var(--rule-2);
                   margin:0 0 10px; }
            .cmd:last-child { margin-bottom:0; }
            .cmd pre { margin:0; padding:14px 84px 14px 16px; overflow-x:auto; font-size:13px; line-height:1.6; }
            .cmd pre::before { content:"$ "; color:var(--code-muted); user-select:none; }
            .cmd button { position:absolute; top:9px; right:9px; font:11px/1 var(--mono); letter-spacing:.04em;
                          color:var(--code-muted); background:transparent; border:1px solid #3a3d44; border-radius:3px;
                          padding:6px 9px; cursor:pointer; min-height:26px; }
            .cmd button:hover { color:var(--code-fg); border-color:var(--code-muted); }
            .cmd button:focus-visible { outline:2px solid var(--accent); outline-offset:2px; }

            /* Notes */
            .notes { border-left:2px solid var(--muted); background:var(--surface); padding:14px 18px; }
            .notes ul { margin:0; padding-left:18px; }
            .notes li { margin:4px 0; font-size:14px; }
            .none { color:var(--muted); font-style:italic; }

            footer { display:flex; justify-content:space-between; gap:16px; flex-wrap:wrap;
                     margin-top:24px; padding-top:14px; border-top:2px solid var(--ink);
                     font:12px/1.5 var(--mono); color:var(--muted); }

            @media (max-width: 860px) {
              .page { padding:32px 20px 28px; }
              .meta { grid-template-columns:repeat(2, minmax(0,1fr)); }
              .meta div:nth-child(3) { padding-left:0; border-left:0; }
              .meta div:nth-child(n+3) { border-top:1px solid var(--rule); }
              .verdict { grid-template-columns:minmax(0,1fr); gap:28px; padding:32px 0; }
              .confidence { border-left:0; padding-left:0; border-top:1px solid var(--rule); padding-top:20px;
                            display:grid; grid-template-columns:auto 1fr; column-gap:20px; align-items:end; }
              .confidence .eyebrow { grid-column:1 / -1; }
              .conf-value { font-size:44px; }
              .conf-level { justify-self:start; margin:0 0 4px; }
              .meter, .conf-note { grid-column:1 / -1; }
              .vitals { grid-template-columns:repeat(2, minmax(0,1fr)); }
              .vital, .vital + .vital { padding:16px 16px 16px 0; border-left:0; }
              .vital:nth-child(even) { padding-left:16px; border-left:1px solid var(--rule); }
              .vital:nth-child(n+3) { border-top:1px solid var(--rule); }
              .section { grid-template-columns:minmax(0,1fr); gap:16px; padding:28px 0; }
              .section-head .num { display:inline; margin:0 10px 0 0; }
              .section-head h2 { display:inline; }
            }
            @media (max-width: 600px) {
              td.bar, th.bar { display:none; }
              .doc-type, .brand span { display:none; }
              th { white-space:normal; }
            }
            @media print {
              /* :not(#_) out-ranks the theme selectors, so paper output is always light. */
              :root:not(#_) { /*LIGHT*/ --paper:#fff; }
              .page { max-width:none; padding:0; }
              .cmd button, .theme { display:none; }
              .section, .vitals { break-inside:avoid; }
              .cmd { background:#f3f1ed; color:#15171c; border:1px solid #d6d2ca; }
            }
            """.replace("/*LIGHT*/", LIGHT_VARS).replace("/*DARK*/", DARK_VARS);

    /** Runs in <head> before first paint so a saved theme never flashes the other one. */
    private static final String THEME_BOOT = """
            <script>
            try { var t = localStorage.getItem('jtriage-theme');
                  if (t === 'light' || t === 'dark') { document.documentElement.setAttribute('data-theme', t);
                                                       document.documentElement.style.colorScheme = t; } } catch (e) {}
            </script>
            """;

    private static final String SCRIPT = """
            <script>
            (function () {
              var root = document.documentElement, buttons = document.querySelectorAll('.theme button');
              function apply(choice) {
                if (choice === 'light' || choice === 'dark') {
                  root.setAttribute('data-theme', choice); root.style.colorScheme = choice;
                } else {
                  choice = 'auto'; root.removeAttribute('data-theme'); root.style.colorScheme = '';
                }
                buttons.forEach(function (b) { b.setAttribute('aria-pressed', String(b.dataset.themeChoice === choice)); });
                return choice;
              }
              apply(root.getAttribute('data-theme'));
              buttons.forEach(function (b) {
                b.addEventListener('click', function () {
                  var choice = apply(b.dataset.themeChoice);
                  try { choice === 'auto' ? localStorage.removeItem('jtriage-theme')
                                          : localStorage.setItem('jtriage-theme', choice); } catch (e) {}
                });
              });
            })();
            document.querySelectorAll('.cmd button').forEach(function (b) {
              b.addEventListener('click', function () {
                var text = b.parentElement.querySelector('code').innerText;
                var done = function () { b.textContent = 'Copied'; setTimeout(function () { b.textContent = 'Copy'; }, 1400); };
                if (navigator.clipboard && window.isSecureContext) {
                  navigator.clipboard.writeText(text).then(done, function () {});
                } else {
                  var t = document.createElement('textarea'); t.value = text; document.body.appendChild(t);
                  t.select(); try { document.execCommand('copy'); done(); } catch (e) {} t.remove();
                }
              });
            });
            </script>
            """;

    private HtmlReportGenerator() {
    }

    public static String generate(Evidence evidence, Diagnosis d, String analysisSource,
                                  String failureNote, DiagnosticBundle bundle) {
        StringBuilder html = new StringBuilder(24 * 1024);
        html.append("<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
                .append("<meta name=\"color-scheme\" content=\"light dark\">\n")
                .append("<title>JVM Performance Report &middot; ").append(esc(evidence.target().description()))
                .append("</title>\n").append(THEME_BOOT).append("<style>\n").append(CSS).append("</style>\n</head>\n<body>\n<main class=\"page\">\n");

        appendMasthead(html, evidence.target(), analysisSource);
        appendVerdict(html, d);
        appendVitals(html, evidence);

        int n = 1;
        section(html, n++, "Root Cause Analysis");
        html.append("<p class=\"lead\">").append(esc(d.rootCause())).append("</p>\n");
        endSection(html);

        section(html, n++, "Evidence");
        appendList(html, d.evidence(), "ul", "evidence", "No evidence items were reported.");
        endSection(html);

        section(html, n++, "Thread Analysis");
        appendThreads(html, evidence.threads());
        endSection(html);

        section(html, n++, "Memory Analysis");
        appendMemory(html, evidence.memory());
        endSection(html);

        section(html, n++, "GC Analysis");
        appendGc(html, evidence.gc());
        endSection(html);

        section(html, n++, "Recommendations");
        appendList(html, d.recommendations(), "ol", "recs", "No recommendations were reported.");
        endSection(html);

        section(html, n++, "Next Steps");
        if (d.nextSteps() == null || d.nextSteps().isEmpty()) {
            html.append("<p class=\"none\">No next steps were reported.</p>\n");
        } else {
            for (String step : d.nextSteps()) {
                html.append("<div class=\"cmd\"><pre><code>").append(esc(step))
                        .append("</code></pre><button type=\"button\" aria-label=\"Copy command\">Copy</button></div>\n");
            }
        }
        endSection(html);

        appendNotes(html, n, bundle, failureNote);

        html.append("<footer><span>Generated by jtriage 0.1.0</span><span>Analysis by ")
                .append(esc(analysisSource)).append("</span></footer>\n</main>\n")
                .append(SCRIPT).append("</body>\n</html>\n");
        return html.toString();
    }

    // ---------------------------------------------------------------- header

    private static void appendMasthead(StringBuilder html, Evidence.TargetInfo target, String analysisSource) {
        html.append("<header>\n<div class=\"masthead\"><div class=\"brand\">jtriage <span>/ diagnostics</span></div>")
                .append("<div class=\"masthead-end\"><div class=\"doc-type\">Root cause report</div>")
                .append("<div class=\"theme\" role=\"group\" aria-label=\"Colour theme\">")
                .append("<button type=\"button\" data-theme-choice=\"auto\" aria-pressed=\"true\" title=\"Follow the system setting\">Auto</button>")
                .append("<button type=\"button\" data-theme-choice=\"light\" aria-pressed=\"false\">Light</button>")
                .append("<button type=\"button\" data-theme-choice=\"dark\" aria-pressed=\"false\">Dark</button>")
                .append("</div></div></div>\n")
                .append("<h1>JVM Performance Report</h1>\n<dl class=\"meta\">\n");
        meta(html, "Target", esc(target.description()) + (target.type() == null ? ""
                : " <span style=\"color:var(--muted);font-weight:400\">(" + esc(target.type()) + ")</span>"));
        meta(html, "Process", "PID " + target.pid());
        meta(html, "Collected", "<time datetime=\"" + esc(target.collectedAt()) + "\">"
                + esc(displayTime(target.collectedAt())) + "</time>");
        meta(html, "Analysis", esc(analysisSource));
        html.append("</dl>\n</header>\n");
    }

    private static void meta(StringBuilder html, String key, String valueHtml) {
        html.append("<div><dt>").append(key).append("</dt><dd>").append(valueHtml).append("</dd></div>\n");
    }

    private static void appendVerdict(StringBuilder html, Diagnosis d) {
        int c = Math.max(0, Math.min(100, d.confidence()));
        String level = c >= 75 ? "High" : c >= 50 ? "Moderate" : "Low";
        html.append("<section class=\"verdict\" aria-label=\"Summary\">\n<div>\n")
                .append("<p class=\"eyebrow\">Summary</p>\n<p class=\"headline\">").append(esc(d.summary()))
                .append("</p>\n</div>\n<div class=\"confidence\">\n<p class=\"eyebrow\">Diagnosis confidence</p>\n")
                .append("<div class=\"conf-value\">").append(c).append("%</div>\n")
                .append("<div class=\"conf-level").append(c < 50 ? " low" : "").append("\">")
                .append(level).append("</div>\n<div class=\"meter\" role=\"img\" aria-label=\"Confidence ")
                .append(c).append(" percent\">");
        int filled = (int) Math.round(c / 10.0);
        for (int i = 0; i < 10; i++) {
            html.append(i < filled ? "<i class=\"on\"></i>" : "<i></i>");
        }
        html.append("</div>\n<div class=\"conf-note\">How strongly the collected evidence supports this diagnosis.</div>\n")
                .append("</div>\n</section>\n");
    }

    private static void appendVitals(StringBuilder html, Evidence e) {
        MemoryEvidence m = e.memory();
        ThreadEvidence t = e.threads();
        GcEvidence g = e.gc();
        html.append("<section class=\"vitals\" aria-label=\"Key figures\">\n");

        if (m != null && m.heapUsedPct() != null) {
            vital(html, "Heap used", fmt(m.heapUsedPct(), 0), "%",
                    fmt(m.heapUsedMb(), 0) + " of " + fmt(m.heapTotalMb(), 0) + " MB", m.heapUsedPct() >= 90);
        } else {
            vital(html, "Heap used", "&ndash;", "", "not collected", false);
        }
        if (t != null) {
            vital(html, "Threads", String.valueOf(t.totalThreads()), "",
                    t.runnableThreads() + " runnable", false);
            vital(html, "Blocked", String.valueOf(t.blockedThreads()), "",
                    t.deadlocks() > 0 ? t.deadlocks() + " deadlock" + (t.deadlocks() == 1 ? "" : "s") + " detected"
                            : "no deadlocks",
                    t.deadlocks() > 0);
        } else {
            vital(html, "Threads", "&ndash;", "", "not collected", false);
            vital(html, "Blocked", "&ndash;", "", "not collected", false);
        }
        if (g != null) {
            vital(html, "Full GCs", g.fullGcCount() == null ? "&ndash;" : String.format(Locale.ROOT, "%,d", g.fullGcCount()), "",
                    g.avgFullPauseMs() == null ? "avg pause n/a" : "avg pause " + fmt(g.avgFullPauseMs(), 0) + " ms", false);
            vital(html, "Time in GC", g.totalGcTimeSec() == null ? "&ndash;" : fmt(g.totalGcTimeSec(), 1), "s",
                    g.youngGcCount() == null ? "" : String.format(Locale.ROOT, "%,d", g.youngGcCount()) + " young collections",
                    false);
        } else {
            vital(html, "Full GCs", "&ndash;", "", "not collected", false);
            vital(html, "Time in GC", "&ndash;", "", "not collected", false);
        }
        html.append("</section>\n");
    }

    private static void vital(StringBuilder html, String key, String value, String unit, String detail, boolean flag) {
        html.append("<div class=\"vital").append(flag ? " flag" : "").append("\"><div class=\"k\">").append(key)
                .append("</div><div class=\"v\">").append(value);
        if (!unit.isEmpty()) {
            html.append("<small>").append(unit).append("</small>");
        }
        html.append("</div><div class=\"d\">").append(detail).append("</div></div>\n");
    }

    // -------------------------------------------------------------- sections

    private static void section(StringBuilder html, int number, String title) {
        html.append("<section class=\"section\">\n<div class=\"section-head\"><span class=\"num\">")
                .append(String.format(Locale.ROOT, "%02d", number)).append("</span><h2>").append(title)
                .append("</h2></div>\n<div class=\"section-body\">\n");
    }

    private static void endSection(StringBuilder html) {
        html.append("</div>\n</section>\n");
    }

    private static void appendThreads(StringBuilder html, ThreadEvidence t) {
        if (t == null) {
            html.append("<p class=\"none\">Thread dump could not be collected.</p>\n");
            return;
        }
        int total = Math.max(1, t.runnableThreads() + t.blockedThreads() + t.waitingThreads() + t.timedWaitingThreads());
        html.append("<h3>State distribution &middot; ").append(t.totalThreads()).append(" threads</h3>\n")
                .append("<div class=\"dist\" role=\"img\" aria-label=\"Thread state distribution\">");
        distSeg(html, t.runnableThreads(), total, "--s-run");
        distSeg(html, t.blockedThreads(), total, "--s-blk");
        distSeg(html, t.waitingThreads(), total, "--s-wait");
        distSeg(html, t.timedWaitingThreads(), total, "--s-tw");
        html.append("</div>\n<ul class=\"legend\">\n");
        legend(html, "RUNNABLE", t.runnableThreads(), total, "--s-run");
        legend(html, "BLOCKED", t.blockedThreads(), total, "--s-blk");
        legend(html, "WAITING", t.waitingThreads(), total, "--s-wait");
        legend(html, "TIMED_WAITING", t.timedWaitingThreads(), total, "--s-tw");
        html.append("<li><span>Deadlocks</span> <b").append(t.deadlocks() > 0 ? " style=\"color:var(--alert)\"" : "")
                .append(">").append(t.deadlocks()).append("</b></li>\n</ul>\n");

        if (t.blockedDetails() != null && !t.blockedDetails().isEmpty()) {
            html.append("<h3>Blocked Threads</h3>\n<div class=\"tablewrap\"><table>\n<thead><tr><th>Thread</th>")
                    .append("<th>Waiting to lock</th></tr></thead>\n<tbody>\n");
            for (var blocked : t.blockedDetails()) {
                html.append("<tr><td>").append(esc(blocked.thread()))
                        .append("</td><td><code>").append(esc(blocked.waitingToLock()))
                        .append("</code></td></tr>\n");
            }
            html.append("</tbody></table></div>\n");
        }
    }

    private static void distSeg(StringBuilder html, int count, int total, String var) {
        if (count > 0) {
            html.append("<span style=\"flex:").append(count).append(";background:var(").append(var)
                    .append(")\" title=\"").append(count).append("\"></span>");
        }
    }

    private static void legend(StringBuilder html, String label, int count, int total, String var) {
        html.append("<li><i style=\"background:var(").append(var).append(")\"></i><span>").append(label)
                .append("</span> <b>").append(count).append("</b> <em>")
                .append(Math.round(count * 100.0 / total)).append("%</em></li>\n");
    }

    private static void appendMemory(StringBuilder html, MemoryEvidence m) {
        if (m == null) {
            html.append("<p class=\"none\">Heap information could not be collected.</p>\n");
            return;
        }
        if (m.heapUsedMb() != null) {
            double pct = m.heapUsedPct() != null ? m.heapUsedPct()
                    : (m.heapTotalMb() != null && m.heapTotalMb() > 0 ? m.heapUsedMb() * 100 / m.heapTotalMb() : 0);
            html.append("<h3>Heap occupancy</h3>\n<div class=\"gauge").append(pct >= 90 ? " hot" : "")
                    .append("\" role=\"img\" aria-label=\"Heap ").append(fmt(pct, 0)).append(" percent used\"><span style=\"width:")
                    .append(fmt(Math.min(100, pct), 1)).append("%\"></span></div>\n<div class=\"figline\"><b>")
                    .append(fmt(m.heapUsedMb(), 1)).append(" MB</b> used of ").append(fmt(m.heapTotalMb(), 1)).append(" MB");
            if (m.heapUsedPct() != null) {
                html.append(" (").append(fmt(m.heapUsedPct(), 1)).append("%)");
            }
            if (m.metaspaceUsedMb() != null) {
                html.append("<span class=\"sep\">/</span>Metaspace <b>").append(fmt(m.metaspaceUsedMb(), 1)).append(" MB</b>");
            }
            html.append("</div>\n");
        }
        if (m.topClasses() != null && !m.topClasses().isEmpty()) {
            double max = m.topClasses().stream().mapToDouble(MemoryEvidence.ClassStat::sizeMb).max().orElse(1);
            html.append("<h3>Top classes by retained size</h3>\n<div class=\"tablewrap\"><table>\n<thead><tr><th>#</th><th>Class</th>")
                    .append("<th class=\"num\">Instances</th><th class=\"num\">Size (MB)</th><th class=\"bar\" aria-hidden=\"true\"></th></tr></thead>\n<tbody>\n");
            int rank = 1;
            for (var cls : m.topClasses()) {
                double w = max > 0 ? cls.sizeMb() * 100 / max : 0;
                html.append("<tr><td class=\"rank\">").append(rank++)
                        .append("</td><td class=\"cls\"><code>").append(esc(cls.className()))
                        .append("</code></td><td class=\"num\">").append(String.format(Locale.ROOT, "%,d", cls.instances()))
                        .append("</td><td class=\"num\">").append(fmt(cls.sizeMb(), 1))
                        .append("</td><td class=\"bar\" aria-hidden=\"true\"><div class=\"hbar\"><span style=\"width:")
                        .append(fmt(w, 1)).append("%\"></span></div></td></tr>\n");
            }
            html.append("</tbody></table></div>\n");
        }
    }

    private static void appendGc(StringBuilder html, GcEvidence g) {
        if (g == null) {
            html.append("<p class=\"none\">GC statistics could not be collected.</p>\n");
            return;
        }
        html.append("<div class=\"tablewrap\"><table>\n<thead><tr><th>Collector</th><th class=\"num\">Collections</th>")
                .append("<th class=\"num\">Total time (s)</th><th class=\"num\">Avg pause (ms)</th></tr></thead>\n<tbody>\n");
        appendGcRow(html, "Young GC", g.youngGcCount(), g.youngGcTotalSec(), g.avgYoungPauseMs());
        appendGcRow(html, "Full GC", g.fullGcCount(), g.fullGcTotalSec(), g.avgFullPauseMs());
        html.append("</tbody></table></div>\n");
        if (g.totalGcTimeSec() != null) {
            html.append("<p class=\"figline\" style=\"margin-top:16px\">Total time spent in GC: <b>")
                    .append(fmt(g.totalGcTimeSec(), 2)).append(" s</b></p>\n");
        }
    }

    private static void appendGcRow(StringBuilder html, String label, Long count, Double totalSec, Double avgMs) {
        html.append("<tr><td>").append(label)
                .append("</td><td class=\"num\">").append(count == null ? "&ndash;" : String.format(Locale.ROOT, "%,d", count))
                .append("</td><td class=\"num\">").append(totalSec == null ? "&ndash;" : fmt(totalSec, 2))
                .append("</td><td class=\"num\">").append(avgMs == null ? "&ndash;" : fmt(avgMs, 1))
                .append("</td></tr>\n");
    }

    private static void appendNotes(StringBuilder html, int number, DiagnosticBundle bundle, String failureNote) {
        boolean hasWarnings = (bundle.warnings() != null && !bundle.warnings().isEmpty())
                || failureNote != null || bundle.heapDumpPath() != null;
        if (!hasWarnings) {
            return;
        }
        section(html, number, "Collection Notes");
        html.append("<div class=\"notes\"><ul>\n");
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
        html.append("</ul></div>\n");
        endSection(html);
    }

    private static void appendList(StringBuilder html, List<String> items, String tag, String cls, String emptyText) {
        if (items == null || items.isEmpty()) {
            html.append("<p class=\"none\">").append(emptyText).append("</p>\n");
            return;
        }
        html.append("<").append(tag).append(" class=\"").append(cls).append("\">\n");
        for (String item : items) {
            html.append("<li><span>").append(esc(item)).append("</span></li>\n");
        }
        html.append("</").append(tag).append(">\n");
    }

    // --------------------------------------------------------------- helpers

    /** Formats a number with at most {@code decimals} places, dropping trailing zeros. */
    private static String fmt(Double value, int decimals) {
        if (value == null) {
            return "&ndash;";
        }
        return new BigDecimal(value).setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** "2026-11-29T10:59:05.142364Z" -> "2026-11-29 10:59:05 UTC" (or "+02:00"); falls back to the raw text. */
    private static String displayTime(String iso) {
        if (iso == null) {
            return "";
        }
        try {
            var t = java.time.OffsetDateTime.parse(iso);
            String zone = t.getOffset().getTotalSeconds() == 0 ? "UTC" : t.getOffset().getId();
            return t.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) + " " + zone;
        } catch (java.time.DateTimeException e) {
            return iso;
        }
    }

    private static String esc(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
