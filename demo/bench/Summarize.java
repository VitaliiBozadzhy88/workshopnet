import java.nio.file.Path;
import java.util.*;
import jdk.jfr.consumer.*;

/** Where the UI thread spends its time: CPU samples grouped by area and by the first application frame. */
public class Summarize {
    public static void main(String[] a) throws Exception {
        Map<String, Integer> area = new TreeMap<>(), app = new HashMap<>(), top = new HashMap<>();
        Map<String, Integer> threads = new HashMap<>();
        int total = 0;
        long from = 0, to = Long.MAX_VALUE;
        if (a.length > 2) { String[] w = java.nio.file.Files.readString(Path.of(a[2])).trim().split(" "); from = Long.parseLong(w[0]); to = Long.parseLong(w[1]); }
        for (RecordedEvent e : RecordingFile.readAllEvents(Path.of(a[0]))) {
            if (!e.getEventType().getName().equals("jdk.ExecutionSample")) continue;
            long ms = e.getStartTime().toEpochMilli();
            if (ms < from || ms > to) continue;
            String th = e.getThread("sampledThread").getJavaName();
            threads.merge(th, 1, Integer::sum);
            if (th == null || !(th.startsWith(a.length > 1 ? a[1] : "GtkNativeMainLoopThread"))) continue;
            total++;
            List<RecordedFrame> f = e.getStackTrace().getFrames();
            String first = f.isEmpty() ? "?" : f.get(0).getMethod().getType().getName() + "." + f.get(0).getMethod().getName();
            top.merge(first, 1, Integer::sum);
            String ar = "other", firstApp = null;
            for (RecordedFrame fr : f) {
                String c = fr.getMethod().getType().getName();
                if (firstApp == null && c.startsWith("com.workshopnet")) firstApp = c + "." + fr.getMethod().getName();
            }
            String s = f.isEmpty() ? "" : f.subList(0, Math.min(f.size(), 40)).toString();
            for (RecordedFrame fr : f) {
                String c = fr.getMethod().getType().getName();
                if (c.startsWith("org.sqlite") || c.startsWith("java.sql")) { ar = "database (SQLite)"; break; }
                if (c.startsWith("com.sun.prism") || c.startsWith("com.sun.javafx.sg") || c.startsWith("com.sun.marlin") || c.startsWith("com.sun.pisces")) { ar = "rendering (prism)"; break; }
                if (c.contains("Css") || c.startsWith("javafx.css") || c.startsWith("com.sun.javafx.css")) { ar = "CSS styling"; break; }
                if (c.contains("layout") || fr.getMethod().getName().startsWith("layout") || fr.getMethod().getName().startsWith("compute")) { ar = "layout"; break; }
                if (c.startsWith("com.sun.javafx.font") || c.startsWith("com.sun.javafx.text")) { ar = "text/fonts"; break; }
            }
            if (ar.equals("other") && firstApp != null) ar = "application code";
            area.merge(ar, 1, Integer::sum);
            if (firstApp != null) app.merge(firstApp, 1, Integer::sum);
        }
        System.out.println((a.length > 1 ? a[1] : "GtkNativeMainLoopThread") + " samples: " + total + " (~" + total * 10 + " ms of CPU)");
        int t = total;
        area.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
            .forEach(e -> System.out.printf("  %-22s %5.1f %%%n", e.getKey(), 100.0 * e.getValue() / t));
        System.out.println("Top application frames:");
        app.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(20)
            .forEach(e -> System.out.printf("  %5.1f %%  %s%n", 100.0 * e.getValue() / t, e.getKey()));
        System.out.println("Top leaf frames:");
        top.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(12)
            .forEach(e -> System.out.printf("  %5.1f %%  %s%n", 100.0 * e.getValue() / t, e.getKey()));
        System.out.println("Busiest threads (all):");
        threads.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(8)
            .forEach(e -> System.out.printf("  %5d  %s%n", e.getValue(), e.getKey()));
    }
}
