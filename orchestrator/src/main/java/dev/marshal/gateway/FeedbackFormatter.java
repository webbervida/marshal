package dev.marshal.gateway;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Turns raw Maven, javac and Surefire output into a short structured digest for the model.
 *
 * <p>The model never sees raw build logs (they go to blobs). It sees {@code file:line}, the rule or
 * test, the message, and a hint, de-duplicated and truncated to a budget. Raw logs also carry text
 * that tools print for their own reasons; the digest keeps only what the formatter recognizes.
 */
public final class FeedbackFormatter {

    /** Matches {@code [ERROR] /workspace/src/main/java/A.java:[12,5] message}. */
    private static final Pattern JAVAC =
            Pattern.compile("\\[ERROR\\] /workspace/(\\S+\\.java):\\[(\\d+),(\\d+)\\] (.+)");

    private static final Pattern SPOTLESS = Pattern.compile("The following files had format violations");

    private static final int MAX_ITEMS = 12;
    private static final int MAX_MSG = 400;

    public record Item(String location, String kind, String message) {
        @Override
        public String toString() {
            return "- " + location + " [" + kind + "] " + message;
        }
    }

    public record TestSummary(
            int run, int failures, int errors, int skipped, List<Item> problems, List<String> executed) {
        public boolean green() {
            return run > 0 && failures == 0 && errors == 0 && skipped == 0;
        }
    }

    /** Compile errors from Maven output. Empty when none were recognized. */
    public List<Item> compileErrors(String mavenOutput) {
        Set<Item> items = new LinkedHashSet<>();
        Matcher m = JAVAC.matcher(mavenOutput);
        while (m.find() && items.size() < MAX_ITEMS) {
            items.add(new Item(m.group(1) + ":" + m.group(2), "compile", clip(m.group(4))));
        }
        if (SPOTLESS.matcher(mavenOutput).find()) {
            items.add(
                    new Item("(build)", "format", "formatting violations; the gateway runs spotless:apply on build()"));
        }
        return new ArrayList<>(items);
    }

    /** Parse Surefire XML reports (one document per string). */
    public TestSummary surefire(List<String> xmlReports) {
        int run = 0;
        int failures = 0;
        int errors = 0;
        int skipped = 0;
        List<Item> problems = new ArrayList<>();
        List<String> executed = new ArrayList<>();
        for (String xml : xmlReports) {
            try {
                var dbf = DocumentBuilderFactory.newInstance();
                dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                dbf.setExpandEntityReferences(false);
                var doc =
                        dbf.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
                NodeList cases = doc.getElementsByTagName("testcase");
                for (int i = 0; i < cases.getLength(); i++) {
                    Element tc = (Element) cases.item(i);
                    String id = tc.getAttribute("classname") + "#" + tc.getAttribute("name");
                    run++;
                    executed.add(id);
                    if (tc.getElementsByTagName("skipped").getLength() > 0) {
                        skipped++;
                        problems.add(new Item(id, "skipped", "skipped tests fail the gate"));
                    }
                    for (String kind : List.of("failure", "error")) {
                        NodeList nl = tc.getElementsByTagName(kind);
                        if (nl.getLength() > 0) {
                            Element f = (Element) nl.item(0);
                            if (kind.equals("failure")) {
                                failures++;
                            } else {
                                errors++;
                            }
                            String msg = withRootCause(f.getAttribute("message"), f.getTextContent());
                            String where = firstAppFrame(f.getTextContent());
                            String type = f.getAttribute("type");
                            String k = kind.equals("error") && !type.isEmpty()
                                    ? "error:" + type.substring(type.lastIndexOf('.') + 1)
                                    : kind;
                            problems.add(new Item(id + (where.isEmpty() ? "" : " @ " + where), k, clip(msg)));
                        }
                    }
                }
            } catch (Exception e) {
                problems.add(new Item("(surefire report)", "unparseable", clip(e.getMessage())));
            }
        }
        return new TestSummary(
                run,
                failures,
                errors,
                skipped,
                problems.stream().limit(MAX_ITEMS).toList(),
                executed);
    }

    private static String firstAppFrame(String trace) {
        for (String line : trace.split("\n", 0)) {
            String t = line.strip();
            if (t.startsWith("at app.shortlink.")) {
                return t.substring(3);
            }
        }
        return "";
    }

    /**
     * Spring wraps the real reason for a failed context in several layers; the useful line is the deepest
     * "Caused by". Put it first so it survives clipping.
     */
    static String withRootCause(String message, String trace) {
        String root = null;
        for (String line : trace.split("\n", 0)) {
            String t = line.strip();
            if (t.startsWith("Caused by:")) {
                root = t.substring("Caused by:".length()).strip();
            }
        }
        if (root == null) {
            return message;
        }
        return "root cause: " + root + " | " + message;
    }

    static String clip(String s) {
        if (s == null) {
            return "";
        }
        String one = s.replace('\r', ' ').strip();
        return one.length() <= MAX_MSG ? one : one.substring(0, MAX_MSG) + " …";
    }

    public String render(List<Item> items) {
        StringBuilder sb = new StringBuilder();
        for (Item i : items) {
            sb.append(i).append('\n');
        }
        return sb.toString();
    }
}
