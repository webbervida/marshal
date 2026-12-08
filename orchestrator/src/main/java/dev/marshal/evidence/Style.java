package dev.marshal.evidence;

/**
 * The report's only stylesheet, inlined. Outcome colors are the status palette (good, critical, a
 * neutral gray for cancelled, blue for in progress) and always appear next to a text label; stage
 * strips use categorical slots in fixed order. Dark mode uses its own validated steps.
 */
final class Style {

    private Style() {}

    static final String CSS = """
            :root{color-scheme:light;--bg:#ffffff;--panel:#f7f7f8;--text:#191919;--text2:#666666;--rule:#e2e2e4;
            --good:#0aac23;--critical:#dc3c3d;--neutral:#9c9c9c;--live:#257de0;--wait:#cce3fd;--esc:#f9d6d6;--overlap:#f2a60026;--unreplayed:#ececee;
            --s1:#257de0;--s2:#f47230;--s3:#00b894;--s4:#f2a600;--s5:#ee7fac;--s6:#6a4ce2}
            @media (prefers-color-scheme:dark){:root{color-scheme:dark;--bg:#191919;--panel:#222224;--text:#efefef;--text2:#9c9c9c;
            --rule:#38383b;--good:#0aac23;--critical:#dc3c3d;--neutral:#777777;--live:#338ced;--wait:#1d3a5c;--esc:#4a2324;
            --overlap:#d28e0533;--unreplayed:#2c2c2f;--s1:#338ced;--s2:#e76624;--s3:#00a888;--s4:#d28e05;--s5:#e24d8b;--s6:#9887ef}}
            *{box-sizing:border-box}
            body{margin:0;background:var(--bg);color:var(--text);font:14px/1.5 system-ui,-apple-system,"Segoe UI",sans-serif}
            main{max-width:1200px;margin:0 auto;padding:24px 28px 80px}
            h1{font-size:26px;margin:0 0 6px}h2{font-size:20px;margin:40px 0 8px;padding-top:12px;border-top:2px solid var(--rule)}
            h3{font-size:16px;margin:28px 0 8px}h4{font-size:14px;margin:16px 0 6px}
            p.lede{font-size:15px;max-width:860px}.muted{color:var(--text2)}.warn{color:var(--critical)}
            .mono{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:12px;word-break:break-all}
            .scroll{overflow-x:auto}
            table.data{border-collapse:collapse;width:100%;font-size:13px;margin:6px 0}
            table.data th{text-align:left;font-weight:600;color:var(--text2);border-bottom:1px solid var(--rule);padding:6px 8px;white-space:nowrap}
            table.data td{border-bottom:1px solid var(--rule);padding:5px 8px;vertical-align:top}table.data td:first-child{white-space:nowrap}
            table.data td.excerpt{max-width:380px}table.raw td{font-size:12px;padding:2px 6px}
            .num{text-align:right;font-variant-numeric:tabular-nums;white-space:nowrap}
            .pill{display:inline-block;padding:0 8px 0 6px;margin:1px 4px 1px 0;border-left:4px solid var(--neutral);
            background:var(--panel);border-radius:3px;white-space:nowrap}
            .pill.ok{border-color:var(--good)}.pill.fail{border-color:var(--critical)}.pill.cancel{border-color:var(--neutral)}
            .pill.live{border-color:var(--live)}
            .tiles{display:flex;flex-wrap:wrap;gap:12px;margin:12px 0}
            .tile{background:var(--panel);border-radius:6px;padding:10px 14px;min-width:150px}
            .tile .k{font-size:12px;color:var(--text2)}.tile .v{font-size:20px;font-weight:600;font-variant-numeric:tabular-nums}
            nav a{color:var(--live);margin-right:14px}
            details>summary{cursor:pointer;color:var(--live);margin:8px 0}
            .legend{display:flex;flex-wrap:wrap;gap:16px;font-size:12px;color:var(--text2);margin:6px 0 4px}
            .legend i{display:inline-block;width:18px;height:10px;border-radius:2px;margin-right:5px;vertical-align:-1px}
            svg.timeline{width:100%;height:auto;background:var(--bg);display:block}
            svg .stage-label{font-size:11px;font-weight:700;fill:var(--text2);letter-spacing:.04em}
            svg .lane-label{font-size:12px;fill:var(--text)}
            svg .tick,svg .axis-caption{font-size:10px;fill:var(--text2)}svg .tick{text-anchor:middle}svg .axis-caption{text-anchor:end}
            svg .grid{stroke:var(--rule);stroke-width:1}svg .lane-rule{stroke:var(--rule);stroke-width:.5}
            svg .overlap{fill:var(--overlap)}svg .unreplayed{fill:var(--unreplayed)}
            svg .bar.ok{fill:var(--good)}svg .bar.fail{fill:var(--critical)}svg .bar.cancel{fill:var(--neutral)}
            svg .bar.live{fill:var(--live)}
            svg .bar.wait{fill:var(--wait);stroke:var(--live);stroke-width:1;stroke-dasharray:3 2}
            svg .bar.esc{fill:var(--esc);stroke:var(--critical);stroke-width:1;stroke-dasharray:1 2}
            svg .bar.cp{stroke:var(--text);stroke-width:2}
            svg .dia{stroke:var(--bg);stroke-width:2}svg .dia.ok{fill:var(--good)}svg .dia.fail{fill:var(--critical)}
            svg .dia.cancel{fill:var(--neutral)}svg .dia.pending{fill:var(--bg);stroke:var(--live)}
            svg .hatch-bg{fill:transparent}svg .hatch-line{stroke:var(--text);stroke-width:2;opacity:.55}
            svg .stage-strip.s1{fill:var(--s1)}svg .stage-strip.s2{fill:var(--s2)}svg .stage-strip.s3{fill:var(--s3)}
            svg .stage-strip.s4{fill:var(--s4)}svg .stage-strip.s5{fill:var(--s5)}svg .stage-strip.s6{fill:var(--s6)}
            @media print{details{display:block}details>*{display:block}}
            """;
}
